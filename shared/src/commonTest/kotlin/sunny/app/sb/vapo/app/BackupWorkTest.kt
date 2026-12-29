package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.withLostCurveLimit
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.testing.FaultyTextStore
import sunny.app.sb.vapo.testing.TestDevice
import sunny.app.sb.vapo.usage.UsageStats
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository

/** Creating and restoring a full backup while things go wrong: interrupted, disk full, data unreadable (inbox/vapo-app#139). */
class BackupWorkTest {

    private fun session(id: String, minute: Int) = Session(
        id = id, address = "AA:BB", label = "Volcano", model = DeviceModel.VolcanoHybrid,
        startedAt = 1_766_000_000_000L + minute * 60_000L, endedAt = 1_766_000_060_000L + minute * 60_000L,
        samples = listOf(Sample(0, 170.0, 180.0, heater = true), Sample(60, 180.0, 180.0, heater = true)),
    )

    /** Files of a device in use; "shared" is there and in the [backup] with other data, "gone" was deleted here. */
    private suspend fun TestScope.usedDevice(): Map<String, String> {
        val store = InMemoryTextStore()
        val device = TestDevice(store, backgroundScope).start()
        device.settings.updateUncounted { it.copy(pumpBurstSec = 4, balloons = listOf(BalloonProfile("b-here", "Here"))) }
        listOf("here", "shared", "gone").forEachIndexed { i, id -> device.sessions.save(session(id, i)) }
        device.sessions.delete("gone")
        device.workflows.save(Workflow("w-here", "Here"))
        device.usage.restore(UsageStats(since = 1, actions = mapOf("here" to 1)))
        device.flush()
        return store.files.toMap()
    }

    private val backup: Backup
        get() {
            val curves = listOf(session("shared", 1).copy(label = "Other"), session("gone", 2), session("new", 9))
            return Backup(
                createdAt = 5, settings = AppSettings(pumpBurstSec = 9, balloons = listOf(BalloonProfile("b-new", "New"))),
                workflows = listOf(Workflow("w-new", "New")), sessions = curves.map { it.summary() }.sortedByDescending { it.startedAt },
                curves = curves, usage = UsageStats(since = 2, actions = mapOf("there" to 7)),
            )
        }

    /** Memory of a phone whose battery is empty after [writes] writes and deletions: every further access hangs. */
    private class MortalStore(initial: Map<String, String>, private var writes: Int) : TextStore {
        private val disk = InMemoryTextStore(initial)
        val files: Map<String, String> get() = disk.files
        val dead = MutableStateFlow(false)

        override suspend fun read(name: String): String? = if (dead.value) awaitCancellation() else disk.read(name)

        override suspend fun write(name: String, content: String) {
            live()
            disk.write(name, content)
        }

        override suspend fun delete(name: String) {
            live()
            disk.delete(name)
        }

        override suspend fun list(): Collection<String> = if (dead.value) awaitCancellation() else disk.list()

        private suspend fun live() {
            if (writes-- <= 0) {
                dead.value = true
                awaitCancellation()
            }
        }
    }

    /** The files after [task] on the [before] ones when the app ends after [writes] writes, and whether it did. */
    private suspend fun TestScope.interrupted(before: Map<String, String>, writes: Int, task: (BackupWork) -> Unit): Pair<Map<String, String>, Boolean> {
        val store = MortalStore(before, writes)
        val scope: CoroutineScope = backgroundScope + Job()
        val device = TestDevice(store, scope).start()
        task(device.work)
        combine(store.dead, device.work.state) { dead, state -> dead || state !is BackupWorkState.Running }.first { it }
        scope.cancel()
        return store.files.toMap() to store.dead.value
    }

    /** What the app holds after a start on [files], checked for being whole. */
    private suspend fun TestScope.afterRestart(files: Map<String, String>): Backup {
        val store = InMemoryTextStore(files)
        val device = TestDevice(store, backgroundScope).start()
        device.work.restoring.first { !it }
        device.flush()
        val content = device.content()
        assertEquals(content.sessions.filter { it.hasCurve }.map { it.id }, content.curves.map { it.id }, "every session has its curve")
        assertEquals(
            content.curves.map { "session-${it.id}.json" }.toSet() +
                setOf(SessionRepository.INDEX, SettingsRepository.FILE, WorkflowRepository.FILE, "usage.json"),
            store.files.keys, "no file is left over",
        )
        return content
    }

    private fun TestScope.everyInterruptionLeavesTheOldOrTheNewState(task: (BackupWork) -> Unit) = suspend {
        val before = usedDevice()
        val old = afterRestart(before)
        val new = afterRestart(interrupted(before, Int.MAX_VALUE, task).first)
        assertTrue(old != new)
        var writes = 0
        while (true) {
            val (files, died) = interrupted(before, writes, task)
            // The first two writes are the notes of the restore itself: from then on it will be finished
            assertEquals(if (writes < 2) old else new, afterRestart(files), "ended after $writes writes")
            if (!died)
                break
            writes++
        }
        assertTrue(writes > 8, "only $writes writes tried")
    }

    @Test
    fun anInterruptedReplaceLeavesTheOldOrTheNewState() = runTest {
        everyInterruptionLeavesTheOldOrTheNewState { it.replace(backup) }()
    }

    @Test
    fun anInterruptedMergeLeavesTheOldOrTheNewState() = runTest {
        everyInterruptionLeavesTheOldOrTheNewState { it.merge(backup) }()
    }

    /**
     * On a new device there is no list of the sessions yet, so an interruption leaves curves without one. The next start takes
     * that for a lost list, but must not tell the user that notes are missing: the restore brings them (inbox/vapo-app#155).
     */
    @Test
    fun aRestoreInterruptedOnANewDeviceSpeaksOfNoLoss() = runTest {
        val noted = backup.copy(sessions = backup.sessions.map { it.copy(note = "Note") })
        val new = afterRestart(interrupted(emptyMap(), Int.MAX_VALUE) { it.replace(noted) }.first)
        // The first three are the example workflows of a new device and the notes of the restore itself
        var writes = 3
        while (true) {
            val (files, died) = interrupted(emptyMap(), writes) { it.replace(noted) }
            val device = TestDevice(InMemoryTextStore(files), backgroundScope).start()
            device.work.restoring.first { !it }
            assertEquals(emptySet(), device.damaged.rebuilt.value, "ended after $writes writes")
            assertEquals(new, afterRestart(files), "ended after $writes writes")
            if (!died)
                break
            writes++
        }
        assertTrue(writes > 8, "only $writes writes tried")
    }

    /** The files of the used device whose settings were damaged, so that its curve limit is lost. */
    private suspend fun TestScope.usedDeviceWithoutLimit(): Map<String, String> {
        val store = InMemoryTextStore(usedDevice())
        TestDevice(store, backgroundScope).start().run {
            settings.updateUncounted { it.withLostCurveLimit() }
            flush()
        }
        return store.files.toMap()
    }

    /** A backup with [count] curves whose device keeps those of the last [limit] sessions. */
    private fun backupOf(count: Int, limit: Int): Backup {
        val curves = List(count) { session("many-$it", 100 + it) }.reversed()
        return Backup(createdAt = 5, settings = AppSettings(history = HistorySettings(keepCurves = limit)), sessions = curves.map { it.summary() }, curves = curves)
    }

    private suspend fun TestScope.restored(files: Map<String, String>, task: (BackupWork) -> Unit): TestDevice {
        val device = TestDevice(InMemoryTextStore(files), backgroundScope).start()
        task(device.work)
        device.result()
        device.work.restoring.first { !it }
        // The app does that whenever the limit changes
        device.sessions.trimCurves()
        return device
    }

    private val TestDevice.curves get() = sessions.summaries.value.count { it.hasCurve }
    private val TestDevice.limit get() = settings.settings.value.history.curveLimit

    /** The limit was lost with damaged settings; replacing brings the user's choice back, merging changes no limit (inbox/vapo-app#147). */
    @Test
    fun onlyReplacingBringsTheLostCurveLimitBack() = runTest {
        val here = usedDeviceWithoutLimit()
        assertEquals(60, restored(here) { it.replace(backupOf(3, limit = 60)) }.limit)
        // The backup may come from another device with a lower limit
        assertEquals(Int.MAX_VALUE, restored(here) { it.merge(backupOf(3, limit = 60)) }.limit)
        assertEquals(HistorySettings().keepCurves, restored(usedDevice()) { it.merge(backupOf(3, limit = 60)) }.limit)
        // "here", "shared" and the 25 new ones are more than the limit of the backup
        val many = restored(here) { it.merge(backupOf(25, limit = 20)) }
        assertEquals(27 to Int.MAX_VALUE, many.curves to many.limit)
        // The device of the backup had lost its limit as well
        val lost = backupOf(3, limit = 60).run { copy(settings = settings.withLostCurveLimit()) }
        assertEquals(Int.MAX_VALUE, restored(usedDevice()) { it.replace(lost) }.limit)
    }

    /** The limit of such a backup may be the default instead of the user's 1000: no curve may be deleted because of it. */
    @Test
    fun aPartlyReadableBackupDeletesNoCurves() = runTest {
        val count = HistorySettings().keepCurves + 5
        val text = backupOf(count, limit = 1_000).encode().replaceFirst("\"keepCurves\":1000", "\"keepCurves\":\"all\"")
        val partly = assertNotNull(Backup.parse(text))
        assertTrue(partly.incomplete)
        assertEquals(HistorySettings().keepCurves, partly.settings.history.keepCurves)

        val replaced = restored(usedDevice()) { it.replace(partly) }
        assertEquals(count to Int.MAX_VALUE, replaced.curves to replaced.limit)
        // The restore is finished by the next start, from the copy it keeps
        val (files, died) = interrupted(usedDevice(), 3) { it.replace(partly) }
        assertTrue(died)
        val resumed = restored(files) {}
        assertEquals(count to Int.MAX_VALUE, resumed.curves to resumed.limit)
        // Merging does not take that limit over
        assertEquals(Int.MAX_VALUE, restored(usedDeviceWithoutLimit()) { it.merge(partly) }.limit)
        assertEquals(HistorySettings().keepCurves, restored(usedDevice()) { it.merge(partly) }.limit)
    }

    /** The sync has no journal: there only this order keeps an interruption from leaving an index without its curves. */
    @Test
    fun theIndexComesAfterTheNewCurvesAndBeforeTheDeletions() = runTest {
        val before = usedDevice()
        val takeOver = mapOf<String, suspend (SessionRepository) -> Unit>(
            "replace" to { it.replaceAll(backup.sessions, backup.curves) },
            "merge" to { it.mergeIn(backup.sessions, backup.curves) },
            "sync" to { it.syncIn(backup.sessions, backup.curves, listOf(Tombstone("here", TestDevice.NOW))) },
        )
        for ((name, take) in takeOver)
        {
            val store = FaultyTextStore(before)
            val sessions = TestDevice(store, backgroundScope).start().sessions
            store.log.clear()
            take(sessions)
            assertTrue(sessions.flush())
            val index = store.log.indexOf(SessionRepository.INDEX)
            assertTrue(store.log.indexOf("session-new.json") in 0 until index, "$name: ${store.log}")
            if (name != "merge")
                assertTrue(store.log.indexOf("-session-here.json") > index, "$name: ${store.log}")
        }
    }

    @Test
    fun aRestoreThatEndsTheAppEveryTimeIsGivenUp() = runTest {
        var files = interrupted(usedDevice(), 2) { it.replace(backup) }.first
        repeat(BackupWork.MAX_RESUMES) {
            assertTrue(BackupWork.JOURNAL in files)
            val store = MortalStore(files, 1) // the count of this start, then the end
            val scope: CoroutineScope = backgroundScope + Job()
            scope.launch { TestDevice(store, scope).start() }
            store.dead.first { dead -> dead }
            scope.cancel()
            files = store.files.toMap()
        }
        val store = InMemoryTextStore(files)
        val device = TestDevice(store, backgroundScope).start()
        assertEquals(BackupWorkState.GaveUp, device.work.state.value)
        assertTrue(device.work.ready.value)
        assertEquals(setOf(BackupWork.GAVE_UP), store.files.keys.filter { it.startsWith("restore") }.toSet())
    }

    /** A disk where the files in [unreadable] exist but cannot be read. */
    private class UnreadableStore(files: Map<String, String>, var unreadable: Set<String>) : TextStore {
        val disk = InMemoryTextStore(files)
        override suspend fun read(name: String): String? = if (name in unreadable) error("$name is in use") else disk.read(name)
        override suspend fun write(name: String, content: String) = disk.write(name, content)
        override suspend fun delete(name: String) = disk.delete(name)
        override suspend fun list() = disk.list()
    }

    /**
     * The restore waits for a file while the user goes on using the app: with the journal itself unreadable, or a part of the
     * data. What is made meanwhile stays, whatever the clock says, and everything else is as in the backup.
     */
    @Test
    fun whatIsMadeWhileARestoreWaitsStays() = runTest {
        val before = usedDevice()
        val files = interrupted(before, 2) { it.replace(backup) }.first
        val restored = afterRestart(files)
        for (file in listOf(BackupWork.JOURNAL, WorkflowRepository.FILE))
        {
            val store = UnreadableStore(files, setOf(file))
            val device = TestDevice(store, backgroundScope).start()
            assertEquals(BackupWorkState.Waiting, device.work.state.value, file)
            assertTrue(device.work.ready.value)
            assertTrue(device.work.restoring.value, "no automatic backup meanwhile")
            // Started "before" the restore: the clock was set back. And the session that ran during the restore went on
            device.sessions.save(session("later", -500))
            val longer = session("here", 0).copy(endedAt = session("here", 0).endedAt + 60_000)
            device.sessions.save(longer)
            device.settings.update { it.copy(balloons = it.balloons + BalloonProfile("b-later", "Later"), pumpBurstSec = 3) }
            if (file == BackupWork.JOURNAL)
                device.workflows.save(Workflow("w-later", "Later"))
            device.flush()
            // No other task may work on the half restored data
            device.work.dismiss()
            device.problems.dismiss()
            device.work.create()
            assertNull(device.work.export.value)
            assertTrue(device.work.state.value == BackupWorkState.Waiting || !device.problems.complete, "told once more")

            val content = afterRestart(store.disk.files)
            assertEquals(restored.sessions.map { it.id } + listOf("here", "later"), content.sessions.map { it.id }, file)
            assertEquals(longer, content.curves.first { it.id == "here" })
            assertEquals(listOf("b-new", "b-later"), content.settings.balloons.map { it.id })
            assertEquals(9, content.settings.pumpBurstSec, "the settings are those of the backup")
            assertEquals(listOf("w-new") + if (file == BackupWork.JOURNAL) listOf("w-later") else emptyList(), content.workflows.map { it.id })
        }
    }

    /** The index is on the disk, one curve is not: the next start repeats the history, also over what came after. */
    @Test
    fun sessionsAndNotesAfterAHalfSavedHistoryStay() = runTest {
        val store = FaultyTextStore(usedDevice())
        val scope: CoroutineScope = backgroundScope + Job()
        val device = TestDevice(store, scope).start()
        store.failingWrites = { it == "session-new.json" }
        device.work.replace(backup)
        assertEquals(BackupWorkState.NotSaved(setOf(StoredData.History)), device.result())
        device.sessions.save(session("later", 20))
        device.sessions.annotate("new", "tasty", 5)
        // Went on after the backup was made: longer than there
        val longer = session("shared", 1).copy(endedAt = session("shared", 1).endedAt + 60_000)
        device.sessions.save(longer)
        device.flush()
        scope.cancel()

        val content = afterRestart(store.files)
        assertEquals(setOf("later", "new", "gone", "shared"), content.sessions.map { it.id }.toSet())
        assertEquals("tasty", content.sessions.first { it.id == "new" }.note)
        assertEquals(longer, content.curves.first { it.id == "shared" })
        assertEquals(session("new", 9), content.curves.first { it.id == "new" }, "its curve comes from the backup")
    }

    /** A widget may start the app without a UI: giving up is told until the user has seen it. */
    @Test
    fun givingUpIsToldUntilItIsSeen() = runTest {
        val store = UnreadableStore(interrupted(usedDevice(), 2) { it.replace(backup) }.first, setOf(BackupWork.JOURNAL))
        repeat(BackupWork.MAX_RESUMES) {
            assertEquals(BackupWorkState.Waiting, TestDevice(store, backgroundScope).start().work.state.value)
        }
        assertEquals(BackupWorkState.GaveUp, TestDevice(store, backgroundScope).start().work.state.value)
        store.unreadable = emptySet()
        assertFalse(BackupWork.JOURNAL in store.disk.files)
        val seen = TestDevice(store, backgroundScope).start()
        assertEquals(BackupWorkState.GaveUp, seen.work.state.value)
        assertFalse(seen.work.restoring.value)
        seen.work.dismiss()
        testScheduler.runCurrent()
        assertEquals(BackupWorkState.Idle, TestDevice(store, backgroundScope).start().work.state.value)
        assertFalse(store.disk.files.keys.any { it.startsWith("restore") })
    }

    /** A journal nobody can take apart is given up as well, and not without a word. */
    @Test
    fun aDamagedJournalIsGivenUpAndTold() = runTest {
        val files = interrupted(usedDevice(), 2) { it.replace(backup) }.first
        val store = FaultyTextStore(files + (BackupWork.JOURNAL to files.getValue(BackupWork.JOURNAL).take(200)))
        // The note cannot be written: then the journal stays, or the next start would know nothing
        store.failingWrites = { it == BackupWork.GAVE_UP }
        assertEquals(BackupWorkState.GaveUp, TestDevice(store, backgroundScope).start().work.state.value)
        assertTrue(BackupWork.JOURNAL in store.files)
        store.failingWrites = { false }
        assertEquals(BackupWorkState.GaveUp, TestDevice(store, backgroundScope).start().work.state.value)
        assertEquals(setOf(BackupWork.GAVE_UP), store.files.keys.filter { it.startsWith("restore") }.toSet())
    }

    @Test
    fun aFullDiskAtTheStartChangesNothing() = runTest {
        val before = usedDevice()
        val store = FaultyTextStore(before)
        val device = TestDevice(store, backgroundScope).start()
        val content = device.content()
        store.failingWrites = { it == BackupWork.JOURNAL }
        device.work.replace(backup)
        val failed = assertIs<BackupWorkState.Failed>(device.result())
        assertTrue("No space left" in failed.detail)
        assertFalse(device.work.restoring.value)
        assertEquals(content, device.content())
        assertEquals(before, store.files)
        assertEquals(emptyList(), device.messages)
    }

    /** Success is only told when all of it is on the disk. */
    /** Not enough memory, for collecting the backup or for the journal: told, nothing is changed and the app goes on (inbox/vapo-app#151). */
    @Test
    fun tooLittleMemoryChangesNothing() = runTest {
        val before = usedDevice()
        val disk = InMemoryTextStore(before)
        var full = ""
        val store = object : TextStore by disk {
            override suspend fun read(name: String): String? = if (name == full) outOfMemory() else disk.read(name)
            override suspend fun open(name: String): TextSource? = disk.open(name)
            override suspend fun write(name: String, text: JsonText<*>) = if (name == full) outOfMemory() else write(name, text.asString())
            private fun outOfMemory(): Nothing = throw AssertionError("stands for an OutOfMemoryError")
        }
        val device = TestDevice(store, backgroundScope).start()
        full = "session-shared.json"
        device.work.create()
        assertEquals(BackupWorkState.Failed(BackupTask.Create, "not enough memory for this file", outOfMemory = true), device.result())
        assertNull(device.work.export.value)
        full = BackupWork.JOURNAL
        device.work.replace(backup)
        assertTrue(assertIs<BackupWorkState.Failed>(device.result()).outOfMemory)
        assertFalse(device.work.restoring.value)
        full = ""
        device.flush()
        assertEquals(afterRestart(before), afterRestart(disk.files))
    }

    @Test
    fun whatCannotBeSavedIsNamedAndTriedAgain() = runTest {
        val store = FaultyTextStore(usedDevice())
        val device = TestDevice(store, backgroundScope).start()
        store.failingWrites = { it == SessionRepository.INDEX }
        device.work.replace(backup)
        assertEquals(BackupWorkState.NotSaved(setOf(StoredData.History)), device.result())
        assertTrue(device.work.restoring.value, "no automatic backup of a half written history")
        assertEquals(emptyList(), device.messages)

        // Whoever tries again hears the same
        device.work.dismiss()
        device.work.replace(backup)
        assertEquals(BackupWorkState.NotSaved(setOf(StoredData.History)), device.result())

        store.failingWrites = { false }
        device.work.restoring.first { !it }
        assertEquals(listOf<AppMessage>(AppMessage.BackupRestored), device.messages)
        assertEquals(BackupWorkState.Idle, device.work.state.value)
        assertEquals(setOf("shared", "gone", "new"), afterRestart(store.files).sessions.map { it.id }.toSet())
    }

    /** Parts that were already written are not restored twice: the user may have changed them meanwhile. */
    @Test
    fun aLaterStartOnlyRestoresWhatIsMissing() = runTest {
        val store = FaultyTextStore(usedDevice())
        val scope: CoroutineScope = backgroundScope + Job()
        val device = TestDevice(store, scope).start()
        store.failingWrites = { it == WorkflowRepository.FILE }
        device.work.replace(backup)
        assertEquals(BackupWorkState.NotSaved(setOf(StoredData.Workflows)), device.result())
        device.sessions.save(session("later", 20))
        device.settings.update { it.copy(pumpBurstSec = 2) }
        device.flush()
        scope.cancel()

        val content = afterRestart(store.files)
        assertEquals("later", content.sessions.first().id)
        assertEquals(2, content.settings.pumpBurstSec)
        assertEquals(listOf("w-new"), content.workflows.map { it.id })
    }

    @Test
    fun nothingIsDoneWhileDataIsUnreadable() = runTest {
        val store = FaultyTextStore(usedDevice()).apply { failingReads = FaultyTextStore.ALWAYS }
        val device = TestDevice(store, backgroundScope).start()
        store.failingReads = 0
        assertFalse(device.problems.complete)
        for (task in listOf<(BackupWork) -> Unit>({ it.create() }, { it.replace(backup) }, { it.merge(backup) }))
        {
            device.problems.dismiss()
            task(device.work)
            assertEquals(BackupWorkState.Idle, device.result())
            assertTrue(StoredData.History in device.problems.notice.value.unreadable, "the user is told why")
        }
        assertNull(device.work.export.value)
        assertEquals(0, store.attempts)
    }

    @Test
    fun anUnreadableCurveMakesNoBackup() = runTest {
        val store = FaultyTextStore(usedDevice())
        val device = TestDevice(store, backgroundScope).start()
        store.failingReads = 1
        device.work.create()
        assertEquals(BackupTask.Create, assertIs<BackupWorkState.Failed>(device.result()).task)
        assertNull(device.work.export.value)
        device.work.dismiss()
        device.work.create()
        assertEquals(BackupWorkState.Idle, device.result())
        val export = assertNotNull(device.work.export.value)
        assertEquals(AppMessage.BackupSaved(sessions = 2, workflows = 3, balloons = 1), export.saved)
        assertEquals(2, assertNotNull(Backup.parse(export.text.asString())).curves.size)
    }

    @Test
    fun aNewInstallationIsToldWhatToSetUpAgain() = runTest {
        val device = TestDevice(InMemoryTextStore(), backgroundScope).start()
        assertTrue(device.work.isEmpty)
        device.work.replace(backup.copy(settings = backup.settings.copy(safety = SafetySettings(maxTargetOn = true))))
        assertEquals(BackupWorkState.Restored(SetUpAgain.entries.toSet()), device.result())
        assertEquals(SafetySettings(), device.settings.settings.value.safety, "never from a backup")
        assertFalse(device.work.isEmpty)

        // A device in use has them set up as the user wants
        device.work.dismiss()
        device.work.replace(backup)
        assertEquals(BackupWorkState.Idle, device.result())
        assertEquals(listOf<AppMessage>(AppMessage.BackupRestored), device.messages)
    }

    @Test
    fun aDeviceIsEmptyUntilThereIsSomethingOfTheUsersOwn() = runTest {
        suspend fun emptyAfter(change: (TestDevice) -> Unit): Boolean {
            val device = TestDevice(InMemoryTextStore(), backgroundScope).start()
            change(device)
            return device.work.isEmpty
        }
        assertTrue(emptyAfter { d -> d.settings.update { it.copy(pumpBurstSec = 9, knownDevices = FullData.settings.knownDevices) } })
        assertTrue(emptyAfter { it.workflows.delete("default-venty-session") })
        assertFalse(emptyAfter { it.workflows.recordRun("default-venty-session") })
        assertFalse(emptyAfter { it.workflows.setFavorite("default-venty-session", true) })
        assertFalse(emptyAfter { it.workflows.save(Workflow("w", "W")) })
        assertFalse(emptyAfter { it.sessions.save(session("s", 1)) })
        assertFalse(emptyAfter { d -> d.settings.update { it.copy(balloons = listOf(BalloonProfile("b", "B"))) } })
        assertFalse(emptyAfter { d -> d.settings.update { it.copy(maintenance = FullData.settings.maintenance) } })
    }
}
