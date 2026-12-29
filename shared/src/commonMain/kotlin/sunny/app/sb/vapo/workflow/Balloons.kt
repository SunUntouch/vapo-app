package sunny.app.sb.vapo.workflow

/**
 * Whether the workflow can be started "with n balloons": its [executionPlan] holds exactly one
 * [WorkflowStep.FillBalloon]. A balloon step inside a [WorkflowStep.Repeat] block counts once per
 * run, so such a workflow (and one with two balloon steps) does not qualify.
 *
 * @return true if [withBalloons] can build a copy for this workflow
 */
fun Workflow.canStartWithBalloons(): Boolean =
    executionPlan().count { it.step is WorkflowStep.FillBalloon } == 1

/**
 * A copy of the workflow that fills [n] balloons with a pause to change the balloon in between:
 * its plan runs `balloon, (wait for tap, balloon) × (n - 1)`, with no wait after the last balloon.
 * In [Workflow.steps] this becomes `balloon, WaitForTap, balloon, Repeat(steps = 2, times = n - 2)`
 * (without the repeat for `n == 2`). The copy is meant for a single start only; it is not stored
 * and keeps [Workflow.id] and [Workflow.name].
 *
 * Later [WorkflowStep.Repeat] steps whose block reaches back over the balloon step get the number
 * of inserted steps added to [WorkflowStep.Repeat.steps], so they still cover the same steps as
 * before. (With exactly one balloon in the plan such a block can only be a repeat that runs zero
 * more times.)
 *
 * @param n number of balloons, limited to `1..MAX_REPEATS + 1`
 * @param changeText text of the inserted [WorkflowStep.WaitForTap] steps (this package knows no
 *   strings), e.g. "Change the balloon, then tap Continue"
 * @return the copy, the workflow itself for `n == 1`, or null if [canStartWithBalloons] is false
 */
fun Workflow.withBalloons(n: Int, changeText: String): Workflow? {
    if (!canStartWithBalloons()) return null
    val count = n.coerceIn(1, MAX_REPEATS + 1)
    if (count == 1) return this
    val balloon = steps.indexOfFirst { it is WorkflowStep.FillBalloon }
    val inserted = buildList {
        add(WorkflowStep.WaitForTap(changeText))
        add(steps[balloon])
        if (count > 2) add(WorkflowStep.Repeat(steps = 2, times = count - 2))
    }
    val shifted = steps.mapIndexed { i, step ->
        // Same reach as executionPlan(): the block of a repeat at i starts at i - steps (at least 0)
        if (step is WorkflowStep.Repeat && i > balloon && i - step.steps.coerceIn(0, i) <= balloon)
            step.copy(steps = step.steps.coerceIn(0, i) + inserted.size)
        else
            step
    }
    return copy(steps = shifted.take(balloon + 1) + inserted + shifted.drop(balloon + 1))
}

/**
 * The balloon number to show instead of "step x/y" while [plan] runs at [planIndex]: in a
 * [WorkflowStep.FillBalloon] step its own number, in a [WorkflowStep.WaitForTap] between two
 * balloons the number of the **next** one, otherwise null. Only for plans with at least two
 * balloons (see [withBalloons]).
 *
 * @param plan the execution plan of the running workflow ([executionPlan])
 * @param planIndex position in [plan]
 * @return the 1-based balloon number and the number of balloons in the plan, or null
 */
fun balloonPosition(plan: List<PlannedStep>, planIndex: Int): BalloonPosition? {
    val balloons = plan.indices.filter { plan[it].step is WorkflowStep.FillBalloon }
    if (balloons.size < 2) return null
    val step = plan.getOrNull(planIndex)?.step ?: return null
    val number = when {
        step is WorkflowStep.FillBalloon -> balloons.indexOf(planIndex) + 1
        step is WorkflowStep.WaitForTap && planIndex > balloons.first() && planIndex < balloons.last() ->
            balloons.indexOfFirst { it > planIndex } + 1
        else -> return null
    }
    return BalloonPosition(number, balloons.size)
}

/** Balloon [number] of [total] (both 1-based counts), see [balloonPosition]. */
data class BalloonPosition(val number: Int, val total: Int)

/** The balloon number of this run right now (see [balloonPosition]); null = show "step x/y". */
val RunState.Running.balloon: BalloonPosition?
    get() = balloonPosition(workflow.executionPlan(), planIndex)
