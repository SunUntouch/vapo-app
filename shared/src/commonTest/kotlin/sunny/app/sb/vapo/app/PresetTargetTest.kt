package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** A target chosen while the device is not connected yet: sent once, never over a newer one (inbox/vapo-app#156). */
class PresetTargetTest {
    /** 210 °C is chosen while the first attempt fails. */
    private fun TestScope.chosenBeforeConnecting(): SafetyRig {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.conn.failConnects = 1
        rig.controller.connect(rig.found)
        advanceTimeBy(500)
        rig.controller.setTarget(210.0)
        advanceTimeBy(100)
        assertEquals(210.0, rig.controller.presetTarget.value)
        return rig
    }

    private suspend fun TestScope.connectionDrops(rig: SafetyRig) {
        rig.sim.disconnect()
        advanceTimeBy(5_000)
        assertEquals(ConnectionState.Connected, rig.device.connectionState.value)
    }

    @Test
    fun itIsSentOnceTheConnectionStands() = runTest {
        val rig = chosenBeforeConnecting()
        advanceTimeBy(10_000)
        assertEquals(listOf(210.0), rig.conn.targets)
        assertNull(rig.controller.presetTarget.value)
        connectionDrops(rig)
        assertEquals(listOf(210.0), rig.conn.targets)
    }

    @Test
    fun aRefusedOneDoesNotComeBackOverANewerOne() = runTest {
        val rig = chosenBeforeConnecting()
        var refuse = 1
        rig.conn.refuses = { uuid, _ -> uuid == VolcanoProtocol.TARGET_TEMP && refuse-- > 0 }
        advanceTimeBy(10_000)
        assertNull(rig.controller.presetTarget.value)
        rig.controller.setTarget(170.0)
        advanceTimeBy(5_000)
        val before = rig.conn.targets.toList()
        connectionDrops(rig)
        assertEquals(before, rig.conn.targets, "nothing is sent after the connection loss")
        assertEquals(170.0, rig.device.state.value.targetTemp)
    }

    /** "Connected" is reported while the first reads still run; the preset is sent after them. */
    @Test
    fun aWorkflowStartedRightAfterConnectingKeepsItsOwnTemperature() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.conn.failConnects = 1
        rig.conn.readDelayMs = 100
        rig.controller.connect(rig.found)
        advanceTimeBy(500)
        rig.controller.setTarget(210.0)
        while (rig.device.connectionState.value != ConnectionState.Connected)
            advanceTimeBy(10)
        assertEquals(210.0, rig.controller.presetTarget.value, "not sent yet")
        rig.controller.startWorkflow(Workflow("w", "W", steps = listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.Wait(60))))
        advanceTimeBy(30_000)
        assertEquals(listOf(180.0), rig.conn.targets)
        assertNull(rig.controller.presetTarget.value)
    }
}
