package sunny.app.sb.vapo.ui

import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A color as hue (0–360°), saturation and value (0–1), the coordinates of the color wheel. */
data class Hsv(val hue: Float, val saturation: Float, val value: Float) {

    /** Opaque ARGB int. */
    fun toArgb(): Int {
        val c = value * saturation
        val h = (hue % 360f) / 60f
        val x = c * (1 - kotlin.math.abs(h % 2 - 1))
        val (r, g, b) = when (h.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = value - c
        fun ch(v: Float) = ((v + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /** The color at a point of the wheel ([x], [y] from the center), keeping the brightness. */
    fun atWheelPoint(x: Float, y: Float, radius: Float): Hsv {
        val angle = (atan2(y, x) * 180f / PI.toFloat() + 360f) % 360f
        return copy(hue = angle, saturation = min(hypot(x, y) / radius, 1f))
    }

    companion object {
        /** For `rememberSaveable`. */
        val Saver = listSaver<Hsv, Float>(save = { listOf(it.hue, it.saturation, it.value) }, restore = { (h, s, v) -> Hsv(h, s, v) })

        fun fromArgb(argb: Int): Hsv {
            val r = ((argb shr 16) and 0xFF) / 255f
            val g = ((argb shr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val d = mx - mn
            val hue = when {
                d == 0f -> 0f
                mx == r -> 60f * (((g - b) / d) % 6f)
                mx == g -> 60f * ((b - r) / d + 2f)
                else -> 60f * ((r - g) / d + 4f)
            }.let { if (it < 0f) it + 360f else it }
            return Hsv(hue, if (mx == 0f) 0f else d / mx, mx)
        }
    }
}

/** "#RRGGBB" of an ARGB int. */
fun argbToHex(argb: Int): String = "#" + (argb and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

/** The hues in the order of [Hsv.hue], around the wheel. */
private val WHEEL_HUES = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
private val WHEEL_SIZE = 220.dp
private val THUMB_RADIUS = 12.dp

/** The last hue before the wheel is back at red. */
private const val MAX_HUE = 359f

/** Change of the saturation by one action of the screen reader. */
private const val SATURATION_STEP = 0.1f

/**
 * Free color choice: a color wheel (hue around, saturation outwards) and a brightness slider, with
 * a preview and the hex value on top. Adapted from the color picker of Smart Sunrise.
 */
@Composable
fun ColorPickerDialog(initial: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val s = strings
    var hsv by rememberSaveable(stateSaver = Hsv.Saver) { mutableStateOf(Hsv.fromArgb(initial)) }
    val color = hsv.toArgb()
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.ownColor) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.fillMaxWidth().height(36.dp).background(Color(color), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(argbToHex(color), color = Color(readableOn(color)))
                }
                ColorWheel(hsv) { hsv = it }
                Text(s.colorBrightness + ": ${(hsv.value * 100).roundToInt()} %", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = hsv.value,
                    onValueChange = { hsv = hsv.copy(value = it) },
                    modifier = Modifier.sliderText("${(hsv.value * 100).roundToInt()} %", s.colorBrightness),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onPick(color) }) { Text(s.ok) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}

/**
 * What a screen reader says and does with the wheel: a value to change like a slider, the hue, and two actions for the
 * saturation, because a slider has only one direction.
 */
@Composable
private fun Modifier.wheelSemantics(hsv: Hsv, onChange: (Hsv) -> Unit): Modifier {
    val s = strings
    return semantics {
        contentDescription = s.hue + ", " + s.saturation
        stateDescription = "${hsv.hue.roundToInt()}°, ${(hsv.saturation * 100).roundToInt()} %"
        progressBarRangeInfo = ProgressBarRangeInfo(hsv.hue, 0f..MAX_HUE)
        setProgress { hue ->
            onChange(hsv.copy(hue = hue.coerceIn(0f, MAX_HUE)))
            true
        }
        customActions = listOf(s.moreSaturation to SATURATION_STEP, s.lessSaturation to -SATURATION_STEP).map { (label, step) ->
            CustomAccessibilityAction(label) {
                onChange(hsv.copy(saturation = (hsv.saturation + step).coerceIn(0f, 1f)))
                true
            }
        }
    }
}

/** Hue around the circle and saturation towards the edge, darkened to the chosen brightness. */
@Composable
private fun ColorWheel(hsv: Hsv, onChange: (Hsv) -> Unit) {
    val current by rememberUpdatedState(hsv)
    val currentOnChange by rememberUpdatedState(onChange)
    Canvas(
        Modifier.padding(THUMB_RADIUS).size(WHEEL_SIZE).wheelSemantics(hsv, onChange).pointerInput(Unit) {
            val pick = { position: Offset ->
                currentOnChange(current.atWheelPoint(position.x - size.width / 2f, position.y - size.height / 2f, size.width / 2f))
            }
            // Takes every touch at once, so the dialog does not scroll instead
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                pick(down.position)
                do {
                    val event = awaitPointerEvent()
                    event.changes.forEach { change ->
                        if (change.pressed)
                            pick(change.position)
                        change.consume()
                    }
                } while (event.changes.any { it.pressed })
            }
        },
    ) {
        val radius = size.minDimension / 2f
        drawCircle(Brush.sweepGradient(WHEEL_HUES), radius)
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), center, radius), radius)
        drawCircle(Color.Black.copy(alpha = 1f - hsv.value), radius)
        val angle = hsv.hue * PI / 180.0
        val thumb = center + Offset((cos(angle) * hsv.saturation * radius).toFloat(), (sin(angle) * hsv.saturation * radius).toFloat())
        // Two rings, so the thumb stays visible on every color
        drawCircle(Color(hsv.toArgb()), THUMB_RADIUS.toPx(), thumb)
        drawCircle(Color.White, THUMB_RADIUS.toPx(), thumb, style = Stroke(3.dp.toPx()))
        drawCircle(Color.Black, THUMB_RADIUS.toPx() + 2.dp.toPx(), thumb, style = Stroke(1.dp.toPx()))
    }
}
