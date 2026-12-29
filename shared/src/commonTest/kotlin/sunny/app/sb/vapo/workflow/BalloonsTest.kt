package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** "Start with n balloons": which workflows qualify and what the one-off copy runs. */
class BalloonsTest {

    private val balloon = WorkflowStep.FillBalloon(profileId = "p", name = "Big", ms = 12_500)

    private val change = WorkflowStep.WaitForTap(CHANGE)

    private fun workflow(vararg steps: WorkflowStep) = Workflow(id = "w1", name = "Stairs", steps = steps.toList())

    /** The steps the workflow runs, in order (repeats unrolled). */
    private fun Workflow.planSteps(): List<WorkflowStep> = executionPlan().map { it.step }

    /** The plan of [original] with its balloon step run [n] times, a balloon change between two. */
    private fun expectedPlan(original: Workflow, n: Int): List<WorkflowStep> =
        original.planSteps().flatMap {
            if (it is WorkflowStep.FillBalloon) listOf(it) + List(n - 1) { _ -> listOf(change, it) }.flatten() else listOf(it)
        }

    /** Checks the copy for [n] balloons against the plan of [original]. */
    private fun assertBalloons(original: Workflow, n: Int, expectedCount: Int = n) {
        val copy = assertNotNull(original.withBalloons(n, CHANGE))
        assertEquals(expectedCount, copy.planSteps().count { it is WorkflowStep.FillBalloon })
        assertEquals(expectedPlan(original, expectedCount), copy.planSteps())
        assertEquals(original.id, copy.id)
        assertEquals(original.name, copy.name)
    }

    @Test
    fun workflowWithoutBalloonDoesNotQualify() {
        val w = workflow(WorkflowStep.SetTarget(180.0), WorkflowStep.Pump(30))
        assertFalse(w.canStartWithBalloons())
        assertNull(w.withBalloons(3, CHANGE))
        assertNull(w.withBalloons(1, CHANGE))
    }

    @Test
    fun workflowWithTwoBalloonsDoesNotQualify() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon, WorkflowStep.SetTarget(190.0), balloon)
        assertFalse(w.canStartWithBalloons())
        assertNull(w.withBalloons(3, CHANGE))
    }

    @Test
    fun balloonInsideRepeatBlockDoesNotQualify() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon, WorkflowStep.Repeat(steps = 2, times = 1))
        assertFalse(w.canStartWithBalloons())
        assertNull(w.withBalloons(3, CHANGE))
    }

    @Test
    fun workflowWithOneBalloonQualifies() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon, WorkflowStep.Notify("done"))
        assertTrue(w.canStartWithBalloons())
    }

    @Test
    fun oneBalloonReturnsTheWorkflowUnchanged() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon)
        assertSame(w, w.withBalloons(1, CHANGE))
    }

    @Test
    fun changeBalloonAndRepeatAreInsertedDirectlyBehindTheBalloon() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon, WorkflowStep.Notify("done"))
        val copy = assertNotNull(w.withBalloons(3, CHANGE))
        assertEquals(
            listOf(
                WorkflowStep.SetTarget(180.0), balloon, change, balloon, WorkflowStep.Repeat(steps = 2, times = 1),
                WorkflowStep.Notify("done"),
            ),
            copy.steps,
        )
    }

    @Test
    fun twoBalloonsNeedNoRepeat() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon, WorkflowStep.Notify("done"))
        val copy = assertNotNull(w.withBalloons(2, CHANGE))
        assertEquals(listOf(WorkflowStep.SetTarget(180.0), balloon, change, balloon, WorkflowStep.Notify("done")), copy.steps)
        assertBalloons(w, 2)
    }

    @Test
    fun planHasNoWaitAfterTheLastBalloon() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon)
        for (n in listOf(2, 3, 5)) {
            val plan = assertNotNull(w.withBalloons(n, CHANGE)).planSteps()
            assertEquals(balloon, plan.last())
            assertEquals(n - 1, plan.count { it == change })
        }
    }

    @Test
    fun copyRunsNBalloonsAndOtherwiseTheSameSteps() {
        val w = workflow(
            WorkflowStep.SetTarget(180.0),
            WorkflowStep.Notify("ready"),
            balloon,
            WorkflowStep.SetTarget(190.0),
            WorkflowStep.Wait(10),
        )
        assertBalloons(w, 3)
        assertBalloons(w, 5)
    }

    @Test
    fun balloonAsLastStep() {
        assertBalloons(workflow(WorkflowStep.SetTarget(180.0), balloon), 3)
    }

    @Test
    fun balloonAsFirstStep() {
        assertBalloons(workflow(balloon, WorkflowStep.Wait(5)), 5)
    }

    @Test
    fun countIsLimitedLikeRepeats() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon)
        assertBalloons(w, MAX_REPEATS + 1)
        assertBalloons(w, MAX_REPEATS + 2, expectedCount = MAX_REPEATS + 1)
        assertBalloons(w, 1_000, expectedCount = MAX_REPEATS + 1)
        assertSame(w, w.withBalloons(0, CHANGE))
        assertSame(w, w.withBalloons(-3, CHANGE))
    }

    @Test
    fun repeatBehindTheBalloonStillRepeatsItsOwnSteps() {
        // The repeat covers "190 °C + pump 10 s" (2 steps back); the inserted step must not shift it onto the balloon
        val w = workflow(
            WorkflowStep.SetTarget(180.0),
            balloon,
            WorkflowStep.SetTarget(190.0),
            WorkflowStep.Pump(10),
            WorkflowStep.Repeat(steps = 2, times = 2),
            WorkflowStep.Notify("done"),
        )
        assertTrue(w.canStartWithBalloons())
        assertBalloons(w, 2)
        assertBalloons(w, 3)
        assertBalloons(w, 5)
        val copy = assertNotNull(w.withBalloons(3, CHANGE))
        assertEquals(WorkflowStep.Repeat(steps = 2, times = 2), copy.steps[7])
    }

    @Test
    fun repeatBeforeTheBalloonStaysAsItIs() {
        val w = workflow(
            WorkflowStep.SetTarget(180.0),
            WorkflowStep.Pump(5),
            WorkflowStep.Repeat(steps = 1, times = 2),
            balloon,
            WorkflowStep.Wait(3),
        )
        assertBalloons(w, 4)
    }

    @Test
    fun nestedRepeatsBehindTheBalloon() {
        val w = workflow(
            balloon,
            WorkflowStep.SetTarget(190.0),
            WorkflowStep.Pump(10),
            WorkflowStep.Repeat(steps = 1, times = 1),
            WorkflowStep.Repeat(steps = 3, times = 1),
        )
        assertBalloons(w, 3)
    }

    @Test
    fun zeroTimesRepeatReachingOverTheBalloonKeepsItsSteps() {
        // Runs zero more times, so the balloon still counts once; its block grows by the inserted step
        val w = workflow(
            WorkflowStep.SetTarget(180.0),
            balloon,
            WorkflowStep.Pump(10),
            WorkflowStep.Repeat(steps = 3, times = 0),
            WorkflowStep.Repeat(steps = 99, times = 0),
        )
        assertTrue(w.canStartWithBalloons())
        assertBalloons(w, 3)
        val copy = assertNotNull(w.withBalloons(3, CHANGE))
        assertEquals(WorkflowStep.Repeat(steps = 6, times = 0), copy.steps[6])
        assertEquals(WorkflowStep.Repeat(steps = 7, times = 0), copy.steps[7])
        assertBalloons(w, 2)
        val two = assertNotNull(w.withBalloons(2, CHANGE))
        assertEquals(WorkflowStep.Repeat(steps = 5, times = 0), two.steps[5])
    }

    // --- Balloon number shown instead of "step x/y" ---

    private fun positions(w: Workflow): List<BalloonPosition?> {
        val plan = w.executionPlan()
        return plan.indices.map { balloonPosition(plan, it) }
    }

    @Test
    fun balloonNumberCountsBalloonsAndTheWaitShowsTheNextOne() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon, WorkflowStep.Notify("done"))
        val copy = assertNotNull(w.withBalloons(3, CHANGE))
        // Plan: 180 °C, balloon, change, balloon, change, balloon, notify
        assertEquals(
            listOf(
                null, BalloonPosition(1, 3), BalloonPosition(2, 3), BalloonPosition(2, 3),
                BalloonPosition(3, 3), BalloonPosition(3, 3), null,
            ),
            positions(copy),
        )
    }

    @Test
    fun balloonNumberNeedsAtLeastTwoBalloons() {
        val w = workflow(WorkflowStep.SetTarget(180.0), balloon, WorkflowStep.WaitForTap("x"))
        assertEquals(listOf(null, null, null), positions(w))
    }

    @Test
    fun waitOutsideTheBalloonsShowsNoNumber() {
        val w = workflow(WorkflowStep.WaitForTap("first"), balloon, WorkflowStep.WaitForTap("last"))
        val copy = assertNotNull(w.withBalloons(2, CHANGE))
        assertEquals(
            listOf(null, BalloonPosition(1, 2), BalloonPosition(2, 2), BalloonPosition(2, 2), null),
            positions(copy),
        )
    }

    @Test
    fun balloonNumberOutsideThePlanIsNull() {
        val plan = assertNotNull(workflow(balloon).withBalloons(2, CHANGE)).executionPlan()
        assertNull(balloonPosition(plan, -1))
        assertNull(balloonPosition(plan, plan.size))
    }

    private companion object {
        const val CHANGE = "Change the balloon"
    }
}
