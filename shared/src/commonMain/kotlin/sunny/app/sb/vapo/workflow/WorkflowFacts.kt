package sunny.app.sb.vapo.workflow

import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode

/*
 * Facts about a workflow that the lists show: why it does not fit a device, and the order of its
 * steps as a colored bar. Pure functions without any UI, so they are easy to test.
 */

/** One reason why a workflow cannot run on a device. */
sealed interface IncompatibilityReason {
    /** The device lacks a capability that at least one step needs. */
    data class MissingCapability(val capability: Capability) : IncompatibilityReason

    /** The workflow was made for another device type, although the steps themselves would work. */
    data class OtherModel(val needed: DeviceModel) : IncompatibilityReason

    /** It holds a [WorkflowStep.Unknown] and runs on no device until the app is updated. */
    data object UnknownStep : IncompatibilityReason
}

/**
 * Why this workflow does not fit a device of type [model] with [capabilities]; empty = it fits.
 *
 * A missing capability says more than the device type ("needs the pump" instead of "made for the
 * Volcano"), so the type is only named when no capability is missing.
 */
fun Workflow.incompatibilityReasons(model: DeviceModel, capabilities: Set<Capability>): List<IncompatibilityReason>
{
    if (hasUnknownStep)
        return listOf(IncompatibilityReason.UnknownStep)
    val missing = (requiredCapabilities - capabilities).map { IncompatibilityReason.MissingCapability(it) }
    if (missing.isNotEmpty())
        return missing
    val needed = this.model
    return if (needed != null && needed != model)
        listOf(IncompatibilityReason.OtherModel(needed))
    else
        emptyList()
}

/** Whether this workflow fits a device of type [model], also while no such device is connected. */
fun Workflow.fits(model: DeviceModel): Boolean =
    model != DeviceModel.Unknown && incompatibilityReasons(model, model.capabilities).isEmpty()

/**
 * What a segment of the step bar stands for; every kind has its own color. [HeatAir] is pumping
 * while the heater runs, drawn as the same orange-to-cyan gradient as on the control page.
 */
enum class SegmentKind { Heat, Air, HeatAir, Wait, Boost }

/** One piece of the step bar: its [kind] and its relative width [weight]. */
data class SequenceSegment(val kind: SegmentKind, val weight: Float)

/** Seconds that make a pump or wait block one unit wide. */
private const val SECONDS_PER_UNIT = 10f

/** Narrowest and widest block of a timed step, so neither a short nor a very long one disappears. */
private const val MIN_WEIGHT = 1.5f
private const val MAX_WEIGHT = 4f

/** Width of a step without a known length (heating takes as long as it takes). */
private const val DEFAULT_WEIGHT = 2f

/**
 * The steps in the order they run (repeats unrolled) as segments: heating, pumping (with or without
 * the heater), waiting and boost. Timed steps get wider the longer they take, within
 * [MIN_WEIGHT]..[MAX_WEIGHT].
 *
 * The heater counts as on from the first target (also one changed while pumping) or "heater on"
 * until "heater off"; before that the workflow says nothing about it, so a pump step is air only.
 */
fun Workflow.sequenceSegments(): List<SequenceSegment> {
    var heaterOn = false

    /** A pump or balloon step; a target changed while it runs switches the heater on. */
    fun pumping(step: WorkflowStep, seconds: Float): SequenceSegment {
        if (step.duringTargets.isNotEmpty())
            heaterOn = true
        return SequenceSegment(if (heaterOn) SegmentKind.HeatAir else SegmentKind.Air, timedWeight(seconds))
    }

    return executionPlan().mapNotNull { planned ->
        when (val step = planned.step)
        {
            is WorkflowStep.SetTarget -> {
                heaterOn = true
                SequenceSegment(SegmentKind.Heat, DEFAULT_WEIGHT)
            }
            is WorkflowStep.Heater -> {
                heaterOn = step.on
                SequenceSegment(if (step.on) SegmentKind.Heat else SegmentKind.Wait, DEFAULT_WEIGHT)
            }
            is WorkflowStep.Pump -> pumping(step, step.seconds.toFloat())
            is WorkflowStep.FillBalloon -> pumping(step, step.ms / 1_000f)
            is WorkflowStep.Wait -> SequenceSegment(SegmentKind.Wait, timedWeight(step.seconds.toFloat()))
            is WorkflowStep.Notify -> SequenceSegment(SegmentKind.Wait, MIN_WEIGHT)
            is WorkflowStep.WaitForTap -> SequenceSegment(SegmentKind.Wait, DEFAULT_WEIGHT)
            is WorkflowStep.SetHeatMode -> {
                heaterOn = step.mode != HeatMode.Off
                val boost = step.mode == HeatMode.Boost || step.mode == HeatMode.SuperBoost
                SequenceSegment(
                    if (boost) SegmentKind.Boost else if (heaterOn) SegmentKind.Heat else SegmentKind.Wait,
                    MIN_WEIGHT,
                )
            }
            // The plan holds no repeats: they are already unrolled
            is WorkflowStep.Repeat -> null
            is WorkflowStep.Unknown -> SequenceSegment(SegmentKind.Wait, DEFAULT_WEIGHT)
        }
    }
}

private fun timedWeight(seconds: Float) = (seconds / SECONDS_PER_UNIT).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
