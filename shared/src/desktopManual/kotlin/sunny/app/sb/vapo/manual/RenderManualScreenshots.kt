package sunny.app.sb.vapo.manual

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.math.roundToInt
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import sunny.app.sb.vapo.ui.WorkflowTransfer
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.runVoice
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.ui.BackStack
import sunny.app.sb.vapo.ui.HistorySyncActions
import sunny.app.sb.vapo.ui.VapoApp

/*
 * Renders the screenshots of the user manual (docs/manual, inbox/vapo-app#70) without a screen:
 * the whole app runs offscreen in a Compose test scene (Skia raster surface, the same kind of
 * rendering as ImageComposeScene), is navigated by tapping its own texts, and each picture is
 * saved as PNG.
 *
 * Reproducible by design: fixed wall clock and time zone (set by the Gradle task), app coroutines
 * on a virtual clock (ManualApp), the frame clock of the scene advanced by hand (no automatic frames,
 * so endless animations such as the glow ring always show the same moment), no random data.
 *
 * Run: ./gradlew :shared:renderManualScreenshots [-PmanualShots=name1,name2]
 */

/** Phone portrait like a Pixel: 412 × 915 dp at density 2.625. */
private const val WIDTH_DP = 412
private const val HEIGHT_DP = 915
private const val DENSITY = 2.625f

/** Time the scene's frame clock moves after every step, so transitions are finished. */
internal const val SETTLE_MS = 2_000L

/** One manual picture: [name] as in the placeholder table, [shoot] brings the app to that state. */
internal class Shot(
    val name: String,
    val shoot: ShotScope.() -> Unit,
)

/** What a [Shot] can do: drive the [app] objects and the Compose [ui] (taps, frame clock). */
@OptIn(ExperimentalTestApi::class)
internal class ShotScope(val app: ManualApp, val ui: SkikoComposeUiTest) {
    val s get() = app.strings

    /** The app's system "back" handlers, stacked as on Android. */
    val backStack = BackStack()

    /** Frame time that passes after the scenario before the capture (shorter for short-lived messages). */
    var finalSettleMs: Long = SETTLE_MS

    /** Presses the system back button. */
    fun back() {
        ui.runOnUiThread { check(backStack.back()) { "nothing to go back to" } }
        settle()
    }

    /** Taps the first tappable element with the text [text] (scrolled into view first). */
    fun tap(text: String, substring: Boolean = false) {
        val node = ui.onAllNodes(hasText(text, substring = substring) and hasClickAction()).onFirst()
        scrollIntoView(node)
        node.performClick()
        settle()
    }

    /** Taps the first tappable icon with the description [description]. */
    fun tapIcon(description: String, frameMs: Long = SETTLE_MS) {
        val node = ui.onAllNodes(hasContentDescription(description) and hasClickAction()).onFirst()
        scrollIntoView(node)
        node.performClick()
        settle(frameMs = frameMs)
    }

    /**
     * Scrolls [node] into view if a scroll container holds it. The scroll is animated and waits for
     * the animation to end, so the frame clock has to run on its own meanwhile (it is held otherwise);
     * the frame time it uses is virtual and the same in every run.
     */
    fun scrollIntoView(node: SemanticsNodeInteraction) {
        ui.mainClock.autoAdvance = true
        try
        {
            runCatching { node.performScrollTo() }
        }
        finally
        {
            ui.mainClock.autoAdvance = false
        }
    }

    /** Lets app time and frame time pass, then waits until composition is idle. */
    fun settle(appMs: Long = 0, frameMs: Long = SETTLE_MS) {
        if (appMs > 0)
            app.advance(appMs)
        // Small frame steps: every frame re-reads the app state, like a real display would
        var left = frameMs
        while (left > 0)
        {
            val step = minOf(left, 100L)
            ui.mainClock.advanceTimeBy(step)
            app.advance(0)
            left -= step
        }
        ui.waitForIdle()
    }
}

@OptIn(ExperimentalTestApi::class)
@Suppress("TooGenericExceptionCaught") // releases/reports on any failure, then rethrows
fun main(args: Array<String>) {
    val outDir = File(args.firstOrNull() ?: "docs/manual/images")
    val only = System.getProperty("vapo.manualShots").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    val shots = manualShots().filter { only.isEmpty() || it.name in only }
    val failed = mutableListOf<String>()
    val watchdog = Watchdog(Thread.currentThread()).apply { start() }
    for (language in listOf(AppLanguage.German, AppLanguage.English))
    {
        val folder = File(outDir, if (language == AppLanguage.German) "de" else "en").apply { mkdirs() }
        for (shot in shots)
        {
            val file = File(folder, "${shot.name}.png")
            watchdog.current = "${folder.name}/${shot.name}"
            watchdog.startedAt = System.nanoTime()
            try
            {
                file.writeBytes(render(language, shot))
                println("rendered ${folder.name}/${file.name}")
            }
            catch (e: Throwable)
            {
                failed += "${folder.name}/${shot.name}: $e"
                @Suppress("PrintStackTrace") // developer tool, the stack trace is the report
                e.printStackTrace()
            }
        }
    }
    if (failed.isNotEmpty())
    {
        System.err.println("Failed:\n" + failed.joinToString("\n"))
        kotlin.system.exitProcess(1)
    }
    // The app scopes are cancelled, but Skia/AWT threads may linger
    kotlin.system.exitProcess(0)
}

/**
 * Stops the whole run when one shot takes longer than [limitMs]: a screen that never becomes idle
 * (e.g. an animation that requests frames forever) would otherwise block the task without a word.
 * Prints the shot name and where the main thread waits, then halts the JVM with exit code 2.
 */
private class Watchdog(private val main: Thread, private val limitMs: Long = 180_000) : Thread("manual-watchdog") {
    @Volatile var current: String = ""
    @Volatile var startedAt: Long = System.nanoTime()

    init
    {
        isDaemon = true
    }

    override fun run() {
        while (true)
        {
            sleep(5_000)
            if ((System.nanoTime() - startedAt) / 1_000_000 < limitMs)
                continue
            System.err.println("Shot $current did not finish within ${limitMs / 1000} s; main thread:")
            main.stackTrace.take(40).forEach { System.err.println("    at $it") }
            Runtime.getRuntime().halt(2)
        }
    }
}

/**
 * Renders one [shot] in [language] and returns the PNG bytes. Defaults: the phone of the manual in
 * dark; the layout previews (RenderLayoutPreviews.kt) pass window sizes and the light theme. The UI
 * smoke test (UiSmokeTest.kt) passes a [fontScale], [prepare]s the app and skips the [capture]
 * (an empty array is returned then).
 */
@OptIn(ExperimentalTestApi::class)
internal fun render(
    language: AppLanguage,
    shot: Shot,
    widthDp: Int = WIDTH_DP,
    heightDp: Int = HEIGHT_DP,
    density: Float = DENSITY,
    themeMode: ThemeMode = ThemeMode.Dark,
    fontScale: Float = 1f,
    capture: Boolean = true,
    prepare: (ManualApp) -> Unit = {},
): ByteArray {
    val app = ManualApp(language, themeMode).also(prepare)
    var png: ByteArray? = null
    try
    {
        runSkikoComposeUiTest(
            size = Size((widthDp * density).roundToInt().toFloat(), (heightDp * density).roundToInt().toFloat()),
            density = Density(density, fontScale),
        ) {
            mainClock.autoAdvance = false
            val scope = ShotScope(app, this)
            setContent {
                // Roboto like on the phone, the same on every OS (ManualFonts.kt)
                CompositionLocalProvider(LocalFontFamilyResolver provides robotoFontFamilyResolver) {
                    // The platform parts are there like on Android (they only change what the pages
                    // offer); none of them is used for real here
                    VapoApp(
                        controller = app.controller,
                        workflows = app.workflows,
                        settingsRepo = app.settings,
                        backHandler = { enabled, onBack -> scope.backStack.Handler(enabled, onBack) },
                        appVersion = "manual",
                        voiceInput = { app.heardVoice?.let { app.controller.runVoice(it, app.workflows.workflows.value, app.settings.settings.value) } },
                        pinWidget = { _, _ -> },
                        workflowTransfer = NoTransfer,
                        backupWork = app.backupWork,
                        usage = app.usage.takeIf { app.usageShown },
                        addQuickTile = {},
                        heatProgressNotification = true,
                        tryReminder = {},
                        trySafetyWarning = {},
                        chooseBackupFolder = {},
                        backupNow = {},
                        historySync = HistorySyncActions(BackupSource.Desktop) {},
                        sessionRecorder = app.sessionRecorder,
                        sessions = app.sessions,
                        placedWidgets = { emptyList() },
                        closeGuard = app.closeGuard,
                    )
                }
            }
            scope.settle()
            shot.shoot(scope)
            // The last tap leaves its pointer on the page: whatever lies there now would look touched (a dialog is a root of its own)
            onAllNodes(isRoot()).onLast().performMouseInput { moveTo(Offset.Zero) }
            scope.settle(frameMs = scope.finalSettleMs)
            if (!capture)
            {
                png = ByteArray(0)
                return@runSkikoComposeUiTest
            }
            val bitmap = captureToImage().asSkiaBitmap()
            val image = Image.makeFromBitmap(bitmap)
            png = checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes
            if (widthDp == WIDTH_DP && heightDp == HEIGHT_DP)
                previewDir?.let { writePreview(image, File(it, "${language.name.lowercase()}-${shot.name}.png")) }
        }
    }
    finally
    {
        app.close()
    }
    return png ?: error("nothing captured")
}

/** Optional folder for small previews of every picture (system property vapo.manualPreview). */
private val previewDir: String? = System.getProperty("vapo.manualPreview")

/** Writes [image] at 40 % size (for a quick look at many pictures). */
private fun writePreview(image: Image, file: File) {
    val w = image.width * 2 / 5
    val h = image.height * 2 / 5
    val surface = Surface.makeRasterN32Premul(w, h)
    surface.canvas.scale(0.4f, 0.4f)
    val all = Rect.makeWH(image.width.toFloat(), image.height.toFloat())
    surface.canvas.drawImageRect(image, all, all, SamplingMode.LINEAR, null, true)
    file.parentFile.mkdirs()
    file.writeBytes(checkNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes)
}

/** Workflow transfer that does nothing (the backup page is offered only with one). */
private object NoTransfer : WorkflowTransfer {
    override fun share(fileName: String, content: String) {}
    override fun save(fileName: String, content: String, saved: AppMessage?) {}
    override fun save(fileName: String, text: JsonText<*>, saved: AppMessage?) {}
    override fun open() {}
    override fun scanQr() {}
}
