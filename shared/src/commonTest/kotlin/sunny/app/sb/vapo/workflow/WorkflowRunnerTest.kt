package sunny.app.sb.vapo.workflow

import sunny.app.sb.vapo.i18n.De
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.testing.FakeVaporizer

/** Workflow execution with virtual time: order of commands and safety rules. */
class WorkflowRunnerTest {

    private val heatAndPump = Workflow(
        name = "Test",
        steps = listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.Pump(10)),
        heaterOffAtEnd = true,
    )

    @Test
    fun heatsWaitsPumpsAndSwitchesOff() = runTest {
        val device = FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })

        runner.start(heatAndPump, device)
        runCurrent()
        assertEquals(listOf("target 180.0", "heater true"), device.commands)
        assertIs<RunState.Running>(runner.state.value)

        // Not warm enough yet → no pumping
        device.setCurrent(170.0)
        runCurrent()
        assertEquals(2, device.commands.size)

        // Temperature reached (within the tolerance) → pumping starts
        device.setCurrent(179.0)
        runCurrent()
        assertEquals("pump true", device.commands.last())
        assertEquals(10, (runner.state.value as RunState.Running).remainingSec)

        advanceTimeBy(10_001)
        runCurrent()
        assertEquals(
            listOf("target 180.0", "heater true", "pump true", "pump false", "heater false"),
            device.commands,
        )
        assertIs<RunState.Finished>(runner.state.value)
    }

    /**
     * Regression (pump ran too long with the screen off): slow target writes while pumping must not
     * lengthen the pump step, it ends at its fixed end time.
     */
    @Test
    fun slowWritesWhilePumpingDoNotLengthenThePump() = runTest {
        val device = FakeVaporizer().apply {
            setCurrent(180.0)
            targetWriteDelayMs = 800
        }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        val during = listOf(TimedTarget(2, 190.0), TimedTarget(4, 200.0), TimedTarget(6, 210.0))
        runner.start(Workflow(name = "Slow", steps = listOf(WorkflowStep.Pump(10, during))), device)
        runCurrent()
        assertTrue(device.state.value.pumpOn)

        // Shortly before the 10 s: still pumping, all target changes sent despite the slow writes
        advanceTimeBy(9_900)
        runCurrent()
        assertTrue(device.state.value.pumpOn, "pump must still run before 10\u202Fs")
        assertTrue("target 210.0" in device.commands)

        // Right after the 10 s: off (before the fix it ran until about 12.4 s)
        advanceTimeBy(200)
        runCurrent()
        assertTrue(!device.state.value.pumpOn, "pump must be off after 10\u202Fs")
    }

    /** A late wake-up (e.g. after deep sleep) still sends target changes that became due meanwhile. */
    @Test
    fun targetChangesThatBecameDueAreNotLost() = runTest {
        val device = FakeVaporizer().apply { setCurrent(180.0) }
        var offset = 0L
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime + offset })
        runner.start(Workflow(name = "Late", steps = listOf(WorkflowStep.Pump(10, listOf(TimedTarget(3, 195.0))))), device)
        runCurrent()
        // The clock jumps 5 s ahead between two ticks (a tick at second 3 never happens)
        offset = 5_000
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue("target 195.0" in device.commands)
        // The jump counts as elapsed time: the pump ends 10 s after its start on the clock
        advanceTimeBy(4_100)
        runCurrent()
        assertTrue(!device.state.value.pumpOn)
    }

    @Test
    fun cancelStopsPumpAndHeater() = runTest {
        val device = FakeVaporizer().apply { setCurrent(180.0) }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })

        runner.start(heatAndPump, device)
        runCurrent()
        advanceTimeBy(3_000)
        assertTrue(device.state.value.pumpOn)

        runner.cancel()
        runCurrent()
        assertEquals(listOf("pump false", "heater false"), device.commands.takeLast(2))
        assertIs<RunState.Cancelled>(runner.state.value)
    }

    @Test
    fun missingCapabilityFailsWithoutCommands() = runTest {
        val venty = FakeVaporizer(capabilities = setOf(Capability.BoostModes))
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })

        runner.start(heatAndPump, venty)
        runCurrent()
        assertIs<RunState.Failed>(runner.state.value)
        assertTrue(venty.commands.isEmpty())
    }

    @Test
    fun disconnectDuringHeatingFails() = runTest {
        val device = FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })

        runner.start(heatAndPump, device)
        runCurrent()
        device.conn.value = ConnectionState.Disconnected
        runCurrent()

        val s = runner.state.value
        assertIs<RunState.Failed>(s)
        assertEquals(RunFailure.Disconnected, s.reason)
    }

    @Test
    fun heatingTimesOut() = runTest {
        val device = FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })

        runner.start(heatAndPump, device)
        runCurrent()
        advanceTimeBy(WorkflowRunner.MAX_HEAT_WAIT_MS + 1)
        runCurrent()
        assertIs<RunState.Failed>(runner.state.value)
        assertEquals("heater false", device.commands.last())
    }

    @Test
    fun waitHeatModeAndNotifyWithoutHeaterOff() = runTest {
        val device = FakeVaporizer(capabilities = setOf(Capability.BoostModes))
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        val events = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { runner.events.collect { events += it } }

        val w = Workflow(
            name = "Boost",
            steps = listOf(
                WorkflowStep.SetTarget(180.0, waitUntilReached = false),
                WorkflowStep.Notify("Bereit"),
                WorkflowStep.Wait(5),
                WorkflowStep.SetHeatMode(HeatMode.Boost),
            ),
            heaterOffAtEnd = false,
        )
        runner.start(w, device)
        runCurrent()
        assertEquals(listOf("Bereit"), events)
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(listOf("target 180.0", "heater true", "mode Boost"), device.commands)
        assertIs<RunState.Finished>(runner.state.value)
    }

    @Test
    fun startingNewWorkflowReplacesOldOneCleanly() = runTest {
        val device = FakeVaporizer().apply { setCurrent(180.0) }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })

        runner.start(heatAndPump, device)
        runCurrent()
        advanceTimeBy(2_000)

        val second = Workflow(name = "Zweiter", steps = listOf(WorkflowStep.Wait(1)), heaterOffAtEnd = false)
        runner.start(second, device)
        runCurrent()
        // The old workflow cleans up first (pump + heater off), then the new one starts
        assertEquals(listOf("pump false", "heater false"), device.commands.takeLast(2))
        assertEquals("Zweiter", (runner.state.value as RunState.Running).workflow.name)
        advanceTimeBy(1_001)
        runCurrent()
        assertIs<RunState.Finished>(runner.state.value)
    }

    @Test
    fun targetIsClampedToDeviceRange() = runTest {
        // Venty-like device with max. 210 °C
        val inner = FakeVaporizer(setOf(Capability.BoostModes))
        val device = object : sunny.app.sb.vapo.device.Vaporizer by inner {
            override val tempRange = 40.0..210.0
            // The delegate would use its own range
            override fun allowedTarget(celsius: Double) = celsius.coerceIn(tempRange)
        }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        runner.start(Workflow(name = "Hot", steps = listOf(WorkflowStep.SetTarget(225.0))), device)
        runCurrent()
        assertEquals("target 210.0", inner.commands.first())
        inner.setCurrent(210.0)
        runCurrent()
        assertIs<RunState.Finished>(runner.state.value)
    }

    @Test
    fun workflowSummaryHelpers() {
        val w = Workflow(name = "x", steps = listOf(WorkflowStep.Pump(30), WorkflowStep.Wait(60), WorkflowStep.SetTarget(185.5)))
        assertEquals(90, w.fixedDurationSec)
        assertEquals(setOf(Capability.Pump), w.requiredCapabilities)
        assertEquals("Auf 185,5\u202F°C aufheizen", WorkflowStep.SetTarget(185.5).describe(De))
        assertEquals("Auf 180\u202F°C stellen", WorkflowStep.SetTarget(180.0, false).describe(De))
    }

    /** Target changes inside a pump step are applied at their second, while the pump keeps running. */
    @Test
    fun pumpStepAppliesTargetChangesWhilePumping() = runTest {
        val device = FakeVaporizer().apply { setCurrent(180.0) }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        val wf = Workflow(name = "P", steps = listOf(WorkflowStep.Pump(5, during = listOf(TimedTarget(2, 200.0)))), heaterOffAtEnd = false)
        runner.start(wf, device)
        runCurrent()
        assertEquals(listOf("pump true"), device.commands)
        advanceTimeBy(2_001)
        runCurrent()
        // The heater was off: the change switches it on (like "heat to")
        assertEquals(listOf("pump true", "target 200.0", "heater true"), device.commands)
        advanceTimeBy(3_001)
        runCurrent()
        assertEquals(listOf("pump true", "target 200.0", "heater true", "pump false"), device.commands)
        assertIs<RunState.Finished>(runner.state.value)
    }

    /** The Venty never reports a current temperature: "wait until reached" uses its ready flag. */
    @Test
    fun waitsForReadyFlagWhenNoCurrentTemperature() = runTest {
        val device = FakeVaporizer(capabilities = setOf(Capability.BoostModes))
        device.mutableState.value = device.mutableState.value.copy(currentTemp = null)
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        runner.start(Workflow(name = "V", steps = listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.Wait(1)), heaterOffAtEnd = false), device)
        runCurrent()
        assertIs<RunState.Running>(runner.state.value)
        assertEquals(0, (runner.state.value as RunState.Running).stepIndex)

        device.mutableState.value = device.mutableState.value.copy(setpointReached = true)
        runCurrent()
        assertEquals(1, (runner.state.value as RunState.Running).stepIndex)
        advanceTimeBy(1_001)
        runCurrent()
        assertIs<RunState.Finished>(runner.state.value)
    }
}
