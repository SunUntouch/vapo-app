package sunny.app.sb.vapo.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JOptionPane
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.desktop.windows.MinimumSizeHook
import sunny.app.sb.vapo.desktop.windows.WindowsSystem
import sunny.app.sb.vapo.desktop.windows.isWindows
import sunny.app.sb.vapo.i18n.APP_NAME
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.ui.BackStack
import sunny.app.sb.vapo.ui.CloseGuard
import sunny.app.sb.vapo.ui.HistorySyncActions
import sunny.app.sb.vapo.ui.InstallSource
import sunny.app.sb.vapo.ui.VapoApp
import sunny.app.sb.vapo.ui.VapoTheme

/** The lock of this start. Kept here, because the garbage collector would close its file and free the lock. */
private var instanceLock: InstanceLock? = null

/**
 * Entry point of the desktop app for Windows (inbox/vapo-app#113) and Linux (#119).
 *
 * Data lives in `%APPDATA%\Vapo\data` on Windows and `$XDG_DATA_HOME/vapo/data` on Linux (an existing
 * `~/.vapo/data` keeps being used), see [chooseDataDir], in the same JSON format as on Android, so a
 * backup file can be moved between phone and PC. The system property `vapo.dataDir` overrides the
 * folder (for tests with a scratch folder). Only one app runs per data folder ([InstanceLock]).
 */
fun main() {
    val dataDir = dataDir()
    when (val start = takeOrShowOther(dataDir, bringToFront = { pid -> isWindows && WindowsSystem.bringToFront(pid) })) {
        is InstanceLock.Result.Mine -> instanceLock = start.lock
        is InstanceLock.Result.Taken -> {
            systemLog.note("Start", "Already running" + if (start.pid != null) ", its window is in front now (process ${start.pid})" else "")
            // The settings belong to the running app, so this message takes the system language
            if (start.pid == null)
                JOptionPane.showMessageDialog(null, stringsFor(AppLanguage.System).alreadyRunning, APP_NAME, JOptionPane.INFORMATION_MESSAGE)
            exitProcess(0)
        }
    }
    val app = DesktopApp(dataDir, System.getProperty("vapo.version") ?: "dev")
    app.start()
    // Beside the data folder, not in it: the data folder holds only files the phone knows too
    val windowMemory = WindowMemory(File(dataDir.parentFile ?: dataDir, "window.json"))

    application {
        // Escape works like the Android back gesture while the app has something to go back from
        val backStack = remember { BackStack() }
        val stateHolder = rememberSaveableStateHolder()
        val windowState = remember { windowMemory.load() }
        val closeGuard = remember { CloseGuard() }
        val closer = remember {
            AppCloser(app.scope, app.closeWork, exit = ::exitApplication, lastResort = ::endAnyway).also(::closeWithTheSystem)
        }
        val escapeFilter = remember { EscapeRepeatFilter() }
        val closeStep by closer.step.collectAsState()
        /** Counts the questions about unsaved work, to show the window for each of them. */
        var questions by remember { mutableIntStateOf(0) }

        Window(
            onCloseRequest = {
                windowMemory.save(windowState)
                // Unsaved work first; while a question about the closing itself is open, that one comes next
                if (closeStep != CloseStep.Open)
                    closer.requestClose()
                else if (closeGuard.ask(closer::requestClose))
                    questions++
            },
            title = APP_NAME,
            icon = appIcon(),
            // Remembered size and position, phone-like proportions on the first start
            state = windowState,
            onPreviewKeyEvent = { escapeFilter.isRepeat(it.key, it.type) },
        ) {
            EscapeGoesBack(backStack)
            // Not smaller than the pages need (#117); maximizing and snap layouts stay allowed
            val density = LocalDensity.current.density
            LaunchedEffect(window, density) {
                window.minimumSize = minimumAwtSize(density, window.graphicsConfiguration.defaultTransform.scaleX)
            }
            if (isWindows)
                DisposableEffect(window) {
                    val hook = MinimumSizeHook.install(window, MIN_WINDOW_SIZE)
                    onDispose { hook?.close() }
                }
            // Coming back to the window: the phone may have written a new backup (#123)
            val focused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(focused) {
                app.alerts.windowInFront = focused
                if (focused)
                    app.autoBackup.focused()
            }
            // Open/save dialogs for workflows and full backups (#115), modal to this window
            val transfer = remember(window) {
                DesktopWorkflowTransfer(window, app.controller, app.scope)
            }
            // A click on a toast brings the window to the front
            remember(window) {
                app.notifier.onClick = { window.isMinimized = false; window.toFront() }
            }
            // Closed from the taskbar the window can be minimized: a question must be seen
            LaunchedEffect(closeStep, questions) {
                val unsavedWork = closeStep == CloseStep.Open && questions > 0
                if (unsavedWork || closeStep == CloseStep.AskAboutHeater || closeStep is CloseStep.NotConfirmed) {
                    window.isMinimized = false
                    window.toFront()
                }
            }
            stateHolder.SaveableStateProvider("app") {
                VapoApp(
                    onPc = true,
                    controller = app.controller,
                    workflows = app.workflows,
                    settingsRepo = app.settings,
                    backHandler = { enabled, handler -> backStack.Handler(enabled, handler) },
                    appVersion = app.appVersion,
                    sessionRecorder = app.sessionRecorder,
                    sessions = app.sessions,
                    usage = app.usage,
                    damagedFiles = app.damagedFiles,
                    storageProblems = app.storageProblems,
                    workflowTransfer = transfer,
                    backupWork = app.backupWork,
                    devTools = devTools,
                    closeGuard = closeGuard,
                    // No store on the PC: the About dialog shows the way to the releases (#116)
                    installSource = InstallSource.BY_HAND,
                    tryReminder = SineTone::play,
                    trySafetyWarning = app.alerts::previewSafetyWarning,
                    chooseBackupFolder = { app.autoBackup.chooseFolder(window) },
                    backupNow = app.autoBackup::backupNow,
                    historySync = remember { HistorySyncActions(BackupSource.Phone, app.autoBackup::syncNow) },
                )
            }
            val settings by app.settings.settings.collectAsState()
            VapoTheme(settings.theme) { CloseDialogs(closeStep, closer, stringsFor(settings.language)) }
        }
    }
    // Nothing that still runs in the background may keep the process alive
    exitProcess(0)
}

/** Ends the process if closing gets stuck, see [AppCloser.LAST_RESORT_MS]. */
private fun endAnyway() {
    thread(isDaemon = true, name = "vapo-last-resort") {
        Thread.sleep(AppCloser.LAST_RESORT_MS)
        systemLog.note("Closing", "Stuck, ending the process", warning = true)
        Runtime.getRuntime().halt(0)
    }
}

/**
 * Switches pump and heater off as well when the process is ended from outside: at logoff and shutdown Windows asks
 * AWT, which then ends the JVM in order; on Linux it is the signal TERM.
 */
private fun closeWithTheSystem(closer: AppCloser) =
    Runtime.getRuntime().addShutdownHook(thread(start = false, name = "vapo-end") { closer.endNow() })

/**
 * Escape goes through Compose's own back handling (inbox/vapo-app#137). Call it before the page: the handler
 * registered last wins, so an open menu, sheet or dialog gets Escape first and [backStack] only when there is none.
 * Listening to the key itself did both at once: it closed the menu and left the page behind it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun EscapeGoesBack(backStack: BackStack) = BackHandler { backStack.back() }

/**
 * Lets only the first of the repeated key events of a held Escape key through. Compose goes back with each key press,
 * so holding the key a little too long would leave several pages at once.
 */
internal class EscapeRepeatFilter {
    private var down = false

    /** Whether this key event is a repetition, to be swallowed. */
    fun isRepeat(key: Key, type: KeyEventType): Boolean {
        if (key != Key.Escape)
            return false
        val wasDown = down
        down = type == KeyEventType.KeyDown
        return down && wasDown
    }
}

/** The data folder of this computer, see [chooseDataDir]; created unless set by `-Dvapo.dataDir`. */
private fun dataDir(): File {
    val property = System.getProperty("vapo.dataDir")
    val dir = chooseDataDir(property, System.getenv(), System.getProperty("user.home"))
    if (property == null) dir.mkdirs()
    return dir
}

/** The app icon from the resources (same picture as the store icon). */
private fun appIcon(): Painter? =
    Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")
        ?.use { ImageIO.read(it) }
        ?.let { BitmapPainter(it.toComposeImageBitmap()) }
