package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * No "pump off" or "heater off" may get lost (inbox/vapo-app#134): the whole controller against the
 * simulated devices, with writes that fail or vanish and connections that drop. The asserts look at
 * what the simulated device really does, not at the app's idea of it.
 */
class SwitchOffPathsTest {

    private val SafetyRig.volcano get() = sim as SimulatedVolcano

    private fun TestScope.volcano(
        pumpLimitMs: Long? = null, hose: HoseSettings = HoseSettings(), safety: SafetySettings = SafetySettings(),
    ) = SafetyRig(this, DeviceModel.VolcanoHybrid, { safety }, hose, pumpLimitMs).also { it.connect() }

    private fun pumpFor(seconds: Int, heaterOffAtEnd: Boolean = false) =
        Workflow(id = "pump", name = "Pump", steps = listOf(WorkflowStep.Pump(seconds)), heaterOffAtEnd = heaterOffAtEnd)

    /** The link drops; the next [attempts] attempts to come back fail. */
    private suspend fun SafetyRig.drop(attempts: Int = 0) {
        conn.failConnects = attempts
        sim.disconnect()
    }

    // --- Workflow ---

    @Test
    fun aPumpStepCancelledWhileSwitchingOnStillSwitchesOff() = runTest {
        val rig = volcano()
        rig.conn.pumpOnDelayMs = 0
        rig.controller.startWorkflow(pumpFor(60))
        // The simulated write takes 20 ms: cancelled while it is on its way. The device got the bytes.
        advanceTimeBy(10)
        assertTrue(rig.conn.writes.any { it.first == VolcanoProtocol.PUMP_ON })
        rig.controller.workflowRunner.cancel()
        rig.sim.write(VolcanoProtocol.PUMP_ON, byteArrayOf(0), true)
        advanceTimeBy(3_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    @Test
    fun aRefusedPumpOffAfterAWorkflowIsSentAgain() = runTest {
        val rig = volcano()
        rig.controller.startWorkflow(pumpFor(10))
        advanceTimeBy(5_000)
        assertTrue(rig.volcano.pumpOn)
        rig.conn.failOffWrites = 1
        rig.controller.workflowRunner.cancel()
        advanceTimeBy(3_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    @Test
    fun aConnectionLostWhilePumpingStopsThePumpAfterTheReconnect() = runTest {
        val rig = volcano()
        rig.controller.startWorkflow(pumpFor(60))
        advanceTimeBy(5_000)
        rig.drop(attempts = 2)
        advanceTimeBy(5_000)
        assertIs<RunState.Failed>(rig.controller.workflowRunner.state.value)
        assertTrue(rig.volcano.pumpOn, "nobody could tell the device")

        // 8 s after the switch-off was owed the user hears that it is not confirmed
        advanceTimeBy(2_900)
        assertNull(rig.controller.message.value)
        advanceTimeBy(200)
        assertEquals(AppMessage.SwitchOffOpen(SwitchPart.Pump), rig.controller.message.value)

        // Third attempt connects at 3 + 5 s
        advanceTimeBy(3_000)
        assertEquals(ConnectionState.Connected, rig.device.connectionState.value)
        assertFalse(rig.volcano.pumpOn)
        assertEquals(AppMessage.SwitchedOffLate(SwitchPart.Pump), rig.controller.message.value)

        // Switched on by hand at the device afterwards: stays on
        rig.sim.write(VolcanoProtocol.PUMP_ON, byteArrayOf(0), true)
        advanceTimeBy(60_000)
        assertTrue(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    @Test
    fun thePumpSwitchedOnInTheAppAfterAReconnectStaysOn() = runTest {
        val rig = volcano()
        rig.controller.startWorkflow(pumpFor(60))
        advanceTimeBy(5_000)
        rig.drop(attempts = 1)
        rig.conn.failOffWrites = 1_000
        advanceTimeBy(4_000)
        assertTrue(rig.controller.owedOff.isOwed(rig.found.address, SwitchPart.Pump), "connected, but not off yet")
        rig.controller.setPumpManual(true)
        rig.conn.failOffWrites = 0
        advanceTimeBy(30_000)
        assertTrue(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    /** B9: before, an Error left the run "running" and the heater on. */
    @Test
    fun anErrorInAWorkflowStillSwitchesPumpAndHeaterOff() = runTest {
        val rig = volcano()
        rig.controller.setHeaterOn(true)
        rig.controller.startWorkflow(
            Workflow(
                name = "Broken", heaterOffAtEnd = true,
                steps = listOf(WorkflowStep.Pump(5), WorkflowStep.Wait(1), WorkflowStep.SetTarget(180.0)),
            ),
        )
        advanceTimeBy(3_000)
        rig.conn.failWith = NotImplementedError("NoClassDefFoundError")
        advanceTimeBy(5_000)
        val failed = assertIs<RunState.Failed>(rig.controller.workflowRunner.state.value)
        assertIs<RunFailure.Error>(failed.reason)
        rig.conn.failWith = null
        advanceTimeBy(3_000)
        assertFalse(rig.volcano.pumpOn)
        assertFalse(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    @Test
    fun aFailingLoggerNeverKeepsACommandFromTheDevice() = runTest {
        val rig = volcano(pumpLimitMs = 3_000)
        rig.controller.bleLog.mirror = { throw NotImplementedError("logcat") }
        rig.controller.bleLog.addListener { error("listener") }
        rig.controller.setPumpManual(true)
        advanceTimeBy(1_000)
        assertTrue(rig.volcano.pumpOn)
        advanceTimeBy(3_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    // --- Pump with a time limit ---

    @Test
    fun theBalloonLimitIsOnlyReportedOnceThePumpIsReallyOff() = runTest {
        val rig = volcano(pumpLimitMs = 5_000)
        rig.controller.setPumpManual(true)
        advanceTimeBy(4_000)
        rig.conn.loseOffWrites = 1
        advanceTimeBy(1_500)
        assertTrue(rig.volcano.pumpOn, "the first switch-off vanished")
        assertNull(rig.controller.message.value)
        advanceTimeBy(4_000)
        assertFalse(rig.volcano.pumpOn)
        assertEquals(AppMessage.PumpAutoStopped, rig.controller.message.value)
        rig.controller.disconnect()
    }

    @Test
    fun aLimitThatEndsWithoutAConnectionStopsThePumpAfterTheReconnect() = runTest {
        val rig = volcano(pumpLimitMs = 5_000)
        rig.controller.setPumpManual(true)
        advanceTimeBy(3_000)
        rig.drop(attempts = 3)
        advanceTimeBy(11_000)
        assertTrue(rig.volcano.pumpOn)
        assertEquals(AppMessage.SwitchOffOpen(SwitchPart.Pump), rig.controller.message.value, "not \"pump stopped\"")
        advanceTimeBy(10_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    /** B2: before, the timer gave up 2 s after the switch-on, and the pump then started without one. */
    @Test
    fun aPumpThatStartsLateIsStillStoppedAtTheLimit() = runTest {
        val rig = volcano(pumpLimitMs = 8_000)
        rig.conn.pumpOnDelayMs = 4_500
        rig.controller.setPumpManual(true)
        advanceTimeBy(6_000)
        assertTrue(rig.volcano.pumpOn)
        advanceTimeBy(3_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    @Test
    fun aRefusedPumpOffByHandIsSentAgain() = runTest {
        val rig = volcano(pumpLimitMs = 60_000)
        rig.controller.setPumpManual(true)
        advanceTimeBy(2_000)
        rig.conn.failOffWrites = 2
        rig.controller.setPumpManual(false)
        advanceTimeBy(6_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    @Test
    fun aPumpStoppedAtTheDeviceEndsTheLimit() = runTest {
        val rig = volcano(pumpLimitMs = 30_000)
        rig.controller.setPumpManual(true)
        advanceTimeBy(5_000)
        rig.sim.write(VolcanoProtocol.PUMP_OFF, byteArrayOf(0), true)
        advanceTimeBy(10_000)
        assertNull(rig.controller.pumpAutoStopInSec.value)
        // Later on again at the device: the old limit is history
        rig.sim.write(VolcanoProtocol.PUMP_ON, byteArrayOf(0), true)
        advanceTimeBy(60_000)
        assertTrue(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    // --- Disconnect ---

    @Test
    fun disconnectStopsATimedPumpBeforeTheConnectionCloses() = runTest {
        val starts = mapOf<String, (VapoController) -> Unit>(
            "limit" to { it.setPumpManual(true) },
            "burst" to { it.pumpFor(20_000) },
            "measure" to { it.startBalloonMeasure() },
        )
        for ((name, start) in starts) {
            val rig = volcano(pumpLimitMs = 40_000)
            start(rig.controller)
            advanceTimeBy(2_000)
            assertTrue(rig.volcano.pumpOn, name)
            // Also when the first try is refused
            rig.conn.failOffWrites = 1
            rig.controller.disconnect()
            advanceTimeBy(4_000)
            assertFalse(rig.volcano.pumpOn, name)
            assertEquals(ConnectionState.Disconnected, rig.sim.state.value, name)
            assertNull(rig.controller.pumpAutoStopInSec.value, name)
            assertNull(rig.controller.balloonMeasureMs.value, name)
        }
    }

    @Test
    fun disconnectLeavesAPumpWithoutALimitAlone() = runTest {
        val rig = volcano()
        rig.controller.setPumpManual(true)
        advanceTimeBy(2_000)
        rig.controller.disconnect()
        advanceTimeBy(10_000)
        assertTrue(rig.volcano.pumpOn)
    }

    @Test
    fun disconnectIsBoundedWhenBluetoothHangsAndTheNextConnectionCatchesUp() = runTest {
        val rig = volcano()
        rig.controller.pumpFor(20_000)
        advanceTimeBy(2_000)
        rig.conn.failOffWrites = 1_000
        rig.controller.disconnect()
        advanceTimeBy(3_500)
        assertEquals(ConnectionState.Disconnected, rig.sim.state.value)
        assertTrue(rig.volcano.pumpOn)

        rig.conn.failOffWrites = 0
        rig.connect()
        assertFalse(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }

    /** A4: the switch-off of a measurement went to whatever device was active by then. */
    @Test
    fun choosingAnotherDeviceStopsTheMeasurementOnTheOldOne() = runTest {
        val noHardware = object : BlePlatform {
            override val scanner = object : BleScanner {
                override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
            }
            override fun connectionTo(address: String): BleConnection = error("no hardware")
        }
        val platform = DemoBlePlatform(noHardware, backgroundScope) { true }
        val c = VapoController(platform, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(2_000)
        c.startBalloonMeasure()
        advanceTimeBy(2_000)
        val volcano = platform.connectionTo(DemoBlePlatform.VOLCANO_ADDRESS) as SimulatedVolcano
        assertTrue(volcano.pumpOn)

        c.connect(FoundDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, -45, DeviceModel.Venty))
        advanceTimeBy(5_000)
        assertFalse(volcano.pumpOn)
        assertNull(c.message.value, "nothing was sent to the Venty")
        assertEquals(DemoBlePlatform.VENTY_ADDRESS, c.activeDevice.value?.address)
        c.disconnect()
    }

    // --- Shutdown (closing the Windows app) ---

    @Test
    fun shutdownEndsWorkflowPumpAndHeaterAndDisconnects() = runTest {
        val rig = volcano()
        rig.controller.setHeaterOn(true)
        advanceTimeBy(500)
        rig.controller.startWorkflow(pumpFor(60, heaterOffAtEnd = true))
        advanceTimeBy(5_000)
        assertTrue(rig.volcano.pumpOn && rig.volcano.heaterOn)

        val startedAt = testScheduler.currentTime
        assertTrue(rig.controller.shutdown())
        assertTrue(testScheduler.currentTime - startedAt < 2_000, "took ${testScheduler.currentTime - startedAt} ms")
        assertFalse(rig.volcano.pumpOn)
        assertFalse(rig.volcano.heaterOn)
        assertEquals(ConnectionState.Disconnected, rig.sim.state.value)
        assertTrue(rig.controller.shutdown(), "nothing left to do")
    }

    /** Disconnecting leaves these on, for the app or another one to pick up again. After the end of the app nobody can. */
    @Test
    fun shutdownAlsoEndsWhatDisconnectWouldLeaveOn() = runTest {
        // A pump switched on by hand, without a limit
        val byHand = volcano()
        byHand.controller.setPumpManual(true)
        advanceTimeBy(1_000)
        assertTrue(byHand.volcano.pumpOn)
        byHand.controller.shutdown()
        assertFalse(byHand.volcano.pumpOn)

        // The heater under a running workflow that would leave it on at its end
        val workflow = volcano()
        val steps = listOf(WorkflowStep.Heater(true), WorkflowStep.Wait(600))
        workflow.controller.startWorkflow(Workflow(id = "w", name = "W", steps = steps, heaterOffAtEnd = false))
        advanceTimeBy(2_000)
        assertTrue(workflow.volcano.heaterOn)
        assertFalse(workflow.controller.heaterStaysOn, "no question needed")
        workflow.controller.shutdown()
        assertFalse(workflow.volcano.heaterOn)
    }

    @Test
    fun shutdownLeavesAHeaterSwitchedOnByHandToTheUser() = runTest {
        for (heaterOff in listOf(false, true)) {
            val rig = volcano()
            assertFalse(rig.controller.heaterStaysOn)
            rig.controller.setHeaterOn(true)
            advanceTimeBy(1_000)
            assertTrue(rig.controller.heaterStaysOn)
            assertTrue(rig.controller.shutdown(heaterOff))
            assertEquals(!heaterOff, rig.volcano.heaterOn)
            assertTrue(rig.controller.owedOff.open.value.isEmpty())
        }
    }

    @Test
    fun aPlannedSwitchOffNeedsNoQuestionBeforeClosing() = runTest {
        val rig = volcano()
        val steps = listOf(WorkflowStep.Heater(true), WorkflowStep.Wait(5))
        rig.controller.startThenHeaterOff(Workflow(id = "w", name = "W", steps = steps, heaterOffAtEnd = false), minutes = 10)
        advanceTimeBy(10_000)
        assertFalse(rig.controller.workflowRunner.isRunning)
        assertFalse(rig.controller.heaterStaysOn)
        rig.controller.shutdown()
        assertFalse(rig.volcano.heaterOn)
    }

    /** What the desktop app shows the user before it ends. */
    @Test
    fun aSwitchOffThatIsNotConfirmedStaysOwedAfterShutdown() = runTest {
        val rig = volcano()
        rig.controller.setHeaterOn(true)
        advanceTimeBy(1_000)
        rig.conn.loseOffWrites = 100
        rig.controller.shutdown(heaterOff = true)
        assertTrue(rig.volcano.heaterOn)
        assertEquals(listOf(SwitchPart.Heater), rig.controller.owedOff.open.value.map { it.part })
    }

    @Test
    fun shutdownDoesNotWaitForeverWhenBluetoothHangs() = runTest {
        val rig = volcano()
        rig.controller.startWorkflow(pumpFor(60, heaterOffAtEnd = true))
        advanceTimeBy(5_000)
        rig.conn.hangs = true
        val startedAt = testScheduler.currentTime
        val done = backgroundScope.async { rig.controller.shutdown() }
        advanceTimeBy(6_100)
        assertTrue(done.isCompleted, "still waiting after ${testScheduler.currentTime - startedAt} ms")
        assertFalse(done.await())
    }

    // --- Heater ---

    @Test
    fun aRefusedHeaterOffByHandIsSentAgainOnBothDevices() = runTest {
        for (model in listOf(DeviceModel.VolcanoHybrid, DeviceModel.Venty)) {
            val rig = SafetyRig(this, model, { SafetySettings() }, HoseSettings()).also { it.connect() }
            fun heats() = if (model == DeviceModel.Venty) (rig.sim as SimulatedVenty).heaterOn else rig.volcano.heaterOn
            rig.controller.setHeaterOn(true)
            advanceTimeBy(3_000)
            assertTrue(heats(), "$model")
            rig.conn.failOffWrites = 1
            rig.conn.loseOffWrites = 1
            rig.controller.toggleHeater()
            advanceTimeBy(1_000)
            assertTrue(heats(), "$model")
            advanceTimeBy(11_000)
            assertFalse(heats(), "$model")
            assertFalse(rig.controller.owedOff.isOwed(rig.found.address, SwitchPart.Heater), "$model")
            rig.controller.disconnect()
        }
    }

    @Test
    fun aHeatModeChosenAfterARefusedSwitchOffWins() = runTest {
        val rig = SafetyRig(this, DeviceModel.Venty, { SafetySettings() }, HoseSettings()).also { it.connect() }
        rig.controller.setHeatMode(HeatMode.Normal)
        advanceTimeBy(3_000)
        rig.conn.failOffWrites = 1
        rig.controller.setHeaterOn(false)
        advanceTimeBy(500)
        rig.controller.setHeatMode(HeatMode.Boost)
        advanceTimeBy(30_000)
        assertTrue((rig.sim as SimulatedVenty).heaterOn)
        assertEquals(HeatMode.Boost, rig.device.state.value.heatMode)
        rig.controller.disconnect()
    }

    /** A6: before, one lost write left the heater on for another 30 minutes while the app said "off". */
    @Test
    fun theSafetySwitchOffIsReportedOnlyWhenTheHeaterIsOff() = runTest {
        val rig = volcano(safety = SafetySettings(heatWarnOn = true, heatWarnMin = 10, heatOffAfterWarn = true, heatOffGraceMin = 2))
        val events = mutableListOf<SafetyEvent>()
        backgroundScope.launch { rig.controller.safety.events.toList(events) }
        rig.controller.setHeaterOn(true)
        advanceTimeBy(11 * 60_000L)
        rig.conn.failOffWrites = 6
        advanceTimeBy(60_000L + 9_000)
        assertTrue(rig.volcano.heaterOn)
        assertFalse(SafetyEvent.HeaterOff() in events)
        assertEquals(AppMessage.SwitchOffOpen(SwitchPart.Heater), rig.controller.message.value)

        advanceTimeBy(8_000)
        assertFalse(rig.volcano.heaterOn)
        assertEquals(1, events.count { it == SafetyEvent.HeaterOff() })
        rig.controller.disconnect()
    }

    @Test
    fun theHoseIdleSwitchOffIsReportedOnlyWhenTheHeaterIsOff() = runTest {
        val rig = volcano(hose = HoseSettings(enabled = true, idleOff = true, idleMinutes = 2))
        rig.controller.setHeaterOn(true)
        advanceTimeBy(119_000)
        rig.conn.loseOffWrites = 1
        advanceTimeBy(2_500)
        assertTrue(rig.volcano.heaterOn)
        assertNull(rig.controller.message.value)
        advanceTimeBy(5_000)
        assertFalse(rig.volcano.heaterOn)
        assertEquals(AppMessage.HoseIdleOff, rig.controller.message.value)
        rig.controller.disconnect()
    }
}
