package sunny.app.sb.vapo.manual

import java.io.File
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.settings.ThemeMode

/*
 * Layout previews for window sizes a phone never has (inbox/vapo-app#117): a few pages of the manual
 * rendered in desktop window sizes, dark and light, German and English. Only for looking at a layout
 * change; the pictures go to the build folder and are not part of the repository or of the checks.
 *
 * Run: ./gradlew :shared:renderLayoutPreviews
 *   [-PlayoutSizes=400x640,1280x800] [-PmanualShots=device-control-ready]
 */

/** Window sizes in dp: the minimum, the first start, a landscape window and a maximized one. */
private const val DEFAULT_SIZES = "400x640,480x900,1280x800,2000x1100"

/** Pages: the control page, the history and the settings. */
private val DEFAULT_SHOTS = setOf("device-control-ready", "history-sessions-list", "settings-main")

/** Like a desktop at 100 % scaling: one dp is one pixel, keeps the files small. */
private const val PREVIEW_DENSITY = 1f

@Suppress("TooGenericExceptionCaught") // reports every failed picture, then fails the run
fun main(args: Array<String>) {
    val outDir = File(args.firstOrNull() ?: "build/layout-previews").apply { mkdirs() }
    val sizes = (System.getProperty("vapo.layoutSizes") ?: DEFAULT_SIZES).split(',').map { size ->
        val (width, height) = size.trim().split('x').map { it.toInt() }
        width to height
    }
    val only = System.getProperty("vapo.manualShots").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    val shots = manualShots().filter { it.name in only.ifEmpty { DEFAULT_SHOTS } }
    // One flat list of pictures: size × theme × language × page
    val jobs = sizes.flatMap { size ->
        listOf(ThemeMode.Dark, ThemeMode.Light).flatMap { theme ->
            listOf(AppLanguage.German, AppLanguage.English).flatMap { language -> shots.map { Preview(size, theme, language, it) } }
        }
    }
    val failed = mutableListOf<String>()
    for (job in jobs) {
        try {
            File(outDir, job.fileName).writeBytes(render(job.language, job.shot, job.size.first, job.size.second, PREVIEW_DENSITY, job.theme))
            println("rendered ${job.fileName}")
        } catch (e: Throwable) {
            failed += "${job.fileName}: $e"
        }
    }
    if (failed.isNotEmpty()) {
        System.err.println("Failed:\n" + failed.joinToString("\n"))
        kotlin.system.exitProcess(1)
    }
    kotlin.system.exitProcess(0)
}

/** One preview picture: window [size] in dp, [theme], [language] and page. */
private class Preview(val size: Pair<Int, Int>, val theme: ThemeMode, val language: AppLanguage, val shot: Shot) {
    val fileName: String
        get() {
            val languageCode = if (language == AppLanguage.German) "de" else "en"
            return "${size.first}x${size.second}-${theme.name.lowercase()}-$languageCode-${shot.name}.png"
        }
}
