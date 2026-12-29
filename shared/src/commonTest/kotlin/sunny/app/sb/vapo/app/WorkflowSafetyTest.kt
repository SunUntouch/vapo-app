package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.RunFailureCode
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.limitOf
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** Workflows, waiting starts and the safety functions together (inbox/vapo-app#136), checked on what the device does. */
class WorkflowSafetyTest {
    private val volcano = DeviceModel.VolcanoHybrid
    private val heat = WorkflowStep.SetTarget(180.0, waitUntilReached = false)

    private fun workflow(vararg steps: WorkflowStep, heaterOffAtEnd: Boolean = false) =
        Workflow(name = "Long", steps = steps.toList(), heaterOffAtEnd = heaterOffAtEnd)

    // --- Safety switch-off ---

    private val watch = SafetySettings(heatWarnOn = true, heatWarnMin = 10, heatOffAfterWarn = true, heatOffGraceMin = 2)

    @Test
    fun theSafetySwitchOffEndsTheWorkflowAndNothingHeatsAgain() = runTest {
        val rig = safetyRig(volcano) { watch }
        rig.connect()
        val run = workflow(heat, WorkflowStep.Pump(60 * 60), WorkflowStep.SetTarget(190.0))
        rig.controller.startWorkflow(run)
        advanceTimeBy(12 * MINUTE + 5_000)
        assertEquals(RunState.Failed(run, RunFailure.SafetyOff), rig.controller.workflowRunner.state.value)
        assertEquals(AppMessage.SafetyHeaterOff("Long"), rig.controller.message.value)
        val log = rig.controller.runLog.drain()
        assertTrue(log.any { it.text == "safety-off" })
        assertEquals(RunFailureCode.SafetyOff, log.single { it.kind == EventKind.RunFailed }.failure)
        assertFalse((rig.sim as SimulatedVolcano).pumpOn)
        repeat(3 * 60) {
            advanceTimeBy(MINUTE)
            assertFalse(rig.heats)
        }
        // By hand it can be started again
        rig.controller.startWorkflow(run)
        advanceTimeBy(1_000)
        assertTrue(rig.heats)
        rig.controller.disconnect()
    }

    @Test
    fun heaterOffFromTheWarningEndsTheWorkflowToo() = runTest {
        val rig = safetyRig(volcano) { watch }
        rig.connect()
        rig.controller.startWorkflow(workflow(heat, WorkflowStep.Wait(30 * 60), WorkflowStep.SetTarget(190.0)))
        advanceTimeBy(10 * MINUTE + 5_000)
        assertNotNull(rig.controller.safety.warning.value)
        rig.controller.safety.heaterOffFromWarning()
        advanceTimeBy(60 * MINUTE)
        assertFalse(rig.heats)
        assertEquals(RunFailure.SafetyOff, assertIs<RunState.Failed>(rig.controller.workflowRunner.state.value).reason)
        rig.controller.disconnect()
    }

    // --- "Connect and heat" / "connect and start" that still waits ---

    /** Both ways to wait for a connection, each with the device out of reach. */
    private fun waiting(block: suspend TestScope.(SafetyRig) -> Unit) {
        for (heats in listOf(true, false))
            runTest {
                val rig = safetyRig(volcano) { SafetySettings() }
                rig.conn.failConnects = Int.MAX_VALUE
                if (heats)
                    rig.controller.connectAndHeat(rig.found)
                else
                    rig.controller.connectAndStart(rig.found, workflow(heat, WorkflowStep.Wait(60)))
                advanceTimeBy(10_000)
                block(rig)
                rig.controller.disconnect()
            }
    }

    private fun TestScope.inReach(rig: SafetyRig) {
        rig.conn.failConnects = 0
        advanceTimeBy(30_000)
    }

    @Test
    fun disconnectEndsAWaitingStart() = waiting { rig ->
        rig.controller.disconnect()
        advanceTimeBy(5_000)
        rig.controller.connect(rig.found)
        inReach(rig)
        assertFalse(rig.heats, "connected again by hand: ${rig.conn.commands}")
    }

    @Test
    fun anotherDeviceEndsAWaitingStart() = waiting { rig ->
        rig.controller.connect(rig.found.copy(address = "RIG:OTHER"))
        advanceTimeBy(5_000)
        rig.controller.connect(rig.found)
        inReach(rig)
        assertFalse(rig.heats)
    }

    @Test
    fun heaterOffEndsAWaitingStart() = waiting { rig ->
        rig.controller.setHeaterOn(false)
        inReach(rig)
        assertFalse(rig.heats)
    }

    @Test
    fun voiceStopEndsAWaitingStart() = waiting { rig ->
        rig.controller.runVoice("Stopp", emptyList(), TempUnit.Celsius)
        assertEquals(AppMessage.VoiceHeard("Stopp", true), rig.controller.message.value)
        inReach(rig)
        assertFalse(rig.heats)
    }

    /** Looking at the device or "connect now" goes well with the wish to heat. */
    @Test
    fun openingTheDeviceOrConnectNowKeepsAWaitingStart() = waiting { rig ->
        rig.controller.connect(rig.found)
        rig.controller.reconnect()
        inReach(rig)
        assertTrue(rig.heats)
    }

    @Test
    fun heaterOffWhileTheFirstValuesArriveWins() = runTest {
        val rig = safetyRig(volcano) { SafetySettings() }
        rig.controller.connectAndHeat(rig.found)
        advanceTimeBy(1_000)
        rig.controller.setHeaterOn(false)
        advanceTimeBy(20_000)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    // --- Idle switch-off of the hose ---

    private val hose = HoseSettings(enabled = true, idleOff = true, idleMinutes = 2)

    @Test
    fun theIdleSwitchOffWaitsForTheEndOfTheWorkflow() = runTest {
        val rig = safetyRig(volcano, hose) { SafetySettings() }
        rig.connect()
        rig.controller.startWorkflow(workflow(heat, WorkflowStep.Wait(10 * 60)))
        repeat(9) {
            advanceTimeBy(MINUTE)
            assertTrue(rig.heats)
            assertNull(rig.controller.hose.idleOffInSec.value)
        }
        // It ends with the heater on: from then on the idle time counts
        advanceTimeBy(MINUTE + 5_000)
        assertIs<RunState.Finished>(rig.controller.workflowRunner.state.value)
        advanceTimeBy(MINUTE + 45_000)
        assertTrue(rig.heats)
        advanceTimeBy(15_000)
        assertFalse(rig.heats)
        assertEquals(AppMessage.HoseIdleOff, rig.controller.message.value)
        rig.controller.disconnect()
    }

    @Test
    fun theIdleSwitchOffDoesNotShortenHeaterOffLater() = runTest {
        val rig = safetyRig(volcano, hose) { SafetySettings() }
        rig.connect()
        rig.controller.startThenHeaterOff(workflow(heat, WorkflowStep.Wait(60)), minutes = 5)
        advanceTimeBy(5 * MINUTE + 50_000)
        assertTrue(rig.heats)
        advanceTimeBy(20_000)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    /**
     * "Keep on while connected" with a Volcano that would switch itself off after 30 minutes, like the real one (the
     * simulation has no such timer).
     */
    private fun TestScope.keptAlive(hose: HoseSettings = HoseSettings()): SafetyRig {
        val rig = SafetyRig(this, volcano, { SafetySettings() }, hose, keepAlive = true)
        rig.connect()
        backgroundScope.launch {
            var left = 0
            var resets = -1
            while (true) {
                val seen = rig.conn.writes.count { it.first == VolcanoProtocol.AUTO_OFF_TIME }
                left = if (seen != resets || !rig.heats) 30 * 60 else left - 1
                resets = seen
                if (left == 0 && rig.conn.state.value == ConnectionState.Connected)
                    rig.sim.write(VolcanoProtocol.HEATER_OFF, VolcanoProtocol.TRIGGER, true)
                rig.conn.inject(VolcanoProtocol.AUTO_OFF_REMAINING, VolcanoProtocol.encodeU16(left))
                delay(1_000)
            }
        }
        return rig
    }

    /** The device's own switch-off counts again while the run waits for the user; the app no longer puts it off. */
    @Test
    fun keepAliveStopsWhileAWorkflowWaitsForTheUser() = runTest {
        for (paused in listOf(true, false)) {
            val rig = keptAlive()
            val step = if (paused) WorkflowStep.Wait(3 * 60 * 60) else WorkflowStep.WaitForTap()
            rig.controller.startWorkflow(workflow(heat, WorkflowStep.Wait(50 * 60), step))
            repeat(49) {
                advanceTimeBy(MINUTE)
                assertTrue(rig.heats, "a running workflow is kept alive")
            }
            if (paused)
                rig.controller.workflowRunner.pause()
            // The user has the full time from here on, wherever the timer was when the waiting began
            advanceTimeBy(29 * MINUTE)
            assertTrue(rig.heats, "a while for the user, paused: $paused")
            advanceTimeBy(3 * MINUTE)
            assertFalse(rig.heats, "paused: $paused")
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    /** The device switched itself off while the run waited: whoever continues then gets no balloon of cold air. */
    @Test
    fun aRunThatWentColdWhileWaitingDoesNotPump() = runTest {
        val tap = WorkflowStep.WaitForTap()
        val runs = listOf(
            "tap" to listOf(heat, tap, WorkflowStep.Pump(40)),
            "balloon" to listOf(heat, tap, WorkflowStep.FillBalloon("small", "Small", 40_000)),
            "pause while pumping" to listOf(heat, WorkflowStep.Pump(40)),
            "pause while waiting" to listOf(heat, WorkflowStep.Wait(40), WorkflowStep.Pump(40)),
        )
        for ((name, steps) in runs) {
            val rig = keptAlive()
            val pumps = { rig.conn.writes.count { it.first == VolcanoProtocol.PUMP_ON } }
            rig.controller.startWorkflow(workflow(*steps.toTypedArray()))
            advanceTimeBy(10_000)
            if (tap !in steps)
                rig.controller.workflowRunner.pause()
            advanceTimeBy(35 * MINUTE)
            assertFalse(rig.heats, name)
            val before = pumps()
            rig.controller.workflowRunner.continueTap()
            advanceTimeBy(MINUTE)
            assertEquals(before, pumps(), name)
            assertFalse(rig.heats, name)
            assertEquals(RunFailure.HeaterOffInWait, assertIs<RunState.Failed>(rig.controller.workflowRunner.state.value, name).reason)
            assertEquals(RunFailureCode.HeaterOffInWait, rig.controller.runLog.drain().single { it.kind == EventKind.RunFailed }.failure)
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    /** "Continue" before a step that heats is the user's wish to heat again, and a cold rinse stays possible. */
    @Test
    fun aRunGoesOnAfterTheWaitWhenItHeatsAgainOrWasNeverHot() = runTest {
        val tap = WorkflowStep.WaitForTap()
        for (steps in listOf(listOf(heat, tap, heat, WorkflowStep.Pump(20)), listOf(tap, WorkflowStep.Pump(20)))) {
            val rig = keptAlive()
            val run = workflow(*steps.toTypedArray())
            rig.controller.startWorkflow(run)
            advanceTimeBy(35 * MINUTE)
            assertFalse(rig.heats)
            rig.controller.workflowRunner.continueTap()
            advanceTimeBy(10_000)
            assertTrue((rig.sim as SimulatedVolcano).pumpOn)
            advanceTimeBy(MINUTE)
            assertEquals(RunState.Finished(run), rig.controller.workflowRunner.state.value)
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    /** The only extension of a waiting is repeated when its write failed. */
    @Test
    fun aFailedExtensionAtTheStartOfAWaitIsRepeated() = runTest {
        val rig = keptAlive()
        rig.controller.startWorkflow(workflow(heat, WorkflowStep.Wait(20 * 60), WorkflowStep.WaitForTap()))
        advanceTimeBy(20 * MINUTE - 5_000)
        val extensions = { rig.conn.writes.count { it.first == VolcanoProtocol.AUTO_OFF_TIME } }
        val before = extensions()
        rig.conn.refuses = { uuid, _ -> uuid == VolcanoProtocol.AUTO_OFF_TIME }
        advanceTimeBy(8_000)
        assertEquals(before + 1, extensions())
        rig.conn.refuses = { _, _ -> false }
        advanceTimeBy(MINUTE)
        assertEquals(before + 2, extensions(), "once more, and only once after it worked")
        rig.controller.disconnect()
    }

    /** Nobody comes back: paused or waiting for "continue", the run has no end of its own. */
    @Test
    fun aPausedOrWaitingWorkflowIsNotKeptHotForever() = runTest {
        for (paused in listOf(true, false)) {
            val rig = keptAlive(hose.copy(idleMinutes = 25))
            val step = if (paused) WorkflowStep.Wait(60) else WorkflowStep.WaitForTap("Change the balloon")
            rig.controller.startWorkflow(workflow(heat, step, WorkflowStep.SetTarget(190.0), WorkflowStep.Wait(60 * 60)))
            advanceTimeBy(10_000)
            if (paused)
                rig.controller.workflowRunner.pause()
            advanceTimeBy(24 * MINUTE)
            assertTrue(rig.heats, "paused: $paused")
            advanceTimeBy(2 * MINUTE)
            assertFalse(rig.heats, "paused: $paused")
            assertEquals(AppMessage.HoseIdleOff, rig.controller.message.value)
            assertEquals(RunFailure.HoseIdle, assertIs<RunState.Failed>(rig.controller.workflowRunner.state.value).reason)
            rig.controller.workflowRunner.continueTap()
            repeat(60) {
                advanceTimeBy(MINUTE)
                assertFalse(rig.heats, "again by itself, paused: $paused")
            }
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    @Test
    fun aLongWaitStepOrAShortPauseIsNotCut() = runTest {
        val rig = keptAlive(hose.copy(idleMinutes = 45))
        rig.controller.startWorkflow(workflow(heat, WorkflowStep.Wait(60 * 60), WorkflowStep.Wait(60 * 60)))
        repeat(100) {
            advanceTimeBy(MINUTE)
            assertTrue(rig.heats, "after $it minutes")
        }
        rig.controller.workflowRunner.pause()
        // Shorter than the device's own switch-off, which counts during the pause
        advanceTimeBy(28 * MINUTE)
        rig.controller.workflowRunner.resume()
        repeat(19) {
            advanceTimeBy(MINUTE)
            assertTrue(rig.heats, "$it minutes after the pause")
        }
        assertIs<RunState.Running>(rig.controller.workflowRunner.state.value)
        rig.controller.disconnect()
    }

    // --- Writing the target limit back ---

    @Test
    fun theLimitIsWrittenBackUntilTheDeviceTakesIt() = runTest {
        for (model in listOf(volcano, DeviceModel.Venty)) {
            val rig = safetyRig(model) { limitOf(model, 180.0) }
            rig.connect()
            rig.conn.dropTargetWrites = 10
            rig.targetOnDevice(205.0)
            advanceTimeBy(14_000)
            assertEquals(AppMessage.TargetLimited(180.0), rig.controller.message.value)
            rig.controller.clearMessage()
            val quick = rig.conn.targets.size
            assertTrue(quick <= 5, "$model: $quick")
            advanceTimeBy(MINUTE)
            assertTrue(rig.conn.targets.size - quick in 3..5, "a calm rhythm, $model: ${rig.conn.targets.size - quick}")
            advanceTimeBy(2 * MINUTE)
            assertEquals(180.0, rig.device.state.value.targetTemp, "$model")
            assertNull(rig.controller.message.value, "told once")
            val done = rig.conn.targets.size
            advanceTimeBy(5 * MINUTE)
            assertEquals(done, rig.conn.targets.size)
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    @Test
    fun theLimitIsWrittenBackAlsoAfterAConnectionLoss() = runTest {
        val rig = safetyRig(volcano) { limitOf(volcano, 180.0) }
        rig.connect()
        rig.conn.dropTargetWrites = 6
        rig.targetOnDevice(205.0)
        advanceTimeBy(5_000)
        rig.sim.disconnect()
        advanceTimeBy(2 * MINUTE)
        assertEquals("180.0", VolcanoProtocol.decodeTemp(rig.sim.read(VolcanoProtocol.TARGET_TEMP)).toString())
        rig.controller.disconnect()
    }

    /** 30 °C: only a file can hold such a limit; the devices go down to 40 °C. */
    @Test
    fun aLimitTheDeviceCannotReachIsWrittenAndToldOnce() = runTest {
        val rig = safetyRig(volcano) { limitOf(volcano, 30.0) }
        rig.connect()
        advanceTimeBy(5_000)
        assertEquals(listOf(40.0), rig.conn.targets)
        assertEquals(AppMessage.TargetLimited(40.0), rig.controller.message.value)
        rig.controller.clearMessage()
        repeat(3) {
            rig.controller.togglePump()
            rig.controller.toggleHeater()
            advanceTimeBy(10_000)
        }
        assertEquals(listOf(40.0), rig.conn.targets)
        assertNull(rig.controller.message.value)
        rig.controller.disconnect()
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
