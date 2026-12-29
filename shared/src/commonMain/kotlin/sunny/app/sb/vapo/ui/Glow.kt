package sunny.app.sb.vapo.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.theme.toColor
import sunny.app.sb.vapo.ui.theme.toHsl
import kotlin.math.max

/*
 * The soft light of a running heater, shared by the round dial and the temperature bar.
 */

/** Room around the lit shape for the blurred light; the glow layer is this much larger on every side. */
internal val GLOW_ROOM = 40.dp

/** Lightness and least saturation of the light: a pale tone cannot glow on a dark surface. */
private const val GLOW_LIGHTNESS = 0.56f
private const val GLOW_MIN_SATURATION = 0.95f

/** Lowest and highest opacity of the breathing light once the target is reached. */
private const val BREATH_LOW = 0.25f
private const val BREATH_HIGH = 1f

/** The color of the light: the hue of [heat], made vivid. */
internal fun glowColor(heat: Color): Color {
    val hsl = heat.toHsl()
    return hsl.copy(s = max(hsl.s, GLOW_MIN_SATURATION), l = GLOW_LIGHTNESS).toColor()
}

/** Opacity of the steady light while heating: hotter ([reached], 0..1) = brighter. */
internal fun glowStrength(reached: Float): Float = 0.45f + 0.5f * reached.coerceIn(0f, 1f)

/** The breathing opacity once the target is reached, or null if [pulse] is off. */
@Composable
internal fun rememberGlowBreath(pulse: Boolean): State<Float>? {
    if (!pulse)
        return null
    return rememberInfiniteTransition(label = "ready").animateFloat(
        initialValue = BREATH_LOW,
        targetValue = BREATH_HIGH,
        animationSpec = infiniteRepeatable(tween(1_200), RepeatMode.Reverse),
        label = "breath",
    )
}

/**
 * Turns what is drawn after this modifier into blurred light with the opacity [alpha]. The layer is
 * [GLOW_ROOM] larger than its place on every side (draw inset by that much): a transparent layer is
 * cut off at its edges, and the light would end there. [alpha] is read in the layer only, so pulsing
 * neither draws nor blurs anew.
 */
internal fun Modifier.glowLayer(blur: Dp, alpha: () -> Float): Modifier = this
    .layout { measurable, constraints ->
        val room = GLOW_ROOM.roundToPx()
        val placeable = measurable.measure(
            Constraints.fixed(constraints.maxWidth + 2 * room, constraints.maxHeight + 2 * room),
        )
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-room, -room) }
    }
    .graphicsLayer { this.alpha = alpha() }
    .blur(blur, BlurredEdgeTreatment.Unbounded)
