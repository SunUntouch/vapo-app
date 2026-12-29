package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig

/** A step that switches the heater on checks that it is really on (inbox/vapo-app#136), checked on what the device does. */
class HeaterOnCheckTest {
    private val heat = WorkflowStep.SetTarget(180.0)

    private val switchOn = WorkflowStep.Heater(true)
    private val boost = WorkflowStep.SetHeatMode(HeatMode.Boost)

    /** Every device with every step that switches its heater on. */
    private fun each(block: suspend TestScope.(SafetyRig, WorkflowStep) -> Unit) {
        val volcano = listOf(heat, switchOn).map { DeviceModel.VolcanoHybrid to it }
        val venty = listOf(heat, switchOn, boost).map { DeviceModel.Venty to it }
        for ((model, step) in volcano + venty)
            runTest {
                val rig = safetyRig(model) { SafetySettings() }
                rig.connect()
                block(rig, step)
                rig.controller.disconnect()
            }
    }

    /** The next [count] writes that switch the heater on get lost. */
    private fun SafetyRig.loseHeaterOn(count: Int) {
        var left = count
        conn.loses = { uuid, data -> conn.isHeaterOn(uuid, data) && left-- > 0 }
    }

    private fun SafetyRig.start(vararg steps: WorkflowStep, heaterOffAtEnd: Boolean = false) =
        controller.startWorkflow(Workflow(name = "Test", steps = steps.toList(), heaterOffAtEnd = heaterOffAtEnd))

    private val SafetyRig.run get() = controller.workflowRunner.state.value

    @Test
    fun aLostSwitchOnIsRepeatedSoon() = each { rig, step ->
        rig.loseHeaterOn(2)
        rig.start(step, WorkflowStep.Wait(60))
        advanceTimeBy(15_000)
        assertTrue(rig.heats, "${rig.model}, $step")
        assertIs<RunState.Running>(rig.run)
    }

    /** The "heat to" after it would switch the heater on in normal mode. */
    @Test
    fun aLostModeIsRepeatedBeforeTheNextStep() = runTest {
        val rig = safetyRig(DeviceModel.Venty) { SafetySettings() }
        rig.connect()
        rig.loseHeaterOn(1)
        rig.start(boost, heat, WorkflowStep.Wait(60))
        advanceTimeBy(15_000)
        assertTrue(rig.heats)
        assertEquals(HeatMode.Boost, rig.device.state.value.heatMode, "${rig.conn.commands}")
        rig.controller.disconnect()
    }

    /** Beside the step: the next one starts although the device has not reported anything yet. */
    @Test
    fun theCheckOfHeaterOnDoesNotHoldUpTheNextStep() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.connect()
        rig.conn.reportDelayMs = 500
        rig.start(switchOn, WorkflowStep.Wait(5))
        advanceTimeBy(5_100)
        assertIs<RunState.Finished>(rig.run)
        rig.controller.disconnect()
    }

    @Test
    fun aHeaterThatStaysOffEndsTheRunWithTheReason() = each { rig, step ->
        rig.loseHeaterOn(Int.MAX_VALUE)
        rig.start(step, WorkflowStep.Wait(60))
        advanceTimeBy(20_000)
        assertEquals(RunFailure.HeaterStaysOff, assertIs<RunState.Failed>(rig.run, "${rig.model}, $step").reason)
    }

    /** A run that only switches on must not say "finished" with a cold heater. */
    @Test
    fun aRunThatLeavesTheHeaterOnWaitsUntilItIs() = each { rig, step ->
        rig.loseHeaterOn(1)
        rig.start(if (step == heat) heat.copy(waitUntilReached = false) else step)
        advanceTimeBy(10_000)
        assertTrue(rig.heats, "${rig.model}, $step")
        assertIs<RunState.Finished>(rig.run)
    }

    /** The check may only make up for a lost write, never go against somebody who switched the heater off. */
    @Test
    fun aHeaterSwitchedOffMeanwhileStaysOff() = each { rig, step ->
        for (pauseMs in 0L..3_000L step 100) {
            rig.loseHeaterOn(1)
            rig.start(step, WorkflowStep.Wait(60))
            advanceTimeBy(pauseMs)
            rig.controller.setHeaterOn(false)
            // At 0 ms the run has not even begun: its step is the later wish then
            if (pauseMs > 0)
                repeat(30) {
                    advanceTimeBy(1_000)
                    assertFalse(rig.heats, "${rig.model}, $step, off after $pauseMs ms")
                }
            rig.controller.workflowRunner.cancel()
            rig.controller.setHeaterOn(false)
            advanceTimeBy(10_000)
        }
    }

    @Test
    fun aHeaterSwitchedOffAtTheDeviceStaysOff() = each { rig, step ->
        rig.start(step, WorkflowStep.Wait(60))
        advanceTimeBy(1_500)
        assertTrue(rig.heats, "${rig.model}, $step")
        if (rig.model == DeviceModel.Venty)
            rig.heaterOffOnDevice()
        else
            rig.sim.write(VolcanoProtocol.HEATER_OFF, VolcanoProtocol.TRIGGER, true)
        advanceTimeBy(50_000)
        assertFalse(rig.heats, "${rig.model}, $step")
    }

    // --- Off by hand ends the run (inbox/vapo-app#162) ---

    private suspend fun SafetyRig.pressOffOnDevice() =
        if (model == DeviceModel.Venty) heaterOffOnDevice() else sim.write(VolcanoProtocol.HEATER_OFF, VolcanoProtocol.TRIGGER, true)

    private fun SafetyRig.assertSwitchedOff(message: String) {
        assertFalse(heats, message)
        assertEquals(RunFailure.HeaterSwitchedOff, assertIs<RunState.Failed>(run, message).reason, message)
    }

    /** Before, the second "heat to" switched the heater on again. */
    @Test
    fun offByHandEndsTheRunAndNothingHeatsAgain() = each { rig, step ->
        for (inApp in listOf(true, false)) {
            val where = "${rig.model}, $step, in the app: $inApp"
            rig.start(step, WorkflowStep.Wait(20), heat, WorkflowStep.Wait(60))
            advanceTimeBy(5_000)
            assertTrue(rig.heats, where)
            if (inApp) rig.controller.setHeaterOn(false) else rig.pressOffOnDevice()
            advanceTimeBy(4_000)
            rig.assertSwitchedOff(where)
            advanceTimeBy(60_000)
            rig.assertSwitchedOff(where)
        }
    }

    @Test
    fun offByHandStopsThePumpOfTheRun() = runTest {
        for (inApp in listOf(true, false)) {
            val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
            rig.connect()
            rig.start(heat.copy(waitUntilReached = false), WorkflowStep.Pump(60))
            advanceTimeBy(5_000)
            assertTrue(rig.device.state.value.pumpOn)
            if (inApp) rig.controller.setHeaterOn(false) else rig.pressOffOnDevice()
            advanceTimeBy(4_000)
            rig.assertSwitchedOff("in the app: $inApp")
            assertFalse(rig.device.state.value.pumpOn)
            rig.controller.disconnect()
        }
    }

    /** The run's own "heater off" is no reason to end, also when the next step heats again at once. */
    @Test
    fun theOffStepOfTheRunDoesNotEndIt() = each { rig, step ->
        val off = WorkflowStep.Heater(false)
        rig.start(step, WorkflowStep.Wait(5), off, WorkflowStep.Wait(10), step, WorkflowStep.Wait(5), off, step, WorkflowStep.Wait(10))
        advanceTimeBy(120_000)
        assertIs<RunState.Finished>(rig.run, "${rig.model}, $step")
        assertTrue(rig.heats, "${rig.model}, $step")
    }

    /** Pressed on the device while the run is paused: it goes on when the next step heats, as after the device's own switch-off. */
    @Test
    fun offAtTheDeviceDuringAPauseCountsOnlyForAStepThatNeedsTheHeat() = runTest {
        for (heatsAgain in listOf(true, false)) {
            val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
            rig.connect()
            rig.start(heat.copy(waitUntilReached = false), WorkflowStep.WaitForTap(), if (heatsAgain) heat.copy(waitUntilReached = false) else WorkflowStep.Pump(20), WorkflowStep.Wait(60))
            advanceTimeBy(5_000)
            rig.pressOffOnDevice()
            advanceTimeBy(10_000)
            assertIs<RunState.Running>(rig.run)
            rig.controller.workflowRunner.continueTap()
            advanceTimeBy(5_000)
            assertEquals(heatsAgain, rig.heats)
            if (heatsAgain)
                assertIs<RunState.Running>(rig.run)
            else
                assertEquals(RunFailure.HeaterOffInWait, assertIs<RunState.Failed>(rig.run).reason)
            rig.controller.disconnect()
        }
    }

    /** The check runs beside the step: a target change while pumping must not make the balloon longer. */
    @Test
    fun theCheckDoesNotLengthenAPumpStep() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.connect()
        rig.loseHeaterOn(2)
        rig.start(WorkflowStep.Pump(10, during = listOf(TimedTarget(2, 190.0))), WorkflowStep.Wait(60))
        val sim = rig.sim as SimulatedVolcano
        var pumpedMs = 0
        repeat(2_000) {
            advanceTimeBy(10)
            if (sim.pumpOn)
                pumpedMs += 10
        }
        assertTrue(pumpedMs in 9_900..10_100, "$pumpedMs ms")
        assertTrue(rig.heats)
        rig.controller.disconnect()
    }
}
