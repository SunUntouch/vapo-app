package sunny.app.sb.vapo.app

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which time a balloon measurement gives when something else switches the pump meanwhile. */
class BalloonMeasureTest {
    private val SafetyRig.volcano get() = sim as SimulatedVolcano

    private fun TestScope.volcano() = SafetyRig(this, DeviceModel.VolcanoHybrid, { SafetySettings() }, HoseSettings()).also { it.connect() }

    private val pumping = Workflow(id = "pump", name = "Pump", steps = listOf(WorkflowStep.Pump(60)), heaterOffAtEnd = false)

    /** A measurement is the time the pump ran, whoever switches it (inbox/vapo-app#145). */
    @Test
    fun aMeasurementStandsStillWhileThePumpIsOff() = runTest {
        val rig = volcano()
        rig.conn.pumpOnDelayMs = 1_000
        rig.controller.startBalloonMeasure()
        advanceTimeBy(6_050)
        // The button on the device
        rig.sim.write(VolcanoProtocol.PUMP_OFF, byteArrayOf(0), true)
        advanceTimeBy(30_000)
        assertTrue(assertNotNull(rig.controller.balloonMeasureMs.value) in 6_000L..6_200L, "${rig.controller.balloonMeasureMs.value}")
        rig.sim.write(VolcanoProtocol.PUMP_ON, byteArrayOf(0), true)
        advanceTimeBy(4_000)
        val measured = assertNotNull(rig.controller.finishBalloonMeasure())
        assertTrue(measured in 10_000L..10_300L, "$measured")
        advanceTimeBy(1_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    /** The pump belongs to the workflow then: the measurement must neither stop it nor take its time for a balloon. */
    @Test
    fun aWorkflowThatPumpsEndsTheMeasurement() = runTest {
        val rig = volcano()
        rig.controller.startBalloonMeasure()
        advanceTimeBy(3_000)
        rig.controller.startWorkflow(pumping)
        advanceTimeBy(3_000)
        assertNull(rig.controller.balloonMeasureMs.value)
        assertNull(rig.controller.finishBalloonMeasure())
        advanceTimeBy(50_000)
        assertTrue(rig.volcano.pumpOn)
        advanceTimeBy(10_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }
}
