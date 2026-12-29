package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.MaintenanceTask
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.testing.TestDevice
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** The automatic backup never destroys a backup with data this device has not (inbox/vapo-app#139). */
class AutoBackupKeepTest {

    private class Folder : BackupFolder {
        val files = mutableMapOf<String, String>()
        var unreadable: String? = null
        var tooLarge = false
        var failingWrite: (String) -> Boolean = { false }

        override suspend fun list(): Map<String, Long?> = files.mapValues { it.value.encodeToByteArray().size.toLong() }
        override suspend fun open(name: String): TextSource? {
            check(name != unreadable) { "offline" }
            return files[name]?.let(::TextInMemory)
        }

        override suspend fun write(name: String, text: JsonText<*>): Long = put(name, text.asString())

        override suspend fun copy(name: String, copy: String) {
            if (tooLarge)
                throw AssertionError("stands for an OutOfMemoryError")
            put(copy, files.getValue(name))
        }

        private fun put(name: String, content: String): Long {
            if (failingWrite(name))
                error("connection lost")
            files[name] = content
            return content.encodeToByteArray().size.toLong()
        }

        override suspend fun delete(name: String) {
            files.remove(name)
        }
    }

    private val day = 24 * 3_600_000L
    private val today = 1_796_551_200_000L
    private val todayFile = Backup.fileName(today)
    private val keptToday = "vapo-kept-backup-2026-12-06.json"
    private val folder = Folder()
    private val auto = AutoBackupSettings(enabled = true, folderUri = "tree", keep = 2)

    private fun session(id: String) = Session(
        id, "AA:BB", "Volcano", DeviceModel.VolcanoHybrid, startedAt = 5, endedAt = 10, samples = listOf(Sample(0, 170.0, 180.0, heater = true)),
    )

    /** A backup made [daysAgo] with the sessions and workflows of these ids. */
    private fun backup(sessions: List<String>, workflows: List<String> = emptyList(), daysAgo: Int = 0) = Backup(
        createdAt = today - daysAgo * day,
        workflows = DefaultWorkflows.all(En) + workflows.map { Workflow(it, it) },
        sessions = sessions.map { session(it).summary() },
        curves = sessions.map { session(it) },
    )

    private fun put(backup: Backup): String = Backup.fileName(backup.createdAt).also { folder.files[it] = backup.encode() }

    private suspend fun run(backup: Backup, force: Boolean = false) = AutoBackup.run(folder, backup, auto, force)

    /** The case of the move to the release app: folder chosen, then "Restore" opens the file picker, which triggers a run. */
    @Test
    fun aNewInstallationLeavesTheFolderAsItIs() = runTest {
        repeat(5) { put(backup(listOf("a", "b"), daysAgo = it)) }
        val before = folder.files.toMap()
        assertEquals(AutoBackupResult.LeftAlone(todayFile), run(backup(emptyList())))
        assertEquals(before, folder.files)
        // Restored: from now on it runs as always
        val result = assertIs<AutoBackupResult.Written>(run(backup(listOf("a", "b", "c"))))
        assertNull(result.kept)
        assertEquals(3, result.deleted.size)
    }

    @Test
    fun aBackupWithMoreIsKeptOnceAndNothingIsDeletedInThatRun() = runTest {
        val older = (1..4).map { put(backup(listOf("a"), daysAgo = it)) }
        put(backup(listOf("a", "b"), listOf("own")))
        val good = folder.files.getValue(todayFile)

        // The history was damaged and started afresh, then there was a new session
        val first = assertIs<AutoBackupResult.Written>(run(backup(listOf("z"))))
        assertEquals(keptToday, first.kept)
        assertEquals(good, folder.files[keptToday])
        assertEquals(emptyList(), first.deleted)
        assertTrue(folder.files.keys.containsAll(older))
        assertEquals(listOf("z"), Backup.parse(folder.files.getValue(todayFile))?.sessions?.map { it.id })

        // Later runs: no further copy, and the clean-up leaves the copy alone
        repeat(3) { n ->
            val next = assertIs<AutoBackupResult.Written>(run(backup(listOf("z") + (0..n).map { "y$it" }, daysAgo = -n)))
            assertNull(next.kept)
            assertTrue(next.deleted.isNotEmpty())
        }
        assertEquals(good, folder.files[keptToday])
    }

    /** "Back up now" on an empty device is a clear order, but the good backup survives it as well. */
    @Test
    fun backUpNowOnAnEmptyDeviceKeepsACopy() = runTest {
        put(backup(listOf("a")))
        assertEquals(keptToday, assertIs<AutoBackupResult.Written>(run(backup(emptyList()), force = true)).kept)
        assertEquals(setOf(todayFile, keptToday), folder.files.keys)
    }

    @Test
    fun whatTheUserDeletedNeedsNoCopy() = runTest {
        put(backup(listOf("a", "b"), listOf("own")).copy(settings = AppSettings(balloons = listOf(BalloonProfile("b1", "B")))))
        val emptied = backup(emptyList()).copy(
            workflows = emptyList(),
            deletedSessions = listOf(Tombstone("a", 1), Tombstone("b", 1)),
            deletedWorkflows = listOf(Tombstone("own", 1)),
            settings = AppSettings(deletedBalloons = listOf(Tombstone("b1", 1))),
        )
        assertNull(assertIs<AutoBackupResult.Written>(run(emptied)).kept)
        assertEquals(setOf(todayFile), folder.files.keys)
    }

    @Test
    fun balloonsAndWorkflowsCountAsWell() = runTest {
        val own = backup(listOf("a"))
        val stairs = own.workflows.first()
        val edited = stairs.copy(steps = listOf(WorkflowStep.SetTarget(200.0)))
        val cases = mapOf(
            "balloon" to own.copy(settings = AppSettings(balloons = listOf(BalloonProfile("b1", "B")))),
            "workflow" to own.copy(workflows = own.workflows + Workflow("w", "W")),
            "edited example, untouched here" to own.copy(workflows = listOf(edited)),
        )
        for ((what, good) in cases) {
            folder.files.clear()
            put(good)
            assertEquals(keptToday, assertIs<AutoBackupResult.Written>(run(own)).kept, what)
        }
        val harmless = mapOf(
            "same" to own,
            "examples in the other language" to own.copy(workflows = DefaultWorkflows.all(De)),
            "practice items of the guided tour" to own.copy(
                workflows = own.workflows + Workflow("w-tour", "Tour"),
                settings = AppSettings(balloons = listOf(BalloonProfile("b-tour", "Tour")), tutorial = TutorialSettings(balloonIds = listOf("b-tour"), workflowId = "w-tour")),
            ),
        )
        for ((what, other) in harmless) {
            folder.files.clear()
            put(other)
            assertNull(assertIs<AutoBackupResult.Written>(run(own)).kept, what)
        }
        // Examples removed here without a marker (before there were markers) are nothing worth keeping
        assertNull(assertIs<AutoBackupResult.Written>(run(own.copy(workflows = emptyList()))).kept)
    }

    /** The newest file may be the cut-off one: then the one before holds the data. */
    @Test
    fun aCutOffFileIsPassedOver() = runTest {
        put(backup(listOf("a"), daysAgo = 1))
        folder.files[todayFile] = backup(listOf("a")).encode().take(300)
        val result = assertIs<AutoBackupResult.Written>(run(backup(listOf("z"))))
        assertEquals(keptToday, result.kept)
    }

    @Test
    fun aFileOfANewerAppIsKeptToo() = runTest {
        folder.files[todayFile] = """{"format":"${Backup.FORMAT}","version":9,"sessions":[{"id":"a","x":1}],"workflows":[{"id":"w","steps":[{"type":"?"}]}]}"""
        assertEquals(keptToday, assertIs<AutoBackupResult.Written>(run(backup(listOf("z")))).kept)
    }

    @Test
    fun aFailedRunIsRepeatedWithoutMoreCopies() = runTest {
        put(backup(listOf("a")))
        val good = folder.files.getValue(todayFile)
        // The copy fails: today's file must not be touched
        folder.failingWrite = { it == keptToday }
        assertIs<AutoBackupResult.Failed>(run(backup(listOf("z"))))
        assertEquals(mapOf(todayFile to good), folder.files)
        // A cut-off copy, then today's file fails
        folder.files[keptToday] = good.take(50)
        folder.failingWrite = { it == todayFile }
        assertIs<AutoBackupResult.Failed>(run(backup(listOf("z"))))
        assertEquals(mapOf(todayFile to good, keptToday to good), folder.files)
        folder.failingWrite = { false }
        assertEquals(keptToday, assertIs<AutoBackupResult.Written>(run(backup(listOf("z")))).kept)
        assertEquals(2, folder.files.size)
        // Another loss on the same day finds the copy of the first one, which holds something else: only the next day has a new one
        val files = folder.files.toMap()
        assertEquals(AutoBackupResult.Refused(todayFile), run(backup(listOf("y")), force = true))
        assertEquals(files, folder.files)
        assertEquals("vapo-kept-backup-2026-12-07.json", assertIs<AutoBackupResult.Written>(run(backup(listOf("y"), daysAgo = -1))).kept)
    }

    /** Two phones, or the old and the new app: each finds more in the other's file, at every run. */
    @Test
    fun twoDevicesInOneFolderDoNotFillIt() = runTest {
        val results = mutableListOf<AutoBackupResult>()
        repeat(20) { n ->
            repeat(5) { minute ->
                results += run(backup(listOf("mine", "m$n-$minute"), daysAgo = -n))
                results += run(backup(listOf("other", "o$n-$minute"), daysAgo = -n))
            }
        }
        val kept = folder.files.keys.filter { "kept" in it }
        assertEquals(AutoBackup.MAX_KEPT, kept.size)
        assertEquals(kept.size, results.filterIsInstance<AutoBackupResult.Written>().mapNotNull { it.kept }.toSet().size)
        assertIs<AutoBackupResult.Refused>(results.last { it !is AutoBackupResult.Written })
        // What was refused is not lost: the first file of either device is still there
        val contents = folder.files.values.mapNotNull(Backup::parse).flatMap { b -> b.sessions.map { it.id } }
        assertTrue(contents.containsAll(listOf("mine", "other")))
    }

    /** The copy of the morning is part of the file of the evening: it is replaced, not refused. */
    @Test
    fun aCopyGrowsWithItsFile() = runTest {
        folder.files[keptToday] = backup(listOf("a")).encode()
        put(backup(listOf("a", "b")))
        assertEquals(keptToday, assertIs<AutoBackupResult.Written>(run(backup(listOf("z")))).kept)
        assertEquals(listOf("a", "b"), Backup.parse(folder.files.getValue(keptToday))?.sessions?.map { it.id })
    }

    /** Damaged settings lose everything in them, but leave the history alone. */
    @Test
    fun devicesAndMaintenanceTasksCountAsWell() = runTest {
        val full = backup(listOf("a")).copy(settings = AppSettings(knownDevices = FullData.settings.knownDevices, maintenance = FullData.settings.maintenance))
        val device = full.settings.knownDevices.first()
        val tasks = full.settings.maintenance.getValue(device.address)
        fun with(devices: List<KnownDevice>, maintenance: Map<String, List<MaintenanceTask>>) =
            full.copy(settings = AppSettings(knownDevices = devices, maintenance = maintenance))
        val losses = mapOf(
            "all settings" to with(emptyList(), emptyMap()),
            "connected again since" to with(listOf(device), emptyMap()),
            "the device" to with(emptyList(), full.settings.maintenance),
        )
        for ((what, now) in losses)
        {
            folder.files.clear()
            put(full)
            assertEquals(keptToday, assertIs<AutoBackupResult.Written>(run(now)).kept, what)
        }
        // One of several tasks deleted, a demo device or one of two own ones forgotten: the everyday case makes no copy
        folder.files.clear()
        val demo = device.copy(address = DemoBlePlatform.VOLCANO_ADDRESS)
        put(with(listOf(device, demo), mapOf(device.address to tasks + tasks.first().copy(id = "m2"), demo.address to tasks)))
        assertNull(assertIs<AutoBackupResult.Written>(run(full)).kept)
        folder.files.clear()
        val second = device.copy(address = "AA:BB:CC:00:00:02")
        put(with(listOf(device, second), mapOf(device.address to tasks, second.address to tasks)))
        assertNull(assertIs<AutoBackupResult.Written>(run(with(listOf(device), mapOf(device.address to tasks)))).kept)
    }

    @Test
    fun aFileThatCannotBeReadIsNotOverwritten() = runTest {
        val yesterday = put(backup(listOf("a"), daysAgo = 1))
        put(backup(listOf("a")))
        folder.unreadable = todayFile
        assertEquals("offline", assertIs<AutoBackupResult.Failed>(run(backup(listOf("z")))).detail)
        // Another day's file is not in danger
        folder.files.remove(todayFile)
        folder.unreadable = yesterday
        assertIs<AutoBackupResult.Written>(run(backup(listOf("z"))))
        assertEquals(setOf(yesterday, todayFile), folder.files.keys)
    }

    @Test
    fun theCopyIsNoDailyFile() {
        for (name in listOf(keptToday, "vapo-desktop-kept-backup-2026-12-06.json"))
        {
            assertTrue(BackupSource.entries.none { AutoBackup.isBackupFile(name, it) })
            // The home server takes the newest "vapo-backup-*.json"
            assertTrue(BackupSource.entries.none { name.startsWith(it.prefix) })
        }
    }

    @Test
    fun aCounterIsNoChangeOfTheContent() {
        val before = backup(listOf("a"))
        assertEquals(AutoBackup.contentHash(before), AutoBackup.contentHash(before.copy(usage = FullData.usage)))
    }

    /** The old backup can be compared piece by piece, but there is no memory to copy it: a failed run, no crash. */
    @Test
    fun aBackupTooLargeToCopyIsAFailedRun() = runTest {
        put(backup(listOf("a", "b")))
        val before = folder.files.toMap()
        folder.tooLarge = true
        assertIs<AutoBackupResult.Failed>(run(backup(listOf("c"))))
        assertEquals(before, folder.files)
    }

    /** Counters change all the time: today's file is still recognized by its size, not by reading all of it. */
    @Test
    fun aCounterDoesNotMakeTheFileBeReadAgain() = runTest {
        val before = backup(listOf("a")).copy(usage = FullData.usage)
        val written = assertIs<AutoBackupResult.Written>(run(before))
        assertEquals(folder.files.getValue(todayFile).encodeToByteArray().size.toLong(), written.size)
        val now = auto.copy(lastAt = today, lastHash = written.hash, lastSize = written.size)
        folder.unreadable = todayFile
        assertEquals(AutoBackupResult.Unchanged, AutoBackup.run(folder, before.copy(usage = null), now))
    }

    @Test
    fun anUnreadableCurveIsAFailedRun() = runTest {
        val result = AutoBackup.run(folder, auto) { error("session-a.json is in use") }
        assertEquals("session-a.json is in use", assertIs<AutoBackupResult.Failed>(result).detail)
        assertTrue(folder.files.isEmpty())
    }

    @Test
    fun theUserIsToldOnceWhy() = runTest {
        val device = TestDevice(InMemoryTextStore(), backgroundScope).start()
        device.settings.update { it.copy(language = AppLanguage.English) }
        val outcome = AutoBackupOutcome(device.settings) { device.messages += it }
        repeat(3) { outcome.note(AutoBackupResult.LeftAlone(todayFile), today, force = false) }
        outcome.note(AutoBackupResult.Failed("offline"), today, force = false)
        outcome.note(AutoBackupResult.Failed("offline"), today, force = false)
        assertEquals("offline", device.settings.settings.value.autoBackup.lastError)
        outcome.note(AutoBackupResult.Written(todayFile, emptyList(), 7, size = 1, kept = keptToday), today, force = false)
        outcome.note(AutoBackupResult.Written(todayFile, emptyList(), 8, size = 2), today, force = false)
        outcome.note(AutoBackupResult.Refused(todayFile), today, force = false)
        outcome.note(AutoBackupResult.Refused(todayFile), today, force = false)
        val refused = En.autoBackupRefused(todayFile)
        assertEquals(refused, device.settings.settings.value.autoBackup.lastError)
        outcome.note(AutoBackupResult.Written(todayFile, emptyList(), 8, size = 2), today, force = false)
        val expected = listOf(AppMessage.AutoBackupLeftAlone(todayFile), AppMessage.AutoBackupFailed("offline"), AppMessage.AutoBackupKept(keptToday), AppMessage.AutoBackupFailed(refused))
        assertEquals<List<AppMessage>>(expected, device.messages)
        assertEquals(8, assertNotNull(device.settings.settings.value.autoBackup).lastHash)
        assertNull(device.settings.settings.value.autoBackup.lastError)
        // The folder answers again, but there is nothing new to write
        outcome.note(AutoBackupResult.Failed("offline"), today, force = false)
        outcome.note(AutoBackupResult.Unchanged, today, force = false)
        assertNull(device.settings.settings.value.autoBackup.lastError)
    }
}
