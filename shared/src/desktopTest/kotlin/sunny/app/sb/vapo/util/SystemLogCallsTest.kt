package sunny.app.sb.vapo.util

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every line for the log of the system goes through [SystemLog], in all three modules: a direct `Log.d` or `println` would
 * write addresses in the installed version as well (inbox/vapo-app#143).
 */
class SystemLogCallsTest {
    private val sources = listOf(
        "../shared/src/commonMain", "../shared/src/androidMain", "../shared/src/desktopMain", "../androidApp/src/main", "../desktopApp/src/jvmMain",
    )

    /** The two files that hand the lines of [SystemLog] to the platform. */
    private val platformEnds = setOf("AppLog.kt", "DesktopLog.kt")

    private val direct = Regex("""\bLog\.\w+\(|\b(print|println)\b|\bprintStackTrace\b|\bSystem\.(out|err)\b|\bjava\.util\.logging\b""")
    private val comment = Regex("""/\*.*?\*/|//[^\n]*""", RegexOption.DOT_MATCHES_ALL)

    /** An error or its message in a text that is always written; [SystemLog.failure] is the way for it. */
    private val errorInNote = Regex("""\.note\([^\n]*(\.message|\$(e|error|cause|exception|result)\b)""")

    private fun files() = sources.flatMap { folder ->
        val files = File(folder).walk().filter { it.extension == "kt" }.toList()
        assertTrue(files.isNotEmpty(), "no sources in $folder")
        files
    }

    private fun hits(pattern: Regex, files: List<File>) = files.flatMap { file ->
        pattern.findAll(comment.replace(file.readText(), "")).map { "${file.name}: ${it.value}" }
    }

    @Test
    fun nothingWritesIntoTheSystemLogDirectly() {
        val (ends, others) = files().partition { it.name in platformEnds }
        assertEquals(emptyList(), hits(direct, others))
        assertEquals(platformEnds, ends.map { it.name }.toSet())
    }

    @Test
    fun noFixedTextHoldsTheMessageOfAnError() = assertEquals(emptyList(), hits(errorInNote, files()))

    /** Without a mirror in the release build the Bluetooth data cannot reach logcat; the condition is a constant for R8. */
    @Test
    fun onlyADebugBuildMirrorsTheBluetoothData() {
        val users = files().filter { it.name != "BleLog.kt" && it.readText().contains("bleLog.mirror") }
        assertEquals(listOf("VapoApplication.kt"), users.map { it.name })
        assertTrue(Regex("""if \(BuildConfig\.DEBUG\)\s+c\.bleLog\.mirror = """).containsMatchIn(users.single().readText()))
        assertTrue(files().single { it.name == "AppLog.kt" }.readText().contains("SystemLog(detailed = BuildConfig.DEBUG)"))
    }
}
