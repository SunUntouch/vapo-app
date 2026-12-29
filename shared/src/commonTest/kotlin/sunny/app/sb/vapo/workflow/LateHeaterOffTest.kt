package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.testing.FakeVaporizer

/**
 * A workflow with "heater off at the end" that loses the connection switches the heater off on the
 * next connection, unless a new workflow or the user took over meanwhile (inbox/vapo-app#98, since
 * inbox/vapo-app#134 through [OwedOff]).
 */
class LateHeaterOffTest {

    private val heatAndWait = Workflow(
        name = "Test",
        steps = listOf(WorkflowStep.SetTarget(180.0, waitUntilReached = false), WorkflowStep.Wait(60)),
        heaterOffAtEnd = true,
    )

    private class Rig(scope: TestScope) {
        val device = FakeVaporizer()
        val log = mutableListOf<String>()
        val owed = OwedOff(clock = { scope.testScheduler.currentTime }, log = { log += it })
        val runner = WorkflowRunner(scope, clock = { scope.testScheduler.currentTime }, owedOff = owed)

        init {
            scope.backgroundScope.launch { owed.follow(MutableStateFlow(device)) }
        }

        val heaterOwed get() = owed.isOwed(device.address, SwitchPart.Heater)
    }

    /** Starts [workflow], lets it heat and then drops the connection mid-run. */
    private fun TestScope.runAndDisconnect(rig: Rig, workflow: Workflow = heatAndWait) {
        rig.runner.start(workflow, rig.device)
        runCurrent()
        assertTrue(rig.device.heating)
        rig.device.conn.value = ConnectionState.Disconnected
        runCurrent()
        assertIs<RunState.Failed>(rig.runner.state.value)
    }

    private fun Rig.reconnect() {
        device.connections.value++
        device.conn.value = ConnectionState.Connected
    }

    @Test
    fun aFailedSwitchOffAtTheEndIsRepeatedWhileConnected() = runTest {
        val rig = Rig(this)
        rig.runner.start(heatAndWait, rig.device)
        runCurrent()

        // Still "connected", but the switch-off at the end gets lost
        rig.device.failHeaterWrites = true
        rig.runner.cancel()
        runCurrent()
        assertTrue(rig.device.heating)
        assertTrue(rig.heaterOwed)
        advanceTimeBy(5_000)
        assertTrue(rig.heaterOwed, "not given up after some failures")

        rig.device.failHeaterWrites = false
        advanceTimeBy(3_000)
        assertFalse(rig.device.heating)
        assertFalse(rig.heaterOwed)
    }

    @Test
    fun reconnectSwitchesTheHeaterOffAndLogsIt() = runTest {
        val rig = Rig(this)
        runAndDisconnect(rig)
        advanceTimeBy(60_000)
        // Not connected: nothing could be sent, the wish is remembered
        assertFalse("heater false" in rig.device.commands)
        assertTrue(rig.heaterOwed)

        rig.reconnect()
        advanceTimeBy(1_000)
        assertFalse(rig.device.heating)
        assertFalse(rig.heaterOwed)
        assertEquals(listOf(OwedOff.LATE_HEATER_OFF), rig.log)

        // Only once: nothing more is sent, also not on a further connection
        val sent = rig.device.commands.size
        rig.device.conn.value = ConnectionState.Disconnected
        runCurrent()
        rig.reconnect()
        advanceTimeBy(60_000)
        assertEquals(sent, rig.device.commands.size)
    }

    @Test
    fun newWorkflowThatHeatsDropsTheLateSwitchOff() = runTest {
        val rig = Rig(this)
        runAndDisconnect(rig)
        // Connected again, but the late switch-off does not get through before the user starts a new workflow
        rig.device.failOff = IllegalStateException("busy")
        rig.reconnect()
        runCurrent()
        assertTrue(rig.heaterOwed)
        rig.runner.start(heatAndWait.copy(heaterOffAtEnd = false), rig.device)
        runCurrent()
        rig.device.failOff = null
        val before = rig.device.commands.size
        advanceTimeBy(30_000)
        assertFalse("heater false" in rig.device.commands.drop(before))
        assertFalse(rig.heaterOwed)
        assertTrue(rig.device.heating)
        rig.runner.cancel()
        runCurrent()
    }

    /** The "off" of the replaced run is out, but the device has not reported it: the state still says "on". */
    @Test
    fun aWorkflowThatReplacesAnotherHeatsEvenIfTheOldStateSaysOn() = runTest {
        val rig = Rig(this)
        rig.runner.start(heatAndWait, rig.device)
        runCurrent()
        rig.device.notifies = false
        rig.runner.start(heatAndWait.copy(heaterOffAtEnd = false), rig.device)
        advanceTimeBy(5_000)
        assertTrue("heater false" in rig.device.commands)
        assertTrue(rig.device.heating)
        rig.runner.cancel()
        runCurrent()
    }

    /** The late switch-off went out right with the connection; the workflow started after it heats undisturbed. */
    @Test
    fun aWorkflowStartedAfterTheLateSwitchOffIsNotSwitchedOff() = runTest {
        val rig = Rig(this)
        runAndDisconnect(rig)
        rig.reconnect()
        runCurrent()
        assertFalse(rig.device.heating)
        val before = rig.device.commands.size
        rig.runner.start(heatAndWait.copy(heaterOffAtEnd = false), rig.device)
        advanceTimeBy(30_000)
        assertFalse("heater false" in rig.device.commands.drop(before))
        assertTrue(rig.device.heating)
        rig.runner.cancel()
        runCurrent()
    }

    @Test
    fun userHeaterCommandDropsTheLateSwitchOff() = runTest {
        val rig = Rig(this)
        runAndDisconnect(rig)
        rig.reconnect()
        // The user heats themselves before the switch-off is out (the controller says so before every "heater on")
        assertNotNull(rig.owed.takeOver(rig.device, SwitchPart.Heater))
        advanceTimeBy(30_000)
        assertFalse("heater false" in rig.device.commands)
        assertTrue(rig.device.heating)
    }

    @Test
    fun workflowWithoutHeaterOffLeavesNothingOpen() = runTest {
        val rig = Rig(this)
        runAndDisconnect(rig, heatAndWait.copy(heaterOffAtEnd = false))
        assertFalse(rig.heaterOwed)
        rig.reconnect()
        advanceTimeBy(30_000)
        assertTrue(rig.device.heating)
    }

    @Test
    fun connectedEndSwitchesOffAtOnceAndLeavesNothingOpen() = runTest {
        val rig = Rig(this)
        rig.runner.start(heatAndWait, rig.device)
        runCurrent()
        rig.runner.cancel()
        runCurrent()
        assertEquals("heater false", rig.device.commands.last())
        assertFalse(rig.heaterOwed)
    }
}
