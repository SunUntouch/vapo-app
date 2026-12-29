package sunny.app.sb.vapo.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.executionPlan
import sunny.app.sb.vapo.workflow.withBalloons

/** A start with n balloons counts as one run in the session statistics (#44). */
class BalloonRunCountTest {

    private val balloon = WorkflowStep.FillBalloon(profileId = "p", name = "Big", ms = 12_500)

    /**
     * The markers [SessionRecorder] takes while [w] runs: one whenever the step index changes
     * (every step is assumed to last long enough to be seen).
     */
    private fun markersOf(w: Workflow): List<SessionMarker> =
        w.executionPlan()
            .filterIndexed { p, planned -> p == 0 || w.executionPlan()[p - 1].index != planned.index }
            .mapIndexed { t, planned -> SessionMarker(t * 2, w.name, planned.index, planned.step) }

    private fun runs(vararg workflows: Workflow): Map<String, Int> =
        Session("x", "a", "Kitchen", DeviceModel.VolcanoHybrid, 0, 60_000, markers = workflows.flatMap { markersOf(it) })
            .stats().workflowRuns

    @Test
    fun balloonAsFirstStepCountsOneRun() {
        val w = Workflow(id = "w1", name = "Bags", steps = listOf(balloon, WorkflowStep.Wait(5)))
        for (n in listOf(2, 3, 5))
            assertEquals(mapOf("Bags" to 1), runs(assertNotNull(w.withBalloons(n, "Change"))))
    }

    @Test
    fun balloonInTheMiddleCountsOneRun() {
        val w = Workflow(id = "w1", name = "Bags", steps = listOf(WorkflowStep.SetTarget(180.0), balloon, WorkflowStep.Notify("done")))
        assertEquals(mapOf("Bags" to 1), runs(assertNotNull(w.withBalloons(4, "Change"))))
    }

    @Test
    fun twoStartsWithBalloonsCountTwoRuns() {
        val w = Workflow(id = "w1", name = "Bags", steps = listOf(balloon))
        val copy = assertNotNull(w.withBalloons(3, "Change"))
        assertEquals(mapOf("Bags" to 2), runs(copy, copy))
    }
}
