package sunny.app.sb.vapo.app

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import sunny.app.sb.vapo.history.heatIndex
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * Merging a backup into this device instead of replacing it (inbox/vapo-app#122), against the real
 * repositories on a scratch folder: what is missing comes in, what exists (same id) stays local.
 */
class BackupMergeTest {

    private val root: File = Files.createTempDirectory("vapo-merge").toFile()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    /**
     * Plain files in the scratch folder, written on the calling thread: the app's FileTextStore moves
     * to Dispatchers.IO, which the test scheduler's advanceUntilIdle does not wait for.
     */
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

    /** The three repositories of one device, stored in [dir] below the scratch folder. */
    private class Device(val settings: SettingsRepository, val workflows: WorkflowRepository, val sessions: SessionRepository)

    private suspend fun TestScope.device(dir: String = "device"): Device {
        val store = ScratchStore(File(root, dir))
        val device = Device(
            SettingsRepository(store, this),
            WorkflowRepository(store, this, defaults = { emptyList() }),
            SessionRepository(store, this),
        )
        device.settings.load()
        device.workflows.load()
        device.sessions.load()
        advanceUntilIdle()
        return device
    }

    /** A finished session of one minute that started [minute] minutes into the day, heating all the time. */
    private fun session(id: String, minute: Int, label: String = "Volcano") = Session(
        id = id,
        address = "AA:BB",
        label = label,
        model = DeviceModel.VolcanoHybrid,
        startedAt = 1_766_000_000_000L + minute * 60_000L,
        endedAt = 1_766_000_000_000L + minute * 60_000L + 60_000L,
        samples = listOf(Sample(0, 170.0, 180.0, heater = true), Sample(60, 180.0, 180.0, heater = true)),
    )

    @Test
    fun disjointSetsAreAllKept() = runTest {
        val here = device()
        here.sessions.save(session("local", 1))
        here.workflows.save(Workflow(id = "w-local", name = "Local"))
        here.settings.updateUncounted { it.copy(balloons = listOf(BalloonProfile(id = "b-local", name = "Small"))) }
        advanceUntilIdle()

        val foreign = session("phone", 2)
        val backup = Backup(
            settings = AppSettings(balloons = listOf(BalloonProfile(id = "b-phone", name = "Big"))),
            workflows = listOf(Workflow(id = "w-phone", name = "Phone")),
            sessions = listOf(foreign.summary()),
            curves = listOf(foreign),
        )
        val added = backup.mergeInto(here.settings, here.workflows, here.sessions)
        advanceUntilIdle()

        assertEquals(MergeResult(sessions = 1, workflows = 1, balloons = 1), added)
        assertEquals(listOf("phone", "local"), here.sessions.summaries.value.map { it.id })
        assertEquals(listOf("w-local", "w-phone"), here.workflows.workflows.value.map { it.id })
        assertEquals(listOf("b-local", "b-phone"), here.settings.settings.value.balloons.map { it.id })
        assertEquals(foreign, here.sessions.get("phone"))
    }

    @Test
    fun theSameIdKeepsTheLocalVersion() = runTest {
        val here = device()
        here.sessions.save(session("s1", 1, label = "Here"))
        here.sessions.annotate("s1", "local note", 4)
        here.workflows.save(Workflow(id = "w1", name = "Local name"))
        here.settings.updateUncounted { it.copy(pumpBurstSec = 3, balloons = listOf(BalloonProfile(id = "b1", name = "Local"))) }
        advanceUntilIdle()
        val localCurve = here.sessions.get("s1")

        val other = session("s1", 1, label = "There")
        val backup = Backup(
            settings = AppSettings(pumpBurstSec = 9, balloons = listOf(BalloonProfile(id = "b1", name = "Other"))),
            workflows = listOf(Workflow(id = "w1", name = "Other name")),
            sessions = listOf(other.summary().copy(note = "other note")),
            curves = listOf(other),
        )
        val added = backup.mergeInto(here.settings, here.workflows, here.sessions)
        advanceUntilIdle()

        assertEquals(MergeResult(0, 0, 0), added)
        val sum = here.sessions.summaries.value.single()
        assertEquals("Here", sum.label)
        assertEquals("local note", sum.note)
        assertEquals(localCurve, here.sessions.get("s1"))
        assertEquals("Local name", here.workflows.workflows.value.single().name)
        assertEquals("Local", here.settings.settings.value.balloons.single().name)
        // All other settings stay those of this device
        assertEquals(3, here.settings.settings.value.pumpBurstSec)
    }

    /** [first] as it looked in full: one minute longer, with a third sample. */
    private fun longer(first: Session) =
        first.copy(endedAt = first.endedAt + 60_000L, samples = first.samples + Sample(120, 185.0, 185.0, heater = true))

    @Test
    fun aHalfSessionIsCompletedByALaterBackup() = runTest {
        val here = device()
        val half = session("s1", 1)
        val full = longer(half)
        // The first backup was made while the session was still running
        Backup(sessions = listOf(half.summary()), curves = listOf(half)).mergeInto(here.settings, here.workflows, here.sessions)
        here.sessions.annotate("s1", "local note", 0)
        advanceUntilIdle()

        val later = Backup(sessions = listOf(full.summary().copy(note = "other note", rating = 5)), curves = listOf(full))
        assertEquals(1, later.mergeInto(here.settings, here.workflows, here.sessions).sessions)
        advanceUntilIdle()

        // After loading again: the full figures and curve, the own note, the missing rating from the backup
        val reloaded = device().sessions
        val sum = reloaded.summaries.value.single()
        assertEquals(full.endedAt, sum.endedAt)
        assertEquals(full.summary().stats, sum.stats)
        assertEquals("local note", sum.note)
        assertEquals(5, sum.rating)
        assertEquals(full, reloaded.get("s1"))
        // The same backup again changes nothing
        assertEquals(0, later.mergeInto(here.settings, here.workflows, here.sessions).sessions)
    }

    @Test
    fun aShorterVersionInTheBackupNeverReplacesTheFullSession() = runTest {
        val here = device()
        val half = session("s1", 1)
        val full = longer(half)
        here.sessions.save(full)
        advanceUntilIdle()

        val added = Backup(sessions = listOf(half.summary()), curves = listOf(half)).mergeInto(here.settings, here.workflows, here.sessions)
        advanceUntilIdle()

        assertEquals(0, added.sessions)
        assertEquals(full.endedAt, here.sessions.summaries.value.single().endedAt)
        assertEquals(full, here.sessions.get("s1"))
    }

    /** The beginning of a curve is more than none: it stays and is marked, on both ways a longer version comes in (inbox/vapo-app#152). */
    @Test
    fun aSessionCompletedWithoutCurveKeepsItsHalfCurve() = runTest {
        for (bySync in listOf(false, true))
        {
            val here = device()
            val half = session("s1", 1)
            here.sessions.save(half)
            advanceUntilIdle()

            val whole = longer(half)
            if (bySync)
                here.sessions.syncIn(listOf(whole.summary().copy(hasCurve = false)), emptyList(), emptyList())
            else
                Backup(sessions = listOf(whole.summary())).mergeInto(here.settings, here.workflows, here.sessions)
            advanceUntilIdle()

            val completed = here.sessions.summaries.value.single()
            assertEquals(whole.endedAt to whole.stats(), completed.endedAt to completed.stats, "the figures of the whole session")
            assertEquals(true to half.endedAt, completed.hasCurve to completed.curveUntil, "with the mark how far the curve goes")
            assertEquals(half, here.sessions.get("s1"))

            // The whole curve still replaces it
            here.sessions.syncIn(listOf(whole.summary()), listOf(whole), emptyList())
            advanceUntilIdle()
            assertEquals(true to null, here.sessions.summaries.value.single().let { it.hasCurve to it.curveUntil })
            assertEquals(whole, here.sessions.get("s1"))
        }
    }

    @Test
    fun anIdTwiceInTheBackupIsAddedOnce() = runTest {
        val here = device()
        val first = session("dup", 1, label = "First")
        val second = session("dup", 1, label = "Second")
        val backup = Backup(
            settings = AppSettings(balloons = listOf(BalloonProfile(id = "b", name = "A"), BalloonProfile(id = "b", name = "B"))),
            workflows = listOf(Workflow(id = "w", name = "A"), Workflow(id = "w", name = "B")),
            sessions = listOf(first.summary(), second.summary()),
            curves = listOf(first, second),
        )
        val added = backup.mergeInto(here.settings, here.workflows, here.sessions)
        advanceUntilIdle()

        assertEquals(MergeResult(1, 1, 1), added)
        assertEquals("First", here.sessions.summaries.value.single().label)
        assertEquals("First", here.sessions.get("dup")?.label)
        assertEquals("A", here.workflows.workflows.value.single().name)
        assertEquals("A", here.settings.settings.value.balloons.single().name)
    }

    @Test
    fun anEmptyBackupChangesNothing() = runTest {
        val here = device()
        here.sessions.save(session("s1", 1))
        here.workflows.save(Workflow(id = "w1", name = "Local"))
        advanceUntilIdle()

        val added = Backup().mergeInto(here.settings, here.workflows, here.sessions)
        advanceUntilIdle()

        assertEquals(MergeResult(0, 0, 0), added)
        assertEquals(listOf("s1"), here.sessions.summaries.value.map { it.id })
        assertEquals(listOf("w1"), here.workflows.workflows.value.map { it.id })
        assertNotNull(here.sessions.get("s1"))
    }

    @Test
    fun aSessionWithoutItsCurveComesInWithoutCurve() = runTest {
        val here = device()
        val lost = session("no-curve", 1)
        val orphan = session("orphan", 2)
        // The summary claims a curve the backup does not hold; a curve without summary is ignored
        val backup = Backup(sessions = listOf(lost.summary()), curves = listOf(orphan))
        val added = backup.mergeInto(here.settings, here.workflows, here.sessions)
        advanceUntilIdle()

        assertEquals(1, added.sessions)
        val sum = here.sessions.summaries.value.single()
        assertEquals("no-curve", sum.id)
        assertFalse(sum.hasCurve)
        // Its key figures came along all the same
        assertEquals(lost.summary().stats, sum.stats)
        assertNull(here.sessions.get("no-curve"))
        assertNull(here.sessions.get("orphan"))
    }

    @Test
    fun aMergedWorkflowFindsItsMergedBalloon() = runTest {
        val here = device()
        val balloon = BalloonProfile(id = "b-phone", name = "Big", measurementsMs = listOf(10_000L))
        val step = WorkflowStep.FillBalloon(profileId = "b-phone", name = "Big", ms = balloon.stopMs)
        val backup = Backup(settings = AppSettings(balloons = listOf(balloon)), workflows = listOf(Workflow(id = "w", name = "Fill", steps = listOf(step))))
        backup.mergeInto(here.settings, here.workflows, here.sessions)
        advanceUntilIdle()

        val merged = here.workflows.workflows.value.single().steps.single() as WorkflowStep.FillBalloon
        assertEquals("b-phone", merged.profileId)
        assertTrue(here.settings.settings.value.balloons.any { it.id == merged.profileId })
    }

    @Test
    fun aMergedWorkflowTakesTheOwnBalloonOfTheSameName() = runTest {
        val here = device()
        val own = BalloonProfile(id = "b-own", name = "Big", measurementsMs = listOf(8_000L))
        here.settings.updateUncounted { it.copy(balloons = listOf(own)) }
        advanceUntilIdle()
        // The backup's workflow points at a balloon the backup does not hold
        val step = WorkflowStep.FillBalloon(profileId = "b-gone", name = "Big", ms = 5_000L)
        val backup = Backup(workflows = listOf(Workflow(id = "w", name = "Fill", steps = listOf(step))))
        backup.mergeInto(here.settings, here.workflows, here.sessions)
        advanceUntilIdle()

        val merged = here.workflows.workflows.value.single().steps.single() as WorkflowStep.FillBalloon
        assertEquals("b-own", merged.profileId)
        assertEquals(own.stopMs, merged.ms)
    }

    @Test
    fun theIndexAndKeyFiguresAreRightAfterAMerge() = runTest {
        val here = device()
        val local = listOf(session("a", 1), session("c", 30))
        local.forEach { here.sessions.save(it) }
        advanceUntilIdle()
        val foreign = listOf(session("b", 10), session("d", 50))
        val backup = Backup(sessions = foreign.map { it.summary() }, curves = foreign)
        backup.mergeInto(here.settings, here.workflows, here.sessions)
        advanceUntilIdle()

        // Newest first, and the same after reading the stored index again
        val expectedOrder = listOf("d", "c", "b", "a")
        assertEquals(expectedOrder, here.sessions.summaries.value.map { it.id })
        val reloaded = device()
        assertEquals(expectedOrder, reloaded.sessions.summaries.value.map { it.id })
        foreign.forEach { assertEquals(it, reloaded.sessions.get(it.id)) }
        // The day figures count all four sessions
        val heat = reloaded.sessions.summaries.value.heatIndex()
        val day = heat.days.single()
        assertEquals(4 * 60, heat.day(day))
        assertEquals((local + foreign).sumOf { it.summary().stats.heatingSec }, heat.day(day))
    }

    @Test
    fun theCurveLimitStillHoldsAfterAMerge() = runTest {
        val store = ScratchStore(File(root, "limited"))
        val repo = SessionRepository(store, this, keepCurves = { SessionRepository.MIN_KEEP_CURVES })
        repo.load()
        val foreign = (1..SessionRepository.MIN_KEEP_CURVES + 2).map { session("s$it", it) }
        repo.mergeIn(foreign.map { it.summary() }, foreign)
        advanceUntilIdle()

        val list = repo.summaries.value
        assertEquals(SessionRepository.MIN_KEEP_CURVES, list.count { it.hasCurve })
        // The two oldest lost their curve file
        assertNull(repo.get("s1"))
        assertNull(repo.get("s2"))
        assertNotNull(repo.get("s3"))
    }

    @Test
    fun replaceStillReplacesEverything() = runTest {
        val here = device()
        here.sessions.save(session("local", 1))
        here.workflows.save(Workflow(id = "w-local", name = "Local"))
        advanceUntilIdle()

        val foreign = session("phone", 2)
        val backup = Backup(
            settings = AppSettings(pumpBurstSec = 9),
            workflows = listOf(Workflow(id = "w-phone", name = "Phone")),
            sessions = listOf(foreign.summary()),
            curves = listOf(foreign),
        )
        here.settings.updateUncounted { backup.restoredOver(it) }
        here.workflows.replaceAll(backup.workflows)
        here.sessions.replaceAll(backup.sessions, backup.curves)
        advanceUntilIdle()

        assertEquals(listOf("phone"), here.sessions.summaries.value.map { it.id })
        assertNull(here.sessions.get("local"))
        assertEquals(listOf("w-phone"), here.workflows.workflows.value.map { it.id })
        assertEquals(9, here.settings.settings.value.pumpBurstSec)
    }
}
