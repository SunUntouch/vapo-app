package sunny.app.sb.vapo.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.testing.FaultyTextStore

/** Deleting a session with undo, and reading curves that are not on the disk yet or cannot be read (inbox/vapo-app#147). */
class SessionDeletionTest {
    private var now = 1_000_000L

    private fun session(id: String, start: Long, seconds: Int = 60) = Session(
        id, "addr", "Volcano", DeviceModel.VolcanoHybrid, start, start + seconds * 1000L,
        samples = listOf(Sample(0, 150.0, 180.0, heater = true), Sample(seconds, 180.0, 180.0)),
    )

    private suspend fun TestScope.repo(store: FaultyTextStore): SessionRepository =
        SessionRepository(store, backgroundScope, clock = { now }).apply { load() }

    /** Sessions a (rated, with a note) and b on [store]. */
    private suspend fun TestScope.twoSessions(store: FaultyTextStore): SessionRepository {
        val repo = repo(store)
        repo.save(session("a", 1_000))
        repo.save(session("b", 100_000))
        repo.annotate("a", "fruity", 4)
        runCurrent()
        now += 1_000
        return repo
    }

    @Test
    fun undoBringsBackEverything() = runTest {
        val store = FaultyTextStore()
        val repo = twoSessions(store)
        val before = repo.summaries.value
        val curve = assertNotNull(repo.get("a"))
        repo.deleteUndoable("a")
        runCurrent()
        assertEquals(listOf("b"), repo.summaries.value.map { it.id })
        assertEquals(listOf("a"), repo.deleted.value.map { it.id })
        assertTrue("session-a.json" !in store.files)

        repo.restore(repo.undoable.value.single())
        runCurrent()
        val again = repo(store)
        fun SessionSummary.withoutTimes() = copy(changedAt = 0, noteAt = null, ratingAt = null, replaced = emptyList())
        assertEquals(before.map { it.withoutTimes() }, again.summaries.value.map { it.withoutTimes() })
        val times = listOf(before, again.summaries.value).map { list -> list.map { it.noteVersion to it.ratingVersion } }
        assertEquals(times[0], times[1], "note and rating are not new, or they beat what the other device wrote")
        assertTrue(again.summaries.value.last().changedAt > now, "newer than the deletion, or the other device deletes it again")
        assertEquals(emptyList(), again.deleted.value)
        assertEquals(curve, again.get("a"))
        assertEquals(emptyList(), repo.undoable.value)
    }

    @Test
    fun twoDeletionsInARowEachUndoTheirOwnSession() = runTest {
        val repo = twoSessions(FaultyTextStore())
        repo.deleteUndoable("a")
        repo.deleteUndoable("b")
        val (first, second) = repo.undoable.value
        repo.restore(first)
        assertEquals(listOf("a"), repo.summaries.value.map { it.id })
        repo.forget(second)
        assertEquals(emptyList(), repo.undoable.value)
        assertEquals(listOf("b"), repo.deleted.value.map { it.id })
    }

    /** The app ends before the undo: the deletion was already stored, nothing half deleted is left. */
    @Test
    fun withoutUndoTheSessionStaysDeleted() = runTest {
        val store = FaultyTextStore()
        twoSessions(store).deleteUndoable("a")
        runCurrent()
        val again = repo(store)
        assertEquals(listOf("b"), again.summaries.value.map { it.id })
        assertEquals(listOf("a"), again.deleted.value.map { it.id })
        assertEquals(setOf("sessions.json", "session-b.json"), store.files.keys)
    }

    @Test
    fun anUndoDoesNotOverwriteASessionThatIsBackAlready() = runTest {
        val repo = twoSessions(FaultyTextStore())
        repo.deleteUndoable("a")
        repo.save(session("a", 1_000, seconds = 300))
        repo.restore(repo.undoable.value.single())
        assertEquals(300, repo.summaries.value.last().stats.durationSec)
        runCurrent()
        assertEquals(300, repo.get("a")?.durationSec)
    }

    /** At the limit: a session saved within the undo time takes the free place, so the undo pushes the oldest curve out. */
    @Test
    fun anUndoAtTheCurveLimitLeavesNoOrphanedFile() = runTest {
        val store = FaultyTextStore()
        val repo = SessionRepository(store, backgroundScope, clock = { now }, keepCurves = { 20 }).apply { load() }
        repeat(20) { repo.save(session("s$it", (it + 1) * 100_000L)) }
        repo.deleteUndoable("s10")
        repo.save(session("new", 9_000_000))
        repo.restore(repo.undoable.value.single())
        runCurrent()
        val curves = repo.summaries.value.filter { it.hasCurve }.map { "session-${it.id}.json" }
        assertEquals(20, curves.size)
        assertEquals(curves.toSet(), store.files.keys - "sessions.json")
    }

    /** Without its curve the session could not come back as it was, so it is not deleted. */
    @Test
    fun aCurveThatCannotBeReadIsNotDeleted() = runTest {
        val store = FaultyTextStore()
        val repo = twoSessions(store)
        store.failingReads = FaultyTextStore.ALWAYS
        assertFailsWith<Exception> { repo.deleteUndoable("a") }
        assertEquals(2, repo.summaries.value.size)
        assertEquals(emptyList(), repo.undoable.value)
        assertNull(repo.getOrNull("a"), "a page says so instead of crashing")
    }

    /** The page of a session that just ended reads its curve while it is still being saved. */
    @Test
    fun aCurveThatIsStillBeingSavedIsReadInItsNewestVersion() = runTest {
        val store = FaultyTextStore()
        val repo = twoSessions(store)
        repo.save(session("b", 100_000, seconds = 120))
        assertEquals(120, repo.get("b")?.durationSec)
        repo.delete("b")
        assertNull(repo.get("b"))
        assertTrue("session-b.json" in store.files, "nothing of this was written yet")
    }

    @Test
    fun countsTheCurvesALimitWouldDelete() = runTest {
        val repo = repo(FaultyTextStore())
        repeat(25) { repo.save(session("s$it", it * 100_000L)) }
        assertEquals(5, repo.curvesBeyond(20))
        assertEquals(5, repo.curvesBeyond(0), "never fewer than the lowest limit")
        assertEquals(0, repo.curvesBeyond(40))
        assertEquals(25, repo.summaries.value.count { it.hasCurve })
    }
}
