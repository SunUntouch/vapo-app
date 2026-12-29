package sunny.app.sb.vapo.workflow

import kotlin.math.abs

/*
 * Snapping of dragged times in the sequencer: block lengths and target changes while pumping land
 * on a regular grid (and on the ends of a block), so round values come without precise aiming.
 * Finer values stay possible with the −/+ buttons of the chosen step.
 */

/** Grid of the sequencer in seconds; its ruler has a labeled tick every five seconds. */
const val SNAP_GRID_SECONDS = 5

/**
 * The value closest to [raw] among the multiples of [grid] and the given [edges] that lie within
 * [range]. A tie goes to the smaller value.
 *
 * Examples with a grid of 5: `snapSeconds(12, 5, 1..600)` is 10, `snapSeconds(13, 5, 1..600)` is
 * 15 and `snapSeconds(2, 5, 1..600)` is 5, as 0 lies outside the range. With the edges of a 23 s
 * block, `snapSeconds(22, 5, 0..22, listOf(0, 22))` is 22.
 *
 * When neither a multiple nor an edge fits into [range], [raw] is only limited to it.
 */
fun snapSeconds(raw: Int, grid: Int, range: IntRange, edges: List<Int> = emptyList()): Int {
    val limited = raw.coerceIn(range)
    if (grid <= 0)
        return limited
    val below = limited - limited.mod(grid)
    return (listOf(below, below + grid) + edges)
        .filter { it in range }
        .minWithOrNull(compareBy<Int> { abs(it - limited) }.thenBy { it })
        ?: limited
}
