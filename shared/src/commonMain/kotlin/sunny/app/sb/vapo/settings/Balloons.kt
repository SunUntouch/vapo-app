package sunny.app.sb.vapo.settings

import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.withLength

/**
 * A measured balloon: how long the Volcano's pump needs to fill it.
 *
 * The app has no flow sensor, so the fill level is measured as time: the pump is switched on, the
 * user taps "full", the time in between is one measurement. The Volcano's pump delivers a steady
 * stream, so the time is a good stand-in for the volume. One measurement is enough; more can be
 * added at any time and are averaged.
 *
 * Used as an automatic pump stop in the manual mode (balloon chip next to the pump button) and as
 * the workflow step [WorkflowStep.FillBalloon], which stays linked to the profile.
 */
@Serializable
data class BalloonProfile(
    val id: String = Workflow.newId(),
    val name: String,
    /** Measured fill times in milliseconds, oldest first; at most [MAX_MEASUREMENTS]. */
    val measurementsMs: List<Long> = emptyList(),
    /**
     * Safety margin of this balloon: the pump stops at this share of the mean fill time, so a
     * slightly smaller balloon or a stronger stream does not burst it.
     */
    val stopPercent: Int = DEFAULT_STOP_PERCENT,
) {
    /** Mean fill time in milliseconds (0 without a measurement). */
    val fillMs: Long
        get() = if (measurementsMs.isEmpty()) 0 else measurementsMs.sum() / measurementsMs.size

    /** When the pump stops: [stopPercent] of [fillMs]. */
    val stopMs: Long
        get() = fillMs * stopPercent.coerceIn(MIN_STOP_PERCENT, 100) / 100

    /** Adds a measurement; the oldest one drops out beyond [MAX_MEASUREMENTS]. */
    fun withMeasurement(ms: Long) = copy(measurementsMs = (measurementsMs + ms).takeLast(MAX_MEASUREMENTS))

    /** Removes the measurement at [index] (the last one stays, a profile needs one). */
    fun withoutMeasurement(index: Int) =
        if (measurementsMs.size <= 1) this else copy(measurementsMs = measurementsMs.filterIndexed { i, _ -> i != index })

    companion object {
        const val DEFAULT_STOP_PERCENT = 95
        const val MIN_STOP_PERCENT = 50
        const val MAX_MEASUREMENTS = 10

        /** A measurement ends by itself after this time (forgotten "full" must not run the pump on). */
        const val MAX_MEASURE_MS = 3 * 60 * 1_000L
    }
}

/**
 * Updates name and stop time of all balloon steps that use [profile] (they stay linked); their target
 * changes while filling move along proportionally (see [withLength]).
 */
fun Workflow.syncBalloon(profile: BalloonProfile): Workflow {
    if (steps.none { it is WorkflowStep.FillBalloon && it.profileId == profile.id })
        return this
    return copy(steps = steps.map { step ->
        if (step is WorkflowStep.FillBalloon && step.profileId == profile.id)
            step.withLength(profile.id, profile.name, profile.stopMs)
        else
            step
    })
}

/**
 * Links the balloon steps of a shared workflow to the own profiles: a step whose profile does not
 * exist here takes the own profile with the same name (and its time). Without one it keeps the
 * time it was shared with.
 */
fun Workflow.relinkBalloons(profiles: List<BalloonProfile>): Workflow = copy(steps = steps.map { step ->
    if (step !is WorkflowStep.FillBalloon || profiles.any { it.id == step.profileId })
        return@map step
    val same = profiles.firstOrNull { it.name.equals(step.name, ignoreCase = true) && it.stopMs > 0 }
    if (same == null)
        step
    else
        step.withLength(same.id, same.name, same.stopMs)
})

/**
 * A workflow from another device's backup with its balloon steps on the balloons of this device: missing
 * profiles are linked by name ([relinkBalloons]), and a step whose profile is known here takes the fill time
 * measured here. The other device may have another time for the same balloon, and a longer one would overfill it.
 */
fun Workflow.linkedTo(profiles: List<BalloonProfile>): Workflow =
    profiles.filter { it.stopMs > 0 }.fold(relinkBalloons(profiles)) { workflow, profile -> workflow.syncBalloon(profile) }
