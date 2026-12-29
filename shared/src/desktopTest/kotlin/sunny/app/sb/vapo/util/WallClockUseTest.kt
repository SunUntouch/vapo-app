package sunny.app.sb.vapo.util

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pump, heater and safety times run on [realtimeMillis]: set back by an hour (by hand, or by the network after a flight), the wall
 * clock would let the pump run an hour longer. In a test both clocks are the virtual time, so this looks at the source
 * (mutation probe, inbox/vapo-app#172): a new use of the wall clock has to be entered here, and only for a point in time
 * that is stored or shown.
 */
class WallClockUseTest {
    private val root = File("src/commonMain/kotlin/sunny/app/sb/vapo")

    /** Uses of [currentTimeMillis] per file; pages, history and usage statistics only store and show times. */
    private val allowed = mapOf(
        "app/AutoBackup.kt" to 3, // age of the files
        "app/BackupWork.kt" to 1, // time of the backup
        "app/DeviceMemory.kt" to 1, // "last used"
        "app/SessionRecorder.kt" to 1, // start of a session
        "app/VapoController.kt" to 1, // times of the hits in the hose mode
        "util/Clock.kt" to 1,
        "workflow/WorkflowRepository.kt" to 1, // "last started" and change times
    )

    private val notCode = Regex("""/\*.*?\*/|//[^\n]*|\bimport [^\n]*""", RegexOption.DOT_MATCHES_ALL)
    private val shownOrStored = setOf("ui", "history", "usage")

    @Test
    fun nothingThatMeasuresALengthUsesTheWallClock() {
        val uses = root.walk().filter { it.extension == "kt" }
            .associate { it.relativeTo(root).invariantSeparatorsPath to Regex("currentTimeMillis").findAll(notCode.replace(it.readText(), "")).count() }
            .filter { (path, count) -> count > 0 && path.substringBefore('/') !in shownOrStored }
        assertEquals(allowed.toSortedMap(), uses.toSortedMap())
    }
}
