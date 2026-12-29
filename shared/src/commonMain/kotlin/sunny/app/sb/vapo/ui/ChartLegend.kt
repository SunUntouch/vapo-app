package sunny.app.sb.vapo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.ui.theme.Spacing

/** How a series is drawn in a chart, repeated by its legend entry. */
enum class LegendMark {
    /** A solid line. */
    Line,

    /** A dashed line. */
    Dashed,

    /** A light band over the whole height. */
    Area,

    /** A thin bar along the bottom. */
    Bar,
}

/** One series of a chart: its name, its color and how it is drawn. */
data class LegendItem(val label: String, val color: Color, val mark: LegendMark = LegendMark.Line)

/**
 * Names the series of a chart. Every chart has this or labels its values directly. Wraps instead of
 * being cut off with a large font.
 */
@Composable
fun ChartLegend(items: List<LegendItem>, modifier: Modifier = Modifier) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        items.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                LegendSign(item.color, item.mark)
                Text(item.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LegendSign(color: Color, mark: LegendMark) {
    Canvas(Modifier.size(width = 18.dp, height = 12.dp)) {
        val middle = size.height / 2
        when (mark) {
            LegendMark.Line -> drawLine(color, Offset(0f, middle), Offset(size.width, middle), strokeWidth = 2.5.dp.toPx())
            LegendMark.Dashed -> drawLine(
                color, Offset(0f, middle), Offset(size.width, middle), strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())),
            )
            // Stronger than in the chart, where the band covers a large area
            LegendMark.Area -> drawRect(color.copy(alpha = 0.4f), size = size)
            LegendMark.Bar -> drawRect(color.copy(alpha = 0.7f), Offset(0f, size.height - 3.dp.toPx()), Size(size.width, 3.dp.toPx()))
        }
    }
}

/**
 * The legend of a [TempChart] with [options]: only what is switched on, and the current temperature
 * and the pump only if the session has them (the Venty never reports a current temperature). The
 * colors are those of the chart.
 */
@Composable
fun TempChartLegend(options: HistorySettings, hasCurrent: Boolean, hasPump: Boolean, modifier: Modifier = Modifier) {
    val s = strings
    val colors = MaterialTheme.colorScheme
    ChartLegend(
        listOfNotNull(
            LegendItem(s.legendCurrent, colors.primary).takeIf { options.showCurrent && hasCurrent },
            LegendItem(s.legendTarget, colors.secondary, LegendMark.Dashed).takeIf { options.showTarget },
            LegendItem(s.legendPump, VapoTheme.status.air.color, LegendMark.Area).takeIf { options.showPump && hasPump },
            LegendItem(s.legendHeater, VapoTheme.status.heat.color, LegendMark.Bar).takeIf { options.showHeater },
        ),
        modifier,
    )
}
