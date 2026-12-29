package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionMarker
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.workflow.WorkflowStep

/** Data preparation of the chart (smoothing, gaps, target steps) and the session statistics. */
class TempChartDataTest {

    private val samples = listOf(
        Sample(0, 20.0, 180.0, heater = true),
        Sample(2, 30.0, 180.0, heater = true),
        Sample(4, 60.0, 185.0, heater = true),
        Sample(6, null, 185.0, heater = true),
        Sample(8, 80.0, 190.0, heater = true, pump = true),
        Sample(10, 90.0, 190.0),
    )

    @Test
    fun targetStepsAndCurrentRuns() {
        assertEquals(listOf(0 to 180.0, 4 to 185.0, 8 to 190.0), targetChanges(samples))
        // An unknown value splits the line
        assertEquals(listOf(3, 2), currentRuns(samples).map { it.size })
    }

    @Test
    fun movingAverageKeepsTheEnds() {
        val run = listOf(0 to 10.0, 2 to 20.0, 4 to 60.0, 6 to 20.0, 8 to 10.0)
        val smooth = movingAverage(run)
        assertEquals(10.0, smooth.first().second)
        assertEquals(10.0, smooth.last().second)
        assertEquals(24.0, smooth[2].second) // (10+20+60+20+10)/5
    }

    @Test
    fun statsPerTargetAndWorkflowRuns() {
        val step = WorkflowStep.Wait(5)
        val session = Session(
            "x", "a", "Kitchen", DeviceModel.VolcanoHybrid, 0, 10_000, samples,
            listOf(SessionMarker(0, "Stairs", 0, step), SessionMarker(4, "Stairs", 1, step), SessionMarker(8, "Stairs", 0, step)),
        )
        val st = session.stats()
        assertEquals(mapOf("180" to 4, "185" to 4, "190" to 2), st.targetSeconds)
        assertEquals(mapOf("Stairs" to 2), st.workflowRuns)
        assertEquals(10, st.heatingSec)
        assertEquals(1, st.pumpPhases)
    }

    @Test
    fun repeatBackToFirstStepCountsOneRun() {
        val step = WorkflowStep.Wait(5)
        // Pump, Wait, Repeat(2, 2): steps 0 and 1 run three times, only the first entry starts the run
        val markers = listOf(
            SessionMarker(0, "Loop", 0, step, runStart = true),
            SessionMarker(2, "Loop", 1, step, runStart = false),
            SessionMarker(4, "Loop", 0, step, runStart = false),
            SessionMarker(6, "Loop", 1, step, runStart = false),
            SessionMarker(8, "Loop", 0, step, runStart = false),
        )
        val session = Session("x", "a", "Kitchen", DeviceModel.VolcanoHybrid, 0, 10_000, samples, markers)
        assertEquals(mapOf("Loop" to 1), session.stats().workflowRuns)
    }

    @Test
    fun twoRealStartsCountTwoRuns() {
        val step = WorkflowStep.Wait(5)
        val markers = listOf(
            SessionMarker(0, "Loop", 0, step, runStart = true),
            SessionMarker(2, "Loop", 1, step, runStart = false),
            SessionMarker(4, "Loop", 0, step, runStart = false),
            SessionMarker(6, "Loop", 0, step, runStart = true),
            SessionMarker(8, "Loop", 1, step, runStart = false),
        )
        val session = Session("x", "a", "Kitchen", DeviceModel.VolcanoHybrid, 0, 10_000, samples, markers)
        assertEquals(mapOf("Loop" to 2), session.stats().workflowRuns)
    }
}
