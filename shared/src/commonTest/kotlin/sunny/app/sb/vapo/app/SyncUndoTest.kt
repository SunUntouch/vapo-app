package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.testing.FaultyTextStore
import sunny.app.sb.vapo.testing.SyncedPair
import sunny.app.sb.vapo.testing.SyncedPair.Companion.clockErrors
import sunny.app.sb.vapo.testing.SyncedPair.Companion.sessionOf
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository

/** Undoing the deletion of a session while the sync runs, whatever the clocks say (inbox/vapo-app#141, #147). */
class SyncUndoTest {

    /** Runs [test] for every wrong clock, with the phone and with the PC deleting. Both have the session "s" with a note. */
    private fun withEveryClock(test: suspend TestScope.(SyncedPair, deleting: SyncedPair.Peer, other: SyncedPair.Peer, case: String) -> Unit) = runTest {
        for (error in clockErrors)
            for (phoneDeletes in listOf(true, false))
            {
                val pair = SyncedPair(backgroundScope)
                pair.phone.clockError = error
                pair.start().withSession()
                pair.phone.sessions.annotate("s", "fruity", 4)
                pair.settle()
                val (deleting, other) = if (phoneDeletes) pair.phone to pair.pc else pair.pc to pair.phone
                test(pair, deleting, other, "clock error $error, ${deleting.source} deletes")
            }
    }

    private fun SyncedPair.Peer.undo() = sessions.restore(sessions.undoable.value.single())

    private suspend fun assertBoth(pair: SyncedPair, note: String, rating: Int, case: String) {
        assertEquals(pair.phone.content, pair.pc.content, case)
        for (device in pair.both)
        {
            assertEquals(note to rating, device.session("s").let { it.note to it.rating }, case)
            assertNotNull(device.sessions.get("s"), "$case: with its curve")
            assertEquals(emptyList(), device.sessions.deleted.value, case)
        }
    }

    @Test
    fun anUndoAfterTheDeletionTravelledBringsTheSessionBackOnBoth() = withEveryClock { pair, deleting, _, case ->
        deleting.sessions.deleteUndoable("s")
        pair.settle()
        for (device in pair.both)
            assertEquals(emptySet(), device.sessionIds, case)
        deleting.undo()
        pair.settle()
        assertBoth(pair, "fruity", 4, case)
        // It is an ordinary session again
        pair.pc.sessions.annotate("s", "tidy", 2)
        pair.settle()
        assertBoth(pair, "tidy", 2, case)
    }

    @Test
    fun anUndoDoesNotBeatWhatWasChangedOnTheOtherDevice() {
        for (syncBeforeUndo in listOf(true, false))
            withEveryClock { pair, deleting, other, case ->
                deleting.sessions.deleteUndoable("s")
                pair.now += 1_000
                other.sessions.annotate("s", "written there", 0)
                pair.now += 1_000
                if (syncBeforeUndo)
                    pair.settle()
                deleting.undo()
                pair.settle()
                assertBoth(pair, "written there", 0, "$case, sync before undo $syncBeforeUndo")
            }
    }

    /** What the deleting device had written is in no backup of the other one: only the undo still has it. */
    @Test
    fun anUndoBringsBackItsNoteBesideTheOneOfTheOtherDevice() {
        for (syncBeforeUndo in listOf(true, false))
            withEveryClock { pair, deleting, other, case ->
                deleting.sessions.annotate("s", "mine", 5)
                other.sessions.annotate("s", "theirs", 4)
                pair.now += 1_000
                deleting.sessions.deleteUndoable("s")
                if (syncBeforeUndo)
                    pair.settle()
                deleting.undo()
                pair.settle()
                assertEquals(pair.phone.content, pair.pc.content, case)
                assertEquals(setOf("mine", "theirs"), pair.pc.session("s").note.lines().toSet(), "$case, sync before undo $syncBeforeUndo")
                assertEquals(5, pair.pc.session("s").rating, case)
            }
    }

    /** Changed and deleted here, changed there as well: the sync brings the other version back before the undo (inbox/vapo-app#152). */
    @Test
    fun anUndoBringsBackTheChangesOfAWorkflowThatIsBackAlready() = runTest {
        for (error in clockErrors)
            for (phoneDeletes in listOf(true, false))
            {
                val pair = SyncedPair(backgroundScope)
                pair.phone.clockError = error
                pair.start().withWorkflow("Old")
                val (deleting, other) = if (phoneDeletes) pair.phone to pair.pc else pair.pc to pair.phone
                val case = "clock error $error, ${deleting.source} deletes"
                deleting.edit("w", "Mine")
                other.edit("w", "Theirs")
                assertTrue(deleting.workflows.deleteUndoable("w"), case)
                pair.now += 1_000
                pair.settle()
                assertEquals(listOf("Theirs"), deleting.names, case)

                deleting.workflows.restore(deleting.workflows.undoable.value.single(), " (copy)")
                pair.settle()
                assertEquals(pair.phone.content, pair.pc.content, case)
                assertEquals(1, deleting.names.count { it.startsWith("Mine") }, "$case: ${deleting.names}")
                assertEquals(1, deleting.names.count { it.startsWith("Theirs") }, "$case: ${deleting.names}")
                assertEquals(emptyList(), deleting.workflows.undoable.value, case)
            }
    }

    /** Versions of an older app do not say what they were made from: rather a copy too many than a lost change. */
    @Test
    fun anUndoKeepsBothWhenNobodyKnowsWhichWasMadeFromWhich() = runTest {
        val repo = WorkflowRepository(FaultyTextStore(), backgroundScope, defaults = { emptyList() }, clock = { 5_000_000 }).apply { load() }
        repo.save(Workflow(id = "w", name = "Mine"))
        val removed = assertNotNull(repo.delete("w"))
        repo.syncIn(listOf(Workflow(id = "w", name = "Theirs", changedAt = 9_000_000)), emptyList())
        assertEquals(listOf("Theirs"), repo.workflows.value.map { it.name })
        repo.restore(removed, " (copy)")
        assertEquals(listOf("Theirs", "Mine (copy)"), repo.workflows.value.map { it.name })
    }

    /** What came back was made from the deleted version or is the same: nothing to keep. */
    @Test
    fun anUndoMakesNoSuperfluousCopy() = runTest {
        val pair = SyncedPair(backgroundScope).start().withWorkflow("Old")
        val removed = assertNotNull(pair.pc.workflows.delete("w"))
        pair.now += 1_000
        pair.phone.edit("w", "New")
        pair.settle()
        assertEquals(listOf("New"), pair.pc.names)
        pair.pc.workflows.restore(removed)
        assertEquals(listOf("New"), pair.pc.names)
        pair.pc.workflows.restore(pair.pc.workflow("w").copy(favorite = true))
        assertEquals(listOf("New"), pair.pc.names)
    }

    /** The other device keeps fewer curves, so the session came back from there without one. */
    @Test
    fun anUndoBringsBackTheCurveOfASessionThatIsBackAlready() = runTest {
        val repo = SessionRepository(FaultyTextStore(), backgroundScope, clock = { 5_000_000 }).apply { load() }
        val session = sessionOf("s", 1_000_000, 600)
        repo.save(session)
        val there = repo.summaries.value.single()
        repo.deleteUndoable("s")
        repo.syncIn(listOf(there.copy(note = "later", hasCurve = false).changedFrom(there, 6_000_000)), emptyList(), emptyList())
        assertEquals(false, repo.summaries.value.single().hasCurve)
        repo.restore(repo.undoable.value.single())
        assertEquals("later", repo.summaries.value.single().note)
        assertTrue(repo.summaries.value.single().hasCurve)
        assertEquals(session, repo.get("s"))
    }
}
