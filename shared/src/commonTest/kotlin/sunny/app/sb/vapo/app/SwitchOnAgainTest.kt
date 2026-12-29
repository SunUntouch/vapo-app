package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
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
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * A deliberate "on" against a switch-off that is still open (inbox/vapo-app#134): right after an "off" it has
 * to reach the device, although the state may still show the old "on"; without a connection it must not drop
 * the switch-off. The asserts look at what the simulated device really does.
 */
class SwitchOnAgainTest {

    private val SafetyRig.volcano get() = sim as SimulatedVolcano
    private val SafetyRig.venty get() = sim as SimulatedVenty

    private fun TestScope.volcano(pumpLimitMs: Long? = null) =
        SafetyRig(this, DeviceModel.VolcanoHybrid, { SafetySettings() }, HoseSettings(), pumpLimitMs).also { it.connect() }

    /** A connected Venty heating in [mode]. */
    private fun TestScope.ventyIn(mode: HeatMode): SafetyRig {
        val rig = safetyRig(DeviceModel.Venty) { SafetySettings() }
        rig.connect()
        rig.controller.setHeatMode(mode)
        advanceTimeBy(5_000)
        assertEquals(mode, rig.device.state.value.heatMode)
        return rig
    }

    private fun workflow(vararg steps: WorkflowStep, heaterOffAtEnd: Boolean = false) =
        Workflow(name = "Test", steps = steps.toList(), heaterOffAtEnd = heaterOffAtEnd)

    // --- Venty: it reports a mode only up to half a second later, and a mode the state shows is not sent ---

    @Test
    fun aVentyWorkflowThatReplacesAnotherHeats() = runTest {
        val heat = WorkflowStep.SetTarget(180.0, waitUntilReached = false)
        val firstSteps = mapOf(
            "target" to heat,
            "heater" to WorkflowStep.Heater(true),
            "mode" to WorkflowStep.SetHeatMode(HeatMode.Normal),
        )
        for ((name, step) in firstSteps) {
            val rig = safetyRig(DeviceModel.Venty) { SafetySettings() }
            rig.connect()
            rig.controller.startWorkflow(workflow(heat, WorkflowStep.Wait(300), heaterOffAtEnd = true))
            advanceTimeBy(5_000)
            assertTrue(rig.venty.heaterOn, name)
            rig.controller.startWorkflow(workflow(step, WorkflowStep.Wait(300)))
            advanceTimeBy(5_000)
            assertTrue(rig.conn.writes.any { rig.conn.isOff(it.first, it.second) }, name)
            assertTrue(rig.venty.heaterOn, name)
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    @Test
    fun theVentyHeatsAgainRightAfterHeaterOff() = runTest {
        for (pauseMs in listOf(0L, 10L, 100L, 400L, 700L)) {
            val rig = ventyIn(HeatMode.Normal)
            rig.controller.setHeaterOn(false)
            advanceTimeBy(pauseMs)
            rig.controller.setHeaterOn(true)
            advanceTimeBy(10_000)
            assertTrue(rig.venty.heaterOn, "$pauseMs ms")
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    @Test
    fun theVentyIsInBoostAgainRightAfterHeaterOff() = runTest {
        for (pauseMs in listOf(0L, 10L, 100L, 400L, 700L)) {
            val rig = ventyIn(HeatMode.Boost)
            rig.controller.setHeaterOn(false)
            advanceTimeBy(pauseMs)
            rig.controller.setHeatMode(HeatMode.Boost)
            advanceTimeBy(10_000)
            assertEquals(HeatMode.Boost, rig.device.state.value.heatMode, "$pauseMs ms")
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    /** The "off" vanished: the Venty still is in boost, where the same mode again would move it on to superboost. */
    @Test
    fun aLostHeaterOffTakenBackLeavesTheBoostModeAsItIs() = runTest {
        val rig = ventyIn(HeatMode.Boost)
        rig.conn.loseOffWrites = 1
        rig.controller.setHeaterOn(false)
        advanceTimeBy(100)
        rig.controller.setHeatMode(HeatMode.Boost)
        advanceTimeBy(30_000)
        assertEquals(HeatMode.Boost, rig.device.state.value.heatMode)
        rig.controller.disconnect()
    }

    @Test
    fun theLastOfSeveralQuickTapsCounts() = runTest {
        val rig = ventyIn(HeatMode.Normal)
        rig.controller.setHeaterOn(false)
        advanceTimeBy(100)
        rig.controller.setHeaterOn(true)
        advanceTimeBy(100)
        rig.controller.setHeaterOn(false)
        advanceTimeBy(20_000)
        assertFalse(rig.venty.heaterOn)
        rig.controller.disconnect()
    }

    /**
     * The first "off" is lost, so the "on" waits for the device for some seconds. The second "off" can be sent and
     * confirmed within that time: nothing is owed any more, and still it is the last wish.
     */
    @Test
    fun anOffThatIsThroughBeforeTheWaitingOnStillWins() = runTest {
        val heatAgain = mapOf<String, (VapoController) -> Unit>(
            "tap" to { it.setHeaterOn(true) },
            "mode" to { it.setHeatMode(HeatMode.Boost) },
            "workflow" to { it.startWorkflow(workflow(WorkflowStep.Heater(true), WorkflowStep.Wait(300))) },
        )
        for ((name, on) in heatAgain) {
            for (pauseMs in 100L..3_100L step 250) {
                val rig = ventyIn(HeatMode.Normal)
                rig.conn.loseOffWrites = 1
                rig.controller.setHeaterOn(false)
                advanceTimeBy(100)
                on(rig.controller)
                advanceTimeBy(pauseMs)
                rig.controller.setHeaterOn(false)
                advanceTimeBy(15_000)
                assertFalse(rig.venty.heaterOn, "$name, $pauseMs ms")
                rig.controller.disconnect()
                advanceTimeBy(10_000)
            }
        }
    }

    @Test
    fun aWorkflowStoppedWhileItsSwitchOnWaitsLeavesTheHeaterOff() = runTest {
        val rig = ventyIn(HeatMode.Normal)
        rig.conn.loseOffWrites = 1
        rig.controller.setHeaterOn(false)
        advanceTimeBy(100)
        rig.controller.startWorkflow(workflow(WorkflowStep.Heater(true), WorkflowStep.Wait(300)))
        advanceTimeBy(500)
        assertFalse(rig.controller.owedOff.isOwed(rig.found.address, SwitchPart.Heater))
        rig.controller.workflowRunner.cancel()
        advanceTimeBy(15_000)
        assertFalse(rig.venty.heaterOn)
        rig.controller.disconnect()
    }

    // --- Without a connection "on" cannot be sent ---

    @Test
    fun onWithoutAConnectionKeepsTheOpenSwitchOff() = runTest {
        val taps = mapOf<String, (VapoController) -> Unit>(
            "heater" to { it.setHeaterOn(true) },
            "mode" to { it.setHeatMode(HeatMode.Boost) },
        )
        for ((name, tap) in taps) {
            val rig = ventyIn(HeatMode.Normal)
            rig.conn.failConnects = 1
            rig.sim.disconnect()
            advanceTimeBy(100)
            rig.controller.setHeaterOn(false)
            tap(rig.controller)
            assertEquals(AppMessage.NoDevice, rig.controller.message.value, name)
            advanceTimeBy(15_000)
            assertFalse(rig.venty.heaterOn, name)
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    @Test
    fun pumpOnWithoutAConnectionKeepsTheOpenSwitchOffAndTheLimit() = runTest {
        val taps = mapOf<String, (VapoController) -> Unit>(
            "manual" to { it.setPumpManual(true) },
            "burst" to { it.pumpFor(20_000) },
            "measure" to { it.startBalloonMeasure() },
        )
        for ((name, tap) in taps) {
            for (offIsOwed in listOf(true, false)) {
                val rig = volcano(pumpLimitMs = 10_000)
                rig.controller.setPumpManual(true)
                advanceTimeBy(2_000)
                rig.conn.failConnects = 1
                rig.sim.disconnect()
                advanceTimeBy(100)
                if (offIsOwed)
                    rig.controller.setPumpManual(false)
                tap(rig.controller)
                assertEquals(AppMessage.NoDevice, rig.controller.message.value, name)
                advanceTimeBy(15_000)
                assertFalse(rig.volcano.pumpOn, "$name, off owed: $offIsOwed")
                rig.controller.disconnect()
                advanceTimeBy(10_000)
            }
        }
    }

    /** A widget that still shows "off" sends "on" once more; before, the balloon was filled for the full time again. */
    @Test
    fun onForARunningPumpKeepsItsEnd() = runTest {
        for (late in listOf(100L, 4_000L))
            for (burst in listOf(false, true))
            {
                val rig = volcano(pumpLimitMs = if (burst) null else 5_000)
                if (burst) rig.controller.pumpFor(5_000) else rig.controller.setPumpManual(true)
                advanceTimeBy(late)
                rig.controller.setPumpManual(true)
                advanceTimeBy(4_800 - late)
                assertTrue(rig.volcano.pumpOn, "second tap after $late ms, burst $burst")
                advanceTimeBy(2_000)
                assertFalse(rig.volcano.pumpOn, "second tap after $late ms, burst $burst")
                rig.controller.disconnect()
            }
    }

    /** A device whose heater is still on although a switch-off is owed; it is disconnected. */
    private suspend fun TestScope.heaterOwedOff(model: DeviceModel = DeviceModel.VolcanoHybrid): SafetyRig {
        val rig = safetyRig(model) { SafetySettings() }
        rig.connect()
        rig.controller.setHeaterOn(true)
        advanceTimeBy(3_000)
        rig.conn.failConnects = 1_000
        rig.sim.disconnect()
        advanceTimeBy(100)
        rig.controller.setHeaterOn(false)
        rig.controller.disconnect()
        advanceTimeBy(5_000)
        assertTrue(rig.heats)
        return rig
    }

    /** Between the connection and "heater on" the first values are read; what happens then must not lose the off. */
    @Test
    fun connectAndHeatInterruptedRightAfterConnectingStillSwitchesOff() = runTest {
        for (model in listOf(DeviceModel.VolcanoHybrid, DeviceModel.Venty)) {
            for (byUser in listOf(true, false)) {
                val name = "$model, disconnected by the user: $byUser"
                val rig = heaterOwedOff(model)
                rig.conn.failConnects = 0
                rig.conn.readDelayMs = 30
                rig.controller.connectAndHeat(rig.found)
                rig.device.connectionState.first { it == ConnectionState.Connected }
                advanceTimeBy(20)
                assertFalse(rig.controller.owedOff.isOwed(rig.found.address, SwitchPart.Heater), name)
                rig.conn.failConnects = 1
                if (byUser) rig.controller.disconnect() else rig.sim.disconnect()
                advanceTimeBy(2_500)
                assertTrue(rig.controller.owedOff.isOwed(rig.found.address, SwitchPart.Heater), name)
                if (byUser)
                    rig.controller.connect(rig.found)
                advanceTimeBy(20_000)
                assertFalse(rig.heats, name)
                rig.controller.disconnect()
                advanceTimeBy(10_000)
            }
        }
    }

    @Test
    fun aCommandForAfterConnectingNeverGoesToAnotherDevice() = runTest {
        val volcano = FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid)
        val venty = FoundDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, -45, DeviceModel.Venty)
        val noHardware = object : BlePlatform {
            override val scanner = object : BleScanner {
                override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
            }
            override fun connectionTo(address: String): BleConnection = error("no hardware")
        }
        val commands = mapOf<String, (VapoController) -> Unit>(
            "heat" to { it.connectAndHeat(volcano) },
            "start" to { it.connectAndStart(volcano, workflow(WorkflowStep.Heater(true), WorkflowStep.Wait(60))) },
        )
        for ((name, command) in commands) {
            val platform = DemoBlePlatform(noHardware, backgroundScope) { true }
            val c = VapoController(platform, backgroundScope, clock = { testScheduler.currentTime })
            command(c)
            checkNotNull(c.activeDevice.value).connectionState.first { it == ConnectionState.Connected }
            advanceTimeBy(100)
            c.connect(venty)
            advanceTimeBy(10_000)
            assertEquals(ConnectionState.Connected, c.activeDevice.value?.connectionState?.value, name)
            assertFalse((platform.connectionTo(venty.address) as SimulatedVenty).heaterOn, name)
            c.disconnect()
            advanceTimeBy(10_000)
        }
    }

    @Test
    fun connectAndHeatWithoutAnAnswerKeepsTheOpenSwitchOff() = runTest {
        val rig = heaterOwedOff()
        rig.controller.connectAndHeat(rig.found)
        // Given up after 90 s; the device comes back later
        advanceTimeBy(100_000)
        assertTrue(rig.controller.owedOff.isOwed(rig.found.address, SwitchPart.Heater))
        rig.conn.failConnects = 0
        advanceTimeBy(30_000)
        assertFalse(rig.volcano.heaterOn)
        rig.controller.disconnect()
    }

    @Test
    fun connectAndHeatTakesTheOpenSwitchOffBackOnceConnected() = runTest {
        val rig = heaterOwedOff()
        rig.conn.failConnects = 1
        rig.conn.readDelayMs = 30
        rig.conn.writes.clear()
        rig.controller.connectAndHeat(rig.found)
        advanceTimeBy(30_000)
        assertTrue(rig.volcano.heaterOn)
        assertFalse(rig.conn.writes.any { rig.conn.isOff(it.first, it.second) }, "no off in between")
        rig.controller.disconnect()
    }

    // --- Workflow start and balloon limit ---

    @Test
    fun aRefusedStartLeavesTheBalloonLimitRunning() = runTest {
        val rig = volcano(pumpLimitMs = 10_000)
        rig.controller.startRecording()
        rig.controller.setPumpManual(true)
        advanceTimeBy(2_000)
        rig.controller.startWorkflow(workflow(WorkflowStep.Pump(5)))
        assertEquals(AppMessage.BusyRecording, rig.controller.message.value)
        advanceTimeBy(10_000)
        assertFalse(rig.volcano.pumpOn)
        rig.controller.discardRecording()
        rig.controller.disconnect()
    }

    @Test
    fun aWorkflowThatDoesNotPumpLeavesTheBalloonLimitRunning() = runTest {
        val rig = volcano(pumpLimitMs = 10_000)
        rig.controller.setPumpManual(true)
        advanceTimeBy(2_000)
        rig.controller.startWorkflow(workflow(WorkflowStep.Wait(60)))
        assertNotNull(rig.controller.pumpAutoStopInSec.value)
        advanceTimeBy(10_000)
        assertFalse(rig.volcano.pumpOn)
        assertIs<RunState.Running>(rig.controller.workflowRunner.state.value)
        rig.controller.disconnect()
    }

    /** The limit ends with the pump step, not with the start: stopped before, the pump ran on. */
    @Test
    fun theBalloonLimitRunsUntilThePumpStep() = runTest {
        for (stopAfterMs in listOf(null, 3_000L)) {
            val rig = volcano(pumpLimitMs = 10_000)
            rig.controller.setPumpManual(true)
            advanceTimeBy(2_000)
            rig.controller.startWorkflow(workflow(WorkflowStep.Wait(5), WorkflowStep.Pump(20)))
            if (stopAfterMs != null) {
                advanceTimeBy(stopAfterMs)
                rig.controller.workflowRunner.cancel()
            }
            advanceTimeBy(15_000)
            assertEquals(stopAfterMs == null, rig.volcano.pumpOn, "stopped after $stopAfterMs")
            advanceTimeBy(15_000)
            assertFalse(rig.volcano.pumpOn)
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    // --- Message ---

    @Test
    fun switchingOnAgainRemovesTheWarning() = runTest {
        val rig = volcano()
        rig.controller.setPumpManual(true)
        advanceTimeBy(1_000)
        rig.conn.failOffWrites = 1_000
        rig.controller.setPumpManual(false)
        advanceTimeBy(9_000)
        assertEquals(AppMessage.SwitchOffOpen(SwitchPart.Pump), rig.controller.message.value)
        rig.controller.setPumpManual(true)
        advanceTimeBy(100)
        assertNull(rig.controller.message.value)
        assertTrue(rig.volcano.pumpOn)
        rig.controller.disconnect()
    }
}
