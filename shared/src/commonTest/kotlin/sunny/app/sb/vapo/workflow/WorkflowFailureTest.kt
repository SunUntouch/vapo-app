package sunny.app.sb.vapo.workflow

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.testing.FakeVaporizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Unexpected errors during a run (e.g. a failed BLE write) and the run counter: the workflow must
 * end as failed and still switch the heater off.
 */
class WorkflowFailureTest {

    /** A [FakeVaporizer] whose pump or target writes throw like a broken GATT write. */
    private class BrokenWrites(
        val inner: FakeVaporizer,
        val failPumpOn: Boolean = false,
        val failTarget: Boolean = false,
    ) : Vaporizer by inner {
        override suspend fun setPump(on: Boolean) {
            if (on && failPumpOn) error("pump write failed")
            inner.setPump(on)
        }

        override suspend fun setTargetTemp(celsius: Double) {
            if (failTarget) error("target write failed")
            inner.setTargetTemp(celsius)
        }
    }

    private val heatAndPump = Workflow(
        id = "w1",
        name = "Test",
        steps = listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.Pump(10)),
        heaterOffAtEnd = true,
    )

    @Test
    fun failedPumpWriteEndsTheRunAndSwitchesTheHeaterOff() = runTest {
        val fake = FakeVaporizer().apply { setCurrent(180.0) }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })

        runner.start(heatAndPump, BrokenWrites(fake, failPumpOn = true))
        runCurrent()

        val failed = assertIs<RunState.Failed>(runner.state.value)
        val error = assertIs<RunFailure.Error>(failed.reason)
        assertEquals("pump write failed", error.detail)
        assertFalse(fake.state.value.pumpOn)
        assertFalse(fake.state.value.heaterOn)
        assertEquals("heater false", fake.commands.last())
    }

    /**
     * SAFETY (inbox/vapo-app#140): the step this version does not know could be the one that switches the heater or the
     * pump off. So nothing of the workflow runs, wherever the step stands and on any device.
     */
    @Test
    fun aWorkflowWithAnUnknownStepSendsNothingToTheDevice() = runTest {
        val unknown = WorkflowStep.Unknown(JsonObject(mapOf("type" to JsonPrimitive("fanStop"))))
        for (steps in listOf(listOf(unknown), listOf(unknown) + heatAndPump.steps, heatAndPump.steps + unknown)) {
            val fake = FakeVaporizer().apply { setCurrent(180.0) }
            val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
            val workflow = heatAndPump.copy(steps = steps)
            assertEquals(listOf(IncompatibilityReason.UnknownStep), workflow.incompatibilityReasons(fake.model, fake.capabilities))

            runner.start(workflow, fake)
            advanceTimeBy(60_000)
            runCurrent()

            assertEquals(RunFailure.UnknownStep, assertIs<RunState.Failed>(runner.state.value).reason)
            assertEquals(emptyList(), fake.commands)
        }
    }

    @Test
    fun failedFirstTargetWriteStillSwitchesTheHeaterOff() = runTest {
        val fake = FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })

        runner.start(heatAndPump, BrokenWrites(fake, failTarget = true))
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()

        assertIs<RunState.Failed>(runner.state.value)
        assertFalse(fake.state.value.heaterOn)
        assertFalse(fake.state.value.pumpOn)
    }

    /**
     * Starts [workflow] on a fresh device (already at 180 °C), lets it get to the state [setup]
     * prepares, then drops the connection in one burst ([FakeVaporizer.dropConnection]). Returns the
     * device and the commands written before the drop.
     */
    private fun kotlinx.coroutines.test.TestScope.runAndDrop(
        workflow: Workflow,
        reconnected: Boolean,
        setup: (WorkflowRunner) -> Unit = {},
    ): Triple<WorkflowRunner, FakeVaporizer, Int> {
        val fake = FakeVaporizer().apply { setCurrent(180.0) }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        runner.start(workflow, fake)
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        setup(runner)
        runCurrent()
        assertIs<RunState.Running>(runner.state.value)
        val before = fake.commands.size
        fake.dropConnection(reconnected)
        // At once, without the 10 s of a failing connection attempt
        runCurrent()
        return Triple(runner, fake, before)
    }

    private fun assertDisconnected(runner: WorkflowRunner) {
        val failed = assertIs<RunState.Failed>(runner.state.value)
        assertEquals(RunFailure.Disconnected, failed.reason)
    }

    private val waitLong = Workflow(id = "wait", name = "Wait", steps = listOf(WorkflowStep.Wait(60), WorkflowStep.Heater(false)), heaterOffAtEnd = false)
    private val pumpLong = Workflow(id = "pump", name = "Pump", steps = listOf(WorkflowStep.Pump(60), WorkflowStep.Heater(false)), heaterOffAtEnd = false)
    private val tapThenHeat = Workflow(id = "tap", name = "Tap", steps = listOf(WorkflowStep.WaitForTap(), WorkflowStep.Heater(false)), heaterOffAtEnd = false)

    @Test
    fun aShortDropDuringACountdownEndsTheRunAtOnce() = runTest {
        for (reconnected in listOf(false, true)) {
            val (runner, _, _) = runAndDrop(waitLong, reconnected)
            assertDisconnected(runner)
        }
    }

    @Test
    fun aShortDropWhilePausedEndsTheRunAndContinueDoesNothing() = runTest {
        for (workflow in listOf(waitLong, pumpLong)) for (reconnected in listOf(false, true)) {
            val (runner, fake, before) = runAndDrop(workflow, reconnected) { it.pause() }
            assertDisconnected(runner)
            // "Continue" after the reconnect must not run the rest of the workflow
            runner.resume()
            advanceTimeBy(120_000)
            runCurrent()
            assertDisconnected(runner)
            assertTrue(fake.commands.drop(before).none { it == "heater false" || it == "pump true" }, "$workflow: ${fake.commands}")
        }
    }

    @Test
    fun aShortDropWhileWaitingForTapEndsTheRun() = runTest {
        for (reconnected in listOf(false, true)) {
            val (runner, fake, before) = runAndDrop(tapThenHeat, reconnected)
            assertDisconnected(runner)
            runner.continueTap()
            runCurrent()
            assertDisconnected(runner)
            assertEquals(before, fake.commands.size, "${fake.commands}")
        }
    }

    @Test
    fun aShortDropDuringAPumpStepEndsTheRunAtOnce() = runTest {
        for (reconnected in listOf(false, true)) {
            val (runner, _, _) = runAndDrop(pumpLong, reconnected)
            assertDisconnected(runner)
        }
    }

    @Test
    fun nothingIsWrittenToADisconnectedDevice() = runTest {
        // Running and paused pump step: the clean-up "pump off" goes nowhere without a connection
        // (seen 17.12.2026: "Pump OFF" ended in "Characteristic not found")
        for (pause in listOf(false, true)) {
            val (runner, fake, before) = runAndDrop(pumpLong, reconnected = false) { if (pause) it.pause() }
            assertDisconnected(runner)
            assertEquals(emptyList(), fake.commands.drop(before), "pause=$pause")
        }
        // Heater off at the end: not written either while the device is away
        val (runner, fake, before) = runAndDrop(pumpLong.copy(heaterOffAtEnd = true), reconnected = false)
        assertDisconnected(runner)
        assertEquals(emptyList(), fake.commands.drop(before))
    }

    @Test
    fun aRunCannotStartWithoutAConnection() = runTest {
        val fake = FakeVaporizer().apply { conn.value = ConnectionState.Connecting }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        runner.start(pumpLong, fake)
        runCurrent()
        assertDisconnected(runner)
        assertTrue(fake.commands.none { it == "pump true" }, "${fake.commands}")
    }

    @Test
    fun dismissClearsAFinishedRunOnly() = runTest {
        val fake = FakeVaporizer().apply { setCurrent(180.0) }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })

        runner.start(heatAndPump, fake)
        runCurrent()
        // Running: dismiss does nothing
        runner.dismiss()
        assertIs<RunState.Running>(runner.state.value)

        advanceTimeBy(10_001)
        runCurrent()
        assertIs<RunState.Finished>(runner.state.value)
        runner.dismiss()
        assertIs<RunState.Idle>(runner.state.value)
    }

    @Test
    fun everyStartIsCountedOnceUnlessSkipped() = runTest {
        var now = 5_000L
        val repo = WorkflowRepository(InMemoryTextStore(), backgroundScope, clock = { now })
        repo.load()
        repo.save(heatAndPump)
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        var skip = false
        backgroundScope.trackWorkflowRuns(runner, repo) { skip }
        runCurrent()

        val fake = FakeVaporizer().apply { setCurrent(180.0) }
        runner.start(heatAndPump, fake)
        runCurrent()
        // The steps of one run are one start
        advanceTimeBy(10_001)
        runCurrent()
        assertIs<RunState.Finished>(runner.state.value)
        assertEquals(1, repo.get("w1")?.runCount)
        assertEquals(5_000L, repo.get("w1")?.lastRunAt)

        // A run during the guided tour is not counted
        skip = true
        now = 9_000L
        runner.start(heatAndPump, fake)
        runCurrent()
        advanceTimeBy(10_001)
        runCurrent()
        assertEquals(1, repo.get("w1")?.runCount)
        assertEquals(5_000L, repo.get("w1")?.lastRunAt)
    }

    @Test
    fun swapExchangesTwoWorkflowsAndIgnoresUnknownIds() = runTest {
        val repo = WorkflowRepository(InMemoryTextStore(), backgroundScope)
        repo.load()
        repo.save(heatAndPump)
        repo.save(heatAndPump.copy(id = "w2", name = "Zwei"))
        val before = repo.workflows.value.map { it.id }
        val i = before.indexOf("w1")
        val j = before.indexOf("w2")

        repo.swap("w1", "w2")
        val after = repo.workflows.value.map { it.id }
        assertEquals("w2", after[i])
        assertEquals("w1", after[j])

        repo.swap("w1", "missing")
        repo.swap("w1", "w1")
        assertEquals(after, repo.workflows.value.map { it.id })
        assertTrue(after.toSet() == before.toSet())
    }
}
