package sunny.app.sb.vapo.app

import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.ui.historySyncStatus
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * The automatic sync through a shared folder (inbox/vapo-app#123): phone and PC write their daily backups into
 * one in-memory folder and read the other's ([HistorySync]), with one shared, hand-moved clock.
 */
class HistorySyncTest {

    private val root: File = Files.createTempDirectory("vapo-history-sync").toFile()

    /** The wall clock of both devices (ms), moved on by hand; one day, so each side has one file. */
    private var now = 1_766_404_800_000L

    private val folder = SharedFolder()

    /** The newest file the phone can have; a later date would count as a wrong clock (inbox/vapo-app#141). */
    private val tomorrowsFile get() = Backup.fileName(now + 24 * 60 * 60_000L)

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    /** The shared folder; [reads] lists the files read, [broken] makes every access fail. */
    private inner class SharedFolder : BackupFolder {
        val files = mutableMapOf<String, Pair<ByteArray, Long>>()
        val reads = mutableListOf<String>()
        var refreshes = 0
        var broken = false

        override suspend fun refresh() {
            refreshes++
        }

        override suspend fun list(): Map<String, Long?> {
            check(!broken) { "folder gone" }
            return files.mapValues { it.value.first.size.toLong() }
        }

        override suspend fun open(name: String): TextSource? {
            reads += name
            return files[name]?.let { TextInMemory(it.first.decodeToString()) }
        }

        override suspend fun write(name: String, text: JsonText<*>): Long {
            val bytes = text.asString().encodeToByteArray()
            files[name] = bytes to now
            return bytes.size.toLong()
        }

        override suspend fun copy(name: String, copy: String) {
            files[copy] = files.getValue(name).first to now
        }

        override suspend fun delete(name: String) {
            files.remove(name)
        }

        override suspend fun version(name: String): String? = files[name]?.let { "${it.first.size}:${it.second}" }
    }

    private class ScratchStore(private val dir: File) : TextStore {
        override suspend fun read(name: String): String? = File(dir, name).takeIf { it.isFile }?.readText()

        override suspend fun write(name: String, content: String) {
            dir.mkdirs()
            File(dir, name).writeText(content)
        }

        override suspend fun delete(name: String) {
            File(dir, name).delete()
        }

        override suspend fun list(): Collection<String> = dir.list().orEmpty().toList()
    }

    private inner class Device(val scope: TestScope, val source: BackupSource, defaults: List<Workflow>) {
        private val store = ScratchStore(File(root, source.key))
        val settings = SettingsRepository(store, scope)
        val workflows = WorkflowRepository(store, scope, defaults = { defaults }, clock = { now })
        val sessions = SessionRepository(store, scope, clock = { now })
        val messages = mutableListOf<AppMessage>()
        val sync = HistorySync(
            source, settings, workflows, sessions,
            runningId = { null },
            copySuffix = { " (${De.deviceKind(source)})" },
            report = { messages += it },
            io = EmptyCoroutineContext,
            clock = { now },
        )

        val state get() = settings.settings.value.autoBackup.sync

        fun switch(on: Boolean) {
            settings.update { it.withSync { s -> s.switched(on, now) } }
            now += 1_000
        }

        suspend fun backUp() {
            val backup = Backup.create(now, settings.settings.value, workflows.workflows.value, sessions, workflows.deleted.value, source)
            assertIs<AutoBackupResult.Written>(AutoBackup.run(folder, backup, AutoBackupSettings(), force = true, source = source))
            now += 1_000
        }

        /** Like the platform's runner: read the other side, then write the own backup. */
        suspend fun round(force: Boolean = false): Boolean {
            val changed = sync.run(folder, force)
            scope.advanceUntilIdle()
            now += 1_000
            backUp()
            return changed
        }

        fun names() = workflows.workflows.value.map { it.name }.toSet()
        fun workflow(id: String) = assertNotNull(workflows.get(id))
        fun sessionIds() = sessions.summaries.value.map { it.id }.toSet()
    }

    private suspend fun TestScope.device(source: BackupSource, defaults: List<Workflow> = emptyList()): Device {
        val device = Device(this, source, defaults)
        device.settings.load()
        device.workflows.load()
        device.sessions.load()
        advanceUntilIdle()
        return device
    }

    private fun session(id: String, minute: Int) = Session(
        id = id, address = "AA:BB", label = "Volcano", model = DeviceModel.VolcanoHybrid,
        startedAt = 1_766_000_000_000L + minute * 60_000L, endedAt = 1_766_000_000_000L + minute * 60_000L + 60_000L,
        samples = listOf(Sample(0, 170.0, 180.0, heater = true), Sample(60, 180.0, 180.0, heater = true)),
    )

    private fun workflow(id: String, name: String, vararg steps: WorkflowStep) = Workflow(id = id, name = name, steps = steps.toList())

    private suspend fun rounds(phone: Device, pc: Device, times: Int = 2) = repeat(times) {
        phone.round()
        pc.round()
    }

    @Test
    fun switchedOffNothingIsReadOrChanged() = runTest {
        val phone = device(BackupSource.Phone, listOf(workflow("a", "A")))
        val pc = device(BackupSource.Desktop)
        phone.backUp()
        assertFalse(pc.sync.run(folder, force = true))
        assertEquals(emptySet(), pc.names())
        assertEquals(emptyList(), folder.reads)
        assertEquals(HistorySyncSettings(), pc.state)
    }

    @Test
    fun bothSidesEndUpWithEverythingAndThenRestInPeace() = runTest {
        val phone = device(BackupSource.Phone, listOf(workflow("a", "A")))
        val pc = device(BackupSource.Desktop, listOf(workflow("b", "B")))
        phone.sessions.save(session("s1", 1))
        pc.sessions.save(session("s2", 2))
        advanceUntilIdle()
        phone.switch(on = true)
        pc.switch(on = true)
        rounds(phone, pc)
        for (device in listOf(phone, pc))
        {
            assertEquals(setOf("A", "B"), device.names())
            assertEquals(setOf("s1", "s2"), device.sessionIds())
            assertTrue(device.state.firstDone)
            assertEquals(1, device.messages.size, "one message for the one sync that changed something")
        }
        assertFalse(phone.round())
        assertFalse(pc.round())
        assertEquals(1, phone.messages.size)
    }

    @Test
    fun deletionsBeforeSwitchingOnNeverTravelNotEvenWithTheSecondSync() = runTest {
        val shared = listOf(workflow("default-x", "Example"), workflow("b", "B"))
        val phone = device(BackupSource.Phone, shared)
        val pc = device(BackupSource.Desktop, shared)
        for (device in listOf(phone, pc))
            device.sessions.save(session("s1", 1))
        advanceUntilIdle()
        // Tidied up on the PC before; the phone switches on first, the PC deletes "b" in between
        pc.workflows.delete("default-x")
        pc.sessions.delete("s1")
        now += 1_000
        phone.switch(on = true)
        pc.workflows.delete("b")
        now += 1_000
        pc.switch(on = true)
        rounds(phone, pc, times = 3)
        assertEquals(setOf("Example", "B"), phone.names())
        assertEquals(setOf("s1"), phone.sessionIds())
        assertEquals(emptySet(), pc.names(), "what was tidied up on the PC stays gone there")
        assertEquals(emptySet(), pc.sessionIds())
    }

    @Test
    fun deletionsAfterSwitchingOnDeleteOnBothSides() = runTest {
        val shared = listOf(workflow("a", "A"), workflow("b", "B"))
        val phone = device(BackupSource.Phone, shared)
        val pc = device(BackupSource.Desktop, shared)
        phone.sessions.save(session("s1", 1))
        advanceUntilIdle()
        phone.switch(on = true)
        pc.switch(on = true)
        rounds(phone, pc)
        phone.sessions.delete("s1")
        pc.workflows.delete("b")
        now += 1_000
        rounds(phone, pc)
        for (device in listOf(phone, pc))
        {
            assertEquals(setOf("A"), device.names())
            assertEquals(emptySet(), device.sessionIds())
        }
        assertEquals(1, assertIs<AppMessage.Synced>(phone.messages.last()).result.workflows.deleted)
        assertEquals(1, pc.state.lastChange.sessions.deleted)
    }

    @Test
    fun whileTheOtherSideIsSwitchedOffItsDeletionsDoNotCount() = runTest {
        val shared = listOf(workflow("a", "A"))
        val phone = device(BackupSource.Phone, shared)
        val pc = device(BackupSource.Desktop, shared)
        phone.switch(on = true)
        pc.workflows.delete("a")
        now += 1_000
        pc.backUp()
        phone.round()
        assertEquals(setOf("A"), phone.names())
    }

    @Test
    fun aStarredExampleOnThePcDoesNotOverwriteTheEditedOneOfThePhone() = runTest {
        val example = DefaultWorkflows.all(De).first()
        // Edited before change times existed: changedAt 0, and the PC's star is newer
        val phone = device(BackupSource.Phone, listOf(example.copy(name = "Mine", steps = example.steps.take(1))))
        // Starred by an app that did not keep content and star apart (before inbox/vapo-app#141)
        val pc = device(BackupSource.Desktop, listOf(example.copy(favorite = true, changedAt = now)))
        now += 1_000
        phone.switch(on = true)
        pc.switch(on = true)
        pc.backUp()
        rounds(phone, pc)
        for (device in listOf(phone, pc))
        {
            assertEquals(setOf(example.name, "Mine (Handy)"), device.names())
            assertEquals(example.steps.take(1), device.workflows.workflows.value.first { it.name == "Mine (Handy)" }.steps)
        }
    }

    @Test
    fun atEqualTimesThePhoneWinsAndThePcKeepsItsOwnVersionAsACopy() = runTest {
        val phone = device(BackupSource.Phone, listOf(workflow("a", "Phone version", WorkflowStep.Wait(10))))
        val pc = device(BackupSource.Desktop, listOf(workflow("a", "PC version", WorkflowStep.Wait(10))))
        phone.switch(on = true)
        pc.switch(on = true)
        rounds(phone, pc)
        for (device in listOf(phone, pc))
        {
            assertEquals("Phone version", device.workflow("a").name)
            assertEquals(setOf("Phone version", "PC version (PC)"), device.names())
        }
    }

    @Test
    fun anUntouchedExampleLeavesNoCopy() = runTest {
        val german = DefaultWorkflows.all(De).first()
        val english = DefaultWorkflows.all(En).first()
        val phone = device(BackupSource.Phone, listOf(german))
        val pc = device(BackupSource.Desktop, listOf(english))
        phone.switch(on = true)
        pc.switch(on = true)
        rounds(phone, pc)
        assertEquals(setOf(german.name), phone.names())
        assertEquals(setOf(german.name), pc.names())
    }

    @Test
    fun afterTheFirstSyncTheNewerChangeWinsWithoutACopy() = runTest {
        val shared = listOf(workflow("a", "A"))
        val phone = device(BackupSource.Phone, shared)
        val pc = device(BackupSource.Desktop, shared)
        phone.switch(on = true)
        pc.switch(on = true)
        rounds(phone, pc)
        pc.workflows.save(pc.workflow("a").copy(name = "A2"))
        now += 1_000
        rounds(phone, pc)
        assertEquals(setOf("A2"), phone.names())
        assertEquals(setOf("A2"), pc.names())
    }

    @Test
    fun aBalloonStepTakesTheFillTimeMeasuredHere() = runTest {
        fun balloon(ms: Long) = BalloonProfile(id = "p", name = "Balloon", measurementsMs = listOf(ms), stopPercent = 100)
        val phone = device(BackupSource.Phone, listOf(workflow("a", "A", WorkflowStep.FillBalloon("p", "Balloon", 40_000))))
        val pc = device(BackupSource.Desktop)
        phone.settings.update { it.copy(balloons = listOf(balloon(40_000))) }
        // A smaller balloon under the same id: 40 s would overfill it
        pc.settings.update { it.copy(balloons = listOf(balloon(30_000))) }
        phone.switch(on = true)
        pc.switch(on = true)
        rounds(phone, pc, times = 3)
        fun ms(device: Device) = (device.workflow("a").steps.single() as WorkflowStep.FillBalloon).ms
        assertEquals(30_000, ms(pc))
        assertEquals(40_000, ms(phone))
        assertEquals(setOf("A"), pc.names(), "another fill time alone is no conflict")
    }

    @Test
    fun theSameFileIsReadOnlyOnceUnlessForced() = runTest {
        val phone = device(BackupSource.Phone, listOf(workflow("a", "A")))
        val pc = device(BackupSource.Desktop)
        pc.switch(on = true)
        phone.backUp()
        assertTrue(pc.sync.run(folder, force = false))
        assertFalse(pc.sync.run(folder, force = false))
        assertEquals(1, folder.reads.size)
        assertEquals(2, folder.refreshes)
        assertFalse(pc.sync.run(folder, force = true))
        assertEquals(2, folder.reads.size)
        assertTrue(assertIs<AppMessage.Synced>(pc.messages.last()).result.isEmpty)
        phone.workflows.save(workflow("b", "B"))
        phone.backUp()
        assertTrue(pc.sync.run(folder, force = false))
        assertEquals(setOf("A", "B"), pc.names())
    }

    @Test
    fun aCutOffFileIsReadAgainOnceItIsComplete() = runTest {
        val phone = device(BackupSource.Phone, listOf(workflow("a", "A")))
        val pc = device(BackupSource.Desktop)
        pc.switch(on = true)
        phone.backUp()
        val (name, whole) = folder.files.entries.single().let { it.key to it.value.first }
        folder.files[name] = whole.copyOf(whole.size / 2) to now
        assertFalse(pc.sync.run(folder, force = false))
        assertFalse(pc.state.firstDone, "nothing was read, so the first sync is still to come")
        folder.files[name] = whole to now
        assertTrue(pc.sync.run(folder, force = false))
    }

    /** A cloud folder that already shows the final size and time while the content is still on its way. */
    @Test
    fun aFileThatWasUnreadableIsReadAgainEvenIfItLooksUnchanged() = runTest {
        val phone = device(BackupSource.Phone, listOf(workflow("a", "A")))
        val pc = device(BackupSource.Desktop)
        pc.switch(on = true)
        phone.backUp()
        val name = folder.files.keys.single()
        val whole = folder.files.getValue(name)
        folder.files[name] = ByteArray(whole.first.size) to whole.second
        pc.sync.run(folder, force = false)
        assertEquals(SkipReason.Unreadable, pc.state.skipped?.reason)

        folder.files[name] = whole
        assertTrue(pc.sync.run(folder, force = false))
        assertEquals(setOf("A"), pc.names())
        assertEquals(null, pc.state.skipped)
    }

    /** The clock is right again, the file from before is left over: the sync goes on, and the note stays until the file is gone. */
    @Test
    fun aFileFromTheFutureIsNamedUntilItIsGone() = runTest {
        val phone = device(BackupSource.Phone, listOf(workflow("a", "A")))
        val pc = device(BackupSource.Desktop)
        pc.switch(on = true)
        phone.backUp()
        assertTrue(pc.sync.run(folder, force = false))
        assertNull(pc.state.skipped)
        for (source in BackupSource.entries)
        {
            val future = Backup.fileName(now + 400L * 24 * 60 * 60_000, source)
            folder.files[future] = Backup(createdAt = now).encode().encodeToByteArray() to now
            assertFalse(pc.sync.run(folder, force = false))
            assertEquals(SkippedFile(future, SkipReason.WrongClock), pc.state.skipped)
            for (s in listOf(De, En))
                assertTrue(future in historySyncStatus(pc.state, BackupSource.Phone, now, s))
            assertEquals(AppMessage.SyncSkipped(BackupSource.Phone, SkipReason.WrongClock), pc.messages.last())
            // The good file is not read again and again because of it, and the page shows the look
            val reads = folder.reads.size
            now += 1_000
            pc.sync.run(folder, force = false)
            assertEquals(reads, folder.reads.size)
            assertEquals(now, pc.state.lastAt)
            folder.files.remove(future)
            pc.sync.run(folder, force = false)
            assertNull(pc.state.skipped)
        }
        assertEquals(setOf("A"), pc.names())
    }

    @Test
    fun aNewestFileThatCannotBeReadShowsOnThePage() = runTest {
        val phone = device(BackupSource.Phone, listOf(workflow("a", "A")))
        val pc = device(BackupSource.Desktop)
        pc.switch(on = true)
        phone.backUp()
        val old = folder.files.keys.single()
        val newest = tomorrowsFile
        fun put(text: String) { folder.files[newest] = text.encodeToByteArray() to now++ }

        // Written by a newer app: the older file still brings what it has, but the page says what is wrong
        put("""{"format":"${Backup.FORMAT}","version":2}""")
        assertTrue(pc.sync.run(folder, force = false))
        assertEquals(setOf("A"), pc.names())
        assertEquals(SkippedFile(newest, SkipReason.TooNew), pc.state.skipped)
        for (s in listOf(De, En))
            assertTrue(newest in historySyncStatus(pc.state, BackupSource.Phone, now, s))
        // It is not read again and again, and the note stays
        val reads = folder.reads.size
        assertFalse(pc.sync.run(folder, force = false))
        assertEquals(reads, folder.reads.size)
        assertEquals(SkipReason.TooNew, pc.state.skipped?.reason)
        // Asked for, the user is told instead of "nothing new"
        pc.sync.run(folder, force = true)
        assertEquals(AppMessage.SyncSkipped(BackupSource.Phone, SkipReason.TooNew), pc.messages.last())

        put(Backup(createdAt = now).encode().dropLast(3))
        pc.sync.run(folder, force = false)
        assertEquals(SkipReason.Unreadable, pc.state.skipped?.reason)

        // Also when there is no older one
        val oldFile = folder.files.getValue(old)
        folder.files.remove(old)
        pc.sync.run(folder, force = true)
        assertEquals(AppMessage.SyncSkipped(BackupSource.Phone, SkipReason.Unreadable), pc.messages.last())
        assertEquals(SkipReason.Unreadable, pc.state.skipped?.reason)

        // Readable again: the note goes
        folder.files[newest] = oldFile
        pc.sync.run(folder, force = false)
        assertNull(pc.state.skipped)
    }

    /** What an older app does not know stays on both sides of the sync (inbox/vapo-app#140). */
    @Test
    fun aWorkflowWithAnUnknownStepSurvivesTheSync() = runTest {
        val step = """{"type":"fanStop","after":5}"""
        val phone = device(BackupSource.Phone)
        val pc = device(BackupSource.Desktop)
        rounds(phone, pc)
        pc.switch(on = true)
        phone.switch(on = true)
        val text = Backup(createdAt = now, source = "phone", syncSince = now).encode()
            .replace("\"workflows\":[]", "\"workflows\":[{\"id\":\"w\",\"name\":\"New\",\"steps\":[$step],\"changedAt\":7}]")
            .replaceFirst("\"mode\":\"System\"", "\"mode\":\"Sepia\"")
        folder.files[tomorrowsFile] = text.encodeToByteArray() to now
        assertTrue(pc.sync.run(folder, force = false))
        assertTrue(pc.workflow("w").hasUnknownStep)
        assertNull(pc.state.skipped)
        pc.backUp()
        assertTrue(folder.files.filterKeys { "desktop" in it }.values.any { step in it.first.decodeToString() })
    }

    @Test
    fun anErrorShowsOnThePageAndIsOnlyReportedWhenAskedFor() = runTest {
        val pc = device(BackupSource.Desktop)
        pc.switch(on = true)
        folder.broken = true
        assertFalse(pc.sync.run(folder, force = false))
        assertEquals("folder gone", pc.state.lastError)
        assertEquals(emptyList(), pc.messages)
        pc.sync.run(folder, force = true)
        assertEquals(listOf<AppMessage>(AppMessage.SyncFailed("folder gone")), pc.messages)
        folder.broken = false
        pc.sync.run(folder, force = true)
        assertNull(pc.state.lastError)
        assertEquals(AppMessage.SyncNoFile(BackupSource.Phone), pc.messages.last())
    }

    @Test
    fun switchingOnOrAnotherFolderStartsAnew() {
        val running = HistorySyncSettings(enabled = true, since = 5, firstDone = true, lastAt = 9)
        assertEquals(running, running.switched(on = true, now = 20))
        assertEquals(HistorySyncSettings(enabled = true, since = 20), running.switched(on = false, now = 10).switched(on = true, now = 20))
        val auto = AutoBackupSettings(enabled = true, folderUri = "x", lastAt = 7, lastError = "old", sync = running)
        assertEquals(running, auto.withFolder("x", "X", 20).sync)
        val moved = auto.withFolder("y", "Y", 20)
        assertEquals(HistorySyncSettings(enabled = true, since = 20), moved.sync)
        assertEquals(0, moved.lastAt)
        assertNull(moved.lastError)
        assertEquals(HistorySyncSettings(), AutoBackupSettings(folderUri = "x").withFolder("y", "Y", 20).sync)
    }

    @Test
    fun theBackupNamesTheSwitchOnTimeButNotTheRestOfTheSync() = runTest {
        val phone = device(BackupSource.Phone)
        phone.switch(on = true)
        phone.backUp()
        val backup = assertNotNull(Backup.parse(folder.files.values.single().first.decodeToString()))
        assertEquals(phone.state.since, backup.syncSince)
        assertEquals(HistorySyncSettings(), backup.settings.autoBackup.sync)
    }

    @Test
    fun theSummaryNamesOnlyWhatChanged() {
        val result = SyncResult(sunny.app.sb.vapo.storage.SyncCount(added = 2, deleted = 1), sunny.app.sb.vapo.storage.SyncCount(changed = 1))
        assertEquals("Sitzungen: 2 neu, 1 gelöscht. Abläufe: 1 geändert.", De.syncResult(result))
        assertEquals("Sessions: 2 new, 1 deleted. Workflows: 1 changed.", En.syncResult(result))
        assertEquals("Nichts Neues.", De.syncResult(SyncResult()))
    }
}
