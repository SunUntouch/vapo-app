package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.HeatMode.Boost
import sunny.app.sb.vapo.device.HeatMode.Normal
import sunny.app.sb.vapo.device.HeatMode.SuperBoost
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.limitOf
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * A mode switch of the Venty takes up to two writes, and the wishes that come up meanwhile win
 * (inbox/vapo-app#135): "off" in between must never be followed by another step, which would heat again. The
 * asserts look at what the simulated device really does.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VentyModeSwitchTest {

    private val SafetyRig.venty get() = sim as SimulatedVenty

    /** The mode the device is in, after the app has seen it. */
    private val SafetyRig.mode get() = device.state.value.heatMode

    /** A connected Venty with target 180 °C heating in [mode]; it reports a change after [reportDelayMs]. */
    private fun TestScope.ventyIn(mode: HeatMode, reportDelayMs: Long = 0, limitC: Double? = null): SafetyRig {
        val rig = safetyRig(DeviceModel.Venty) { if (limitC == null) SafetySettings() else limitOf(DeviceModel.Venty, limitC) }
        rig.connect()
        rig.conn.reportDelayMs = reportDelayMs
        rig.controller.setTarget(180.0)
        rig.controller.setHeatMode(mode)
        advanceTimeBy(5_000)
        assertEquals(mode, rig.mode)
        return rig
    }

    private fun TestScope.end(rig: SafetyRig) {
        rig.controller.disconnect()
        advanceTimeBy(10_000)
    }

    @Test
    fun heaterOffDuringAModeSwitchStaysOff() = runTest {
        for ((from, to) in TWO_STEPS)
            for (reportDelayMs in REPORT_DELAYS)
                for (pauseMs in 0L..1_600L step 20) {
                    val rig = ventyIn(from, reportDelayMs)
                    rig.controller.setHeatMode(to)
                    advanceTimeBy(pauseMs)
                    rig.controller.setHeaterOn(false)
                    var offMs = 0
                    repeat(1_000) {
                        advanceTimeBy(10)
                        if (!rig.venty.heaterOn)
                            offMs += 10
                        assertTrue(offMs == 0 || !rig.venty.heaterOn, "$from -> $to: on again, off after $pauseMs ms, reports after $reportDelayMs ms, ${rig.conn.commands}")
                    }
                    assertFalse(rig.venty.heaterOn, "$from -> $to, off after $pauseMs ms")
                    end(rig)
                }
    }

    /** A mode switch can wait for some seconds for the device; "off" must not wait with it. */
    @Test
    fun heaterOffDoesNotWaitForAModeSwitch() = runTest {
        val rig = ventyIn(Boost)
        rig.conn.loseModeWrites = 1
        rig.controller.setHeatMode(Normal)
        advanceTimeBy(300)
        assertTrue(rig.venty.heaterOn)
        rig.controller.setHeaterOn(false)
        advanceTimeBy(100)
        assertFalse(rig.venty.heaterOn, "${rig.conn.commands}")
        end(rig)
    }

    /** The first "off" gets lost: the repeated one must find no mode switch that goes on either. */
    @Test
    fun aLostHeaterOffDuringAModeSwitchIsCaughtUpWith() = runTest {
        for (pauseMs in 0L..1_200L step 50) {
            val rig = ventyIn(Boost, reportDelayMs = 200)
            rig.conn.loseOffWrites = 1
            rig.controller.setHeatMode(Normal)
            advanceTimeBy(pauseMs)
            rig.controller.setHeaterOn(false)
            advanceTimeBy(15_000)
            assertFalse(rig.venty.heaterOn, "$pauseMs ms, ${rig.conn.commands}")
            end(rig)
        }
    }

    /** From the moment the first step has reached the device, also while its answer has not reached the app. */
    @Test
    fun switchedOffAtTheDeviceDuringAModeSwitchEndsOff() = runTest {
        for (pauseMs in 40L..1_000L step 20) {
            val rig = ventyIn(Boost, reportDelayMs = 200)
            rig.controller.setHeatMode(Normal)
            advanceTimeBy(pauseMs)
            rig.heaterOffOnDevice()
            advanceTimeBy(10_000)
            assertFalse(rig.venty.heaterOn, "$pauseMs ms, ${rig.conn.commands}")
            assertEquals(HeatMode.Off, rig.mode)
            end(rig)
        }
    }

    /** The app's own step has switched it on again: the "off" that corrects this must not get lost either. */
    @Test
    fun switchedOffAtTheDeviceEndsOffAlsoWhenTheCorrectionGetsLost() = runTest {
        val troubles = mapOf<String, (SafetyRig) -> Unit>(
            "lost" to { it.conn.loseOffWrites = 1 },
            "failed" to { it.conn.failOffWrites = 1 },
            "connection lost" to { it.conn.dropLinkAtOffWrites = 1 },
        )
        for ((name, trouble) in troubles)
            for (pauseMs in 40L..400L step 20) {
                val rig = ventyIn(Boost, reportDelayMs = 200)
                trouble(rig)
                rig.controller.setHeatMode(Normal)
                advanceTimeBy(pauseMs)
                rig.heaterOffOnDevice()
                advanceTimeBy(20_000)
                assertFalse(rig.venty.heaterOn, "$name, $pauseMs ms, ${rig.conn.commands}")
                end(rig)
            }
    }

    /** Stopped between the two steps, the Venty would stay in superboost, hotter than before and after the step. */
    @Test
    fun aWorkflowStoppedDuringAModeSwitchLeavesNoSuperboost() = runTest {
        for (heaterOff in listOf(false, true))
            for (pauseMs in 0L..900L step 20) {
                val rig = ventyIn(Boost, reportDelayMs = 200)
                val steps = listOf(WorkflowStep.SetHeatMode(Normal), WorkflowStep.Wait(60))
                rig.controller.startWorkflow(Workflow(name = "Test", steps = steps, heaterOffAtEnd = heaterOff))
                advanceTimeBy(pauseMs)
                rig.controller.workflowRunner.cancel()
                val scene = { "heater off at end: $heaterOff, $pauseMs ms, ${rig.conn.commands}" }
                advanceTimeBy(100)
                assertEquals(!heaterOff || pauseMs == 0L, rig.venty.heaterOn, scene())
                advanceTimeBy(8_000)
                when {
                    // Not even started
                    pauseMs == 0L -> assertEquals(Boost, rig.mode, scene())
                    heaterOff -> assertEquals(HeatMode.Off, rig.mode, scene())
                    else -> assertEquals(Normal, rig.mode, scene())
                }
                end(rig)
            }
    }

    /**
     * The step out of superboost fails instead of getting lost (inbox/vapo-app#136). Stopped or not, the switch is finished
     * once Bluetooth works again, and if it does not, the heater goes off instead of staying in superboost.
     */
    @Test
    fun aFailedStepOutOfSuperboostIsRepeatedOrEndsOff() = runTest {
        for (stopped in listOf(false, true))
            for (failures in listOf(1, 2, 50)) {
                val rig = ventyIn(Boost, reportDelayMs = 200)
                var left = failures
                rig.conn.refuses = { uuid, data -> rig.conn.modeOf(uuid, data) == Boost && left-- > 0 }
                rig.controller.startWorkflow(Workflow(name = "Test", steps = listOf(WorkflowStep.SetHeatMode(Normal)), heaterOffAtEnd = false))
                advanceTimeBy(100)
                assertEquals("mode SuperBoost", rig.conn.commands.last())
                if (stopped)
                    rig.controller.workflowRunner.cancel()
                advanceTimeBy(20_000)
                assertEquals(if (failures < 50) Normal else HeatMode.Off, rig.mode, "stopped: $stopped, $failures failures, ${rig.conn.commands}")
                end(rig)
            }
    }

    /** The connection is lost halfway: after the reconnect the device must not go on in superboost either. */
    @Test
    fun aConnectionLostInSuperboostHalfwayEndsOff() = runTest {
        for (pauseMs in listOf(100L, 300L, 700L)) {
            val rig = ventyIn(Boost, reportDelayMs = 200)
            rig.conn.refuses = { uuid, data -> rig.conn.modeOf(uuid, data) == Boost }
            rig.controller.setHeatMode(Normal)
            advanceTimeBy(pauseMs)
            rig.sim.disconnect()
            advanceTimeBy(20_000)
            assertFalse(rig.heats, "$pauseMs ms, ${rig.conn.commands}")
            end(rig)
        }
    }

    /** The step into superboost is reported as failed although it arrived: the device is led on, or its heater goes off. */
    @Test
    fun aFirstStepThatArrivedAlthoughItFailedDoesNotLeaveSuperboost() = runTest {
        for (scene in listOf("goes on", "stuck", "connection lost")) {
            val rig = ventyIn(Boost, reportDelayMs = 200)
            rig.conn.failsAfterArrival = { uuid, data ->
                (rig.conn.modeOf(uuid, data) == SuperBoost).also {
                    if (it && scene == "connection lost")
                        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { rig.sim.disconnect() }
                }
            }
            if (scene == "stuck")
                rig.conn.refuses = { uuid, data -> rig.conn.modeOf(uuid, data) == Boost }
            rig.controller.setHeatMode(Normal)
            advanceTimeBy(20_000)
            assertEquals(if (scene == "goes on") Normal else HeatMode.Off, rig.mode, "$scene, ${rig.conn.commands}")
            assertEquals(scene == "goes on", rig.heats, scene)
            end(rig)
        }
    }

    /** A first step that fails has not made anything hotter: the heater stays as it is. */
    @Test
    fun aSwitchThatDoesNotEvenBeginLeavesTheHeaterOn() = runTest {
        val rig = ventyIn(Boost)
        rig.conn.refuses = { uuid, data -> rig.conn.modeOf(uuid, data) == SuperBoost }
        rig.controller.setHeatMode(Normal)
        advanceTimeBy(20_000)
        assertEquals(Boost, rig.mode)
        assertTrue(rig.controller.message.value is AppMessage.CommandFailed)
        end(rig)
    }

    /** The other way round: a boost that was still being tried must not come after the workflow was stopped. */
    @Test
    fun aWorkflowStoppedBeforeItsBoostArrivedDoesNotBoostLater() = runTest {
        val rig = ventyIn(Normal)
        rig.conn.loseModeWrites = 1
        rig.controller.startWorkflow(Workflow(name = "Test", steps = listOf(WorkflowStep.SetHeatMode(Boost)), heaterOffAtEnd = false))
        advanceTimeBy(300)
        rig.controller.workflowRunner.cancel()
        advanceTimeBy(20_000)
        assertEquals(Normal, rig.mode, "${rig.conn.commands}")
        end(rig)
    }

    @Test
    fun aModeChosenRightAfterOffDuringAModeSwitchHeats() = runTest {
        for (last in listOf(Normal, Boost, SuperBoost))
            for (offAfterMs in listOf(0L, 30L, 150L, 400L))
                for (onAfterMs in listOf(0L, 30L, 150L, 400L, 900L)) {
                    val rig = ventyIn(Boost, reportDelayMs = 200)
                    rig.controller.setHeatMode(Normal)
                    advanceTimeBy(offAfterMs)
                    rig.controller.setHeaterOn(false)
                    advanceTimeBy(onAfterMs)
                    rig.controller.setHeatMode(last)
                    advanceTimeBy(10_000)
                    assertTrue(rig.venty.heaterOn, "$last, off after $offAfterMs, on after $onAfterMs")
                    assertEquals(last, rig.mode, "off after $offAfterMs, on after $onAfterMs, ${rig.conn.commands}")
                    end(rig)
                }
    }

    /** Whatever was chosen last counts, and nothing on the way passes the limit or loses the target. */
    @Test
    fun theModeChosenLastWins() = runTest {
        val modes = listOf(Normal, Boost, SuperBoost)
        for ((from, first) in TWO_STEPS)
            for (last in modes)
                for (pauseMs in 0L..900L step 60) {
                    val rig = ventyIn(from, reportDelayMs = 200, limitC = LIMIT)
                    rig.controller.setHeatMode(first)
                    advanceTimeBy(pauseMs)
                    rig.controller.setHeatMode(last)
                    advanceTimeBy(8_000)
                    val scene = "$from -> $first, $last after $pauseMs ms, ${rig.conn.commands}"
                    assertEquals(last, rig.mode, scene)
                    assertEquals(minOf(180.0, LIMIT - offsetOf(last)), rig.device.state.value.targetTemp, scene)
                    assertTrue(checkNotNull(rig.maxEffective) <= LIMIT, "${rig.maxEffective}: $scene")
                    end(rig)
                }
    }

    /** The simulated offsets are 10 and 20 °C. */
    private fun offsetOf(mode: HeatMode) = when (mode) {
        Boost -> 10
        SuperBoost -> 30
        else -> 0
    }

    @Test
    fun aTargetSetDuringAModeSwitchCountsForTheNewMode() = runTest {
        for (pauseMs in 0L..900L step 30) {
            val rig = ventyIn(Boost, reportDelayMs = 200, limitC = LIMIT)
            rig.controller.setHeatMode(Normal)
            advanceTimeBy(pauseMs)
            rig.controller.setTarget(LIMIT)
            advanceTimeBy(8_000)
            assertEquals(LIMIT, rig.device.state.value.targetTemp, "$pauseMs ms, ${rig.conn.commands}")
            assertTrue(checkNotNull(rig.maxEffective) <= LIMIT, "$pauseMs ms: ${rig.maxEffective}, ${rig.conn.commands}")
            end(rig)
        }
    }

    @Test
    fun aLostStepIsRepeated() = runTest {
        for ((from, to) in TWO_STEPS) {
            val rig = ventyIn(from)
            rig.conn.loseModeWrites = 1
            rig.controller.setHeatMode(to)
            advanceTimeBy(8_000)
            assertEquals(to, rig.mode, "from $from, ${rig.conn.commands}")
            end(rig)
        }
    }

    @Test
    fun aModeSwitchDoesNotGoOnAfterAReconnect() = runTest {
        val rig = ventyIn(Boost, reportDelayMs = 200)
        rig.controller.setHeatMode(Normal)
        advanceTimeBy(100)
        assertEquals("mode SuperBoost", rig.conn.commands.last())
        rig.sim.disconnect()
        advanceTimeBy(20)
        // Somebody switched it off by hand before the app was back
        rig.venty.connect()
        rig.heaterOffOnDevice()
        rig.venty.disconnect()
        advanceTimeBy(15_000)
        assertEquals(HeatMode.Off, rig.mode)
        assertEquals("mode SuperBoost", rig.conn.commands.last())
        end(rig)
    }

    private companion object {
        /** The mode switches that need two writes (the real Venty does not take a lower boost level directly). */
        val TWO_STEPS = listOf(Boost to Normal, SuperBoost to Boost)
        val REPORT_DELAYS = listOf(0L, 200L)
        const val LIMIT = 190.0
    }
}
