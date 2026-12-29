package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.ScreenOnMode
import sunny.app.sb.vapo.settings.keepsOn
import sunny.app.sb.vapo.settings.syncBalloon

/**
 * Target changes while a balloon fills (bug report 2026-11-20: "the workflow forgot a temperature and
 * stayed at the start temperature"). The real workflow had its changes at 46 s on a balloon that a new
 * measurement had shortened to 40.5 s: they lay behind the end and were never sent.
 */
class BalloonDuringTest {

    /** The user's balloon: 40 488 ms, stop at 100 %. */
    private val balloonMs = 40_488L

    private fun balloon(vararg during: TimedTarget, ms: Long = balloonMs) =
        WorkflowStep.FillBalloon(profileId = "b1", name = "Ballon 1", ms = ms, during = during.toList())

    /** Runs [step] alone to its end and returns the commands sent. */
    private fun runToEnd(step: WorkflowStep, ms: Long = balloonMs) = runTest {
        val device = sunny.app.sb.vapo.testing.FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        runner.start(Workflow(name = "B", steps = listOf(step), heaterOffAtEnd = false), device)
        runCurrent()
        advanceTimeBy(ms + 1_000)
        runCurrent()
        assertFalse(device.state.value.pumpOn)
        lastCommands = device.commands.toList()
    }

    private var lastCommands: List<String> = emptyList()

    /** A change in the last started second (40 of a 40.5 s balloon) is sent, after the pump stopped. */
    @Test
    fun changeInTheLastStartedSecondIsSent() {
        runToEnd(balloon(TimedTarget(40, 230.0)))
        assertTrue("target 230.0" in lastCommands, "commands: $lastCommands")
        // Pump off first: the extra write must not lengthen the balloon
        assertTrue(lastCommands.indexOf("pump false") < lastCommands.indexOf("target 230.0"))
    }

    /** Changes stored behind the end by older versions are still sent when the balloon is done. */
    @Test
    fun changeBehindTheEndIsSentAtTheEnd() {
        runToEnd(balloon(TimedTarget(46, 215.0)))
        assertTrue("target 215.0" in lastCommands, "commands: $lastCommands")
    }

    /** Changes in the middle keep their timing (not moved to the end). */
    @Test
    fun changeInTheMiddleIsSentOnTime() = runTest {
        val device = sunny.app.sb.vapo.testing.FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        runner.start(Workflow(name = "B", steps = listOf(balloon(TimedTarget(26, 205.0))), heaterOffAtEnd = false), device)
        runCurrent()
        advanceTimeBy(25_000)
        runCurrent()
        assertFalse("target 205.0" in device.commands, "not before 26 s")
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue("target 205.0" in device.commands, "by 27 s")
        assertTrue(device.state.value.pumpOn, "balloon still filling")
    }

    /**
     * A workflow that starts right with a balloon (no "heat to" before it): its change switches the
     * heater on (test on the phone 2026-11-20: the pump ran, the heater stayed off).
     */
    @Test
    fun changeSwitchesTheHeaterOn() = runTest {
        val device = sunny.app.sb.vapo.testing.FakeVaporizer()
        assertFalse(device.state.value.heaterOn)
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        runner.start(Workflow(name = "B", steps = listOf(balloon(TimedTarget(0, 200.0))), heaterOffAtEnd = false), device)
        // A change at 0 s becomes due at the first whole-second tick (here after 0.488 s)
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(device.state.value.pumpOn)
        assertTrue(device.state.value.heaterOn, "commands: ${device.commands}")
        assertEquals(listOf("pump true", "target 200.0", "heater true"), device.commands.take(3))
    }

    /** Pumping without changes leaves the heater off (rinsing with cold air stays possible). */
    @Test
    fun pumpWithoutChangesLeavesTheHeaterOff() {
        runToEnd(balloon())
        assertFalse("heater true" in lastCommands, "commands: $lastCommands")
    }

    /** A cancelled balloon does not send its late changes (the user stopped on purpose). */
    @Test
    fun cancelledBalloonSendsNoLateChange() = runTest {
        val device = sunny.app.sb.vapo.testing.FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        runner.start(Workflow(name = "B", steps = listOf(balloon(TimedTarget(40, 230.0))), heaterOffAtEnd = false), device)
        runCurrent()
        advanceTimeBy(10_000)
        runner.cancel()
        runCurrent()
        assertFalse(device.state.value.pumpOn)
        assertFalse("target 230.0" in device.commands)
    }

    /** A new balloon time moves the changes along proportionally. */
    @Test
    fun newBalloonTimeScalesTheChanges() {
        val old = balloon(TimedTarget(0, 190.0), TimedTarget(23, 200.0), TimedTarget(46, 215.0), ms = 47_000)
        val shorter = old.withLength("b1", "Ballon 1", balloonMs)
        // 23 · 40.488 / 47 = 19.8 → 20; 46 · 40.488 / 47 = 39.6 → 40 (the last started second)
        assertEquals(listOf(0, 20, 40), shorter.during.map { it.atSec })
        assertEquals(balloonMs, shorter.ms)
        // Longer again: back near the old seconds
        val longer = shorter.withLength("b1", "Ballon 1", 47_000)
        assertEquals(listOf(0, 23, 46), longer.during.map { it.atSec })
        // Temperatures stay as they are
        assertEquals(listOf(190.0, 200.0, 215.0), longer.during.map { it.celsius })
    }

    /** Measuring the balloon again updates all linked workflows including their changes. */
    @Test
    fun syncBalloonScalesLinkedWorkflows() {
        val wf = Workflow(name = "3 Ballons", steps = listOf(balloon(TimedTarget(46, 200.0), ms = 47_000)))
        val profile = BalloonProfile(id = "b1", name = "Ballon 1", measurementsMs = listOf(balloonMs), stopPercent = 100)
        val synced = wf.syncBalloon(profile).steps.single() as WorkflowStep.FillBalloon
        assertEquals(balloonMs, synced.ms)
        assertEquals(40, synced.during.single().atSec)
    }

    /** Stored workflows with changes behind the end are repaired: moved to the last started second. */
    @Test
    fun repairMovesChangesIntoTheStep() {
        val wf = Workflow(
            name = "Volcano 3 Ballons",
            steps = listOf(balloon(TimedTarget(46, 200.0)), WorkflowStep.Pump(10, listOf(TimedTarget(12, 210.0)))),
        )
        val repaired = wf.withDuringInRange()
        assertEquals(40, (repaired.steps[0] as WorkflowStep.FillBalloon).during.single().atSec)
        assertEquals(9, (repaired.steps[1] as WorkflowStep.Pump).during.single().atSec)
        // Nothing to repair: the same object
        assertTrue(repaired.withDuringInRange() === repaired)
    }

    /** Screen mode "while active" also keeps the display on while only the pump runs. */
    @Test
    fun activeScreenModeCountsThePump() {
        assertTrue(ScreenOnMode.Active.keepsOn(connected = true, heaterOn = false, pumpOn = true, workflowRunning = false))
        assertTrue(ScreenOnMode.Active.keepsOn(connected = true, heaterOn = true, pumpOn = false, workflowRunning = false))
        assertFalse(ScreenOnMode.Active.keepsOn(connected = true, heaterOn = false, pumpOn = false, workflowRunning = false))
        assertFalse(ScreenOnMode.Active.keepsOn(connected = false, heaterOn = true, pumpOn = true, workflowRunning = true))
        assertTrue(ScreenOnMode.Connected.keepsOn(connected = true, heaterOn = false, pumpOn = false, workflowRunning = false))
        assertFalse(ScreenOnMode.Off.keepsOn(connected = true, heaterOn = true, pumpOn = true, workflowRunning = true))
    }
}
