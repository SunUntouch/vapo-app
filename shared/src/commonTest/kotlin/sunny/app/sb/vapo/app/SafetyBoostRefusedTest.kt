package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
import sunny.app.sb.vapo.device.LimitRefusal
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.limitOf
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * Offsets so large that a boost mode stays above the limit even with the lowest target of the Venty, 40 °C
 * (inbox/vapo-app#135): such a mode or offset is refused, and one chosen on the device goes back to normal.
 * Also what a workflow waits for when the limit gives it less than its step asks for.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SafetyBoostRefusedTest {

    private val venty = DeviceModel.Venty

    private val SafetyRig.venty get() = sim as SimulatedVenty
    private val SafetyRig.mode get() = device.state.value.heatMode
    private val SafetyRig.target get() = device.state.value.targetTemp
    private val SafetyRig.limitLog get() = controller.runLog.drain().map { it.text }.filter { it.startsWith("limit-") }

    /** A Venty with these offsets heating at 180 °C in normal mode. */
    private suspend fun TestScope.heating(boost: Int, superBoost: Int, limitC: () -> Double): SafetyRig {
        val rig = safetyRig(venty) { limitOf(venty, limitC()) }
        rig.connect()
        rig.boostOffsetOnDevice(boost)
        rig.superBoostOffsetOnDevice(superBoost)
        rig.controller.setTarget(180.0)
        rig.controller.setHeatMode(Normal)
        advanceTimeBy(5_000)
        assertEquals(Normal, rig.mode)
        rig.controller.runLog.clear()
        rig.controller.clearMessage()
        return rig
    }

    private fun TestScope.end(rig: SafetyRig) {
        rig.controller.disconnect()
        advanceTimeBy(10_000)
    }

    // --- In the app ---

    @Test
    fun aModeThatCannotKeepTheLimitIsRefused() = runTest {
        val rig = heating(99, 99) { 200.0 }
        val before = rig.conn.commands
        rig.controller.setHeatMode(SuperBoost)
        advanceTimeBy(5_000)
        val refusal = LimitRefusal(SuperBoost, coolestC = 238.0, limitC = 200.0)
        assertEquals(AppMessage.LimitRefused(refusal), rig.controller.message.value)
        assertEquals(listOf(LimitRefusal.LOG_MODE), rig.limitLog)
        assertEquals(before, rig.conn.commands)
        assertEquals(Normal, rig.mode)
        // Boost alone can: 101 + 99
        rig.controller.setHeatMode(Boost)
        advanceTimeBy(5_000)
        assertEquals(200.0, rig.venty.effectiveTarget)
        assertEquals(101.0, rig.target)
        assertTrue(checkNotNull(rig.maxEffective) <= 200.0)
        end(rig)
    }

    @Test
    fun withoutALimitEveryModeWorks() = runTest {
        val rig = safetyRig(venty) { SafetySettings() }
        rig.connect()
        rig.controller.command { setBoostOffset(99) }
        rig.controller.command { setSuperBoostOffset(99) }
        advanceTimeBy(1_000)
        rig.controller.setHeatMode(SuperBoost)
        advanceTimeBy(5_000)
        assertEquals(SuperBoost, rig.mode)
        end(rig)
    }

    /** A refused mode is no wish: it must neither end a switch under way nor lose an open switch-off. */
    @Test
    fun aRefusedModeChangesNothingElse() = runTest {
        val rig = heating(99, 99) { 200.0 }
        rig.controller.setHeatMode(Boost)
        advanceTimeBy(5_000)
        rig.controller.setHeatMode(Normal)
        rig.controller.setHeatMode(SuperBoost)
        advanceTimeBy(5_000)
        assertEquals(Normal, rig.mode)
        rig.conn.loseOffWrites = 1
        rig.controller.setHeaterOn(false)
        advanceTimeBy(100)
        rig.controller.setHeatMode(SuperBoost)
        advanceTimeBy(15_000)
        assertFalse(rig.venty.heaterOn)
        end(rig)
    }

    @Test
    fun anOffsetThatCannotKeepTheLimitIsRefused() = runTest {
        val rig = heating(50, 20) { 120.0 }
        val commands = rig.conn.commands
        // Held "+" button: every value is refused, the run log says it once
        for (offset in 41..45)
            rig.controller.commandAndWait { setSuperBoostOffset(offset) }
        val refusal = LimitRefusal(SuperBoost, coolestC = 135.0, limitC = 120.0, byOffset = true)
        assertEquals(AppMessage.LimitRefused(refusal), rig.controller.message.value)
        assertEquals(listOf(LimitRefusal.LOG_OFFSET), rig.limitLog)
        // The boost offset counts for both modes: 40 + 61 + 20 is too much for superboost
        rig.controller.commandAndWait { setBoostOffset(61) }
        assertEquals(refusal.copy(coolestC = 121.0), (rig.controller.message.value as AppMessage.LimitRefused).refusal)
        assertEquals(commands, rig.conn.commands)
        rig.controller.commandAndWait { setSuperBoostOffset(30) }
        assertEquals("superboost 30", rig.conn.commands.last())
        end(rig)
    }

    /**
     * While "heater off" is still owed, the app leaves the mode alone and only lowers the target. Once that is at the lowest
     * value, further changes must not bring a write and a message each (inbox/vapo-app#136).
     */
    @Test
    fun theLowestTargetIsNotWrittenAgainWithEveryChange() = runTest {
        val rig = heating(99, 20) { 120.0 }
        rig.conn.loseOffWrites = Int.MAX_VALUE
        rig.controller.setHeaterOn(false)
        rig.modeButtonOnDevice()
        advanceTimeBy(5_000)
        assertEquals(Boost, rig.mode)
        assertEquals(40.0, rig.target)
        val written = rig.conn.targets
        rig.controller.clearMessage()
        for (offset in 21..25) {
            rig.superBoostOffsetOnDevice(offset)
            advanceTimeBy(2_000)
        }
        assertEquals(written, rig.conn.targets)
        assertFalse(rig.controller.message.value is AppMessage.TargetLimited)
        rig.conn.loseOffWrites = 0
        end(rig)
    }

    @Test
    fun anOffsetThatIsTooLargeAlreadyCanBeMadeSmaller() = runTest {
        val rig = heating(99, 99) { 120.0 }
        for (offset in listOf(98, 60)) {
            rig.controller.commandAndWait { setBoostOffset(offset) }
            advanceTimeBy(1_000)
            assertEquals(offset, rig.device.state.value.boostOffset)
        }
        assertNull(rig.controller.message.value)
        end(rig)
    }

    // --- Back to normal without passing a superboost above the limit ---

    @Test
    fun boostToNormalGoesThroughOffWhenSuperboostIsTooHot() = runTest {
        val rig = heating(10, 99) { 120.0 }
        rig.controller.setHeatMode(Boost)
        advanceTimeBy(5_000)
        assertEquals(Boost, rig.mode)
        rig.conn.reportDelayMs = 200
        val seen = mutableSetOf<HeatMode>()
        val watching = backgroundScope.launch { rig.device.state.collect { seen += it.heatMode } }
        rig.controller.setHeatMode(Normal)
        advanceTimeBy(5_000)
        watching.cancel()
        assertEquals(Normal, rig.mode)
        assertTrue(rig.venty.heaterOn)
        assertEquals(120.0, rig.target)
        assertEquals(listOf("mode Off", "mode Normal"), rig.conn.commands.filter { it.startsWith("mode") }.takeLast(2))
        assertTrue(checkNotNull(rig.maxEffective) <= 120.0, "${rig.maxEffective}")
        // A recording, a planned switch-off and an open "off" would take it for the real one
        assertEquals(setOf(Boost, Normal), seen)
        end(rig)
    }

    @Test
    fun heaterOffOnTheWayThroughOffStaysOff() = runTest {
        for (lost in 0..1)
            for (pauseMs in 0L..1_000L step 20) {
                val rig = heating(10, 99) { 120.0 }
                rig.controller.setHeatMode(Boost)
                advanceTimeBy(5_000)
                rig.conn.reportDelayMs = 200
                rig.controller.setHeatMode(Normal)
                advanceTimeBy(pauseMs)
                rig.conn.loseOffWrites = lost
                rig.controller.setHeaterOn(false)
                advanceTimeBy(15_000)
                assertFalse(rig.venty.heaterOn, "$pauseMs ms, $lost lost: ${rig.conn.commands}")
                assertEquals(HeatMode.Off, rig.mode)
                end(rig)
            }
    }

    /** The way through "off" stays hidden as well when it is taken over by another wish that heats. */
    @Test
    fun aSecondTapOnTheWayThroughOffDoesNotShowTheOff() = runTest {
        for (pauseMs in 0L..600L step 20) {
            val rig = heating(10, 99) { 120.0 }
            rig.controller.setHeatMode(Boost)
            advanceTimeBy(5_000)
            rig.conn.reportDelayMs = 200
            val seen = mutableSetOf<HeatMode>()
            val watching = backgroundScope.launch { rig.device.state.collect { seen += it.heatMode } }
            rig.controller.setHeatMode(Normal)
            advanceTimeBy(pauseMs)
            rig.controller.setHeatMode(Normal)
            advanceTimeBy(8_000)
            watching.cancel()
            assertEquals(setOf(Boost, Normal), seen, "$pauseMs ms, ${rig.conn.commands}")
            assertEquals(Normal, rig.mode)
            assertTrue(rig.venty.heaterOn)
            // And a real "off" shows again
            rig.heaterOffOnDevice()
            advanceTimeBy(2_000)
            assertEquals(HeatMode.Off, rig.mode)
            end(rig)
        }
    }

    /** An answer from the way through "off" is no proof for the "off" of the user, which got lost right then. */
    @Test
    fun aLostOffIsNotConfirmedByAnOldAnswer() = runTest {
        // The moment against the status poll of the app decides which answers are on their way
        for (reportDelayMs in listOf(200L, 400L))
            for (phaseMs in 0L..480L step 40)
                for (pauseMs in reportDelayMs..reportDelayMs + 260 step 20) {
                    val rig = heating(10, 99) { 120.0 }
                    rig.controller.setHeatMode(Boost)
                    advanceTimeBy(5_000 + phaseMs)
                    rig.conn.reportDelayMs = reportDelayMs
                    rig.controller.setHeatMode(Normal)
                    advanceTimeBy(pauseMs)
                    rig.conn.loseOffWrites = 1
                    rig.controller.setHeaterOn(false)
                    advanceTimeBy(15_000)
                    assertFalse(rig.venty.heaterOn, "answers after $reportDelayMs ms, phase $phaseMs, off after $pauseMs ms: ${rig.conn.commands}")
                    end(rig)
                }
    }

    /** The write back to normal is lost: the heater is off, and the app must say so. */
    @Test
    fun aSwitchThatStopsAtOffShowsOff() = runTest {
        val rig = heating(10, 99) { 120.0 }
        rig.controller.setHeatMode(Boost)
        advanceTimeBy(5_000)
        rig.conn.reportDelayMs = 200
        rig.controller.setHeatMode(Normal)
        advanceTimeBy(100)
        rig.conn.loseModeWrites = 1
        advanceTimeBy(10_000)
        assertFalse(rig.venty.heaterOn)
        assertEquals(HeatMode.Off, rig.mode)
        end(rig)
    }

    // --- Chosen on the device, or a limit lowered later ---

    @Test
    fun aModeChosenOnTheDeviceGoesBackToNormal() = runTest {
        // Boost itself is too hot, or only superboost
        for ((boost, superBoost, limit) in listOf(Triple(90, 20, 120.0), Triple(10, 99, 120.0))) {
            val rig = heating(boost, superBoost) { limit }
            rig.modeButtonOnDevice()
            if (boost == 10)
                rig.modeButtonOnDevice()
            advanceTimeBy(5_000)
            val mode = if (boost == 10) SuperBoost else Boost
            val coolest = 40.0 + if (boost == 10) 109 else 90
            assertEquals(Normal, rig.mode)
            assertEquals(120.0, rig.target, "the target stays")
            assertEquals(AppMessage.BoostEnded(LimitRefusal(mode, coolest, limit)), rig.controller.message.value)
            assertEquals(listOf(LimitRefusal.LOG_LEFT), rig.limitLog)
            // And again, with a message again
            rig.controller.clearMessage()
            rig.modeButtonOnDevice()
            if (boost == 10)
                rig.modeButtonOnDevice()
            advanceTimeBy(5_000)
            assertEquals(Normal, rig.mode)
            assertIs<AppMessage.BoostEnded>(rig.controller.message.value)
            end(rig)
        }
    }

    @Test
    fun aLimitLoweredInBoostEndsTheBoost() = runTest {
        var limit = 210.0
        val rig = heating(90, 20) { limit }
        rig.controller.setHeatMode(Boost)
        advanceTimeBy(5_000)
        assertEquals(120.0, rig.target)
        limit = 125.0
        advanceTimeBy(5_000)
        assertEquals(Normal, rig.mode)
        assertEquals(125.0, rig.venty.effectiveTarget, "the target from before the boost, as far as allowed")
        assertIs<AppMessage.BoostEnded>(rig.controller.message.value)
        end(rig)
    }

    /** A mode switch of the user that was cut off must not keep the limit from working later. */
    @Test
    fun aWorkflowStoppedDuringItsModeStepDoesNotBlockTheLimit() = runTest {
        for (pauseMs in 0L..900L step 50) {
            val rig = heating(10, 20) { 120.0 }
            rig.conn.reportDelayMs = 200
            rig.controller.startWorkflow(Workflow(name = "Test", steps = listOf(WorkflowStep.SetHeatMode(Boost)), heaterOffAtEnd = false))
            advanceTimeBy(pauseMs)
            rig.controller.workflowRunner.cancel()
            advanceTimeBy(5_000)
            if (rig.mode == Normal)
                rig.modeButtonOnDevice()
            rig.boostOffsetOnDevice(90)
            advanceTimeBy(8_000)
            assertEquals(Normal, rig.mode, "stopped after $pauseMs ms, ${rig.conn.commands}")
            end(rig)
        }
    }

    @Test
    fun leavingTheModeIsTriedAgain() = runTest {
        val rig = heating(90, 20) { 120.0 }
        rig.conn.loseModeWrites = 6
        rig.modeButtonOnDevice()
        advanceTimeBy(4_000)
        assertEquals(Boost, rig.mode)
        assertEquals(130.0, rig.venty.effectiveTarget, "the lowest target meanwhile")
        advanceTimeBy(15_000)
        assertEquals(Normal, rig.mode)
        assertEquals(120.0, rig.target, "the target from before")
        assertEquals(1, rig.limitLog.size, "told once")
        end(rig)
    }

    /** The correction of the app is no wish of the user: "off" wins at any moment, also a mode chosen by hand. */
    @Test
    fun heaterOffWhileTheModeIsBeingLeftStaysOff() = runTest {
        for (lost in 0..1)
            for (pauseMs in 0L..1_500L step 20) {
                val rig = heating(90, 20) { 120.0 }
                rig.conn.reportDelayMs = 200
                rig.modeButtonOnDevice()
                advanceTimeBy(pauseMs)
                rig.conn.loseOffWrites = lost
                rig.controller.setHeaterOn(false)
                advanceTimeBy(15_000)
                assertFalse(rig.venty.heaterOn, "$pauseMs ms, $lost lost: ${rig.conn.commands}")
                end(rig)
            }
    }

    /** As long as "off" is not confirmed, the app writes no mode; the lowest target is all it may do. */
    @Test
    fun aTooHotModeIsNotLeftWhileTheHeaterHasToGoOff() = runTest {
        val rig = heating(90, 20) { 120.0 }
        rig.conn.loseOffWrites = 3
        rig.controller.setHeaterOn(false)
        rig.modeButtonOnDevice()
        val before = rig.conn.commands.size
        advanceTimeBy(5_000)
        assertTrue(rig.venty.heaterOn)
        assertEquals(130.0, rig.venty.effectiveTarget)
        advanceTimeBy(15_000)
        assertFalse(rig.venty.heaterOn)
        assertEquals(setOf("mode Off"), rig.conn.commands.drop(before).filter { it.startsWith("mode") }.toSet())
        end(rig)
    }

    // --- Workflows ---

    private fun workflow(vararg steps: WorkflowStep) = Workflow(name = "Test", steps = steps.toList(), heaterOffAtEnd = true)

    @Test
    fun aWorkflowWithARefusedModeDoesNotStart() = runTest {
        val rig = heating(99, 99) { 200.0 }
        val before = rig.conn.commands
        rig.controller.startWorkflow(workflow(WorkflowStep.Wait(5), WorkflowStep.SetHeatMode(SuperBoost)))
        advanceTimeBy(1_000)
        assertEquals(RunState.Idle, rig.controller.workflowRunner.state.value)
        val refusal = LimitRefusal(SuperBoost, coolestC = 238.0, limitC = 200.0)
        assertEquals(AppMessage.LimitRefused(refusal, "Test"), rig.controller.message.value)
        assertEquals(listOf(LimitRefusal.LOG_MODE), rig.limitLog)
        assertEquals(before, rig.conn.commands)
        end(rig)
    }

    /** The offset was raised on the device while the workflow was running. */
    @Test
    fun aModeStepRefusedOnTheWayEndsTheWorkflow() = runTest {
        val rig = heating(10, 20) { 120.0 }
        rig.controller.startWorkflow(workflow(WorkflowStep.Wait(10), WorkflowStep.SetHeatMode(Boost), WorkflowStep.Wait(60)))
        advanceTimeBy(3_000)
        rig.boostOffsetOnDevice(90)
        advanceTimeBy(10_000)
        val failed = assertIs<RunState.Failed>(rig.controller.workflowRunner.state.value)
        assertEquals(RunFailure.AboveLimit(LimitRefusal(Boost, coolestC = 130.0, limitC = 120.0)), failed.reason)
        assertEquals(listOf(LimitRefusal.LOG_MODE), rig.limitLog)
        assertFalse(rig.venty.heaterOn)
        end(rig)
    }

    /** #77, C2: the step waited 20 minutes for 190 °C, while the limit gave the device 180. */
    @Test
    fun heatToInBoostWaitsForWhatTheLimitAllows() = runTest {
        val rig = heating(10, 20) { 190.0 }
        rig.conn.hidesCurrentTemp = true
        rig.controller.startWorkflow(workflow(WorkflowStep.SetHeatMode(Boost), WorkflowStep.SetTarget(190.0), WorkflowStep.Wait(600)))
        advanceTimeBy(120_000)
        val running = assertIs<RunState.Running>(rig.controller.workflowRunner.state.value)
        assertEquals(2, running.stepIndex)
        assertEquals(180.0, rig.target)
        assertEquals(190.0, rig.venty.effectiveTarget)
        // Asked for exactly that, so the check of the write does not take it for a change by someone else
        val log = rig.controller.runLog.drain()
        assertEquals(180.0, log.single { it.kind == EventKind.TargetSent }.celsius)
        assertTrue(log.any { it.kind == EventKind.TargetStillSet })
        end(rig)
    }

    /** While a refused mode is still on, the lowest target is no answer to what the step may heat to. */
    @Test
    fun heatToDoesNotSettleForTheLowestTargetOfARefusedMode() = runTest {
        for (reportDelayMs in listOf(0L, 200L))
            for (startAfterMs in 0L..1_200L step 40) {
                val rig = heating(90, 20) { 120.0 }
                rig.conn.hidesCurrentTemp = true
                rig.conn.reportDelayMs = reportDelayMs
                rig.modeButtonOnDevice()
                advanceTimeBy(startAfterMs)
                rig.controller.startWorkflow(workflow(WorkflowStep.SetTarget(115.0), WorkflowStep.Wait(600)))
                advanceTimeBy(120_000)
                val scene = "started after $startAfterMs ms, ${rig.conn.commands}"
                assertEquals(115.0, rig.target, scene)
                assertEquals(1, assertIs<RunState.Running>(rig.controller.workflowRunner.state.value, scene).stepIndex, scene)
                end(rig)
            }
    }

    /**
     * The same with the mode chosen while the step already waits, here for the device to cool down. The refused boost
     * heats to 121 °C with the lowest target, and the device reports that one as reached.
     */
    @Test
    fun heatToIsNotOverWithTheLowestTargetOfAModeChosenMeanwhile() = runTest {
        val rig = heating(81, 20) { 120.0 }
        rig.conn.hidesCurrentTemp = true
        advanceTimeBy(120_000)
        rig.controller.startWorkflow(workflow(WorkflowStep.SetTarget(41.0), WorkflowStep.Wait(600)))
        advanceTimeBy(1_000)
        // The way back to normal takes some seconds
        rig.conn.loseModeWrites = 2
        rig.modeButtonOnDevice()
        var reachedInBoost = false
        repeat(80) {
            advanceTimeBy(100)
            val s = rig.device.state.value
            reachedInBoost = reachedInBoost || s.heatMode == Boost && s.targetTemp == 40.0 && s.setpointReached
            assertEquals(0, assertIs<RunState.Running>(rig.controller.workflowRunner.state.value).stepIndex, "${rig.conn.commands}")
        }
        assertTrue(reachedInBoost, "otherwise this proves nothing")
        assertEquals(Normal, rig.mode)
        assertEquals(41.0, rig.target)
        end(rig)
    }

    /** The device does not leave the refused mode at all: the step ends with the reason instead of waiting on. */
    @Test
    fun heatToInARefusedModeThatStaysFails() = runTest {
        val rig = heating(90, 20) { 120.0 }
        rig.conn.loseModeWrites = 1_000
        rig.modeButtonOnDevice()
        advanceTimeBy(600)
        rig.controller.startWorkflow(workflow(WorkflowStep.SetTarget(115.0), WorkflowStep.Wait(600)))
        advanceTimeBy(30_000)
        val failed = assertIs<RunState.Failed>(rig.controller.workflowRunner.state.value)
        assertEquals(RunFailure.AboveLimit(LimitRefusal(Boost, coolestC = 130.0, limitC = 120.0)), failed.reason)
        end(rig)
    }

    @Test
    fun heatToFollowsALimitThatDropsWhileItWaits() = runTest {
        // A boost mode chosen on the device, or a lower limit
        for (byMode in listOf(true, false)) {
            var limit = 190.0
            val rig = heating(10, 20) { limit }
            rig.conn.hidesCurrentTemp = true
            rig.controller.startWorkflow(workflow(WorkflowStep.SetTarget(190.0), WorkflowStep.Wait(600)))
            advanceTimeBy(2_000)
            assertEquals(0, assertIs<RunState.Running>(rig.controller.workflowRunner.state.value).stepIndex)
            if (byMode) rig.modeButtonOnDevice() else limit = 170.0
            advanceTimeBy(120_000)
            val running = assertIs<RunState.Running>(rig.controller.workflowRunner.state.value)
            assertEquals(1, running.stepIndex, "by mode: $byMode, target ${rig.target}")
            end(rig)
        }
    }
}
