package sunny.app.sb.vapo.util

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** What reaches the log of the system in the version users install (inbox/vapo-app#143). */
class SystemLogTest {
    private val lines = mutableListOf<String>()
    private val folder = "content://com.nextcloud.client.documents/tree/12345"
    private val broken = IllegalStateException("cannot write $folder", IllegalArgumentException("C:\\Somewhere\\Backups"))

    private fun log(detailed: Boolean) = SystemLog(detailed) { tag, text, warning -> lines += "$tag/$warning/$text" }

    @Test
    fun theInstalledVersionWritesNoDetails() {
        log(detailed = false).detail("VapoBle") { error("not even put together") }
        assertEquals(emptyList(), lines)
    }

    @Test
    fun theInstalledVersionNamesOnlyTheKindOfAnError() {
        log(detailed = false).failure("VapoBackup", "Backup failed", broken)
        assertEquals(listOf("VapoBackup/true/Backup failed: IllegalStateException < IllegalArgumentException"), lines)
    }

    @Test
    fun aTestBuildWritesEverything() {
        with(log(detailed = true)) {
            detail("VapoBle") { "AA:BB:CC:DD:EE:FF" }
            failure("VapoBackup", "Backup failed", broken)
        }
        assertEquals("VapoBle/false/AA:BB:CC:DD:EE:FF", lines.first())
        assertContains(lines.last(), folder)
    }

    @Test
    fun fixedTextsAreAlwaysWritten() {
        log(detailed = false).note("Start", "Already running", warning = true)
        assertEquals(listOf("Start/true/Already running"), lines)
    }
}
