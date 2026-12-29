package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.testing.FakeVaporizer

/** Repeat steps, "wait for tap" and pausing a running workflow. */
class WorkflowFlowControlTest {

    @Test
    fun repeatUnrollsTheStepsBefore() {
        val w = Workflow(
            name = "x",
            steps = listOf(
                WorkflowStep.Wait(1),
                WorkflowStep.Pump(2),
                WorkflowStep.Wait(3),
                WorkflowStep.Repeat(steps = 2, times = 2),
                WorkflowStep.Notify("done"),
            ),
        )
        assertEquals(listOf(0, 1, 2, 1, 2, 1, 2, 4), w.executionPlan().map { it.index })
        assertEquals(3, w.pumpCount)
        assertEquals(1 + 3 * (2 + 3), w.fixedDurationSec)
        // A repeat of a repeat repeats the repetitions too
        val nested = Workflow(name = "n", steps = listOf(WorkflowStep.Wait(1), WorkflowStep.Repeat(1, 1), WorkflowStep.Repeat(2, 1)))
        assertEquals(4, nested.executionPlan().size)
    }

    @Test
    fun waitForTapHoldsUntilContinue() = runTest {
        val device = FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        val w = Workflow(name = "w", heaterOffAtEnd = false, steps = listOf(WorkflowStep.WaitForTap("Balloon"), WorkflowStep.Heater(true)))
        runner.start(w, device)
        runCurrent()
        advanceTimeBy(60_000)
        val st = assertIs<RunState.Running>(runner.state.value)
        assertTrue(st.waitingForTap)
        assertFalse(device.state.value.heaterOn)
        runner.continueTap()
        runCurrent()
        assertIs<RunState.Finished>(runner.state.value)
        assertTrue(device.state.value.heaterOn)
    }

    @Test
    fun pauseStopsTimeAndPump() = runTest {
        val device = FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        val w = Workflow(name = "p", heaterOffAtEnd = false, steps = listOf(WorkflowStep.Pump(10)))
        runner.start(w, device)
        runCurrent()
        advanceTimeBy(3_500)
        assertTrue(device.state.value.pumpOn)
        runner.pause()
        advanceTimeBy(1_000) // the next tick notices the pause
        assertFalse(device.state.value.pumpOn)
        assertTrue(assertIs<RunState.Running>(runner.state.value).paused)
        advanceTimeBy(60_000) // time stands still
        assertIs<RunState.Running>(runner.state.value)
        runner.resume()
        runCurrent()
        assertTrue(device.state.value.pumpOn)
        advanceTimeBy(7_000)
        assertIs<RunState.Finished>(runner.state.value)
        assertFalse(device.state.value.pumpOn)
    }
}
