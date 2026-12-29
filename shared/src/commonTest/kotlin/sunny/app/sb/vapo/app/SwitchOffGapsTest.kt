package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** Ways to switch off, or not to switch on, whose loss no other test would notice (mutation probe, inbox/vapo-app#172). */
class SwitchOffGapsTest {
    private val SafetyRig.volcano get() = sim as SimulatedVolcano

    private fun TestScope.volcano(pumpLimitMs: Long? = null) =
        SafetyRig(this, DeviceModel.VolcanoHybrid, { SafetySettings() }, HoseSettings(), pumpLimitMs).also { it.connect() }

    /** Asleep for 10 minutes: the switch-off that fell into that time follows right after waking up. */
    @Test
    fun heaterOffInMinutesIsNotLateAfterThePhoneSlept() = runTest {
        val rig = volcano()
        rig.controller.setHeaterOn(true)
        advanceTimeBy(1_000)
        val run = Workflow(name = "Wait", steps = listOf(WorkflowStep.Wait(5)), heaterOffAtEnd = false)
        rig.controller.startThenHeaterOff(run, minutes = 5)
        advanceTimeBy(20_000)
        assertNotNull(rig.controller.heaterOffInSec.value)
        rig.sleptMs = 10 * 60_000L
        advanceTimeBy(2_000)
        assertFalse(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    /** The same for the balloon limit: the time asleep counts, or the balloon would be filled far beyond its end. */
    @Test
    fun theBalloonLimitIsNotLateAfterThePhoneSlept() = runTest {
        val rig = volcano(pumpLimitMs = 30_000)
        rig.controller.setPumpManual(true)
        advanceTimeBy(5_000)
        assertTrue(rig.volcano.pumpOn)
        rig.sleptMs = 60_000
        advanceTimeBy(2_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    /** Stopped right after "on" went out, the state still says "off": the planned switch-off must not take that for the end. */
    @Test
    fun aRunStoppedBeforeTheHeaterIsReportedStillEndsInHeaterOff() = runTest {
        val rig = volcano()
        rig.conn.reportDelayMs = 300
        val run = Workflow(name = "Heat", steps = listOf(WorkflowStep.Heater(true), WorkflowStep.Wait(60)), heaterOffAtEnd = false)
        rig.controller.startThenHeaterOff(run, minutes = 1)
        advanceTimeBy(100)
        assertTrue(rig.heats)
        assertFalse(rig.device.state.value.heaterOn)
        rig.controller.workflowRunner.cancel()
        advanceTimeBy(55_000)
        assertTrue(rig.heats)
        advanceTimeBy(10_000)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    /** The balloon limit waits a moment whether the pump goes on again; a refused tap in that moment must not end it. */
    @Test
    fun aRefusedPumpOnLeavesTheBalloonLimitRunning() = runTest {
        val rig = volcano(pumpLimitMs = 30_000)
        rig.controller.setPumpManual(true)
        advanceTimeBy(5_000)
        rig.sim.write(VolcanoProtocol.PUMP_OFF, VolcanoProtocol.TRIGGER, true)
        advanceTimeBy(1_000)
        rig.sim.disconnect()
        advanceTimeBy(100)
        rig.controller.setPumpManual(true)
        assertEquals(AppMessage.NoDevice, rig.controller.message.value)
        advanceTimeBy(2_000)
        rig.sim.write(VolcanoProtocol.PUMP_ON, VolcanoProtocol.TRIGGER, true)
        advanceTimeBy(15_000)
        assertTrue(rig.volcano.pumpOn)
        advanceTimeBy(10_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    /** Off and on again at the device within a moment: the balloon is still the same, and still gets full. */
    @Test
    fun aShortOffAtTheDeviceLeavesTheBalloonLimitRunning() = runTest {
        val rig = volcano(pumpLimitMs = 30_000)
        rig.controller.setPumpManual(true)
        advanceTimeBy(5_000)
        rig.sim.write(VolcanoProtocol.PUMP_OFF, VolcanoProtocol.TRIGGER, true)
        advanceTimeBy(2_000)
        rig.sim.write(VolcanoProtocol.PUMP_ON, VolcanoProtocol.TRIGGER, true)
        advanceTimeBy(20_000)
        assertTrue(rig.volcano.pumpOn)
        advanceTimeBy(5_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    /** "Keep on while connected" must not feed a heater that has to go off: then the device's own switch-off is the last help. */
    @Test
    fun aHeaterThatHasToGoOffIsNotKeptOn() = runTest {
        val rig = SafetyRig(this, DeviceModel.VolcanoHybrid, { SafetySettings() }, HoseSettings(), keepAlive = true)
        rig.connect()
        val extensions = { rig.conn.writes.count { it.first == VolcanoProtocol.AUTO_OFF_TIME } }
        rig.controller.setHeaterOn(true)
        advanceTimeBy(1_000)
        rig.conn.inject(VolcanoProtocol.AUTO_OFF_REMAINING, VolcanoProtocol.encodeU16(100))
        advanceTimeBy(1_000)
        assertEquals(1, extensions(), "kept on so far")
        rig.conn.inject(VolcanoProtocol.AUTO_OFF_REMAINING, VolcanoProtocol.encodeU16(1_800))
        rig.conn.loseOffWrites = 1_000
        rig.controller.setHeaterOn(false)
        advanceTimeBy(20_000)
        assertTrue(rig.heats)
        rig.conn.inject(VolcanoProtocol.AUTO_OFF_REMAINING, VolcanoProtocol.encodeU16(60))
        advanceTimeBy(20_000)
        assertEquals(1, extensions())
        rig.conn.loseOffWrites = 0
        rig.controller.disconnect()
    }

    /** No workflow runs: "stop" means the pump somebody switched on by hand. */
    @Test
    fun stopByVoiceEndsAPumpSwitchedOnByHand() = runTest {
        val rig = volcano()
        rig.controller.setPumpManual(true)
        advanceTimeBy(1_000)
        assertTrue(rig.volcano.pumpOn)
        rig.controller.runVoice("Stopp", emptyList(), TempUnit.Celsius)
        advanceTimeBy(1_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    /** From a widget or shortcut: said at once, and no device is connected for a workflow that cannot run. */
    @Test
    fun aWorkflowThatCannotRunConnectsNothingFromOutside() = runTest {
        val unknown = Workflow(id = "new", name = "New", steps = listOf(WorkflowStep.Unknown(JsonObject(mapOf("type" to JsonPrimitive("fanStop"))))))
        val long = Workflow(id = "long", name = "Long", steps = List(101) { WorkflowStep.Wait(1) } + WorkflowStep.Repeat(101, 50))
        val messages = mapOf(unknown to AppMessage.WorkflowNotUnderstood("New"), long to AppMessage.WorkflowTooLong("Long"))
        for ((workflow, message) in messages) {
            val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
            val settings = AppSettings(knownDevices = listOf(KnownDevice(rig.found.address, "Volcano", DeviceModel.VolcanoHybrid)))
            val starts = OutsideStarts(rig.controller, backgroundScope, { settings }, { workflow }, clock = { testScheduler.currentTime })
            assertFalse(starts.start(workflow.id, madeFor = rig.found.address))
            assertEquals(message, rig.controller.message.value)
            assertNull(rig.controller.activeDevice.value)
        }
    }

    /** Refused before anything runs: the page says "no device" and shows no failed run. */
    @Test
    fun aWorkflowDoesNotStartWhileTheConnectionIsGone() = runTest {
        val rig = volcano()
        rig.conn.failConnects = 1_000
        rig.sim.disconnect()
        advanceTimeBy(1_000)
        rig.controller.startWorkflow(Workflow(name = "Heat", steps = listOf(WorkflowStep.SetTarget(180.0))))
        advanceTimeBy(1_000)
        assertEquals(AppMessage.NoDevice, rig.controller.message.value)
        assertEquals<RunState>(RunState.Idle, rig.controller.workflowRunner.state.value)
        rig.conn.failConnects = 0
        advanceTimeBy(30_000)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }
}
