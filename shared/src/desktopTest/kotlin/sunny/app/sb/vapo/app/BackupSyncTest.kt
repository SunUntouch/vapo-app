package sunny.app.sb.vapo.app

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.withoutBalloon
import sunny.app.sb.vapo.storage.SyncCount
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository

/**
 * The history sync between phone and PC (inbox/vapo-app#128): two devices with their own repositories on a
 * scratch folder exchange backups ([Backup.syncInto]) in rounds, with one shared, hand-moved clock.
 */
class BackupSyncTest {

    private val root: File = Files.createTempDirectory("vapo-sync").toFile()

    /** The wall clock of both devices (ms), moved on by hand. */
    private var now = 1_766_100_000_000L

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    /** Plain files in the scratch folder, written on the calling thread (see BackupMergeTest). */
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

    /** The three repositories of one device. */
    private class Device(val settings: SettingsRepository, val workflows: WorkflowRepository, val sessions: SessionRepository)

    private suspend fun TestScope.device(dir: String): Device {
        val store = ScratchStore(File(root, dir))
        val device = Device(
            SettingsRepository(store, this),
            WorkflowRepository(store, this, defaults = { emptyList() }, clock = { now }),
            SessionRepository(store, this, clock = { now }),
        )
        device.settings.load()
        device.workflows.load()
        device.sessions.load()
        advanceUntilIdle()
        return device
    }

    /** The backup [device] would write now. */
    private suspend fun backupOf(device: Device): Backup = Backup.create(
        now,
        device.settings.settings.value,
        device.workflows.workflows.value,
        device.sessions,
        device.workflows.deleted.value,
        BackupSource.Phone,
    ).let { assertNotNull(Backup.parse(it.encode())) } // through JSON, like a file in the folder

    /** [to] reads the backup of [from]. */
    private suspend fun TestScope.sync(from: Device, to: Device, runningId: String? = null): SyncResult {
        val result = backupOf(from).syncInto(to.settings, to.workflows, to.sessions, runningId)
        advanceUntilIdle()
        now += 1_000
        return result
    }

    /** Both directions, [a] first. */
    private suspend fun TestScope.syncBoth(a: Device, b: Device) {
        sync(a, b)
        sync(b, a)
    }

    /** A finished session of one minute that started [minute] minutes into the day. */
    private fun session(id: String, minute: Int) = Session(
        id = id,
        address = "AA:BB",
        label = "Volcano",
        model = DeviceModel.VolcanoHybrid,
        startedAt = 1_766_000_000_000L + minute * 60_000L,
        endedAt = 1_766_000_000_000L + minute * 60_000L + 60_000L,
        samples = listOf(Sample(0, 170.0, 180.0, heater = true), Sample(60, 180.0, 180.0, heater = true)),
    )

    private fun Device.workflow(id: String) = assertNotNull(workflows.get(id))

    private fun Device.sessionIds() = sessions.summaries.value.map { it.id }.toSet()

    private fun Device.workflowIds() = workflows.workflows.value.map { it.id }.toSet()

    private fun Device.note(id: String) = sessions.summaries.value.first { it.id == id }.let { it.note to it.rating }

    /** What the user sees and the sync keeps alike on both devices: sessions with note and stars, workflows. */
    private fun Device.synced() = Pair(
        sessions.summaries.value.map { Triple(it.id, it.note, it.rating) },
        workflows.workflows.value.map { it.copy(runCount = 0, lastRunAt = null) }.sortedBy { it.id },
    )

    /** Two devices that already share session s1 and workflow w1. */
    private suspend fun TestScope.twoInSync(): Pair<Device, Device> {
        val phone = device("phone")
        val pc = device("pc")
        phone.sessions.save(session("s1", 1))
        phone.workflows.save(Workflow(id = "w1", name = "Hybrid"))
        advanceUntilIdle()
        now += 1_000
        syncBoth(phone, pc)
        return phone to pc
    }

    @Test
    fun aRoundTripMakesBothSidesEqualAndASecondRoundChangesNothing() = runTest {
        val phone = device("phone")
        val pc = device("pc")
        phone.sessions.save(session("s1", 1))
        phone.sessions.annotate("s1", "fruity", 4)
        phone.workflows.save(Workflow(id = "w-phone", name = "Phone"))
        pc.sessions.save(session("s2", 2))
        pc.sessions.annotate("s2", "strong", 2)
        pc.workflows.save(Workflow(id = "w-pc", name = "PC"))
        advanceUntilIdle()
        now += 1_000

        val first = sync(phone, pc)
        assertEquals(SyncCount(added = 1), first.sessions)
        assertEquals(SyncCount(added = 1), first.workflows)
        sync(pc, phone)

        assertEquals(setOf("s1", "s2"), phone.sessionIds())
        assertEquals(phone.synced(), pc.synced())
        assertEquals("fruity" to 4, pc.note("s1"))
        assertEquals("strong" to 2, phone.note("s2"))
        // The own order stays per device: new workflows come at the end
        assertEquals(listOf("w-phone", "w-pc"), phone.workflows.workflows.value.map { it.id })
        assertEquals(listOf("w-pc", "w-phone"), pc.workflows.workflows.value.map { it.id })
        // Another round in both directions changes nothing
        assertTrue(sync(phone, pc).isEmpty)
        assertTrue(sync(pc, phone).isEmpty)
    }

    @Test
    fun aNewerNoteOrStarWinsAndTheTimesTakenOverAreNotRaised() = runTest {
        val (phone, pc) = twoInSync()
        phone.sessions.annotate("s1", "old", 2)
        advanceUntilIdle()
        now += 5_000
        // The PC has seen the old one; without that both texts stay, see SyncConflictTest
        syncBoth(phone, pc)
        pc.sessions.annotate("s1", "new", 5)
        val changedAt = pc.sessions.summaries.value.single().changedAt
        advanceUntilIdle()

        assertEquals(SyncCount(changed = 1), sync(pc, phone).sessions)
        assertTrue(sync(phone, pc).isEmpty)
        assertEquals("new" to 5, phone.note("s1"))
        assertEquals("new" to 5, pc.note("s1"))
        assertEquals(changedAt, phone.sessions.summaries.value.single().changedAt)
    }

    @Test
    fun aNewerWorkflowWinsAndTheRunsAreMerged() = runTest {
        val (phone, pc) = twoInSync()
        phone.workflows.recordRun("w1")
        phone.workflows.recordRun("w1")
        now += 1_000
        pc.workflows.save(pc.workflow("w1").copy(name = "Renamed"))
        pc.workflows.recordRun("w1")
        val lastRun = now
        advanceUntilIdle()
        now += 1_000

        assertEquals(SyncCount(changed = 1), sync(pc, phone).workflows)
        sync(phone, pc)
        for (device in listOf(phone, pc))
        {
            val w = device.workflow("w1")
            assertEquals("Renamed", w.name)
            assertEquals(2, w.runCount)
            assertEquals(lastRun, w.lastRunAt)
        }
        assertTrue(sync(pc, phone).isEmpty)
    }

    @Test
    fun aRunAloneIsNoChangeOfTheWorkflow() = runTest {
        val (phone, pc) = twoInSync()
        val changedAt = phone.workflow("w1").changedAt
        phone.workflows.recordRun("w1")
        phone.workflows.swap("w1", "w1")
        advanceUntilIdle()
        assertEquals(changedAt, phone.workflow("w1").changedAt)
        assertEquals(SyncCount(changed = 1), sync(phone, pc).workflows) // only the counter moved
        assertEquals(1, pc.workflow("w1").runCount)
        assertEquals(changedAt, pc.workflow("w1").changedAt)
    }

    @Test
    fun deletedHereVanishesThereAndNeverComesBack() = runTest {
        val (phone, pc) = twoInSync()
        phone.sessions.delete("s1")
        phone.workflows.delete("w1")
        advanceUntilIdle()
        now += 1_000

        val result = sync(phone, pc)
        assertEquals(SyncCount(deleted = 1), result.sessions)
        assertEquals(SyncCount(deleted = 1), result.workflows)
        repeat(3) { syncBoth(pc, phone) }
        for (device in listOf(phone, pc))
        {
            assertEquals(emptySet(), device.sessionIds())
            assertEquals(emptySet(), device.workflowIds())
        }
        assertNull(pc.sessions.get("s1"))
        // Both keep the markers, the PC also after loading again
        assertEquals(listOf("s1"), device("pc").sessions.deleted.value.map { it.id })
        assertEquals(listOf("w1"), device("pc").workflows.deleted.value.map { it.id })
    }

    /** The sync ran between the deletion and the undo (inbox/vapo-app#147). */
    @Test
    fun anUndoneDeletionBringsTheSessionBackOnBothSides() = runTest {
        val (phone, pc) = twoInSync()
        phone.sessions.annotate("s1", "fruity", 4)
        now += 1_000
        phone.sessions.deleteUndoable("s1")
        advanceUntilIdle()
        sync(phone, pc)
        assertEquals(emptySet(), pc.sessionIds())
        phone.sessions.restore(phone.sessions.undoable.value.single())
        advanceUntilIdle()
        repeat(2) { syncBoth(pc, phone) }
        for (device in listOf(phone, pc))
        {
            assertEquals("fruity" to 4, device.note("s1"))
            assertNotNull(device.sessions.get("s1"), "with its curve")
            assertEquals(emptyList(), device.sessions.deleted.value)
        }
    }

    @Test
    fun aMarkerFromTheOtherSideIsKeptForAnEntryUnknownHere() = runTest {
        val phone = device("phone")
        val pc = device("pc")
        phone.sessions.save(session("s1", 1))
        advanceUntilIdle()
        now += 1_000
        phone.sessions.delete("s1")
        advanceUntilIdle()
        sync(phone, pc)
        assertEquals(listOf("s1"), pc.sessions.deleted.value.map { it.id })
    }

    @Test
    fun aChangeThereAfterTheDeletionWinsOnBothSides() = runTest {
        val (phone, pc) = twoInSync()
        phone.sessions.delete("s1")
        phone.workflows.delete("w1")
        advanceUntilIdle()
        now += 5_000
        // Before the PC saw the deletion it changed both
        pc.sessions.annotate("s1", "later", 3)
        pc.workflows.setFavorite("w1", true)
        advanceUntilIdle()
        now += 1_000

        syncBoth(phone, pc)
        syncBoth(phone, pc)
        for (device in listOf(phone, pc))
        {
            assertEquals(setOf("s1"), device.sessionIds())
            assertEquals("later" to 3, device.note("s1"))
            assertEquals(true, device.workflows.get("w1")?.favorite)
        }
        assertNotNull(phone.sessions.get("s1"), "the curve comes back with the session")
        assertEquals(emptyList(), phone.sessions.deleted.value)
        assertEquals(emptyList(), phone.workflows.deleted.value)
    }

    @Test
    fun anUndoneDeletionStaysOnBothSides() = runTest {
        val (phone, pc) = twoInSync()
        val removed = assertNotNull(phone.workflows.delete("w1"))
        advanceUntilIdle()
        now += 1_000
        // The marker reaches the PC before the undo
        sync(phone, pc)
        assertEquals(emptySet(), pc.workflowIds())
        phone.workflows.restore(removed)
        advanceUntilIdle()
        now += 1_000

        repeat(2) { syncBoth(pc, phone) }
        assertEquals(setOf("w1"), phone.workflowIds())
        assertEquals(setOf("w1"), pc.workflowIds())
        assertEquals(emptyList(), phone.workflows.deleted.value)
        assertEquals(emptyList(), pc.workflows.deleted.value)
    }

    @Test
    fun aSessionSavedAgainAfterItsDeletionComesBack() = runTest {
        val (phone, pc) = twoInSync()
        phone.sessions.delete("s1")
        advanceUntilIdle()
        now += 1_000
        sync(phone, pc)
        // The same session is stored again on the phone (e.g. the running one is saved once more)
        phone.sessions.save(session("s1", 1))
        advanceUntilIdle()
        now += 1_000
        repeat(2) { syncBoth(pc, phone) }
        assertEquals(setOf("s1"), phone.sessionIds())
        assertEquals(setOf("s1"), pc.sessionIds())
    }

    @Test
    fun anEmptyDamagedOrFreshDeviceDeletesNothing() = runTest {
        val (phone, _) = twoInSync()
        phone.sessions.annotate("s1", "keep", 1)
        advanceUntilIdle()
        // Freshly installed
        sync(device("fresh"), phone)
        // Damaged files: set aside, the device starts empty and without markers
        File(root, "damaged").mkdirs()
        File(root, "damaged/${SessionRepository.INDEX}").writeText("{ broken")
        File(root, "damaged/${WorkflowRepository.FILE}").writeText("{ broken")
        sync(device("damaged"), phone)
        // A backup without anything in it
        Backup().syncInto(phone.settings, phone.workflows, phone.sessions)
        advanceUntilIdle()

        assertEquals(setOf("s1"), phone.sessionIds())
        assertEquals(setOf("w1"), phone.workflowIds())
        assertEquals("keep" to 1, phone.note("s1"))
    }

    @Test
    fun aHalfSessionWithANoteIsCompletedWithoutLosingTheNote() = runTest {
        val phone = device("phone")
        val pc = device("pc")
        val half = session("s1", 1)
        val full = half.copy(endedAt = half.endedAt + 60_000L, samples = half.samples + Sample(120, 185.0, 185.0, heater = true))
        // The PC got only the first part and noted something on it
        Backup(sessions = listOf(half.summary()), curves = listOf(half)).syncInto(pc.settings, pc.workflows, pc.sessions)
        advanceUntilIdle()
        pc.sessions.annotate("s1", "half note", 4)
        phone.sessions.save(full)
        advanceUntilIdle()
        now += 1_000

        assertEquals(SyncCount(changed = 1), sync(phone, pc).sessions)
        sync(pc, phone)
        for (device in listOf(phone, pc))
        {
            val sum = device.sessions.summaries.value.single()
            assertEquals(full.endedAt, sum.endedAt)
            assertEquals("half note", sum.note)
            assertEquals(4, sum.rating)
        }
        assertEquals(full, pc.sessions.get("s1"))
        assertTrue(sync(phone, pc).isEmpty)
    }

    @Test
    fun theRunningSessionIsNeverDeleted() = runTest {
        val (phone, pc) = twoInSync()
        pc.sessions.delete("s1")
        advanceUntilIdle()
        now += 1_000
        // s1 is (in this test) still being recorded on the phone
        assertEquals(SyncCount(), sync(pc, phone, runningId = "s1").sessions)
        assertEquals(setOf("s1"), phone.sessionIds())
    }

    @Test
    fun aMarkerOlderThanTheEndOfTheSessionDeletesNothing() = runTest {
        val phone = device("phone")
        val pc = device("pc")
        pc.sessions.save(session("s1", 1))
        pc.sessions.delete("s1")
        advanceUntilIdle()
        // The phone recorded the same session to a later end than the deletion
        val marker = pc.sessions.deleted.value.single().at
        phone.sessions.save(session("s1", 1).copy(endedAt = marker + 60_000))
        advanceUntilIdle()
        sync(pc, phone)
        assertEquals(setOf("s1"), phone.sessionIds())
    }

    @Test
    fun settingsAndSafetyLimitsStayPerDeviceAndDeletedBalloonsStayGone() = runTest {
        val (phone, pc) = twoInSync()
        phone.settings.updateUncounted {
            it.copy(
                pumpBurstSec = 7,
                safety = it.safety.copy(maxTargetOn = true, heatWarnOn = true),
                balloons = listOf(BalloonProfile(id = "b-phone", name = "Big"), BalloonProfile(id = "b-gone", name = "Old")),
            )
        }
        pc.settings.updateUncounted {
            it.copy(pumpBurstSec = 2, balloons = listOf(BalloonProfile(id = "b-gone", name = "Old"), BalloonProfile(id = "b-pc", name = "Small")))
        }
        advanceUntilIdle()
        phone.settings.updateUncounted { it.withoutBalloon("b-gone", now) }
        advanceUntilIdle()
        val phoneBefore = phone.settings.settings.value
        val pcBefore = pc.settings.settings.value

        repeat(2) { syncBoth(phone, pc) }
        val phoneAfter = phone.settings.settings.value
        val pcAfter = pc.settings.settings.value
        // Missing balloons are added (workflows point to them), the one deleted on the phone does not come back
        assertEquals(listOf("b-phone", "b-pc"), phoneAfter.balloons.map { it.id })
        assertEquals(listOf("b-gone", "b-pc", "b-phone"), pcAfter.balloons.map { it.id })
        // Everything else stays as it was on each device
        assertEquals(phoneBefore.copy(balloons = phoneAfter.balloons), phoneAfter)
        assertEquals(pcBefore.copy(balloons = pcAfter.balloons), pcAfter)
        assertEquals(AppSettings().safety, pcAfter.safety)
    }

    @Test
    fun theTourCleanUpAndARestoreLeaveNoMarker() = runTest {
        val phone = device("phone")
        phone.workflows.save(Workflow(id = "tour", name = "Tour"))
        phone.sessions.save(session("s1", 1))
        advanceUntilIdle()
        phone.workflows.delete("tour", mark = false)
        phone.workflows.replaceAll(emptyList())
        phone.sessions.replaceAll(emptyList(), emptyList())
        advanceUntilIdle()
        assertEquals(emptyList(), phone.workflows.deleted.value)
        assertEquals(emptyList(), phone.sessions.deleted.value)
    }

    @Test
    fun mergingStillBringsBackWhatWasDeletedAndClearsTheMarker() = runTest {
        val (phone, pc) = twoInSync()
        phone.sessions.delete("s1")
        phone.workflows.delete("w1")
        advanceUntilIdle()
        now += 1_000
        // "Merge" on the phone with the PC's backup: deliberately brings both back
        val merged = backupOf(pc).mergeInto(phone.settings, phone.workflows, phone.sessions)
        advanceUntilIdle()
        assertEquals(MergeResult(sessions = 1, workflows = 1, balloons = 0), merged)
        assertEquals(emptyList(), phone.sessions.deleted.value)
        assertEquals(emptyList(), phone.workflows.deleted.value)
        now += 1_000
        syncBoth(phone, pc)
        assertEquals(setOf("s1"), pc.sessionIds())
        assertEquals(setOf("w1"), pc.workflowIds())
    }

    @Test
    fun aBalloonDeletedHereComesBackOnlyByMerging() {
        val current = AppSettings(deletedBalloons = listOf(Tombstone("b1", 5)))
        val backup = Backup(settings = AppSettings(balloons = listOf(BalloonProfile(id = "b1", name = "Big"))))
        assertEquals(current, backup.balloonsSyncedInto(current))
        val merged = backup.balloonsMergedInto(current)
        assertEquals(listOf("b1"), merged.balloons.map { it.id })
        assertEquals(emptyList(), merged.deletedBalloons)
    }
}
