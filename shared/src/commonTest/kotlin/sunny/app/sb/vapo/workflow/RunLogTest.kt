package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.update
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.RunFailureCode
import sunny.app.sb.vapo.history.RunLog
import sunny.app.sb.vapo.history.toSessionEvents
import sunny.app.sb.vapo.testing.FakeVaporizer

/**
 * Run log and target check of the workflow runner. Background: on 19.11.2026 a change inside a balloon
 * (5 s → 205 °C) never arrived, although no write failed; the temperature stayed flat at 180 °C. The
 * runner now checks every target it writes and writes it again while the device keeps the old value.
 */
class RunLogTest {

    /** The user's "Volcano Bong Instant" balloon: 40 488 ms with a change at 5 s. */
    private val balloon = WorkflowStep.FillBalloon(
        profileId = "b1", name = "Ballon 1", ms = 40_488L, during = listOf(TimedTarget(5, 205.0)),
    )

    private class Setup(val device: FakeVaporizer, val runner: WorkflowRunner, val log: RunLog)

    private fun TestScope.setup(enabled: () -> Boolean = { true }): Setup {
        val device = FakeVaporizer()
        val log = RunLog(enabled, clock = { testScheduler.currentTime })
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime }, log = log)
        return Setup(device, runner, log)
    }

    private fun TestScope.runBalloon(s: Setup) {
        s.runner.start(Workflow(name = "Bong", steps = listOf(balloon), heaterOffAtEnd = false), s.device)
        runCurrent()
        advanceTimeBy(42_000)
        runCurrent()
    }

    private fun List<RunLog.Entry>.kinds() = map { it.kind }

    /** A normal run: start, step, change sent at 5 s (planned second and real time), confirmed, finished. */
    @Test
    fun logsTheRunWithTimes() = runTest {
        val s = setup()
        runBalloon(s)
        val entries = s.log.drain()
        val kinds = entries.kinds()
        assertEquals(EventKind.RunStart, kinds.first())
        assertEquals(EventKind.RunFinished, kinds.last())
        // The step itself is stored, so the log can describe steps that never got a chart marker
        assertEquals(balloon, entries.single { it.kind == EventKind.StepStart }.step)
        val sent = entries.single { it.kind == EventKind.TargetSent }
        assertEquals(205.0, sent.celsius)
        assertEquals(5L, sent.number, "planned second")
        // The tick of second 5 comes 5.49 s into a 40.488 s balloon (ticks fall on whole remaining seconds)
        assertTrue(sent.ms!! in 5_000L..6_500L, "sent ${sent.ms} ms into the step")
        val confirmed = entries.single { it.kind == EventKind.TargetConfirmed }
        assertEquals(1L, confirmed.number, "first attempt")
        assertFalse(EventKind.TargetRetry in kinds)
    }

    /** The reason is stored as code and value, so the log can show it in any language and unit (inbox/vapo-app#147). */
    @Test
    fun aFailedRunIsLoggedWithItsReason() = runTest {
        val s = setup()
        s.device.mutableState.update { it.copy(currentTemp = 20.0) }
        s.runner.start(Workflow(name = "Heat", steps = listOf(WorkflowStep.SetTarget(180.0))), s.device)
        advanceTimeBy(3_600_000)
        runCurrent()
        val failed = s.log.drain().single { it.kind == EventKind.RunFailed }
        assertEquals(RunFailureCode.HeatTimeout to 180.0, failed.failure to failed.celsius)
        assertEquals("HeatTimeout(celsius=180.0)", failed.text, "older versions show the text")
    }

    /** The lost change: the device ignores the first write → mismatch, written again, confirmed. */
    @Test
    fun ignoredTargetIsWrittenAgain() = runTest {
        val s = setup()
        s.device.mutableState.update { it.copy(targetTemp = 180.0) }
        s.device.ignoreTargetWrites = 1
        runBalloon(s)
        assertEquals(2, s.device.commands.count { it == "target 205.0" }, "commands: ${s.device.commands}")
        assertEquals(205.0, s.device.state.value.targetTemp)
        val kinds = s.log.drain().kinds()
        assertTrue(EventKind.TargetMismatch in kinds)
        assertTrue(EventKind.TargetRetry in kinds)
        assertTrue(EventKind.TargetConfirmed in kinds)
    }

    /** A device that never takes the value: three writes, then the runner gives up; the workflow still ends normally. */
    @Test
    fun givesUpAfterThreeWrites() = runTest {
        val s = setup()
        s.device.mutableState.update { it.copy(targetTemp = 180.0) }
        s.device.ignoreTargetWrites = 10
        runBalloon(s)
        assertEquals(WorkflowRunner.TARGET_ATTEMPTS, s.device.commands.count { it == "target 205.0" })
        val kinds = s.log.drain().kinds()
        assertTrue(EventKind.TargetGaveUp in kinds)
        assertEquals(EventKind.RunFinished, kinds.last())
        assertTrue(s.runner.state.value is RunState.Finished)
    }

    /** The check runs beside the step: retries never lengthen the balloon (the pump stops on time). */
    @Test
    fun checkDoesNotLengthenThePump() = runTest {
        val s = setup()
        s.device.ignoreTargetWrites = 10
        s.runner.start(Workflow(name = "Bong", steps = listOf(balloon), heaterOffAtEnd = false), s.device)
        runCurrent()
        advanceTimeBy(40_400)
        runCurrent()
        assertTrue(s.device.state.value.pumpOn, "still filling at 40.4 s")
        advanceTimeBy(200)
        runCurrent()
        assertFalse(s.device.state.value.pumpOn, "stopped at 40.488 s")
    }

    /** Someone changes the target by hand while the check waits: theirs wins, no retry. */
    @Test
    fun manualChangeIsNotOverwritten() = runTest {
        val s = setup()
        s.device.mutableState.update { it.copy(targetTemp = 180.0) }
        s.device.ignoreTargetWrites = 1
        s.runner.start(Workflow(name = "Bong", steps = listOf(balloon), heaterOffAtEnd = false), s.device)
        runCurrent()
        // The change is sent at ~5.5 s and ignored; the user sets 190 °C at 6 s
        advanceTimeBy(6_000)
        runCurrent()
        s.device.mutableState.update { it.copy(targetTemp = 190.0) }
        advanceTimeBy(36_000)
        runCurrent()
        assertEquals(1, s.device.commands.count { it == "target 205.0" }, "commands: ${s.device.commands}")
        assertEquals(190.0, s.device.state.value.targetTemp)
        val overridden = s.log.drain().single { it.kind == EventKind.TargetOverridden }
        assertEquals(190.0, overridden.reported)
    }

    /**
     * A device that knows the target right after the write (Volcano, 300 ms): an ignored write is written
     * again within half a second, not after 2.5 s (run logs 21.11.-02.12.2026, inbox/vapo-app#6).
     */
    @Test
    fun shortConfirmTimeRetriesSoon() = runTest {
        val s = setup()
        s.device.targetConfirmMs = 300
        s.device.mutableState.update { it.copy(targetTemp = 180.0) }
        s.device.ignoreTargetWrites = 1
        s.runner.start(Workflow(name = "Bong", steps = listOf(balloon), heaterOffAtEnd = false), s.device)
        runCurrent()
        // The change is sent ~5.49 s into the balloon; the retry follows 300 ms later
        advanceTimeBy(5_900)
        runCurrent()
        assertEquals(2, s.device.commands.count { it == "target 205.0" }, "commands: ${s.device.commands}")
        assertEquals(205.0, s.device.state.value.targetTemp)
    }

    /** The later check reads the target again and logs that it is still set. */
    @Test
    fun recheckFindsTheTargetStillSet() = runTest {
        val s = setup()
        runBalloon(s)
        assertEquals(1, s.device.targetRefreshes)
        val still = s.log.drain().single { it.kind == EventKind.TargetStillSet }
        assertEquals(205.0, still.celsius)
        assertTrue(still.ms!! >= WorkflowRunner.TARGET_RECHECK_MS, "checked ${still.ms} ms after sending")
        assertEquals(1, s.device.commands.count { it == "target 205.0" })
    }

    /** The device confirms the target but drops it afterwards: the recheck notices and writes it again. */
    @Test
    fun droppedTargetIsWrittenAgain() = runTest {
        val s = setup()
        s.device.mutableState.update { it.copy(targetTemp = 180.0) }
        s.device.dropTargetWritesLater = 1
        runBalloon(s)
        assertEquals(2, s.device.commands.count { it == "target 205.0" }, "commands: ${s.device.commands}")
        assertEquals(205.0, s.device.state.value.targetTemp)
        val entries = s.log.drain()
        assertEquals(180.0, entries.single { it.kind == EventKind.TargetReverted }.reported)
        // Confirmed twice: first write, then the write after the recheck (attempt 2); no endless rechecks
        assertEquals(listOf(1L, 2L), entries.filter { it.kind == EventKind.TargetConfirmed }.map { it.number })
        assertEquals(1, s.device.targetRefreshes)
        assertEquals(EventKind.RunFinished, entries.last().kind)
    }

    /** Pause and continue are logged once each; the paused time is no countdown gap. */
    @Test
    fun logsPauseAndResume() = runTest {
        val s = setup()
        s.runner.start(Workflow(name = "Bong", steps = listOf(balloon), heaterOffAtEnd = false), s.device)
        runCurrent()
        advanceTimeBy(10_000)
        s.runner.pause()
        s.runner.pause()
        runCurrent()
        advanceTimeBy(15_000)
        s.runner.resume()
        runCurrent()
        advanceTimeBy(35_000)
        runCurrent()
        val kinds = s.log.drain().kinds()
        assertEquals(1, kinds.count { it == EventKind.Pause })
        assertEquals(1, kinds.count { it == EventKind.Resume })
        assertFalse(EventKind.TickGap in kinds)
    }

    /** Switched off, nothing is collected. */
    @Test
    fun disabledLogCollectsNothing() = runTest {
        val s = setup(enabled = { false })
        runBalloon(s)
        assertTrue(s.log.drain().isEmpty())
        assertTrue("target 205.0" in s.device.commands, "the workflow itself still runs")
    }

    /** Entries become session events relative to the session start; earlier ones count as 0. */
    @Test
    fun entriesBecomeSessionEvents() {
        val entries = listOf(
            RunLog.Entry(900, EventKind.Connected, null, null, null, null, ""),
            RunLog.Entry(6_490, EventKind.TargetSent, 205.0, 5, null, 5_490, ""),
        )
        val events = entries.toSessionEvents(startedAt = 1_000)
        assertEquals(listOf(0L, 5_490L), events.map { it.t })
        assertEquals(205.0, events[1].celsius)
        assertEquals(5_490L, events[1].ms)
    }

    /** The buffer is bounded while no session takes the entries. */
    @Test
    fun bufferIsBounded() {
        val log = RunLog(clock = { 0 })
        repeat(RunLog.MAX_PENDING + 50) { log.add(EventKind.DevicePump, number = 1) }
        assertEquals(RunLog.MAX_PENDING, log.drain().size)
        assertTrue(log.drain().isEmpty(), "drain empties the buffer")
    }
}
