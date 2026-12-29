package sunny.app.sb.vapo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.theme.Spacing

/**
 * What a device is doing, as far as colors are concerned.
 *
 * @property Mix heater and pump at once: no fifth color, a gradient from heat to air
 */
enum class StatusTone { Neutral, Heat, Ready, Air, Mix, Warn }

/** The icon that goes with a tone: the second signal besides the color. */
fun StatusTone.icon(): ImageVector? = when (this) {
    StatusTone.Neutral -> null
    StatusTone.Heat -> VapoIcons.LocalFireDepartmentFilled
    StatusTone.Ready -> VapoIcons.Check
    StatusTone.Air, StatusTone.Mix -> VapoIcons.Air
    StatusTone.Warn -> VapoIcons.Warning
}

/**
 * Text color of a state line without a surface (the line inside the dial, #58): the strong role
 * color, like the ring. Heater and pump together read as the pump, as in the mockup.
 */
@ReadOnlyComposable
@Composable
fun statusLineColor(tone: StatusTone): Color {
    val status = VapoTheme.status
    return when (tone) {
        StatusTone.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
        StatusTone.Heat -> status.heat.color
        StatusTone.Ready -> status.ready.color
        StatusTone.Air, StatusTone.Mix -> status.air.color
        StatusTone.Warn -> status.warn.color
    }
}

/** Background and text color of a soft status surface in [tone]. */
@ReadOnlyComposable
@Composable
fun statusContainer(tone: StatusTone): Pair<Brush, Color> {
    val status = VapoTheme.status
    val colors = MaterialTheme.colorScheme
    return when (tone) {
        StatusTone.Neutral -> SolidColor(colors.surfaceContainerHigh) to colors.onSurface
        StatusTone.Heat -> SolidColor(status.heat.container) to status.heat.onContainer
        StatusTone.Ready -> SolidColor(status.ready.container) to status.ready.onContainer
        StatusTone.Air -> SolidColor(status.air.container) to status.air.onContainer
        StatusTone.Mix -> Brush.horizontalGradient(listOf(status.heat.container, status.air.container)) to status.heat.onContainer
        StatusTone.Warn -> SolidColor(status.warn.container) to status.warn.onContainer
    }
}

/**
 * One sentence that says what the device is doing ("Heating to 190 °C · about 45 s"), on the soft
 * color of its [tone] with a matching icon. Build numbers with units through the formatters of
 * [sunny.app.sb.vapo.i18n.Strings], so they do not break apart.
 *
 * @param style defaults to the status sentence style of the theme
 */
@Composable
fun StatusSentence(
    text: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
    icon: ImageVector? = tone.icon(),
    style: TextStyle = VapoTheme.typography.statusSentence,
    iconSize: Dp = 18.dp,
) {
    val (background, content) = statusContainer(tone)
    CompositionLocalProvider(LocalContentColor provides content) {
        Row(
            modifier
                .clip(RoundedCornerShape(VapoTheme.shapes.large))
                .background(background)
                .padding(horizontal = Spacing.m, vertical = Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            icon?.let { VIcon(it, size = iconSize) }
            Text(text, style = style, textAlign = TextAlign.Center, color = content)
        }
    }
}
