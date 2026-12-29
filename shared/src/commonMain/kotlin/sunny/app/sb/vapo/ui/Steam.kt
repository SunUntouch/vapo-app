package sunny.app.sb.vapo.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import sunny.app.sb.vapo.ui.theme.rememberReducedMotion
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Number of steam wisps drawn at once. */
private const val WISPS = 16

/**
 * One wisp of steam: where it rises ([x], 0..1 of the width), how fast ([speed], share of the height
 * per second), where in its cycle it starts ([phase]), its [size] and how far it sways ([sway]).
 */
private class Wisp(val x: Float, val speed: Float, val phase: Float, val size: Float, val sway: Float)

/** Opacity of a wisp at its densest, at intensity 1 in dark mode. */
private const val WISP_ALPHA = 0.16f

/**
 * Light mode: opacity of the white body of a wisp and of the soft shadow under it, at intensity 1.
 * Gray wisps on a light page looked like smudges on the display (C6), so a wisp is a white body over
 * a gray shadow: on a near-white page the white body barely shows, the shadow carries the contrast.
 * At 5 % shadow the steam was almost invisible on the phone (06.12.2026); 20 % was picked from a
 * side-by-side comparison of 5, 12 and 20 % and a plain gray puff.
 */
private const val LIGHT_BODY_ALPHA = 0.9f
private const val LIGHT_SHADOW_ALPHA = 0.20f

/** Light mode: the shadow sits this share of the radius below the body, the body is this much smaller. */
private const val LIGHT_SHADOW_DROP = 0.2f
private const val LIGHT_BODY_SCALE = 0.85f

/** Range and step of the "steam strength" setting in percent (AppSettings.steamStrength). */
const val STEAM_STRENGTH_MIN = 50
const val STEAM_STRENGTH_MAX = 200
const val STEAM_STRENGTH_STEP = 25

/**
 * Animated steam (a little gag, switchable under "Appearance" and on the Design page): soft wisps
 * that rise from the bottom, sway, grow and fade. Dark mode: the content color with a low alpha.
 * Light mode: white wisps with a faint shadow, as gray ones looked like smudges. Behind the
 * content, or with [onTop] over it (the dimmed app above the remote control sheet). Does nothing
 * when [enabled] is false or the system asks to remove animations.
 *
 * @param intensity 1 = normal; higher = denser and faster (e.g. 1.8 while the pump runs). Changes
 *   blend smoothly, and the wisps keep their place instead of jumping.
 * @param strengthPercent the user's "steam strength" (100 = normal): scales how clearly the wisps
 *   show (dark mode: the wisp, light mode: its shadow), not their speed.
 */
fun Modifier.steam(enabled: Boolean, onTop: Boolean = false, intensity: Float = 1f, strengthPercent: Int = 100): Modifier = if (!enabled) this else composed {
    if (rememberReducedMotion())
        return@composed Modifier
    val colors = MaterialTheme.colorScheme
    val color = colors.onSurface
    val light = colors.surface.luminance() > 0.5f
    val opacity = strengthPercent.coerceIn(STEAM_STRENGTH_MIN, STEAM_STRENGTH_MAX) / 100f
    val strength by animateFloatAsState(intensity, tween(1_500), label = "steam")
    val currentStrength by rememberUpdatedState(strength)
    // Fixed wisps (same seed every time), so the pattern does not jump on recomposition
    val wisps = remember {
        val r = Random(42)
        List(WISPS) {
            Wisp(
                x = r.nextFloat(),
                speed = 0.035f + r.nextFloat() * 0.05f,
                phase = r.nextFloat(),
                size = 0.12f + r.nextFloat() * 0.12f,
                sway = 0.5f + r.nextFloat(),
            )
        }
    }
    // Steam time in seconds, one value per frame: it runs faster with a higher intensity, and adding
    // up the frames (instead of scaling the clock) keeps the wisps in place when the speed changes
    val time by produceState(0f) {
        var last = withFrameNanos { it }
        while (true)
            withFrameNanos { now ->
                value += (now - last) / 1_000_000_000f * currentStrength
                last = now
            }
    }
    drawWithContent {
        if (onTop)
            drawContent()
        wisps.forEach { w ->
            // 0 = just born at the bottom, 1 = gone at the top
            val p = (time * w.speed + w.phase) % 1f
            val y = size.height * (1.05f - p * 1.2f)
            val x = size.width * w.x + sin(time * 0.6f + w.phase * 6.28f) * w.sway * size.width * 0.06f * (0.3f + p)
            val radius = size.minDimension * w.size * (0.6f + p * 1.4f)
            // Fades in near the bottom and out near the top
            val fade = sin(p * PI).toFloat() * strength
            if (light) {
                // A faint shadow a little below, then the white body over it
                puff(color, LIGHT_SHADOW_ALPHA * opacity * fade, Offset(x, y + radius * LIGHT_SHADOW_DROP), radius)
                puff(Color.White, LIGHT_BODY_ALPHA * fade, Offset(x, y), radius * LIGHT_BODY_SCALE)
            } else {
                puff(color, WISP_ALPHA * opacity * fade, Offset(x, y), radius)
            }
        }
        if (!onTop)
            drawContent()
    }
}

/**
 * One soft round puff in [color], densest ([alpha]) in the middle. The gradient ends in the same
 * color at alpha 0, not in Color.Transparent (transparent black): that would gray the edge of a
 * light puff on its way out.
 */
private fun DrawScope.puff(color: Color, alpha: Float, center: Offset, radius: Float) =
    drawCircle(
        Brush.radialGradient(listOf(color.copy(alpha = alpha.coerceIn(0f, 1f)), color.copy(alpha = 0f)), center = center, radius = radius),
        radius = radius,
        center = center,
    )
