package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sunny.app.sb.vapo.device.DeviceModel

/** Sharing workflows: the exchange format, personal state left out, new ids on import. */
class WorkflowExchangeTest {
    private val w = Workflow(
        id = "abc",
        name = "Stairs",
        model = DeviceModel.VolcanoHybrid,
        steps = listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.Pump(30), WorkflowStep.Repeat(1, 2), WorkflowStep.WaitForTap("Balloon")),
        favorite = true,
        lock = WorkflowLock.Full,
        runCount = 7,
        lastRunAt = 123L,
    )

    @Test
    fun roundTripsWithoutPersonalState() {
        for (text in listOf(WorkflowExchange.toFile(listOf(w)), WorkflowExchange.toCompact(listOf(w)))) {
            val back = assertNotNull(WorkflowExchange.parse(text)).single()
            assertEquals(w.steps, back.steps)
            assertEquals(w.name, back.name)
            assertEquals(w.model, back.model)
            assertNotEquals("abc", back.id)
            assertEquals(false, back.favorite)
            assertEquals(WorkflowLock.None, back.lock)
            assertEquals(0, back.runCount)
        }
        // The compact form is clearly shorter and has no personal fields
        val compact = WorkflowExchange.toCompact(listOf(w))
        assertTrue(compact.length < WorkflowExchange.toFile(listOf(w)).length)
        assertTrue("runCount" !in compact && "favorite" !in compact)
    }

    /** Nobody else needs to know when a workflow was edited (inbox/vapo-app#141). */
    @Test
    fun theTimesOfTheChangesStayHere() {
        val edited = w.copy(changedAt = 1_766_404_800_002, contentAt = 1_766_404_800_000, replaced = listOf(1_766_404_700_000))
        for (text in listOf(WorkflowExchange.toFile(listOf(edited)), WorkflowExchange.toCompact(listOf(edited))))
            assertFalse("17664" in text, text)
        // Nor does a single one from the app's own file bring them along
        val single = sunny.app.sb.vapo.storage.VapoJson.encodeToString(Workflow.serializer(), edited)
        val read = assertNotNull(WorkflowExchange.parse(single)).single()
        assertEquals(0, read.changedAt)
        assertEquals(emptyList(), read.replaced)
    }

    @Test
    fun acceptsSingleWorkflowsAndRejectsJunk() {
        val single = sunny.app.sb.vapo.storage.VapoJson.encodeToString(Workflow.serializer(), w)
        assertEquals(1, WorkflowExchange.parse(single)?.size)
        assertNull(WorkflowExchange.parse("hello"))
        assertNull(WorkflowExchange.parse("""{"format":"vapo-workflows","workflows":[]}"""))
        assertEquals("Stairs.vapo.json", WorkflowExchange.fileName(listOf(w)))
    }
}
