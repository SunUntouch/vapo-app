package sunny.app.sb.vapo.ui

import sunny.app.sb.vapo.workflow.describe
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import sunny.app.sb.vapo.util.formatDuration
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.workflow.ItemKind
import sunny.app.sb.vapo.workflow.Lane
import sunny.app.sb.vapo.workflow.TimelineItem
import sunny.app.sb.vapo.workflow.TimedTarget
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.duringTargets
import sunny.app.sb.vapo.workflow.layoutTimeline
import sunny.app.sb.vapo.workflow.pumpLengthSec
import sunny.app.sb.vapo.workflow.targetAt
import sunny.app.sb.vapo.workflow.withDuring
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.padding
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.workflow.SNAP_GRID_SECONDS
import sunny.app.sb.vapo.workflow.snapSeconds

/** Smallest zoom the automatic fit uses (per second); below it the view follows the end instead. */
private val MIN_FIT_ZOOM = 2.dp

/** Heights of the bracket row (repeats) and of one lane. */
private val BRACKET_ROW = 20.dp
private val LANE_HEIGHT = 46.dp

/** Height of the time ruler below the lanes. */
private val RULER_ROW = 20.dp

/** How close to the right end of a block a touch has to be to change its length. */
private val HANDLE = 24.dp

/** Target in force when the workflow has not set one before the pump block. */
private const val DEFAULT_TARGET = 180.0

/** A temperature on the lanes: target step [step], or its change while pumping number [during]. */
private data class TempKey(val step: Int, val during: Int?)

/** Size of the bar that sets a temperature at its label. */
private val TEMP_BAR_WIDTH = 360.dp
private val TEMP_BAR_HEIGHT = 48.dp
private val TEMP_BAR_ICON_WIDTH = 40.dp
/** Largest font scale inside the temperature bar. */
private const val TEMP_BAR_MAX_FONT_SCALE = 1.3f
/**
 * Largest font scale on the lanes: their rows and blocks have fixed sizes (one unit is one second),
 * so larger text would only be cut off. The step settings below the lanes follow the full scale.
 */
private const val LANES_MAX_FONT_SCALE = 1.3f

/** What a touch on the timeline does. */
private enum class DragMode { Undecided, Pan, Resize, MoveDuring, Zoom, Scroll, Reorder }

/** A step being moved by a long press: its index and where the finger is. */
private data class Reorder(val step: Int, val atX: Float)

/**
 * Sequencer view of a workflow (the editor's "lanes" mode): the steps as blocks on three lanes,
 * notices and waiting on top, temperature in the middle, the pump at the bottom; target changes
 * while pumping sit in the temperature lane above their pump block, repeats as brackets above.
 *
 * - Tap a block: selects its step ([onSelect]; the editor shows its settings below).
 * - Drag the right end of a pump or waiting block: changes its length (1 s steps).
 * - Drag a target change of a pump or balloon: moves it inside the block.
 * - Long press a block, then drag sideways: moves the step ([onMove] with the insert position);
 *   a line shows where it lands.
 * - Tap the free temperature lane above a pump or balloon block: adds a target change there
 *   (starting with the target in force at that point, at most [maxTemp]).
 * - Swipe sideways: scroll; two fingers: zoom. A vertical swipe scrolls the page as usual.
 */
@Composable
fun SequencerView(
    steps: List<WorkflowStep>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    onChange: (Int, WorkflowStep) -> Unit,
    maxTemp: Int,
    modifier: Modifier = Modifier,
    /** Moves step `from` so it lands before the step at `to` (`to` = size: at the end). */
    onMove: (from: Int, to: Int) -> Unit = { _, _ -> },
) {
    val s = strings
    val u = LocalTempUnit.current
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val move by rememberUpdatedState(onMove)
    val painters = LABEL_ICONS.associateWith { rememberVectorPainter(it) }
    val density = LocalDensity.current
    val timeline = layoutTimeline(steps)
    val currentTimeline by rememberUpdatedState(timeline)
    val currentSteps by rememberUpdatedState(steps)
    val select by rememberUpdatedState(onSelect)
    val change by rememberUpdatedState(onChange)
    // The gesture code keeps running while the target device or the width changes: it must read the new limits
    val currentMaxTemp by rememberUpdatedState(maxTemp)

    Column(modifier) {
        CappedFontScale(LANES_MAX_FONT_SCALE) {
            // Created inside, so that it measures with the capped scale as well
            val measurer = rememberTextMeasurer()
            Row {
                // Lane labels
                Column(Modifier.width(30.dp)) {
                    Box(Modifier.height(BRACKET_ROW))
                    listOf(VapoIcons.ChatBubble, VapoIcons.DeviceThermostat, VapoIcons.Air).forEach { icon ->
                        Box(Modifier.height(LANE_HEIGHT).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            VIcon(icon, size = 20.dp, tint = colors.onSurfaceVariant)
                        }
                    }
                    // Time ruler
                    Box(Modifier.height(RULER_ROW).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        VIcon(VapoIcons.Timer, size = 14.dp, tint = colors.onSurfaceVariant)
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).height(BRACKET_ROW + LANE_HEIGHT * 3 + RULER_ROW)) {
                    val widthPx = with(density) { maxWidth.toPx() }
                    val pad = with(density) { 8.dp.toPx() }
                    val currentWidthPx by rememberUpdatedState(widthPx)
                    // Zoom: pixels per unit (one second); the whole workflow fits, down to a readable minimum
                    val readable = with(density) { MIN_FIT_ZOOM.toPx() }
                    val fit = ((widthPx - 2 * pad) / timeline.length.coerceAtLeast(10f)).coerceIn(readable, with(density) { 24.dp.toPx() })
                    var px by remember { mutableFloatStateOf(fit) }
                    var offset by remember { mutableFloatStateOf(0f) }
                    // A step added or removed: zoom out so all of it is visible; when that would make the
                    // blocks too small, keep the readable zoom and jump to the end (the newest step)
                    LaunchedEffect(steps.size, widthPx) {
                        val tl = currentTimeline
                        val all = (widthPx - 2 * pad) / tl.length.coerceAtLeast(10f)
                        px = all.coerceIn(readable, with(density) { 24.dp.toPx() })
                        offset = maxOf(0f, tl.length - (widthPx - 2 * pad) / px)
                    }
                    /** Step being moved by a long press, null = none. */
                    var reorder by remember { mutableStateOf<Reorder?>(null) }

                    /** Insert position for a finger at [atX]: before the first step whose middle lies right of it. */
                    fun insertAt(spans: List<Pair<Float, Float>>, atX: Float): Int {
                        val unit = offset + (atX - pad) / px
                        val i = spans.indexOfFirst { (a, b) -> (a + b) / 2 > unit }
                        return if (i < 0) spans.size else i
                    }

                    /** Temperature being set right at its label (bar above it), null = none. */
                    var tempEdit by remember { mutableStateOf<TempKey?>(null) }
                    val minPx = with(density) { 1.dp.toPx() }
                    val maxPx = with(density) { 40.dp.toPx() }

                    fun x(unit: Float) = pad + (unit - offset) * px
                    fun laneTop(lane: Lane) = with(density) { BRACKET_ROW.toPx() + LANE_HEIGHT.toPx() * lane.ordinal }
                    val laneH = with(density) { LANE_HEIGHT.toPx() }
                    val minW = with(density) { 26.dp.toPx() }

                    /** Area of an item on the screen (moments get a minimum width to be tappable). */
                    fun rectOf(item: TimelineItem): Pair<Offset, Size>? {
                        val lane = item.lane ?: return null
                        val left = x(item.start)
                        val w = ((item.end - item.start) * px).coerceAtLeast(if (item.kind == ItemKind.DuringMarker) minW / 2 else minW)
                        val l = if (item.kind == ItemKind.DuringMarker) left - w / 2 else left
                        return Offset(l, laneTop(lane) + laneH * 0.15f) to Size(w, laneH * 0.7f)
                    }

                    /** Pump or balloon block below a point of the free temperature lane, or null. */
                    fun pumpBlockAt(items: List<TimelineItem>, at: Offset): TimelineItem? {
                        val top = laneTop(Lane.Temp)
                        if (at.y !in top..top + laneH)
                            return null
                        return items.firstOrNull { it.kind == ItemKind.PumpBlock && at.x in x(it.start)..x(it.end) }
                    }

                    /** Adds a target change to the pump block [item] at the second under [atX], and selects the step. */
                    fun addTargetChange(item: TimelineItem, atX: Float) {
                        val all = currentSteps
                        val step = all.getOrNull(item.stepIndex) ?: return
                        val length = step.pumpLengthSec ?: return
                        val at = ((atX - x(item.start)) / px).roundToInt().coerceIn(0, (length - 1).coerceAtLeast(0))
                        // Takes over the target in force at that point (the marker before it)
                        val celsius = (all.targetAt(item.stepIndex, at) ?: DEFAULT_TARGET).coerceAtMost(currentMaxTemp.toDouble())
                        change(item.stepIndex, step.withDuring(step.duringTargets + TimedTarget(at, celsius)))
                        select(item.stepIndex)
                        // The new change is set right away at its label
                        tempEdit = TempKey(item.stepIndex, step.duringTargets.size)
                    }

                    Canvas(
                        Modifier.fillMaxSize()
                            .semantics {
                                contentDescription = s.sequencerA11y(steps.mapIndexed { i, st -> "${i + 1}. " + st.describe(s, u) }.joinToString("; "))
                            }
                            .pointerInput(Unit) {
                            val handle = HANDLE.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val tl = currentTimeline
                                // What is under the finger (during markers first: they sit on top)
                                val hits = tl.items.filter { item ->
                                    val r = rectOf(item) ?: return@filter false
                                    down.position.x in r.first.x - 6f..r.first.x + r.second.width + 6f &&
                                        down.position.y in r.first.y..r.first.y + r.second.height
                                }
                                val hit = hits.firstOrNull { it.kind == ItemKind.DuringMarker } ?: hits.firstOrNull()
                                val step = hit?.let { currentSteps.getOrNull(it.stepIndex) }
                                val resizable = hit != null && (hit.kind == ItemKind.WaitBlock || (hit.kind == ItemKind.PumpBlock && step is WorkflowStep.Pump))
                                var mode = when {
                                    resizable && abs(down.position.x - x(hit.end)) <= handle -> DragMode.Resize
                                    hit?.kind == ItemKind.DuringMarker -> DragMode.MoveDuring
                                    else -> DragMode.Undecided
                                }
                                var travelled = Offset.Zero
                                var lastSpan: Float? = null
                                // A block held still for the long-press time is picked up for moving
                                val canReorder = hit != null && hit.kind != ItemKind.DuringMarker && mode == DragMode.Undecided
                                val deadline = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                                var lastTime = down.uptimeMillis
                                /**
                                 * Handles one pointer event of the gesture (zoom, resize, move, pan,
                                 * reorder); false = the gesture ends here (finger lifted or page scroll).
                                 */
                                fun onEvent(event: PointerEvent): Boolean {
                                    lastTime = event.changes.firstOrNull()?.uptimeMillis ?: lastTime
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty())
                                        return false
                                    if (pressed.size >= 2) {
                                        // Zoom around the middle between the fingers
                                        val a = pressed[0].position
                                        val b = pressed[1].position
                                        val span = (a - b).getDistance()
                                        val centerX = (a.x + b.x) / 2
                                        val prev = lastSpan
                                        if (prev != null && prev > 0f) {
                                            val anchor = offset + (centerX - pad) / px
                                            px = (px * span / prev).coerceIn(minPx, maxPx)
                                            offset = (anchor - (centerX - pad) / px).coerceIn(0f, maxOf(0f, tl.length - (currentWidthPx - 2 * pad) / px))
                                        }
                                        lastSpan = span
                                        mode = DragMode.Zoom
                                        event.changes.forEach { it.consume() }
                                        return true
                                    }
                                    lastSpan = null
                                    val change1 = event.changes.firstOrNull { it.id == down.id } ?: return false
                                    val delta = change1.position - change1.previousPosition
                                    travelled += delta
                                    when (mode) {
                                        DragMode.Resize -> {
                                            val raw = ((change1.position.x - x(checkNotNull(hit).start)) / px).roundToInt()
                                            // Snaps to the grid; the −/+ buttons of the step still reach every second
                                            when (step) {
                                                is WorkflowStep.Pump -> {
                                                    val len = snapSeconds(raw, SNAP_GRID_SECONDS, 1..600)
                                                    if (len != step.seconds)
                                                        change(hit.stepIndex, step.copy(seconds = len, during = step.during.filter { it.atSec < len }))
                                                }
                                                is WorkflowStep.Wait -> {
                                                    val len = snapSeconds(raw, SNAP_GRID_SECONDS, 1..3_600)
                                                    if (len != step.seconds)
                                                        change(hit.stepIndex, step.copy(seconds = len))
                                                }
                                                else -> Unit
                                            }
                                            change1.consume()
                                        }
                                        DragMode.MoveDuring -> {
                                            val length = step?.pumpLengthSec
                                            val pumpItem = tl.items.firstOrNull { it.stepIndex == checkNotNull(hit).stepIndex && it.kind == ItemKind.PumpBlock }
                                            val index = checkNotNull(hit).duringIndex
                                            val during = step?.duringTargets.orEmpty()
                                            if (length != null && pumpItem != null && index != null && index in during.indices) {
                                                val last = (length - 1).coerceAtLeast(0)
                                                val raw = ((change1.position.x - x(pumpItem.start)) / px).roundToInt()
                                                // Snaps to the grid and to both ends of the block
                                                val at = snapSeconds(raw, SNAP_GRID_SECONDS, 0..last, listOf(0, last))
                                                if (at != during[index].atSec)
                                                    change(hit.stepIndex, step.withDuring(during.toMutableList().also { it[index] = it[index].copy(atSec = at) }))
                                            }
                                            change1.consume()
                                        }
                                        DragMode.Undecided -> {
                                            // Decide by the first clear movement: sideways scrolls the lanes, up/down the page
                                            if (travelled.getDistance() > viewConfiguration.touchSlop)
                                                mode = if (abs(travelled.x) >= abs(travelled.y)) DragMode.Pan else DragMode.Scroll
                                        }
                                        DragMode.Pan -> {
                                            offset = (offset - delta.x / px).coerceIn(0f, maxOf(0f, tl.length - (currentWidthPx - 2 * pad) / px))
                                            change1.consume()
                                        }
                                        DragMode.Reorder -> {
                                            reorder = reorder?.copy(atX = change1.position.x)
                                            change1.consume()
                                        }
                                        DragMode.Scroll, DragMode.Zoom -> Unit
                                    }
                                    return mode != DragMode.Scroll
                                }
                                var active = true
                                while (active) {
                                    val waitPickUp = canReorder && mode == DragMode.Undecided && travelled.getDistance() <= viewConfiguration.touchSlop
                                    val event = if (waitPickUp)
                                        withTimeoutOrNull((deadline - lastTime).coerceAtLeast(1L)) { awaitPointerEvent() }
                                    else
                                        awaitPointerEvent()
                                    if (event == null) {
                                        mode = DragMode.Reorder
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        reorder = Reorder(checkNotNull(hit).stepIndex, down.position.x)
                                    } else
                                        active = onEvent(event)
                                }
                                // A picked-up step lands where the line was shown
                                val moving = reorder
                                if (mode == DragMode.Reorder && moving != null) {
                                    reorder = null
                                    move(moving.step, insertAt(tl.spans, moving.atX))
                                    return@awaitEachGesture
                                }
                                reorder = null
                                // A tap (no movement) selects the step under the finger; on the free
                                // temperature lane above a pump block it adds a target change there
                                if (mode != DragMode.Zoom && mode != DragMode.Scroll && travelled.getDistance() <= viewConfiguration.touchSlop) {
                                    val pumpBelow = if (hit == null) pumpBlockAt(tl.items, down.position) else null
                                    if (pumpBelow != null)
                                        addTargetChange(pumpBelow, down.position.x)
                                    else {
                                        select(hit?.stepIndex)
                                        // A temperature (target step or change while pumping) opens its bar
                                        tempEdit = hit?.takeIf { it.lane == Lane.Temp && (it.kind == ItemKind.DuringMarker || step is WorkflowStep.SetTarget) }
                                            ?.let { TempKey(it.stepIndex, it.duringIndex) }
                                    }
                                }
                            }
                        },
                    ) {
                        val bracketH = BRACKET_ROW.toPx()
                        // Lane backgrounds
                        Lane.entries.forEach { lane ->
                            drawRect(
                                if (lane.ordinal % 2 == 0) colors.surfaceVariant.copy(alpha = 0.35f) else colors.surfaceVariant.copy(alpha = 0.18f),
                                Offset(0f, laneTop(lane)), Size(size.width, laneH),
                            )
                        }
                        drawTimeRuler(
                            steps, timeline.spans, ::x, laneTop(Lane.Pump) + laneH, measurer,
                            colors.outlineVariant, colors.onSurfaceVariant,
                        )
                        clipRect {
                            // Selected pump or balloon: a dashed area with a plus above it shows where a
                            // tap adds a target change
                            timeline.items.firstOrNull { it.stepIndex == selected && it.kind == ItemKind.PumpBlock }?.let { block ->
                                val top = laneTop(Lane.Temp) + laneH * 0.15f
                                val l = x(block.start)
                                val w = (block.end - block.start) * px
                                drawRoundRect(
                                    colors.tertiary.copy(alpha = 0.6f), Offset(l, top), Size(w, laneH * 0.7f), CornerRadius(8.dp.toPx()),
                                    style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
                                )
                                if (block.stepIndex !in timeline.items.filter { it.kind == ItemKind.DuringMarker }.map { it.stepIndex }) {
                                    val iconPx = 14.dp.toPx()
                                    translate(l + 4.dp.toPx(), top + laneH * 0.35f - iconPx / 2) {
                                        painters[VapoIcons.Add]?.let { with(it) { draw(Size(iconPx, iconPx), colorFilter = ColorFilter.tint(colors.tertiary)) } }
                                    }
                                    drawText(measurer, u.symbol, Offset(l + 4.dp.toPx() + iconPx, top + laneH * 0.35f - 8.sp.toPx()), TextStyle(fontSize = 12.sp, color = colors.tertiary))
                                }
                            }
                            timeline.items.forEach { item ->
                                val isSelected = item.stepIndex == selected
                                val (icon, label) = itemLabel(item, steps[item.stepIndex], s, u)

                                /** Draws the item's icon at [at] in [color]; returns the room it took (0 without icon). */
                                fun drawIconAt(at: Offset, sizePx: Float, color: androidx.compose.ui.graphics.Color): Float {
                                    val painter = icon?.let { painters[it] } ?: return 0f
                                    translate(at.x, at.y) { with(painter) { draw(Size(sizePx, sizePx), colorFilter = ColorFilter.tint(color)) } }
                                    return sizePx + 3.dp.toPx()
                                }
                                if (item.kind == ItemKind.Repeat) {
                                    // Bracket over the repeated steps
                                    val l = x(item.start)
                                    val r = x(item.end)
                                    val y = bracketH * 0.65f
                                    val stroke = if (isSelected) 3.dp.toPx() else 1.5.dp.toPx()
                                    val color = if (isSelected) colors.primary else colors.onSurfaceVariant
                                    drawLine(color, Offset(l, bracketH), Offset(l, y), stroke)
                                    drawLine(color, Offset(l, y), Offset(r, y), stroke)
                                    drawLine(color, Offset(r, y), Offset(r, bracketH), stroke)
                                    val shift = drawIconAt(Offset(l + 4.dp.toPx(), 1.dp.toPx()), 12.dp.toPx(), color)
                                    drawText(measurer, label, Offset(l + 4.dp.toPx() + shift, 0f), TextStyle(fontSize = 10.sp, color = color))
                                    return@forEach
                                }
                                val (topLeft, sz) = rectOf(item) ?: return@forEach
                                when (item.kind) {
                                    ItemKind.DuringMarker -> {
                                        // Diamond above the pump block
                                        val cx = topLeft.x + sz.width / 2
                                        val cy = topLeft.y + sz.height / 2
                                        val r = 7.dp.toPx()
                                        val path = Path().apply {
                                            moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close()
                                        }
                                        drawPath(path, if (isSelected) colors.primary else colors.tertiary)
                                        drawText(measurer, label, Offset(cx + r + 2.dp.toPx(), cy - 8.sp.toPx()), TextStyle(fontSize = 11.sp, color = colors.onSurface))
                                    }
                                    else -> {
                                        val (fill, text) = when {
                                            item.kind == ItemKind.PumpBlock -> colors.tertiaryContainer to colors.onTertiaryContainer
                                            item.kind == ItemKind.Flexible -> colors.secondaryContainer to colors.onSecondaryContainer
                                            item.kind == ItemKind.WaitBlock -> colors.surfaceVariant to colors.onSurfaceVariant
                                            else -> colors.primaryContainer to colors.onPrimaryContainer
                                        }
                                        val corner = CornerRadius(8.dp.toPx())
                                        drawRoundRect(fill, topLeft, sz, corner)
                                        // Unknown length: dashed outline
                                        if (item.kind == ItemKind.Flexible)
                                            drawRoundRect(text.copy(alpha = 0.5f), topLeft, sz, corner, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                                        if (isSelected)
                                            drawRoundRect(colors.primary, topLeft, sz, corner, style = Stroke(3.dp.toPx()))
                                        // Handle at the right end of blocks whose length can be dragged
                                        val step = steps[item.stepIndex]
                                        if (item.kind == ItemKind.WaitBlock || (item.kind == ItemKind.PumpBlock && step is WorkflowStep.Pump)) {
                                            // A grip of two lines, easy to see and to hit
                                            listOf(5.dp.toPx(), 9.dp.toPx()).forEach { inset ->
                                                val gx = topLeft.x + sz.width - inset
                                                drawLine(text.copy(alpha = 0.8f), Offset(gx, topLeft.y + sz.height * 0.25f), Offset(gx, topLeft.y + sz.height * 0.75f), 2.dp.toPx(), StrokeCap.Round)
                                            }
                                        }
                                        val iconPx = 16.dp.toPx()
                                        val style = TextStyle(fontSize = 12.sp, color = text)
                                        val inner = sz.width - 8.dp.toPx()
                                        val iconRoom = if (icon != null) iconPx + 3.dp.toPx() else 0f
                                        // A temperature is shortened until it fits: half a number would mislead
                                        val fitted = temperatureLabels(label, u.symbol)?.firstNotNullOfOrNull { option ->
                                            val needed = measurer.measure(option.text, style).size.width + if (option.withIcon) iconRoom else 0f
                                            option.takeIf { needed <= inner }
                                        }
                                        val isTemperature = temperatureLabels(label, u.symbol) != null
                                        val showIcon = fitted?.withIcon ?: (sz.width > iconPx + 8.dp.toPx())
                                        val shift = if (showIcon)
                                            drawIconAt(Offset(topLeft.x + 4.dp.toPx(), topLeft.y + (sz.height - iconPx) / 2), iconPx, text)
                                        else 0f
                                        val shown = if (isTemperature) fitted?.text.orEmpty() else label
                                        val textWidth = (inner - shift).coerceAtLeast(1f).toInt()
                                        if (shown.isNotEmpty()) drawText(
                                            measurer, shown,
                                            Offset(topLeft.x + 4.dp.toPx() + shift, topLeft.y + sz.height / 2 - 8.sp.toPx()),
                                            style,
                                            overflow = TextOverflow.Clip,
                                            maxLines = 1,
                                            size = Size(textWidth.toFloat(), sz.height),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Moving a step: the line where it lands, and a faded copy of its block under the finger
                    reorder?.let { r ->
                        Canvas(Modifier.fillMaxSize()) {
                            val to = insertAt(timeline.spans, r.atX)
                            val lineX = x(timeline.spans.getOrNull(to)?.first ?: timeline.length)
                            drawLine(colors.primary, Offset(lineX, 0f), Offset(lineX, laneTop(Lane.Pump) + laneH), 3.dp.toPx(), StrokeCap.Round)
                            timeline.items.firstOrNull { it.stepIndex == r.step && it.lane != null && it.kind != ItemKind.DuringMarker }?.let { item ->
                                rectOf(item)?.let { (topLeft, sz) ->
                                    drawRoundRect(
                                        colors.primary.copy(alpha = 0.35f),
                                        Offset(r.atX - sz.width / 2, topLeft.y),
                                        sz,
                                        CornerRadius(8.dp.toPx()),
                                    )
                                }
                            }
                        }
                    }

                    // Set the chosen temperature right at its label instead of in the card below
                    val key = tempEdit
                    val editItem = key?.let { k -> timeline.items.firstOrNull { it.lane == Lane.Temp && it.stepIndex == k.step && it.duringIndex == k.during } }
                    val editStep = editItem?.let { steps.getOrNull(it.stepIndex) }
                    val editIndex = editItem?.duringIndex
                    val editCelsius = when {
                        editStep == null -> null
                        editIndex != null -> editStep.duringTargets.getOrNull(editIndex)?.celsius
                        editStep is WorkflowStep.SetTarget -> editStep.celsius
                        else -> null
                    }
                    if (editItem != null && editStep != null && editCelsius != null) {
                        // Never wider than the lanes
                        val barW = with(density) { TEMP_BAR_WIDTH.toPx() }.coerceAtMost(widthPx.toFloat())
                        val center = rectOf(editItem)?.let { (pos, size) -> pos.x + size.width / 2 } ?: x(editItem.start)
                        val left = (center - barW / 2).coerceIn(0f, (widthPx - barW).coerceAtLeast(0f))
                        val top = with(density) { (BRACKET_ROW + (LANE_HEIGHT - TEMP_BAR_HEIGHT) / 2).toPx() }
                        TempEditBar(
                            celsius = editCelsius,
                            maxTemp = maxTemp,
                            onChange = { c ->
                                change(
                                    editItem.stepIndex,
                                    if (editIndex != null)
                                        editStep.withDuring(editStep.duringTargets.toMutableList().also { it[editIndex] = it[editIndex].copy(celsius = c) })
                                    else
                                        (editStep as WorkflowStep.SetTarget).copy(celsius = c),
                                )
                            },
                            // Only a change while pumping can be removed here (a step is deleted in its card)
                            onDelete = editIndex?.let { d ->
                                {
                                    change(editItem.stepIndex, editStep.withDuring(editStep.duringTargets.filterIndexed { j, _ -> j != d }))
                                    tempEdit = null
                                }
                            },
                            onClose = { tempEdit = null },
                            modifier = Modifier.offset { IntOffset(left.roundToInt(), top.roundToInt()) }.width(with(density) { barW.toDp() }),
                        )
                    }
                }
            }
        }
        CollapsibleHint(s.sequencerHint)
    }
}

/** One way to write the label of a temperature block. */
internal data class BlockLabel(val text: String, val withIcon: Boolean)

/**
 * The ways to write a temperature [label] on a block, longest first: in full, with a bare degree
 * sign instead of the [unitSymbol], and that without the icon. Null if [label] is no temperature.
 */
internal fun temperatureLabels(label: String, unitSymbol: String): List<BlockLabel>?
{
    if (!label.endsWith(unitSymbol))
        return null
    val short = label.removeSuffix(unitSymbol).trimEnd { it == ' ' || it == ' ' || it == ' ' } + "°"
    return listOf(BlockLabel(label, withIcon = true), BlockLabel(short, withIcon = true), BlockLabel(short, withIcon = false))
}

/** Icons used in the item labels on the lanes (their painters are created once per composition). */
private val LABEL_ICONS = listOf(
    VapoIcons.HourglassEmpty, VapoIcons.LocalFireDepartment, VapoIcons.PowerSettingsNew, VapoIcons.Pause,
    VapoIcons.Balloon, VapoIcons.ChatBubble, VapoIcons.BackHand, VapoIcons.Repeat, VapoIcons.Add,
)

/** Short label of an item on its lane: an icon (one of [LABEL_ICONS], or none) and a text. */
private fun itemLabel(item: TimelineItem, step: WorkflowStep, s: Strings, u: TempUnit): Pair<ImageVector?, String> = when (step) {
    // The hourglass marks "wait until reached"
    is WorkflowStep.SetTarget -> (if (step.waitUntilReached) VapoIcons.HourglassEmpty else null) to s.degrees(step.celsius, u)
    is WorkflowStep.Heater -> (if (step.on) VapoIcons.LocalFireDepartment else VapoIcons.PowerSettingsNew) to ""
    is WorkflowStep.SetHeatMode -> when (step.mode) {
        HeatMode.Off -> VapoIcons.PowerSettingsNew to ""
        HeatMode.Normal -> null to s.modeNormal
        HeatMode.Boost -> null to s.modeBoost
        HeatMode.SuperBoost -> null to s.modeSuperBoostShort
    }
    is WorkflowStep.Wait -> VapoIcons.Pause to "${step.seconds} s"
    is WorkflowStep.Pump -> null to (item.duringIndex?.let { s.degrees(step.during[it].celsius, u) } ?: "${step.seconds} s")
    is WorkflowStep.FillBalloon -> item.duringIndex?.let { null to s.degrees(step.during[it].celsius, u) } ?: (VapoIcons.Balloon to step.name)
    is WorkflowStep.Notify -> VapoIcons.ChatBubble to step.text
    is WorkflowStep.WaitForTap -> VapoIcons.BackHand to s.continueLabel
    is WorkflowStep.Repeat -> VapoIcons.Repeat to "+${step.times}×"
    is WorkflowStep.Unknown -> null to "?"
}

/**
 * Small bar to set a temperature right where it sits on the lanes: a compact [StepperGroup] with
 * ±5 and ±1 in the display unit (40 °C up to [maxTemp]), remove ([onDelete], only for changes
 * while pumping) and done.
 */
@Composable
private fun TempEditBar(
    celsius: Double,
    maxTemp: Int,
    onChange: (Double) -> Unit,
    onDelete: (() -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val u = LocalTempUnit.current
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val value = u.whole(celsius)
    val range = u.wholeRange(40.0..maxTemp.toDouble())

    /** One round, compact icon button of the bar. */
    @Composable
    fun BarIcon(icon: ImageVector, description: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) =
        Box(
            Modifier.size(TEMP_BAR_ICON_WIDTH, TEMP_BAR_HEIGHT).clip(CircleShape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { VIcon(icon, description, size = 20.dp, tint = color) }

    Surface(
        modifier.height(TEMP_BAR_HEIGHT),
        shape = RoundedCornerShape(50),
        color = colors.surfaceContainerHighest,
        border = BorderStroke(1.dp, colors.primary),
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(horizontal = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            // The bar has a fixed height on the lanes, so its text grows with the font only so far
            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(TEMP_BAR_MAX_FONT_SCALE))) {
                StepperGroup(
                    value,
                    { onChange(u.toC(it.toDouble())) },
                    range,
                    u.symbol,
                    Modifier.weight(1f),
                    bigStep = 5,
                    compact = true,
                )
            }
            if (onDelete != null)
                BarIcon(VapoIcons.Delete, strings.delete, colors.error, onDelete)
            BarIcon(VapoIcons.Check, strings.close, colors.primary, onClose)
        }
    }
}

/**
 * Time ruler below the lanes, starting at [top]. Inside the steps of known length (pump, balloon,
 * wait) one unit is one second: a short faint tick every second (when the zoom leaves room), a
 * longer tick with the time every 5 s and at the end of each such step. Steps of unknown length
 * (heat up, wait for tap) get no ticks; after one the times start with "≥". Start and end are
 * always labeled; labels that would overlap are left out.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTimeRuler(
    steps: List<WorkflowStep>,
    spans: List<Pair<Float, Float>>,
    x: (Float) -> Float,
    top: Float,
    measurer: androidx.compose.ui.text.TextMeasurer,
    line: androidx.compose.ui.graphics.Color,
    text: androidx.compose.ui.graphics.Color,
) {
    val style = TextStyle(fontSize = 10.sp, color = text)
    val minor = 3.dp.toPx()
    val major = 6.dp.toPx()
    val stroke = 1.dp.toPx()
    val gap = 4.dp.toPx()
    val perSecond = x(1f) - x(0f)
    drawLine(line, Offset(0f, top + stroke), Offset(size.width, top + stroke), stroke)

    val labels = mutableListOf<RulerLabel>()
    var fixedMs = 0L
    var unknown = false
    steps.forEachIndexed { i, step ->
        val ms = step.rulerMs()
        if (step.hasUnknownLength())
            unknown = true
        val span = spans.getOrNull(i) ?: return@forEachIndexed
        if (ms <= 0)
            return@forEachIndexed
        val prefix = if (unknown) "≥" else ""
        val startSec = fixedMs / 1_000f
        // Ticks at the whole seconds of the running fixed time inside this step
        var sec = kotlin.math.floor(startSec).toInt() + 1
        while (sec < (fixedMs + ms) / 1_000f) {
            val atX = x(span.first + (sec - startSec))
            if (sec % 5 == 0) {
                drawLine(line, Offset(atX, top), Offset(atX, top + major), stroke)
                labels += RulerLabel(atX, prefix + formatDuration(sec))
            } else if (perSecond >= 4.dp.toPx()) {
                drawLine(line.copy(alpha = line.alpha * 0.5f), Offset(atX, top), Offset(atX, top + minor), stroke)
            }
            sec++
        }
        fixedMs += ms
        // End of the step
        val endX = x(span.second)
        drawLine(line, Offset(endX, top), Offset(endX, top + major), stroke)
        labels += RulerLabel(endX, prefix + formatDuration(((fixedMs + 500) / 1_000).toInt()))
    }

    drawRulerLabels(labels, x(0f), top + major, gap, measurer, style)
}


/** A label candidate of the time ruler: where it belongs and its text. */
private class RulerLabel(val atX: Float, val text: String)

/** The fixed length of [this] step on the ruler in ms; 0 for steps without one. */
private fun WorkflowStep.rulerMs(): Long = when (this) {
    is WorkflowStep.Pump -> seconds * 1_000L
    is WorkflowStep.Wait -> seconds * 1_000L
    is WorkflowStep.FillBalloon -> ms
    else -> 0L
}

/** True for steps of unknown length (heat up, wait for tap): the times after them start with "≥". */
private fun WorkflowStep.hasUnknownLength(): Boolean =
    (this is WorkflowStep.SetTarget && waitUntilReached) || this is WorkflowStep.WaitForTap

/**
 * Draws the ruler [labels] at [labelTop]: "0:00" at [zeroX] and the last label always, the others
 * only where they keep [gap] to their neighbours. Removes the last label from [labels].
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRulerLabels(
    labels: MutableList<RulerLabel>,
    zeroX: Float,
    labelTop: Float,
    gap: Float,
    measurer: androidx.compose.ui.text.TextMeasurer,
    style: TextStyle,
) {
    // Start and end first, the others only where they do not overlap
    val start = measurer.measure(formatDuration(0), style)
    drawText(start, topLeft = Offset(zeroX.coerceAtLeast(0f), labelTop))
    val leftEdge = zeroX.coerceAtLeast(0f) + start.size.width
    val endLabel = labels.lastOrNull()
    var rightEdge = size.width
    if (endLabel != null) {
        val layout = measurer.measure(endLabel.text, style)
        val left = (endLabel.atX - layout.size.width / 2f).coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
        drawText(layout, topLeft = Offset(left, labelTop))
        rightEdge = left
        labels.removeAt(labels.lastIndex)
    }
    var lastEnd = leftEdge
    labels.forEach { label ->
        val layout = measurer.measure(label.text, style)
        val left = label.atX - layout.size.width / 2f
        if (left > lastEnd + gap && left + layout.size.width < rightEdge - gap) {
            drawText(layout, topLeft = Offset(left, labelTop))
            lastEnd = left + layout.size.width
        }
    }
}
