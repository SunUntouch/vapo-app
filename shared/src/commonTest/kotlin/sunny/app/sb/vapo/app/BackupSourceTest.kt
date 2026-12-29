package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.Tombstone

/**
 * Phone and PC in one folder for the history sync (inbox/vapo-app#128): their own file names, neither
 * overwrites or cleans up the other's files, and each finds the newest readable file of the other.
 */
class BackupSourceTest {

    /** A folder in memory. */
    private class MemoryFolder : BackupFolder {
        val files = mutableMapOf<String, String>()
        override suspend fun list(): Map<String, Long?> = files.mapValues<String, String, Long?> { it.value.encodeToByteArray().size.toLong() }
        override suspend fun open(name: String): TextSource? = files[name]?.let(::TextInMemory)
        override suspend fun write(name: String, text: JsonText<*>): Long = text.asString().also { files[name] = it }.encodeToByteArray().size.toLong()
        override suspend fun copy(name: String, copy: String) {
            files[copy] = files.getValue(name)
        }
        override suspend fun delete(name: String) {
            files.remove(name)
        }
    }

    private val day = 86_400_000L

    /** 10.12.2026, noon UTC: the same calendar day in every time zone the tests run in. */
    private val start = 1_796_904_000_000L

    @Test
    fun thePhoneKeepsItsNameAndThePcHasItsOwn() {
        assertEquals("vapo-backup-2026-12-10.json", Backup.fileName(start))
        assertEquals("vapo-backup-2026-12-10.json", Backup.fileName(start, BackupSource.Phone))
        assertEquals("vapo-desktop-backup-2026-12-10.json", Backup.fileName(start, BackupSource.Desktop))
        assertTrue(AutoBackup.isBackupFile("vapo-backup-2026-12-10.json"))
        assertFalse(AutoBackup.isBackupFile("vapo-desktop-backup-2026-12-10.json"))
        assertTrue(AutoBackup.isBackupFile("vapo-desktop-backup-2026-12-10.json", BackupSource.Desktop))
        assertFalse(AutoBackup.isBackupFile("vapo-backup-2026-12-10.json", BackupSource.Desktop))
    }

    @Test
    fun eachSideCleansUpOnlyItsOwnFiles() {
        val files = mapOf<String, Long?>(
            "vapo-backup-2026-12-01.json" to 10L,
            "vapo-backup-2026-12-02.json" to 10L,
            "vapo-backup-2026-12-03.tmp.json" to 10L,
            "vapo-desktop-backup-2026-12-01.json" to 10L,
            "vapo-desktop-backup-2026-12-02.json" to 0L,
            "vapo-desktop-backup-2026-12-03.json" to 10L,
        )
        assertEquals(listOf("vapo-backup-2026-12-03.tmp.json", "vapo-backup-2026-12-01.json"), AutoBackup.toDelete(files, keep = 1))
        assertEquals(
            listOf("vapo-desktop-backup-2026-12-02.json", "vapo-desktop-backup-2026-12-01.json"),
            AutoBackup.toDelete(files, keep = 1, source = BackupSource.Desktop),
        )
    }

    @Test
    fun twoSourcesInOneFolderNeitherOverwriteNorDeleteEachOther() = runTest {
        val folder = MemoryFolder()
        val settings = AutoBackupSettings(enabled = true, folderUri = "x", keep = 1)
        for (n in 0..2)
        {
            val at = start + n * day
            assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, Backup(createdAt = at, source = "phone"), settings))
            assertIs<AutoBackupResult.Written>(
                AutoBackup.run(folder, Backup(createdAt = at, source = "desktop"), settings, source = BackupSource.Desktop),
            )
        }
        assertEquals(setOf("vapo-backup-2026-12-12.json", "vapo-desktop-backup-2026-12-12.json"), folder.files.keys)
        assertEquals("phone", Backup.parse(folder.files.getValue("vapo-backup-2026-12-12.json"))?.source)
        assertEquals("desktop", Backup.parse(folder.files.getValue("vapo-desktop-backup-2026-12-12.json"))?.source)
    }

    @Test
    fun theNewestReadableFileOfTheOtherSideIsFound() = runTest {
        val folder = MemoryFolder()
        val good = Backup(createdAt = start, source = "desktop")
        folder.files["vapo-desktop-backup-2026-12-10.json"] = good.encode()
        folder.files["vapo-desktop-backup-2026-12-09.json"] = Backup(createdAt = start - day).encode()
        // Newer, but empty, cut off and from a newer app: skipped
        folder.files["vapo-desktop-backup-2026-12-11.json"] = ""
        folder.files["vapo-desktop-backup-2026-12-12.json"] = good.encode().take(20)
        folder.files["vapo-desktop-backup-2026-12-13.json"] = """{"format":"${Backup.FORMAT}","version":${Backup.VERSION + 1}}"""
        // The phone's own file and foreign files do not count
        folder.files["vapo-backup-2026-12-14.json"] = Backup(createdAt = start + 4 * day).encode()
        folder.files["notes.json"] = "{}"
        // Saved by hand on the phone under a name of the PC
        folder.files["vapo-desktop-backup-2026-12-15.json"] = Backup(createdAt = start + 5 * day, source = "phone").encode()

        val (name, backup) = assertNotNull(AutoBackup.newestOther(folder, own = BackupSource.Phone))
        assertEquals("vapo-desktop-backup-2026-12-10.json", name)
        assertEquals(good, backup)
        assertEquals("vapo-backup-2026-12-14.json", AutoBackup.newestOther(folder, own = BackupSource.Desktop)?.first)
        assertNull(AutoBackup.newestOther(MemoryFolder(), own = BackupSource.Phone))
    }

    @Test
    fun anOldBackupWithoutTheSyncFieldsStillReads() {
        val old = """
            {"format":"${Backup.FORMAT}","version":1,"createdAt":5,
             "workflows":[{"id":"w1","name":"Old","runCount":2}],
             "sessions":[{"id":"s1","address":"AA","label":"V","model":"VolcanoHybrid","startedAt":1,"endedAt":2,
               "stats":{"durationSec":0,"heatingSec":0,"pumpSec":0,"pumpPhases":0},"note":"n","rating":3}]}
        """.trimIndent()
        val backup = assertNotNull(Backup.parse(old))
        assertEquals("", backup.source)
        assertEquals(emptyList(), backup.deletedSessions)
        assertEquals(emptyList(), backup.deletedWorkflows)
        assertEquals(emptyList(), backup.settings.deletedBalloons)
        assertEquals(0, backup.workflows.single().changedAt)
        assertEquals(0, backup.sessions.single().changedAt)
        assertEquals("n", backup.sessions.single().note)
    }

    @Test
    fun theSyncFieldsSurviveTheFile() {
        val backup = Backup(
            createdAt = 7,
            source = BackupSource.Desktop.key,
            deletedSessions = listOf(Tombstone("s1", 10)),
            deletedWorkflows = listOf(Tombstone("w1", 11)),
        )
        assertEquals(backup, Backup.parse(backup.encode()))
        assertEquals(1, Backup.VERSION)
    }
}
