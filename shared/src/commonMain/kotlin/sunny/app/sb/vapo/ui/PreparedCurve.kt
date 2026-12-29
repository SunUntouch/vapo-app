package sunny.app.sb.vapo.ui

import kotlin.math.ceil
import sunny.app.sb.vapo.history.Session

/** A line of the comparison chart: [values] (°C) at [times] (seconds since the session start, ascending). */
internal class CurveLine(val times: IntArray, val values: FloatArray) {
    val size: Int get() = times.size

    /** Index of the last point at or before [t], -1 when all are later. */
    private fun indexAt(t: Float): Int {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) / 2
            if (times[mid] <= t) low = mid + 1 else high = mid
        }
        return low - 1
    }

    /** The points between [from] and [to] plus one more on each side, so the line reaches the edges; empty when it lies outside. */
    fun window(from: Float, to: Float): IntRange {
        if (size == 0 || times.last() < from || times.first() > to)
            return IntRange.EMPTY
        val first = indexAt(from).coerceAtLeast(0)
        val last = (indexAt(to) + 1).coerceAtMost(size - 1)
        return first..last
    }

    /** The value in force at [t] when the line is a list of changes (the target): the last change before it. */
    fun valueAt(t: Float): Float? = indexAt(t).takeIf { it >= 0 }?.let { values[it] }

    /**
     * Calls [draw] with the points of [range], but with at most about [maxPoints]: of each bundle of neighbours only the
     * lowest and the highest are left. An hour has 1,800 samples, far more than the chart has room for, and the
     * extremes keep every spike visible.
     */
    inline fun forEachPoint(range: IntRange, maxPoints: Int, draw: (index: Int) -> Unit) {
        val count = range.last - range.first + 1
        if (count <= maxPoints) {
            range.forEach(draw)
            return
        }
        val bundle = ceil(count * 2f / maxPoints).toInt().coerceAtLeast(2)
        draw(range.first)
        // Bundles start at fixed indexes, not at the window's edge: otherwise the line would flicker while dragging
        var start = range.first / bundle * bundle
        while (start <= range.last) {
            var low = -1
            var high = -1
            for (i in maxOf(start, range.first + 1)..minOf(start + bundle - 1, range.last - 1)) {
                if (low < 0 || values[i] < values[low]) low = i
                if (high < 0 || values[i] > values[high]) high = i
            }
            if (low >= 0) {
                draw(minOf(low, high))
                if (low != high)
                    draw(maxOf(low, high))
            }
            start += bundle
        }
        draw(range.last)
    }
}

/**
 * The lines of [session] for the comparison chart, worked out once: zooming and dragging then only look up the visible
 * part, instead of smoothing all samples again in every frame (inbox/vapo-app#147).
 */
internal class PreparedCurve(val session: Session) {
    /** Stretches of known current temperature, smoothed. */
    val current: List<CurveLine> = currentRuns(session.samples).map { movingAverage(it).toLine() }.filter { it.size > 1 }

    /** The first target and every change of it. */
    val target: CurveLine = targetChanges(session.samples).toLine()

    /** Pump phases, as seconds from..to. */
    val pump: List<IntRange> = buildList {
        var from: Int? = null
        session.samples.forEach { sample ->
            if (sample.pump) {
                from = from ?: sample.t
            } else {
                from?.let { add(it..sample.t) }
                from = null
            }
        }
        from?.let { add(it..end) }
    }

    /** Time of the last sample. */
    val end: Int get() = session.samples.lastOrNull()?.t ?: 0

    private fun List<Pair<Int, Double>>.toLine() =
        CurveLine(IntArray(size) { this[it].first }, FloatArray(size) { this[it].second.toFloat() })
}

/** Lowest and highest temperature (°C) of the [curves] between [from] and [to] seconds after their offset; null = nothing there. */
internal fun visibleSpan(
    curves: List<Pair<PreparedCurve, Int>>,
    from: Float,
    to: Float,
    current: Boolean,
    target: Boolean,
): ClosedFloatingPointRange<Float>? {
    var low = Float.MAX_VALUE
    var high = -Float.MAX_VALUE
    fun add(value: Float) {
        low = minOf(low, value)
        high = maxOf(high, value)
    }
    curves.forEach { (curve, offset) ->
        val start = offset + from
        val end = offset + to
        if (current)
            curve.current.forEach { line -> line.window(start, end).forEach { add(line.values[it]) } }
        if (target && start <= curve.end) {
            curve.target.valueAt(start)?.let(::add)
            curve.target.window(start, end).forEach { if (curve.target.times[it] <= end) add(curve.target.values[it]) }
        }
    }
    return if (low <= high) low..high else null
}
