package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * The heat watch of the safety limits (inbox/vapo-app#11) in the situations around a workflow and a
 * lost connection (inbox/vapo-app#93): warning after 10 minutes without operation, switch-off 2
 * minutes later. The switch-off is checked on the bytes written to the simulated Volcano.
 */
class SafetyWatchPathsTest {

    private val watch = SafetySettings(heatWarnOn = true, heatWarnMin = 10, heatOffAfterWarn = true, heatOffGraceMin = 2)

    private class Watched(val rig: SafetyRig, val events: MutableList<SafetyEvent>) {
        val heaterOffWrites get() = rig.conn.writes.count { it.first == VolcanoProtocol.HEATER_OFF }
    }

    private fun TestScope.watched(): Watched {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { watch }
        val events = mutableListOf<SafetyEvent>()
        backgroundScope.launch { rig.controller.safety.events.toList(events) }
        rig.connect()
        return Watched(rig, events)
    }

    /** Warning [WARN_MS] after the last operation, switch-off [GRACE_MS] later, checked on the bytes. */
    private fun TestScope.assertWarnsThenSwitchesOff(w: Watched) {
        val safety = w.rig.controller.safety
        advanceTimeBy(WARN_MS - 5_000)
        assertNull(safety.warning.value, "too early")
        advanceTimeBy(7_000)
        assertNotNull(safety.warning.value, "warned")
        assertEquals(0, w.heaterOffWrites)
        advanceTimeBy(GRACE_MS)
        assertEquals(1, w.heaterOffWrites, "switched off: ${w.rig.conn.commands}")
        assertFalse(w.rig.device.state.value.heaterOn)
        assertTrue(w.events.any { it is SafetyEvent.HeaterOff })
    }

    private fun assertEndedBySafety(w: Watched) {
        val run = assertIs<RunState.Failed>(w.rig.controller.workflowRunner.state.value)
        assertEquals(RunFailure.SafetyOff, run.reason)
    }

    private fun longWorkflow(vararg steps: WorkflowStep) =
        Workflow(name = "long", steps = listOf(WorkflowStep.SetTarget(180.0, waitUntilReached = false), *steps), heaterOffAtEnd = false)

    @Test
    fun warnsAndSwitchesOffDuringALongWorkflowStep() = runTest {
        val w = watched()
        w.rig.controller.startWorkflow(longWorkflow(WorkflowStep.Wait(60 * 60)))
        advanceTimeBy(1_000)
        assertTrue(w.rig.device.state.value.heaterOn)
        // The step start is the last operation; a step that lasts longer than the warning time does not count
        assertWarnsThenSwitchesOff(w)
        assertEndedBySafety(w)
        w.rig.controller.disconnect()
    }

    @Test
    fun warnsAndSwitchesOffWhileAWorkflowIsPaused() = runTest {
        val w = watched()
        w.rig.controller.startWorkflow(longWorkflow(WorkflowStep.Wait(60 * 60)))
        advanceTimeBy(5 * 60_000L)
        // Pausing is an operation: the time starts anew
        w.rig.controller.workflowRunner.pause()
        advanceTimeBy(1)
        assertWarnsThenSwitchesOff(w)
        w.rig.controller.disconnect()
    }

    @Test
    fun warnsAndSwitchesOffWhileWaitingForContinue() = runTest {
        val w = watched()
        w.rig.controller.startWorkflow(longWorkflow(WorkflowStep.WaitForTap("balloon"), WorkflowStep.SetTarget(190.0, waitUntilReached = false)))
        advanceTimeBy(1_000)
        assertTrue((w.rig.controller.workflowRunner.state.value as RunState.Running).waitingForTap)
        assertWarnsThenSwitchesOff(w)

        // The workflow is over: "continue" (e.g. from an old notification) does not heat again
        assertEndedBySafety(w)
        w.rig.controller.workflowRunner.continueTap()
        advanceTimeBy(3_000)
        assertFalse(w.rig.heats)
        w.rig.controller.disconnect()
    }

    @Test
    fun warnsAndSwitchesOffAfterACancelledWorkflow() = runTest {
        val w = watched()
        w.rig.controller.startWorkflow(longWorkflow(WorkflowStep.Wait(60 * 60)))
        advanceTimeBy(1_000)
        w.rig.controller.workflowRunner.cancel()
        advanceTimeBy(1_000)
        assertTrue(w.rig.device.state.value.heaterOn, "heaterOffAtEnd = false: the heater stays on")
        // Whether the cancel counts or the step start 2 s before: the warning falls in the same window
        assertWarnsThenSwitchesOff(w)
        w.rig.controller.disconnect()
    }

    @Test
    fun aReconnectDoesNotStartTheTimeAnew() = runTest {
        val w = watched()
        w.rig.controller.setHeaterOn(true)
        advanceTimeBy(5 * 60_000L)
        // The link drops; the connection loop connects again on its own
        w.rig.sim.disconnect()
        advanceTimeBy(30_000)
        assertEquals(ConnectionState.Connected, w.rig.device.connectionState.value)
        assertTrue(w.rig.device.state.value.heaterOn)
        // The values arriving after the reconnect are no operation: the warning comes 10 minutes after
        // switching on, not 10 minutes after the reconnect
        advanceTimeBy(WARN_MS - 5 * 60_000L - 30_000 - 5_000)
        assertNull(w.rig.controller.safety.warning.value, "too early")
        advanceTimeBy(7_000)
        assertNotNull(w.rig.controller.safety.warning.value)
        w.rig.controller.disconnect()
    }

    @Test
    fun aWarningOpenAtALinkDropComesBackAfterTheReconnect() = runTest {
        val w = watched()
        w.rig.controller.setHeaterOn(true)
        advanceTimeBy(WARN_MS + 2_000)
        assertNotNull(w.rig.controller.safety.warning.value)

        w.rig.sim.disconnect()
        advanceTimeBy(1)
        // Nothing heats that the app can see: the warning is withdrawn
        assertNull(w.rig.controller.safety.warning.value)
        assertEquals(SafetyEvent.Cleared, w.events.last())

        advanceTimeBy(30_000)
        assertEquals(ConnectionState.Connected, w.rig.device.connectionState.value)
        assertNotNull(w.rig.controller.safety.warning.value, "warned again right after the reconnect")
        // The switch-off still follows at warning time + grace, counted from the last operation
        advanceTimeBy(GRACE_MS)
        assertEquals(1, w.heaterOffWrites, w.rig.conn.commands.toString())
        w.rig.controller.disconnect()
    }

    private companion object {
        const val WARN_MS = 10 * 60_000L
        const val GRACE_MS = 2 * 60_000L
    }
}
