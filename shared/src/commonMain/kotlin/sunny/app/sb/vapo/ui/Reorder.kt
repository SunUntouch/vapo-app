package sunny.app.sb.vapo.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlinx.coroutines.delay

/**
 * Long press + drag to reorder the entries of a LazyColumn (keys must be the entry ids).
 *
 * - The dragged entry follows the finger ([offset] = distance from its place in the layout).
 * - When its middle crosses a neighbour, [onSwap] swaps the two in the data; the offset is corrected
 *   so the entry stays under the finger.
 * - Near the top or bottom edge the list scrolls along ([autoScrollStep]).
 * - A LazyColumn keeps its scroll position on the key of the first visible entry. If that entry
 *   takes part in a swap, the list would jump with it, so the position is pinned again right away.
 */
class ReorderState(
    private val listState: LazyListState,
    onSwap: (String, String) -> Unit,
) {
    /** Updated on every recomposition, so the newest callback is used. */
    var onSwap: (String, String) -> Unit = onSwap

    /** Which entries the dragged one may swap with (e.g. not those of another section). */
    var canSwapWith: (String) -> Boolean = { true }

    var draggedKey by mutableStateOf<String?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set

    /**
     * Index the dragged entry gets from the last swap; further swaps wait until the layout shows it
     * there (a pixel position would change while auto-scrolling and release the wait too early).
     */
    private var expectedIndex: Int? = null

    fun start(key: String) {
        draggedKey = key
        offset = 0f
        expectedIndex = null
    }

    fun drag(dy: Float) {
        offset += dy
        checkSwap()
    }

    fun end() {
        draggedKey = null
        offset = 0f
        expectedIndex = null
    }

    private fun checkSwap() {
        val key = draggedKey ?: return
        val items = listState.layoutInfo.visibleItemsInfo
        val current = items.firstOrNull { it.key == key } ?: return
        // Wait for the relayout of the previous swap before deciding again
        if (expectedIndex != null && current.index != expectedIndex)
            return
        expectedIndex = null
        val middle = current.offset + offset + current.size / 2f
        val target = items.firstOrNull { it.key != key && it.key is String && middle >= it.offset && middle <= it.offset + it.size }
            ?.takeIf { canSwapWith(it.key as String) }
            ?: return

        // Pin the scroll position if the first visible entry moves (see class comment)
        val firstIndex = listState.firstVisibleItemIndex
        val firstOffset = listState.firstVisibleItemScrollOffset
        val touchesFirst = current.index == firstIndex || target.index == firstIndex

        onSwap(key, target.key as String)
        expectedIndex = target.index
        // After the swap the entry is drawn at the target's place; keep it visually where it is
        offset += current.offset - target.offset

        // Applied in the next layout pass, together with the swap (no visible jump)
        if (touchesFirst)
            listState.requestScrollToItem(firstIndex, firstOffset)
    }

    /**
     * How far to scroll in this frame: 0 in the middle, up to [MAX_SCROLL_PX] per frame the closer
     * the dragged entry gets to (or beyond) the top or bottom edge.
     */
    fun autoScrollStep(): Float {
        val key = draggedKey ?: return 0f
        val info = listState.layoutInfo
        val current = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return 0f
        val top = current.offset + offset
        val bottom = top + current.size
        val start = info.viewportStartOffset.toFloat()
        val end = info.viewportEndOffset.toFloat() - info.afterContentPadding
        return edgeScrollStep(top, bottom, start, end)
    }

    /** Scrolls by [step] and moves the dragged entry along, so it stays under the finger. */
    suspend fun scrollAlong(step: Float) {
        val consumed = listState.scrollBy(step)
        offset += consumed
        checkSwap()
    }

}

/** Distance from the top or bottom edge within which a dragged entry scrolls the page along. */
private const val EDGE_PX = 160f

/** Fastest auto-scroll per frame while dragging. */
private const val MAX_SCROLL_PX = 28f

/** Scroll step for an entry from [top] to [bottom] in a viewport from [start] to [end] (all in px). */
private fun edgeScrollStep(top: Float, bottom: Float, start: Float, end: Float): Float = when {
    top < start + EDGE_PX -> -MAX_SCROLL_PX * ((start + EDGE_PX - top) / EDGE_PX).coerceIn(0f, 1f)
    bottom > end - EDGE_PX -> MAX_SCROLL_PX * ((bottom - (end - EDGE_PX)) / EDGE_PX).coerceIn(0f, 1f)
    else -> 0f
}

@Composable
fun rememberReorderState(listState: LazyListState, onSwap: (String, String) -> Unit): ReorderState {
    val state = remember(listState) { ReorderState(listState, onSwap) }.also { it.onSwap = onSwap }
    // Auto-scroll loop while an entry is dragged (about one step per frame)
    LaunchedEffect(state.draggedKey) {
        while (state.draggedKey != null) {
            val step = state.autoScrollStep()
            if (step != 0f)
                state.scrollAlong(step)
            delay(16)
        }
    }
    return state
}

/** Makes an entry draggable after a long press (only when [enabled], e.g. in the own order). */
@Composable
fun Modifier.reorderable(state: ReorderState, key: String, enabled: Boolean): Modifier {
    if (!enabled)
        return this
    val haptic = LocalHapticFeedback.current
    val dragged = state.draggedKey == key
    return this
        .zIndex(if (dragged) 1f else 0f)
        .graphicsLayer {
            translationY = if (dragged) state.offset else 0f
            val scale = if (dragged) 1.03f else 1f
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(key) {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    state.start(key)
                },
                onDrag = { change, amount ->
                    change.consume()
                    state.drag(amount.y)
                },
                onDragEnd = state::end,
                onDragCancel = state::end,
            )
        }
}

// ---------------------------------------------------------------------------------------------
// Reordering in a plain scrolling Column (the step list of the editor)

/**
 * Where entry [index] of a column belongs after it was dragged [offset] px from its place: it takes
 * the place of a neighbour as soon as its leading edge passes that neighbour's middle. [heights]
 * are the heights of all entries and [gap] the room between two of them, in px.
 */
fun reorderTarget(index: Int, offset: Float, heights: List<Int>, gap: Float): Int {
    if (index !in heights.indices)
        return index
    val direction = if (offset > 0) 1 else -1
    var target = index
    var passed = 0f
    var next = index + direction
    while (next in heights.indices && abs(offset) > passed + gap + heights[next] / 2f) {
        passed += heights[next] + gap
        target = next
        next += direction
    }
    return target
}

/**
 * How far the place of an entry moves in the layout when it goes from [from] to [to]: the heights
 * (and gaps) of the entries it passes, negative when it moves up.
 */
fun reorderShift(from: Int, to: Int, heights: List<Int>, gap: Float): Float =
    if (to >= from)
        (from + 1..to).sumOf { (heights[it] + gap).toDouble() }.toFloat()
    else
        -(to until from).sumOf { (heights[it] + gap).toDouble() }.toFloat()

/** The index an entry that was at [index] has after the entry at [from] moved to [to]. */
fun indexAfterMove(index: Int, from: Int, to: Int): Int = when {
    index == from -> to
    index in (from + 1)..to -> index - 1
    index in to until from -> index + 1
    else -> index
}

/**
 * Drag to reorder the entries of a Column inside [scroll]. Unlike [ReorderState] it works with
 * indices: the entries report their heights ([reorderEntry]), and [onMove] moves one in the data.
 * The grip of an entry ([reorderGrip]) must stay at the same place in the composition while the data
 * moves, so that the running gesture survives.
 */
class ColumnReorderState(private val scroll: ScrollState, private val gap: Float) {
    /** Moves the entry at the first index to the second; updated on every recomposition. */
    var onMove: (Int, Int) -> Unit = { _, _ -> }

    /** Called once after a drag that moved something. */
    var onDrop: () -> Unit = {}

    /** Number of entries. */
    var count = 0

    /** Top of the column and top and bottom of the visible area, in root coordinates. */
    var columnTop = 0f
    var viewportTop = 0f
    var viewportBottom = 0f

    var draggedIndex by mutableStateOf<Int?>(null)
        private set

    /** Distance of the dragged entry from its place in the layout. */
    var offset by mutableFloatStateOf(0f)
        private set

    private val heights = mutableMapOf<Int, Int>()
    private var moved = false

    fun setHeight(index: Int, height: Int) {
        heights[index] = height
    }

    fun start(index: Int) {
        draggedIndex = index
        offset = 0f
        moved = false
    }

    fun drag(dy: Float) {
        offset += dy
        checkMove()
    }

    fun end() {
        if (moved)
            onDrop()
        moved = false
        draggedIndex = null
        offset = 0f
    }

    private fun currentHeights(): List<Int> = List(count) { heights[it] ?: 0 }

    private fun checkMove() {
        val from = draggedIndex ?: return
        val list = currentHeights()
        val to = reorderTarget(from, offset, list, gap)
        if (to == from)
            return
        val shift = reorderShift(from, to, list, gap)
        onMove(from, to)
        // The heights move with their entries until the next layout pass reports them again
        val reordered = list.toMutableList().also { it.add(to, it.removeAt(from)) }
        reordered.forEachIndexed { i, h -> heights[i] = h }
        offset -= shift
        draggedIndex = to
        moved = true
    }

    /** How far to scroll in this frame, see [ReorderState.autoScrollStep]. */
    fun autoScrollStep(): Float {
        val index = draggedIndex ?: return 0f
        val list = currentHeights()
        val top = columnTop + list.take(index).sumOf { (it + gap).toDouble() }.toFloat() + offset
        val bottom = top + (list.getOrNull(index) ?: 0)
        return edgeScrollStep(top, bottom, viewportTop, viewportBottom)
    }

    /** Scrolls by [step] and moves the dragged entry along, so it stays under the finger. */
    suspend fun scrollAlong(step: Float) {
        offset += scroll.scrollBy(step)
        checkMove()
    }
}

@Composable
fun rememberColumnReorderState(scroll: ScrollState, gap: Dp, onMove: (Int, Int) -> Unit, onDrop: () -> Unit = {}): ColumnReorderState {
    val gapPx = with(LocalDensity.current) { gap.toPx() }
    val state = remember(scroll, gapPx) { ColumnReorderState(scroll, gapPx) }
    state.onMove = onMove
    state.onDrop = onDrop
    // Auto-scroll loop while an entry is dragged (about one step per frame)
    LaunchedEffect(state.draggedIndex != null) {
        while (state.draggedIndex != null) {
            val step = state.autoScrollStep()
            if (step != 0f)
                state.scrollAlong(step)
            delay(16)
        }
    }
    return state
}

/** An entry of a reorderable column: reports its height and follows the finger while dragged. */
fun Modifier.reorderEntry(state: ColumnReorderState, index: Int): Modifier = this
    .zIndex(if (state.draggedIndex == index) 1f else 0f)
    .graphicsLayer {
        val dragged = state.draggedIndex == index
        translationY = if (dragged) state.offset else 0f
        val scale = if (dragged) 1.02f else 1f
        scaleX = scale
        scaleY = scale
    }
    .onSizeChanged { state.setHeight(index, it.height) }

/**
 * The place where entry [index] is picked up: after a long press, or with [immediate] (a drag
 * handle) as soon as the finger moves.
 */
@Composable
fun Modifier.reorderGrip(state: ColumnReorderState, index: Int, immediate: Boolean = false): Modifier {
    val haptic = LocalHapticFeedback.current
    val current by rememberUpdatedState(index)
    return this.pointerInput(state, immediate) {
        val onStart: (Offset) -> Unit = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            state.start(current)
        }
        val onDrag: (PointerInputChange, Offset) -> Unit = { change, amount ->
            change.consume()
            state.drag(amount.y)
        }
        if (immediate)
            detectDragGestures(onDragStart = onStart, onDragEnd = state::end, onDragCancel = state::end, onDrag = onDrag)
        else
            detectDragGesturesAfterLongPress(onDragStart = onStart, onDragEnd = state::end, onDragCancel = state::end, onDrag = onDrag)
    }
}
