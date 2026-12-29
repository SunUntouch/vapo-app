package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.testing.safetyRig

/** Mistakes in running and sharing workflows that no other test would notice (mutation probe, inbox/vapo-app#172). */
class WorkflowGapsTest {
    /**
     * The device ignores 220 °C and stays at 180 °C, the next step wants 180 °C: the check of the first step still sees the old
     * value and must not write 220 °C again.
     */
    @Test
    fun theCheckOfAReplacedTargetWritesNothing() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.connect()
        rig.controller.setTarget(180.0)
        advanceTimeBy(1_000)
        rig.conn.dropTargetWrites = 1
        val steps = listOf(220.0, 180.0).map { WorkflowStep.SetTarget(it, waitUntilReached = false) }
        rig.controller.startWorkflow(Workflow(name = "Down", steps = steps + WorkflowStep.Wait(60)))
        advanceTimeBy(10_000)
        assertEquals(listOf(180.0, 220.0, 180.0), rig.conn.targets)
        assertEquals(180.0, rig.device.state.value.targetTemp)
        rig.controller.disconnect()
    }

    /** Counted and planned with the same upper limit: a file with a million repeats passes the count of steps as well. */
    @Test
    fun moreRepeatsThanAllowedAreCutInThePlanToo() {
        val workflow = Workflow(name = "Again", steps = listOf(WorkflowStep.Pump(10), WorkflowStep.Repeat(1, 1_000)))
        assertTrue(!workflow.hasTooManySteps)
        assertEquals(1 + MAX_REPEATS, workflow.executionPlan().size)
    }

    /** "Heater off at the end" is what makes a shared workflow safe to leave alone; it must arrive as it was sent. */
    @Test
    fun sharingKeepsWhetherTheHeaterGoesOffAtTheEnd() {
        for (off in listOf(true, false)) {
            val shared = listOf(Workflow(name = "Shared", steps = listOf(WorkflowStep.SetTarget(180.0)), heaterOffAtEnd = off))
            for (text in listOf(WorkflowExchange.toFile(shared), WorkflowExchange.toCompact(shared)))
                assertEquals(off, WorkflowExchange.parse(text)?.single()?.heaterOffAtEnd, text)
        }
    }
}
