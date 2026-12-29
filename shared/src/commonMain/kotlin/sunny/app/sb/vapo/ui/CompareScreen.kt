package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import sunny.app.sb.vapo.history.CompareAlign
import androidx.compose.ui.graphics.toArgb
import sunny.app.sb.vapo.i18n.isoWeekOf
import sunny.app.sb.vapo.i18n.monthName
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.ui.theme.tone
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.history.compareShades
import sunny.app.sb.vapo.history.compareGroupOf
import sunny.app.sb.vapo.history.CompareGroup
import sunny.app.sb.vapo.history.CompareColors
import sunny.app.sb.vapo.history.MAX_COMPARED
import sunny.app.sb.vapo.history.MIN_AGE_ALPHA
import sunny.app.sb.vapo.history.MIN_AGE_ALPHA_LIGHT
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.history.alignOffset
import sunny.app.sb.vapo.history.compareHue
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.formatDateTime
import sunny.app.sb.vapo.util.formatDuration
import sunny.app.sb.vapo.util.formatDurationShort

/** Title of a color group in the legend: the day, the week ("KW 45 · 3. Nov.") or the month. */
@Composable
private fun groupLabel(first: sunny.app.sb.vapo.history.DayKey, group: CompareGroup, language: String): String {
    val s = strings
    val month = monthName(first.month, language, short = group != CompareGroup.Month)
    return when (group) {
        CompareGroup.Day -> s.dayMonth(first.day, month) + " " + first.year
        CompareGroup.Week -> s.weekLabel(isoWeekOf(first.epoch()), s.dayMonth(first.day, month), "").removeSuffix(" – ")
        CompareGroup.Month -> month + " " + first.year
    }
}

/** The curves of the comparison that can be switched off. */
private enum class CompareCurve { Current, Target, Pump }

/** Height of the comparison chart, and in landscape, where it has less room. */
private val CHART_HEIGHT = 300.dp
private val WIDE_CHART_HEIGHT = 220.dp

/** The color a session is drawn in. */
@Composable
private fun ColorDot(color: Color) = Box(Modifier.size(14.dp).clip(CircleShape).background(color))

/** Smallest visible time window when zooming in (seconds). */
private const val MIN_VIEW_SEC = 30f

/** Perceived lightness (see `Color.tone`) of the lines on a light background: about 5:1 against it for every hue. */
internal const val LIGHT_LINE_TONE = 0.42f

/** [color] dark enough to be seen as a line on a [light] background; one that is dark enough already stays. */
internal fun lineColor(color: Color, light: Boolean): Color {
    val dark = color.tone(LIGHT_LINE_TONE)
    return if (light && dark.luminance() < color.luminance()) dark else color
}

/** What the page has read: the [curves], newest first, how many sessions could not be read, and the ids of those with a curve of the first part only. */
private class Compared(val curves: List<PreparedCurve>, val unreadable: Int, val partial: Set<String>)

/** Reads the sessions [ids]. One without a curve is left out; it only counts as unreadable when it should have one. */
private suspend fun SessionRepository.compared(ids: List<String>): Compared {
    var unreadable = 0
    val curves = ids.mapNotNull { id ->
        val session = getOrNull(id)
        if (session == null && summaries.value.any { it.id == id && it.hasCurve })
            unreadable++
        session?.let { PreparedCurve(it) }
    }
    val partial = summaries.value.filter { it.curveUntil != null }.map { it.id }.toSet()
    return Compared(curves.sortedByDescending { it.session.startedAt }, unreadable, partial)
}

/** One session in the comparison with how it is drawn. */
private class CompareItem(
    val curve: PreparedCurve,
    /** Seconds of the session that lie at 0:00. */
    val offset: Int,
    val color: Color,
    /** Opacity by age (newest opaque, oldest faint). */
    val ageAlpha: Float,
    val highlighted: Boolean,
) {
    val session: Session get() = curve.session
}

/**
 * Several sessions on one time axis: current temperature, target and pump phases of each, aligned
 * at a chosen moment (heater on, session start, first workflow). Older sessions are fainter; tapping
 * sessions in the legend highlights them (the others step back). Shows at most [MAX_COMPARED] of the [ids].
 */
@Composable
fun CompareScreen(
    ids: List<String>,
    repo: SessionRepository,
    opts: HistorySettings,
    onUpdate: ((HistorySettings) -> HistorySettings) -> Unit,
    onBack: () -> Unit,
) {
    val s = strings
    val u = LocalTempUnit.current
    val language = if (s === De) "de" else "en"
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    var compared by remember { mutableStateOf<Compared?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(ids, attempt) { compared = repo.compared(ids.take(MAX_COMPARED)) }
    var align by rememberSaveable { mutableStateOf(CompareAlign.HeaterOn) }
    var showCurrent by rememberSaveable { mutableStateOf(true) }
    var showTarget by rememberSaveable { mutableStateOf(true) }
    var showPump by rememberSaveable { mutableStateOf(true) }
    @Suppress("DoubleMutabilityForCollection") // ArrayList because rememberSaveable stores it; replaced, never mutated
    var highlighted by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var pickingColor by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = Spacing.screenEdge, end = Spacing.screenEdge, bottom = Spacing.screenEdge),
        verticalArrangement = Arrangement.spacedBy(Spacing.betweenCards),
    ) {
        VapoTopBar(s.compareTitle, Modifier.bleed(Spacing.screenEdge), onBack = onBack)
        val read = compared
        if (read == null) {
            Text(s.compareLoading, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        if (read.unreadable > 0)
            ReadFailedCard(s.sessionsUnreadable(read.unreadable), onRetry = { attempt++ })
        if (read.curves.isEmpty()) {
            if (read.unreadable == 0)
                Text(s.compareNone, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }

        val single = lineColor(parseHexColor(opts.compareColor), light)
        // Zooming and dragging draw again in every frame, so nothing is worked out per frame that does not change
        val items = remember(read, align, highlighted, light, opts.compareColors, opts.compareGroup, opts.compareColor) {
            val oldest = if (light) MIN_AGE_ALPHA_LIGHT else MIN_AGE_ALPHA
            val shades = compareShades(read.curves.map { it.session.startedAt }, opts.compareColors, opts.compareGroup, oldest)
            read.curves.mapIndexed { i, curve ->
                val (slot, alpha) = shades[i]
                CompareItem(
                    curve = curve,
                    offset = curve.session.alignOffset(align),
                    color = if (opts.compareColors == CompareColors.Single) single
                    else lineColor(Color.hsv(compareHue(slot), 0.55f, 0.95f), light),
                    ageAlpha = alpha,
                    highlighted = curve.session.id in highlighted,
                )
            }
        }

        // The chart first, with how its lines are drawn
        VapoCard {
            val chartHeight = if (isWideLayout()) WIDE_CHART_HEIGHT else CHART_HEIGHT
            CappedFontScale(CHART_MAX_FONT_SCALE) {
                CompareChart(items, u, showCurrent, showTarget, showPump, Modifier.fillMaxWidth().height(chartHeight))
            }
            val ink = MaterialTheme.colorScheme.onSurfaceVariant
            ChartLegend(
                listOfNotNull(
                    LegendItem(s.legendCurrent, ink).takeIf { showCurrent },
                    LegendItem(s.legendTarget, ink, LegendMark.Dashed).takeIf { showTarget },
                    LegendItem(s.legendPump, ink, LegendMark.Bar).takeIf { showPump },
                ),
            )
        }

        // The sessions: color, start, device, length; a tap highlights
        val groups: List<Pair<CompareGroup?, List<CompareItem>>> =
            if (opts.compareColors == CompareColors.Grouped)
                // The items are sorted by start, so each day, week or month forms one run
                items.groupBy { compareGroupOf(it.session.startedAt, opts.compareGroup) }
                    .map { (_, list) -> opts.compareGroup to list }
            else
                listOf(null to items)
        groups.forEach { (group, list) ->
            Column {
                if (group != null)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        ColorDot(list.first().color)
                        SectionLabel(groupLabel(compareGroupOf(list.first().session.startedAt, group), group, language), Modifier.padding(top = 6.dp))
                    }
                ListGroup {
                    list.forEach { item ->
                        val sn = item.session
                        val on = item.highlighted
                        entry(onClick = { highlighted = ArrayList(if (on) highlighted - sn.id else highlighted + sn.id) }) {
                            ColorDot(item.color.copy(alpha = item.ageAlpha))
                            Column(Modifier.weight(1f)) {
                                Text(formatDateTime(sn.startedAt, language), style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                                Text(sn.label + " · " + formatDurationShort(sn.durationSec), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (sn.id in read.partial)
                                    Text(s.curveOfFirstPart(formatDuration(sn.durationSec)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (on)
                                VIcon(VapoIcons.Check, s.highlighted)
                        }
                    }
                }
            }
        }
        if (highlighted.isNotEmpty())
            TextButton(onClick = { highlighted = arrayListOf() }) { Text(s.clearHighlight) }

        // The controls below the result
        VapoCard(title = s.compareDisplay) {
            GroupLabel(s.compareAlignLabel)
            ChoiceGroup(
                listOf(
                    CompareAlign.HeaterOn to s.alignHeater,
                    CompareAlign.Start to s.alignStart,
                    CompareAlign.FirstWorkflow to s.alignWorkflow,
                ),
                align,
                { align = it },
            )
            GroupLabel(s.compareCurves, Modifier.padding(top = Spacing.s))
            FilterChipRow(
                listOf(CompareCurve.Current to s.showCurrent, CompareCurve.Target to s.showTarget, CompareCurve.Pump to s.showPump),
                setOfNotNull(
                    CompareCurve.Current.takeIf { showCurrent },
                    CompareCurve.Target.takeIf { showTarget },
                    CompareCurve.Pump.takeIf { showPump },
                ),
                { curve ->
                    when (curve) {
                        CompareCurve.Current -> showCurrent = !showCurrent
                        CompareCurve.Target -> showTarget = !showTarget
                        CompareCurve.Pump -> showPump = !showPump
                    }
                },
            )
            // Coloring: own colors, one color, or one color per day / week / month
            GroupLabel(s.compareColorsLabel, Modifier.padding(top = Spacing.s))
            ChoiceGroup(
                listOf(
                    CompareColors.Distinct to s.colorsDistinct,
                    CompareColors.Single to s.colorsSingle,
                    CompareColors.Grouped to s.colorsGrouped,
                ),
                opts.compareColors,
                { mode -> onUpdate { it.copy(compareColors = mode) } },
            )
            if (opts.compareColors == CompareColors.Single) {
                TextButton(onClick = { pickingColor = true }, contentPadding = PaddingValues(end = Spacing.m)) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(single))
                    Text(s.chooseColor, Modifier.padding(start = Spacing.m))
                }
            }
            if (opts.compareColors == CompareColors.Grouped) {
                ChoiceGroup(
                    listOf(CompareGroup.Day to s.groupDays, CompareGroup.Week to s.groupWeeks, CompareGroup.Month to s.groupMonths),
                    opts.compareGroup,
                    { g -> onUpdate { it.copy(compareGroup = g) } },
                )
            }
        }
        CollapsibleHint(s.compareHint)
    }
    if (pickingColor) {
        ColorPickerDialog(
            initial = parseHexColor(opts.compareColor).toArgb(),
            onPick = { argb ->
                onUpdate { it.copy(compareColor = argbToHex(argb)) }
                pickingColor = false
            },
            onDismiss = { pickingColor = false },
        )
    }
}

/**
 * The comparison chart: temperature grid with labels, one line per session (current solid, target
 * dashed), pump phases as thin lanes below. Highlighted sessions are drawn last and strong, the
 * others step back while something is highlighted.
 */
@Composable
private fun CompareChart(
    items: List<CompareItem>,
    unit: TempUnit,
    showCurrent: Boolean,
    showTarget: Boolean,
    showPump: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colors.onSurfaceVariant, fontSize = 10.sp)
    val anyHighlighted = items.any { it.highlighted }

    // Time span after the alignment
    val length = remember(items) { items.maxOfOrNull { it.curve.end - it.offset }?.coerceAtLeast(60) ?: 60 }

    // Visible window in seconds: pinch zooms around the fingers, dragging moves, a double tap shows all.
    // A new length (other alignment or sessions) starts with everything again. Read only while drawing.
    var viewFrom by remember(length) { mutableFloatStateOf(0f) }
    var viewSpan by remember(length) { mutableFloatStateOf(length.toFloat()) }
    val minSpan = minOf(MIN_VIEW_SEC, length.toFloat())
    val step = if (unit == TempUnit.Fahrenheit) 20.0 else 10.0
    val curves = remember(items) { items.map { it.curve to it.offset } }

    val density = androidx.compose.ui.platform.LocalDensity.current
    val plotLeft = with(density) { 34.dp.toPx() }
    val plotRightPad = with(density) { 4.dp.toPx() }
    Canvas(
        modifier
            .pointerInput(length) {
                detectChartGestures(canPan = { viewSpan < length }) { centroid, pan, zoom ->
                    val width = (size.width - plotLeft - plotRightPad).coerceAtLeast(1f)
                    // Keep the time under the fingers in place while zooming, then move by the drag
                    val share = ((centroid.x - plotLeft) / width).coerceIn(0f, 1f)
                    val anchor = viewFrom + share * viewSpan
                    val span = (viewSpan / zoom).coerceIn(minSpan, length.toFloat())
                    val from = anchor - share * span - pan.x / width * span
                    viewSpan = span
                    viewFrom = from.coerceIn(0f, length - span)
                }
            }
            .pointerInput(length) {
                detectTapGestures(onDoubleTap = {
                    viewFrom = 0f
                    viewSpan = length.toFloat()
                })
            },
    ) {
        // Temperature range of what is visible, so zooming in also spreads the curves vertically
        val visible = visibleSpan(curves, viewFrom, viewFrom + viewSpan, showCurrent, showTarget)
        val low = unit.fromC(visible?.start?.toDouble() ?: 150.0).let { floor((it - step / 2) / step) * step }
        val high = unit.fromC(visible?.endInclusive?.toDouble() ?: 230.0).let { ceil((it + step / 2) / step) * step }
        val left = plotLeft
        val right = size.width - plotRightPad
        val top = 4.dp.toPx()
        // Pump lanes under the plot: one thin lane per session, together at most 40 dp
        val laneHeight = if (showPump) minOf(4.dp.toPx(), 40.dp.toPx() / items.size) else 0f
        val lanesTop = size.height - 16.dp.toPx() - laneHeight * items.size
        val bottom = lanesTop - if (showPump) 4.dp.toPx() else 0f
        // Reading the view once per frame, not per point
        val from = viewFrom
        val span = viewSpan
        fun x(t: Float) = left + (t - from) / span * (right - left)
        fun y(c: Float) = bottom - ((unit.fromC(c.toDouble()) - low) / (high - low)).toFloat() * (bottom - top)
        // One pair of points per line width: more would only be drawn over each other
        val maxPoints = ((right - left) / 1.dp.toPx()).toInt().coerceAtLeast(2)

        // Grid with temperature labels
        val gridStep = generateSequence(step) { it * 2 }.first { (high - low) / it <= 5 }
        var g = ceil(low / gridStep) * gridStep
        while (g <= high) {
            val gy = bottom - ((g - low) / (high - low)).toFloat() * (bottom - top)
            drawLine(colors.outlineVariant, Offset(left, gy), Offset(right, gy), strokeWidth = 1f)
            drawText(measurer, g.roundToInt().toString() + "°", Offset(0f, gy - 7.sp.toPx()), labelStyle)
            g += gridStep
        }

        /** Opacity while drawing: highlighted ones strong, the rest by age (and fainter beside a highlight). */
        fun alphaOf(item: CompareItem) = when {
            item.highlighted -> 1f
            anyHighlighted -> item.ageAlpha * 0.2f
            else -> item.ageAlpha
        }

        // Curves and lanes only inside the plot (zoomed parts lie outside)
        clipRect(left = left, top = 0f, right = right, bottom = size.height) {
            // Highlighted sessions last, so they lie on top
            items.sortedBy { it.highlighted }.forEach { item ->
                val color = item.color.copy(alpha = alphaOf(item))
                val width = if (item.highlighted) 3.5.dp.toPx() else 2.dp.toPx()
                val start = item.offset + from
                val end = item.offset + span + from

                if (showTarget && start <= item.curve.end) {
                    val target = item.curve.target
                    val path = Path()
                    var value = target.valueAt(start)?.also { path.moveTo(x(from), y(it)) }
                    target.window(start, end).forEach { i ->
                        if (target.times[i] <= start)
                            return@forEach
                        val px = x((target.times[i] - item.offset).toFloat())
                        // Steps: horizontal to the change, then vertical
                        value?.let { path.lineTo(px, y(it)) } ?: path.moveTo(px, y(target.values[i]))
                        path.lineTo(px, y(target.values[i]))
                        value = target.values[i]
                    }
                    value?.let { path.lineTo(x((item.curve.end - item.offset).toFloat().coerceAtMost(from + span)), y(it)) }
                    drawPath(path, color, style = Stroke(width * 0.7f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))
                }
                if (showCurrent) {
                    item.curve.current.forEach { line ->
                        val points = line.window(start, end)
                        if (points.isEmpty())
                            return@forEach
                        val path = Path()
                        line.forEachPoint(points, maxPoints) { i ->
                            val px = x((line.times[i] - item.offset).toFloat())
                            if (path.isEmpty) path.moveTo(px, y(line.values[i])) else path.lineTo(px, y(line.values[i]))
                        }
                        drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }

            // Pump lanes in the session's color, in legend order
            if (showPump) {
                items.forEachIndexed { i, item ->
                    val laneY = lanesTop + i * laneHeight
                    val color = item.color.copy(alpha = alphaOf(item))
                    item.curve.pump.forEach { phase ->
                        val pumpFrom = x((phase.first - item.offset).toFloat()).coerceAtLeast(left)
                        val pumpTo = x((phase.last - item.offset).toFloat()).coerceAtMost(right)
                        if (pumpTo >= left && pumpFrom <= right)
                            drawRect(color, Offset(pumpFrom, laneY), Size((pumpTo - pumpFrom).coerceAtLeast(1f), laneHeight * 0.8f))
                    }
                }
            }
        }

        // Time labels of the visible window: start, middle and end (m:ss)
        val axisY = size.height - 14.dp.toPx()
        drawText(measurer, formatDuration(viewFrom.toInt()), Offset(left, axisY), labelStyle)
        val mid = measurer.measure(formatDuration((viewFrom + viewSpan / 2).toInt()), labelStyle)
        drawText(mid, topLeft = Offset((left + right) / 2 - mid.size.width / 2, axisY))
        val end = measurer.measure(formatDuration((viewFrom + viewSpan).toInt()), labelStyle)
        drawText(end, topLeft = Offset(right - end.size.width, axisY))
    }
}
