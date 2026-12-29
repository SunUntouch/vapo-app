package sunny.app.sb.vapo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.SessionMarker
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.settings.HistorySettings

/** Width of a smoothed target change, in seconds. */
private const val TARGET_RAMP_SEC = 20

/** Samples on each side of the moving average of the smoothed current temperature. */
private const val SMOOTH_RADIUS = 2

/**
 * Temperature course as a line chart, drawn with Canvas (no chart library). What it shows follows
 * [options] (⚙ on the history page):
 *
 * - **current temperature** as a solid line (missing for the Venty, which never reports it),
 *   optionally smoothed (moving average, rounded corners),
 * - **target** as a dashed line, as hard steps or soft S-curves,
 * - **pump phases** as light bands, **heater on** as a thin bar along the bottom,
 * - **workflow steps** as vertical lines with their number (the list below the chart names them).
 *
 * Shows the samples between [fromSec] and [toSec] (seconds since the session start). The y axis
 * follows the shown values with some room and round steps; the x axis is labeled by [xLabel]. The room for the labels
 * is fixed, so they follow a large system font only in part ([CHART_MAX_FONT_SCALE]).
 */
@Composable
fun TempChart(
    samples: List<Sample>,
    markers: List<SessionMarker>,
    fromSec: Int,
    toSec: Int,
    unit: TempUnit,
    xLabel: (sec: Int) -> String,
    modifier: Modifier = Modifier.fillMaxWidth().height(180.dp),
    options: HistorySettings = HistorySettings(),
) = CappedFontScale(CHART_MAX_FONT_SCALE) {
    val colors = MaterialTheme.colorScheme
    // Pump and heater in their status roles, as in the ring and the state sentence
    val pumpColor = VapoTheme.status.air.color
    val heaterColor = VapoTheme.status.heat.color
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colors.onSurfaceVariant, fontSize = 10.sp)

    // Samples in the window, plus the one before it, so lines start at the left edge
    val inWindow = samples.filter { it.t in fromSec..toSec }
    val before = samples.lastOrNull { it.t < fromSec }
    val shown = listOfNotNull(before) + inWindow
    val values = shown.flatMap {
        listOfNotNull(it.current?.takeIf { options.showCurrent }, it.target?.takeIf { options.showTarget })
    }.map { unit.fromC(it) }
    val step = if (unit == TempUnit.Fahrenheit) 20.0 else 10.0
    val low = (values.minOrNull() ?: unit.fromC(150.0)).let { floor((it - step / 2) / step) * step }
    val high = (values.maxOrNull() ?: unit.fromC(230.0)).let { ceil((it + step / 2) / step) * step }
    val span = (toSec - fromSec).coerceAtLeast(1)

    Canvas(modifier) {
        val left = 34.dp.toPx()
        val bottom = size.height - 16.dp.toPx()
        val top = 4.dp.toPx()
        val right = size.width - 4.dp.toPx()
        fun x(t: Number) = left + ((t.toFloat() - fromSec) / span).coerceIn(0f, 1f) * (right - left)
        fun y(c: Double) = bottom - ((unit.fromC(c) - low) / (high - low)).toFloat() * (bottom - top)

        // Grid with temperature labels (2 to 6 lines)
        val gridStep = generateSequence(step) { it * 2 }.first { (high - low) / it <= 5 }
        var g = ceil(low / gridStep) * gridStep
        while (g <= high) {
            val gy = bottom - ((g - low) / (high - low)).toFloat() * (bottom - top)
            drawLine(colors.outlineVariant, Offset(left, gy), Offset(right, gy), strokeWidth = 1f)
            drawText(measurer, g.roundToInt().toString() + "°", Offset(0f, gy - 7.sp.toPx()), labelStyle)
            g += gridStep
        }

        // Pump bands and heater bar
        shown.zipWithNext().forEach { (a, b) ->
            val x0 = x(a.t)
            val x1 = x(b.t)
            if (a.pump && options.showPump)
                drawRect(pumpColor.copy(alpha = 0.22f), Offset(x0, top), Size(x1 - x0, bottom - top))
            if (a.heater && options.showHeater)
                drawRect(heaterColor.copy(alpha = 0.55f), Offset(x0, bottom - 3.dp.toPx()), Size(x1 - x0, 3.dp.toPx()))
        }

        // Target: hard steps or soft S-curves between the levels
        if (options.showTarget) {
            val changes = targetChanges(shown)
            if (changes.isNotEmpty()) {
                val path = Path()
                path.moveTo(x(changes.first().first), y(changes.first().second))
                changes.zipWithNext().forEachIndexed { i, (prev, change) ->
                    val (t, value) = change
                    if (options.smoothTarget) {
                        // Half ramp on each side of the change, never wider than half the gap to a neighbor
                        val next = changes.getOrNull(i + 2)?.first ?: (toSec + TARGET_RAMP_SEC)
                        val half = min(TARGET_RAMP_SEC / 2f, min(t - prev.first, next - t) / 2f)
                        path.lineTo(x(t - half), y(prev.second))
                        path.cubicTo(x(t), y(prev.second), x(t), y(value), x(t + half), y(value))
                    } else {
                        path.lineTo(x(t), y(prev.second))
                        path.lineTo(x(t), y(value))
                    }
                }
                path.lineTo(x(toSec), y(changes.last().second))
                drawPath(path, colors.secondary, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
            }
        }

        // Current temperature: solid line, optionally smoothed (gaps where it is unknown)
        if (options.showCurrent) {
            val path = Path()
            currentRuns(shown).forEach { run ->
                val points = (if (options.smoothCurrent) movingAverage(run) else run).map { (t, c) -> Offset(x(t), y(c)) }
                path.moveTo(points.first().x, points.first().y)
                if (options.smoothCurrent && points.size > 2) {
                    // Through the middles, with the samples as control points: rounded corners
                    for (i in 1 until points.size - 1) {
                        val mid = Offset((points[i].x + points[i + 1].x) / 2, (points[i].y + points[i + 1].y) / 2)
                        path.quadraticTo(points[i].x, points[i].y, mid.x, mid.y)
                    }
                    path.lineTo(points.last().x, points.last().y)
                } else {
                    points.drop(1).forEach { path.lineTo(it.x, it.y) }
                }
            }
            drawPath(path, colors.primary, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }

        // Workflow step markers with their number
        if (options.showMarkers) {
            markers.forEachIndexed { i, m ->
                if (m.t !in fromSec..toSec)
                    return@forEachIndexed
                val mx = x(m.t)
                drawLine(colors.onSurfaceVariant.copy(alpha = 0.5f), Offset(mx, top), Offset(mx, bottom), strokeWidth = 1.5f)
                drawText(measurer, "${i + 1}", Offset(mx + 2.dp.toPx(), top), labelStyle)
            }
        }

        // Time labels at both ends
        drawText(measurer, xLabel(fromSec), Offset(left, bottom + 2.dp.toPx()), labelStyle)
        val end = measurer.measure(xLabel(toSec), labelStyle)
        drawText(end, topLeft = Offset(right - end.size.width, bottom + 2.dp.toPx()))
    }
}

/** The first target and every change of it, as (seconds, °C). */
internal fun targetChanges(samples: List<Sample>): List<Pair<Int, Double>> {
    val out = mutableListOf<Pair<Int, Double>>()
    samples.forEach { s ->
        val tgt = s.target ?: return@forEach
        if (out.lastOrNull()?.second != tgt)
            out += s.t to tgt
    }
    return out
}

/** Stretches of known current temperature, as (seconds, °C); an unknown value splits them. */
internal fun currentRuns(samples: List<Sample>): List<List<Pair<Int, Double>>> {
    val runs = mutableListOf<MutableList<Pair<Int, Double>>>()
    @Suppress("DoubleMutabilityForCollection") // local builder, returned as read-only lists
    var run: MutableList<Pair<Int, Double>>? = null
    samples.forEach { s ->
        val c = s.current
        if (c == null) {
            run = null
        } else {
            val r = run ?: mutableListOf<Pair<Int, Double>>().also { runs += it; run = it }
            r += s.t to c
        }
    }
    return runs
}

/** Moving average over [SMOOTH_RADIUS] samples on each side; ends keep their real values. */
internal fun movingAverage(run: List<Pair<Int, Double>>): List<Pair<Int, Double>> =
    run.mapIndexed { i, (t, c) ->
        if (i == 0 || i == run.lastIndex)
            t to c
        else {
            val from = (i - SMOOTH_RADIUS).coerceAtLeast(0)
            val to = (i + SMOOTH_RADIUS).coerceAtMost(run.lastIndex)
            t to run.subList(from, to + 1).sumOf { it.second } / (to - from + 1)
        }
    }
