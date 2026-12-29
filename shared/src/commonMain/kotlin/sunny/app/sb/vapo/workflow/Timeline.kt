package sunny.app.sb.vapo.workflow

/**
 * Lanes of the sequencer view of a workflow, top to bottom: notices and waiting, temperature, pump.
 */
enum class Lane { Notes, Temp, Pump }

/** What an item of the timeline is; decides how it is drawn and what can be dragged. */
enum class ItemKind {
    /** Pump block with a fixed length; its right end can be dragged (not for balloon blocks). */
    PumpBlock,

    /** Waiting time; its right end can be dragged. */
    WaitBlock,

    /** Unknown length (heat up until reached, wait for tap): drawn with the width [FLEX_UNITS]. */
    Flexible,

    /** A moment: target without waiting, heater, heat mode, notice. Takes [MARKER_UNITS] of room. */
    Marker,

    /** Target change while pumping (pump or balloon), at [TimelineItem.duringIndex] of the step; can be dragged. */
    DuringMarker,

    /** Repeat bracket over the steps it repeats (they are not unrolled in the editor). */
    Repeat,
}

/**
 * One item of the timeline. [start] and [end] are in timeline units: one unit is one second for
 * timed steps; moments and unknown lengths take a fixed room so they stay visible and tappable.
 */
data class TimelineItem(
    val stepIndex: Int,
    val lane: Lane?,
    val kind: ItemKind,
    val start: Float,
    val end: Float,
    val duringIndex: Int? = null,
)

/** The laid-out workflow: its items, the total length and where each step starts and ends. */
data class Timeline(val items: List<TimelineItem>, val length: Float, val spans: List<Pair<Float, Float>>)

/** Room of a step with an unknown length (heat up, wait for tap). */
const val FLEX_UNITS = 15f

/** Room of a moment (target set, heater, heat mode, notice), so neighbours do not overlap. */
const val MARKER_UNITS = 4f

/**
 * Lays the [steps] out on lanes, one after the other (the workflow runs them in order). Only the
 * target changes during a pump or balloon step run in parallel to it, as in the runner.
 */
fun layoutTimeline(steps: List<WorkflowStep>): Timeline {
    val items = mutableListOf<TimelineItem>()
    val spans = mutableListOf<Pair<Float, Float>>()
    var t = 0f
    steps.forEachIndexed { i, step ->
        val start = t
        fun add(lane: Lane?, kind: ItemKind, length: Float, duringIndex: Int? = null) {
            items += TimelineItem(i, lane, kind, t, t + length, duringIndex)
        }
        when (step) {
            is WorkflowStep.SetTarget ->
                if (step.waitUntilReached) {
                    add(Lane.Temp, ItemKind.Flexible, FLEX_UNITS)
                    t += FLEX_UNITS
                } else {
                    add(Lane.Temp, ItemKind.Marker, MARKER_UNITS)
                    t += MARKER_UNITS
                }
            is WorkflowStep.Heater, is WorkflowStep.SetHeatMode -> {
                add(Lane.Temp, ItemKind.Marker, MARKER_UNITS)
                t += MARKER_UNITS
            }
            is WorkflowStep.Wait -> {
                add(Lane.Notes, ItemKind.WaitBlock, step.seconds.toFloat())
                t += step.seconds
            }
            is WorkflowStep.Pump, is WorkflowStep.FillBalloon -> {
                val len = if (step is WorkflowStep.FillBalloon) step.ms / 1_000f else (step as WorkflowStep.Pump).seconds.toFloat()
                add(Lane.Pump, ItemKind.PumpBlock, len)
                // Target changes while pumping: points in the temperature lane above the block
                step.duringTargets.forEachIndexed { j, d ->
                    val at = d.atSec.toFloat().coerceAtMost(len)
                    items += TimelineItem(i, Lane.Temp, ItemKind.DuringMarker, t + at, t + at, j)
                }
                t += len
            }
            is WorkflowStep.Notify, is WorkflowStep.Unknown -> {
                add(Lane.Notes, ItemKind.Marker, MARKER_UNITS)
                t += MARKER_UNITS
            }
            is WorkflowStep.WaitForTap -> {
                add(Lane.Notes, ItemKind.Flexible, FLEX_UNITS)
                t += FLEX_UNITS
            }
            is WorkflowStep.Repeat -> {
                // A bracket over the repeated steps; it takes no time of its own in the editor
                val first = (i - step.steps.coerceIn(1, i.coerceAtLeast(1))).coerceAtLeast(0)
                if (i > 0)
                    items += TimelineItem(i, null, ItemKind.Repeat, spans[first].first, spans[i - 1].second)
            }
        }
        spans += start to t
    }
    return Timeline(items, t, spans)
}
