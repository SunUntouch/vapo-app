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
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.TimedTarget
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * "Heater off N minutes after the workflow" (inbox/vapo-app#134, B3): it belongs to one run, and the
 * switch-off is not lost with the connection. Checked on what the simulated Volcano really does.
 */
class HeaterOffLaterTest {

    private val SafetyRig.volcano get() = sim as SimulatedVolcano

    private fun TestScope.heatingVolcano(): SafetyRig {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.connect()
        rig.controller.setHeaterOn(true)
        advanceTimeBy(1_000)
        assertTrue(rig.volcano.heaterOn)
        return rig
    }

    private val waitFive = Workflow(id = "wait", name = "Wait", steps = listOf(WorkflowStep.Wait(5)), heaterOffAtEnd = false)

    @Test
    fun theDelayedHeaterOffSurvivesALostConnection() = runTest {
        val rig = heatingVolcano()
        rig.controller.startThenHeaterOff(waitFive, minutes = 1)
        advanceTimeBy(55_000)
        rig.conn.failConnects = 3
        rig.sim.disconnect()
        advanceTimeBy(12_000)
        assertNull(rig.controller.heaterOffInSec.value)
        assertTrue(rig.volcano.heaterOn)
        advanceTimeBy(20_000)
        assertFalse(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    @Test
    fun theDelayedHeaterOffDoesNotHitALaterWorkflow() = runTest {
        val rig = heatingVolcano()
        rig.controller.startThenHeaterOff(waitFive, minutes = 1)
        advanceTimeBy(20_000)
        assertNotNull(rig.controller.heaterOffInSec.value)
        val heats = listOf(WorkflowStep.SetTarget(180.0, waitUntilReached = false), WorkflowStep.Wait(300))
        rig.controller.startWorkflow(waitFive.copy(id = "long", steps = heats))
        advanceTimeBy(1_000)
        assertNull(rig.controller.heaterOffInSec.value)
        advanceTimeBy(120_000)
        assertTrue(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    /** A workflow that only pumps knows nothing of the heater: dropped with it, the heater stayed on for good. */
    @Test
    fun aWorkflowThatOnlyPumpsLeavesTheDelayedHeaterOffRunning() = runTest {
        val rig = heatingVolcano()
        rig.controller.startThenHeaterOff(waitFive, minutes = 1)
        advanceTimeBy(20_000)
        rig.controller.startWorkflow(waitFive.copy(id = "pump", steps = listOf(WorkflowStep.Pump(10), WorkflowStep.Wait(300))))
        assertNotNull(rig.controller.heaterOffInSec.value)
        advanceTimeBy(40_000)
        assertTrue(rig.volcano.heaterOn)
        advanceTimeBy(8_000)
        assertFalse(rig.volcano.heaterOn)
        assertTrue(rig.controller.workflowRunner.isRunning)
        rig.controller.disconnect()
    }

    /** Dropped already at the start, the heater stayed on for good when the run was stopped before it heated. */
    @Test
    fun aRunStoppedBeforeItHeatsLeavesTheDelayedHeaterOffRunning() = runTest {
        val rig = heatingVolcano()
        rig.controller.startThenHeaterOff(waitFive, minutes = 1)
        advanceTimeBy(20_000)
        rig.controller.startWorkflow(waitFive.copy(id = "late", steps = listOf(WorkflowStep.Wait(30), WorkflowStep.SetTarget(180.0))))
        advanceTimeBy(10_000)
        rig.controller.workflowRunner.cancel()
        advanceTimeBy(30_000)
        assertTrue(rig.volcano.heaterOn)
        advanceTimeBy(8_000)
        assertFalse(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    @Test
    fun everyStepThatHeatsEndsTheDelayedHeaterOff() = runTest {
        val steps = listOf(
            WorkflowStep.SetTarget(180.0, waitUntilReached = false),
            WorkflowStep.Heater(true),
            WorkflowStep.Pump(20, during = listOf(TimedTarget(2, 185.0))),
        )
        for (step in steps) {
            val rig = heatingVolcano()
            rig.controller.startThenHeaterOff(waitFive, minutes = 1)
            advanceTimeBy(20_000)
            rig.controller.startWorkflow(waitFive.copy(id = "late", steps = listOf(WorkflowStep.Wait(10), step, WorkflowStep.Wait(100))))
            advanceTimeBy(9_000)
            assertNotNull(rig.controller.heaterOffInSec.value, "$step")
            advanceTimeBy(4_000)
            assertNull(rig.controller.heaterOffInSec.value, "$step")
            advanceTimeBy(60_000)
            assertTrue(rig.volcano.heaterOn, "$step")
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    /** It switches the heater off itself, at its end and not in the middle. */
    @Test
    fun aWorkflowWithHeaterOffAtItsEndEndsTheDelayedHeaterOff() = runTest {
        val rig = heatingVolcano()
        rig.controller.startThenHeaterOff(waitFive, minutes = 1)
        advanceTimeBy(20_000)
        rig.controller.startWorkflow(waitFive.copy(id = "off", steps = listOf(WorkflowStep.Wait(120)), heaterOffAtEnd = true))
        advanceTimeBy(100_000)
        assertTrue(rig.volcano.heaterOn)
        advanceTimeBy(25_000)
        assertFalse(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    @Test
    fun aHeaterSwitchedOnByTheLastStepIsSwitchedOffLaterToo() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.connect()
        // The run is over before the device reports the heater
        rig.conn.reportDelayMs = 300
        rig.controller.startThenHeaterOff(waitFive.copy(steps = listOf(WorkflowStep.Heater(true))), minutes = 1)
        advanceTimeBy(50_000)
        assertTrue(rig.volcano.heaterOn)
        advanceTimeBy(13_000)
        assertFalse(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    /** Right after "heater on" the state still says "off": the planned switch-off is owed all the same. */
    @Test
    fun disconnectBeforeTheHeaterIsReportedOnSwitchesItOff() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.connect()
        rig.conn.afterWrite = {
            // The "on" reached the device, its notification has not come yet
            if (rig.volcano.heaterOn && rig.controller.activeDevice.value != null) {
                assertFalse(rig.device.state.value.heaterOn)
                rig.controller.disconnect()
            }
        }
        rig.controller.startThenHeaterOff(waitFive.copy(steps = listOf(WorkflowStep.Heater(true), WorkflowStep.Wait(60))), minutes = 10)
        advanceTimeBy(10_000)
        assertNull(rig.controller.activeDevice.value)
        assertFalse(rig.volcano.heaterOn)
    }

    @Test
    fun theDelayedHeaterOffCountsFromTheEndOfItsOwnRun() = runTest {
        val rig = heatingVolcano()
        val twoMinutes = waitFive.copy(steps = listOf(WorkflowStep.Wait(120)))
        // Restarting the very same running workflow: the end of the first run must not count
        rig.controller.startWorkflow(twoMinutes)
        advanceTimeBy(10_000)
        rig.controller.startThenHeaterOff(twoMinutes, minutes = 1)
        advanceTimeBy(100_000)
        assertTrue(rig.volcano.heaterOn)
        assertNull(rig.controller.heaterOffInSec.value, "the run still goes on")
        advanceTimeBy(85_000)
        assertFalse(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    @Test
    fun aRefusedStartPlansNoHeaterOff() = runTest {
        val rig = heatingVolcano()
        rig.controller.startRecording()
        rig.controller.startThenHeaterOff(waitFive, minutes = 1)
        assertEquals(AppMessage.BusyRecording, rig.controller.message.value)
        rig.controller.discardRecording()
        // A normal start of the same workflow later must not inherit it
        rig.controller.startWorkflow(waitFive)
        advanceTimeBy(120_000)
        assertTrue(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    @Test
    fun disconnectCarriesOutTheDelayedHeaterOffAtOnce() = runTest {
        val rig = heatingVolcano()
        rig.controller.startThenHeaterOff(waitFive, minutes = 10)
        advanceTimeBy(20_000)
        rig.controller.disconnect()
        advanceTimeBy(3_000)
        assertFalse(rig.volcano.heaterOn)
    }
}
