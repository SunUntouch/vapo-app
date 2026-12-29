package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.workflow.Workflow

/** Automatic backup (#4): which files stay, when it writes, and what a backup file contains. */
class AutoBackupTest {

    /**
     * A folder in memory; [failing] makes every write fail like a revoked permission, [interrupted]
     * writes half of the file and then stops like a process that ended in the middle of a write
     * (#75, #101). [cutAfter] keeps only that many bytes and then stops (a write cut off in the
     * middle), [unreachable] fails every access like a folder that is gone or a provider that is
     * offline, and [deleteFailing] lets only the deletion fail (#94).
     */
    private class MemoryFolder(
        var failing: Boolean = false,
        var interrupted: Boolean = false,
        var cutAfter: Int? = null,
        var unreachable: Boolean = false,
        var deleteFailing: Boolean = false,
    ) : BackupFolder {
        val files = mutableMapOf<String, String>()
        override suspend fun list(): Map<String, Long?> {
            if (unreachable)
                error("folder not found")
            return files.mapValues<String, String, Long?> { it.value.encodeToByteArray().size.toLong() }
        }
        override suspend fun open(name: String): TextSource? {
            if (unreachable)
                error("folder not found")
            return files[name]?.let(::TextInMemory)
        }
        override suspend fun copy(name: String, copy: String) {
            files[copy] = files.getValue(name)
        }
        override suspend fun write(name: String, text: JsonText<*>): Long {
            val bytes = text.asString().encodeToByteArray()
            if (unreachable)
                error("folder not found")
            if (failing)
                error("permission revoked")
            if (interrupted) {
                files[name] = bytes.decodeToString().take(bytes.size / 2)
                error("process ended")
            }
            cutAfter?.let {
                files[name] = bytes.copyOf(it).decodeToString()
                error("connection lost")
            }
            files[name] = bytes.decodeToString()
            return bytes.size.toLong()
        }
        override suspend fun delete(name: String) {
            if (unreachable || deleteFailing)
                error("cannot delete $name")
            files.remove(name)
        }
    }

    /** Fills [folder] with good backups of the [count] days before [day]; returns their names. */
    private fun MemoryFolder.withOlderDays(count: Int): List<String> = (1..count).map { n ->
        val b = backup(day - n * days)
        Backup.fileName(b.createdAt).also { files[it] = b.encode() }
    }

    // 6 Dec 2026 10:00 UTC and one hour later: the same calendar day in Europe
    private val day = 1_796_551_200_000L
    private val hour = 3_600_000L
    private val days = 24 * hour

    private fun backup(at: Long, settings: AppSettings = AppSettings()) = Backup(createdAt = at, settings = settings)

    /** Too little memory is no reason to end the app, on whichever way it runs out (inbox/vapo-app#151). */
    @Test
    fun tooLittleMemoryIsAFailedRunTheUserIsToldAbout() = runTest {
        val folder = MemoryFolder()
        folder.withOlderDays(2)
        val before = folder.files.toMap()
        fun outOfMemory(): Nothing = throw AssertionError("stands for an OutOfMemoryError")
        val whileCollecting = AutoBackup.run(folder, AutoBackupSettings()) { outOfMemory() }
        val whileWriting = AutoBackup.run(object : BackupFolder by folder {
            override suspend fun write(name: String, text: JsonText<*>): Long = outOfMemory()
        }, backup(day), AutoBackupSettings())
        for (result in listOf(whileCollecting, whileWriting))
            assertTrue(assertIs<AutoBackupResult.Failed>(result).outOfMemory)
        assertEquals(before, folder.files)

        val settings = SettingsRepository(InMemoryTextStore(), backgroundScope).apply { load() }
        settings.update { it.copy(language = AppLanguage.German) }
        val told = mutableListOf<AppMessage>()
        AutoBackupOutcome(settings, told::add).note(whileCollecting, day, force = false)
        assertEquals(De.notEnoughMemory(BackupTask.Create), settings.settings.value.autoBackup.lastError)
        assertEquals(1, told.size)
    }

    @Test
    fun onlyTheNewestFilesOfThisAppStay() {
        val files = listOf(
            "vapo-backup-2026-12-01.json", "vapo-backup-2026-12-03.json", "vapo-backup-2026-12-02.json",
            "notes.txt", "vapo-backup-2026-12-04 (1).json",
        ).associateWith<String, Long?> { 5_000_000L }
        assertEquals(listOf("vapo-backup-2026-12-01.json"), AutoBackup.toDelete(files, keep = 2))
        assertEquals(emptyList(), AutoBackup.toDelete(files, keep = 7))
        assertEquals(2, AutoBackup.toDelete(files, keep = 0).size, "at least one stays")
    }

    @Test
    fun anEmptyFileNeitherCountsNorStays() {
        // The real case of 11 Dec 2026: a 0-byte day between good ones (#75)
        val files = mapOf(
            "vapo-backup-2026-12-10.json" to 4_862_977L,
            "vapo-backup-2026-12-11.json" to 0L,
            "vapo-backup-2026-12-12.json" to 5_200_713L,
            "vapo-backup-2026-12-13.json" to null,
            "empty.txt" to 0L,
        )
        assertEquals(listOf("vapo-backup-2026-12-11.json"), AutoBackup.toDelete(files, keep = 3), "the empty day goes, three good ones stay")
        assertEquals(listOf("vapo-backup-2026-12-11.json", "vapo-backup-2026-12-10.json"), AutoBackup.toDelete(files, keep = 2))
    }

    @Test
    fun aLeftoverTemporaryFileNeitherCountsNorStays() {
        // Left over by the test builds of 19.12.2026 that wrote a temporary file first (#101)
        val temp = "vapo-backup-2026-12-12.tmp.json"
        assertFalse(AutoBackup.isBackupFile(temp))
        assertTrue(AutoBackup.isTempFile(temp))
        assertFalse(AutoBackup.isTempFile("notes.tmp.json"))
        val files = mapOf("vapo-backup-2026-12-11.json" to 4_862_977L, temp to 2_000_000L)
        assertEquals(listOf(temp), AutoBackup.toDelete(files, keep = 1), "the temporary file goes, the day stays")
    }

    @Test
    fun anInterruptedWriteIsRepairedByTheNextRun() = runTest {
        val folder = MemoryFolder()
        var auto = AutoBackupSettings(enabled = true, folderUri = "tree")
        val first = assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, backup(day), auto))
        auto = auto.copy(lastAt = day, lastHash = first.hash)

        // A change, and the process ends in the middle of the write: the day's file is written
        // directly (no temporary file, #101 taken back), so it is cut off and no longer parses
        val changed = backup(day + hour, AppSettings(pumpBurstSec = 9))
        folder.interrupted = true
        assertIs<AutoBackupResult.Failed>(AutoBackup.run(folder, changed, auto))
        assertTrue(folder.files.getValue(first.fileName).isNotEmpty())
        assertNull(Backup.parse(folder.files.getValue(first.fileName)))

        // The next run, even with the content of the last good write, finds it broken and writes it again
        folder.interrupted = false
        assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, backup(day + 2 * hour), auto))
        assertNotNull(Backup.parse(folder.files.getValue(first.fileName)))
        assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, changed, auto))
        assertEquals(setOf(first.fileName), folder.files.keys)
        assertEquals(9, Backup.parse(folder.files.getValue(first.fileName))?.settings?.pumpBurstSec)
    }

    @Test
    fun aHalfWrittenFileIsRepairedTheSameDay() = runTest {
        val folder = MemoryFolder()
        var auto = AutoBackupSettings(enabled = true, folderUri = "tree")
        val first = assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, backup(day), auto))
        auto = auto.copy(lastAt = day, lastHash = first.hash)
        val unchangedContent = backup(day + 2 * hour)
        assertEquals(auto.lastHash, AutoBackup.contentHash(unchangedContent))

        // Today's file was cut off (e.g. by an older app version or a provider), the size alone
        // looks fine; the next run reads it, finds it broken and writes it again (#101)
        val full = folder.files.getValue(first.fileName)
        folder.files[first.fileName] = full.take(full.length / 2)
        assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, unchangedContent, auto))
        assertNotNull(Backup.parse(folder.files.getValue(first.fileName)))

        // An empty file as well (#75)
        folder.files[first.fileName] = ""
        assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, unchangedContent, auto))
        assertNotNull(Backup.parse(folder.files.getValue(first.fileName)))
        assertEquals(AutoBackupResult.Unchanged, AutoBackup.run(folder, unchangedContent, auto), "an intact file is not written again")

        // A file deleted by hand is written again as well
        folder.files.clear()
        assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, unchangedContent, auto))
        assertEquals(1, folder.files.size)
    }

    /** An unchanged file of several megabytes is recognized by its size, without reading it each time (inbox/vapo-app#140). */
    @Test
    fun anUnchangedFileIsOnlyReadWhenItsSizeSaysNothing() = runTest {
        var reads = 0
        var reported: (Long?) -> Long? = { it }
        val inner = MemoryFolder()
        val folder = object : BackupFolder by inner {
            override suspend fun list() = inner.list().mapValues { reported(it.value) }
            override suspend fun open(name: String): TextSource? = inner.open(name).also { reads++ }
        }
        // Characters of one to four bytes count as the file holds them
        val named = Workflow(name = "Stufen für 5 € 🎈")
        fun state(at: Long) = Backup(createdAt = at, workflows = listOf(named))
        val written = assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, state(day), AutoBackupSettings(enabled = true, folderUri = "tree")))
        val auto = AutoBackupSettings(enabled = true, folderUri = "tree", lastAt = day, lastHash = written.hash, lastSize = written.size)

        assertEquals(AutoBackupResult.Unchanged, AutoBackup.run(folder, state(day + hour), auto))
        assertEquals(0, reads)
        // The provider gives no size, or that of an older state: only reading helps
        for (unsure in listOf<(Long?) -> Long?>({ null }, { 17 })) {
            reported = unsure
            assertEquals(AutoBackupResult.Unchanged, AutoBackup.run(folder, state(day + hour), auto))
        }
        assertEquals(2, reads)
    }

    @Test
    fun thePickerStartsInTheChosenFolderOrWithoutStart() {
        // Stand-in for DocumentsContract: only tree addresses can be turned into a document address
        val toDocument = { tree: String ->
            val id = tree.substringAfter("/tree/", "")
            require(id.isNotEmpty() && "/" !in id) { "not a tree URI" }
            "$tree/document/$id"
        }
        val tree = "content://com.android.externalstorage.documents/tree/primary%3ABackups"
        assertEquals("$tree/document/primary%3ABackups", AutoBackup.pickerStart(tree, toDocument))
        assertNull(AutoBackup.pickerStart(null, toDocument), "no folder chosen yet")
        assertNull(AutoBackup.pickerStart("", toDocument))
        // A broken stored value opens the picker without a start instead of crashing (#94)
        assertNull(AutoBackup.pickerStart("content://provider/document/x", toDocument))
        assertNull(AutoBackup.pickerStart("not a uri at all", toDocument))
        assertNull(AutoBackup.pickerStart(tree) { null })
    }

    @Test
    fun calendarDays() {
        assertTrue(AutoBackup.sameDay(day, day + hour))
        assertFalse(AutoBackup.sameDay(day, day + days))
        assertFalse(AutoBackup.sameDay(0, day), "never = not today")
    }

    @Test
    fun writesOncePerDayUnlessTheContentChanged() = runTest {
        val folder = MemoryFolder()
        var auto = AutoBackupSettings(enabled = true, folderUri = "tree", keep = 2)

        val first = assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, backup(day), auto))
        auto = auto.copy(lastAt = day, lastHash = first.hash)
        assertEquals(AutoBackupResult.Unchanged, AutoBackup.run(folder, backup(day + hour), auto))

        // Something changed the same day: the day's file is written again, not a second one
        val changed = backup(day + hour, AppSettings(pumpBurstSec = 9))
        val second = assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, changed, auto))
        assertEquals(first.fileName, second.fileName)
        assertEquals(1, folder.files.size)
        auto = auto.copy(lastAt = day + hour, lastHash = second.hash)

        // "Back up now" writes in any case
        assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, changed, auto, force = true))

        // Next days: new files, the oldest goes beyond "keep"
        AutoBackup.run(folder, backup(day + days), auto)
        val third = assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, backup(day + 2 * days), auto))
        assertEquals(listOf(first.fileName), third.deleted)
        assertEquals(2, folder.files.size)
        assertNotNull(Backup.parse(folder.files.getValue(third.fileName)))
    }

    @Test
    fun aFailureIsReportedNotThrown() = runTest {
        val result = AutoBackup.run(MemoryFolder(failing = true), backup(day), AutoBackupSettings(enabled = true, folderUri = "tree"))
        assertEquals("permission revoked", assertIs<AutoBackupResult.Failed>(result).detail)
    }

    @Test
    fun theFolderBelongsToThisPhone() = runTest {
        val here = AutoBackupSettings(enabled = true, folderUri = "content://provider/tree/account%40server", folderName = "Vapo", lastAt = day)
        val made = Backup.create(day, AppSettings(autoBackup = here, pumpBurstSec = 7), emptyList(), null)
        assertEquals(AutoBackupSettings(), made.settings.autoBackup, "no folder address in a backup file")
        assertEquals(7, made.settings.pumpBurstSec)

        val other = AutoBackupSettings(enabled = true, folderUri = "content://other/tree/x")
        assertEquals(other, made.restoredOver(AppSettings(autoBackup = other)).autoBackup, "a restore keeps this phone's folder")
    }

    @Test
    fun aBackupOfANewerAppIsRefused() {
        val newer = """{"format":"vapo-control-backup","version":${Backup.VERSION + 1},"createdAt":1}"""
        assertNull(Backup.parse(newer))
        assertTrue(Backup.isNewer(newer))
        val current = backup(day).encode()
        assertNotNull(Backup.parse(current))
        assertFalse(Backup.isNewer(current))
        assertFalse(Backup.isNewer("""{"name":"a workflow"}"""))
    }

    // ----------------------------------------------------------------- fault injection (#94)

    @Test
    fun aFailedWriteDeletesNoOlderBackup() = runTest {
        // keep = 2 with three older days: a successful run would delete two of them
        for (folder in listOf(MemoryFolder(failing = true), MemoryFolder(interrupted = true), MemoryFolder(cutAfter = 100))) {
            val older = folder.withOlderDays(3)
            val result = AutoBackup.run(folder, backup(day), AutoBackupSettings(enabled = true, folderUri = "tree", keep = 2))
            assertIs<AutoBackupResult.Failed>(result)
            assertTrue(folder.files.keys.containsAll(older), "all older days stay: ${folder.files.keys}")
            older.forEach { assertNotNull(Backup.parse(folder.files.getValue(it)), it) }
        }
    }

    @Test
    fun anUnreachableFolderIsReportedAndChangesNothing() = runTest {
        val folder = MemoryFolder()
        val older = folder.withOlderDays(2)
        val before = folder.files.toMap()
        folder.unreachable = true
        val auto = AutoBackupSettings(enabled = true, folderUri = "tree", lastAt = day - hour, lastHash = AutoBackup.contentHash(backup(day)))
        // Also when today's content seems unchanged: the folder cannot be read, so it is written (and fails)
        val result = assertIs<AutoBackupResult.Failed>(AutoBackup.run(folder, backup(day), auto))
        assertEquals("folder not found", result.detail)
        assertEquals(before, folder.files)
        assertEquals(2, older.size)
    }

    @Test
    fun aFailingDeletionKeepsTheNewAndTheOldFiles() = runTest {
        val folder = MemoryFolder(deleteFailing = true)
        val older = folder.withOlderDays(3)
        val result = AutoBackup.run(folder, backup(day), AutoBackupSettings(enabled = true, folderUri = "tree", keep = 1))
        // The run reports the failure (the settings page shows it), but nothing is lost: today's file
        // is complete and the old ones are all still there
        assertIs<AutoBackupResult.Failed>(result)
        assertNotNull(Backup.parse(folder.files.getValue(Backup.fileName(day))))
        assertTrue(folder.files.keys.containsAll(older))
    }

    @Test
    fun aCutOffWriteIsWrittenAgainWithTheNextChange() = runTest {
        val folder = MemoryFolder()
        var auto = AutoBackupSettings(enabled = true, folderUri = "tree")
        val first = assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, backup(day), auto))
        auto = auto.copy(lastAt = day, lastHash = first.hash)

        val changed = backup(day + hour, AppSettings(pumpBurstSec = 9))
        folder.cutAfter = 50
        assertIs<AutoBackupResult.Failed>(AutoBackup.run(folder, changed, auto))
        // The day's file is cut off and no longer parses (written directly, #101 taken back)
        assertNull(Backup.parse(folder.files.getValue(first.fileName)))

        folder.cutAfter = null
        assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, changed, auto))
        assertEquals(changed.copy(createdAt = 0), Backup.parse(folder.files.getValue(first.fileName))?.copy(createdAt = 0))
        assertEquals(setOf(first.fileName), folder.files.keys)
    }
}
