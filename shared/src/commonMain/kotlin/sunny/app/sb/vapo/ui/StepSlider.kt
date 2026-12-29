package sunny.app.sb.vapo.ui

import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlin.math.roundToInt

/**
 * A slider whose value the caller rounds to multiples of [step].
 *
 * Material moves such a slider by 1 % of its range with an arrow key. Where that is less than half a [step], the caller
 * rounds it back to where it was, and the slider cannot be moved with the keyboard at all (inbox/vapo-app#146). Here an arrow
 * key is one [step].
 *
 * @param dots shows a dot for every step, for few steps
 * @param onValueChangeFinished the finger or the key was released
 */
@Composable
internal fun StepSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    modifier: Modifier = Modifier,
    dots: Boolean = false,
    onValueChangeFinished: (() -> Unit)? = null,
) = Slider(
    value = value,
    onValueChange = onValueChange,
    valueRange = valueRange,
    steps = if (dots) ((valueRange.endInclusive - valueRange.start) / step).roundToInt() - 1 else 0,
    onValueChangeFinished = onValueChangeFinished,
    modifier = modifier.onPreviewKeyEvent { event ->
        val move = when (event.key) {
            Key.DirectionRight, Key.DirectionUp -> step
            Key.DirectionLeft, Key.DirectionDown -> -step
            else -> return@onPreviewKeyEvent false
        }
        when (event.type) {
            KeyEventType.KeyDown -> onValueChange((value + move).coerceIn(valueRange))
            KeyEventType.KeyUp -> onValueChangeFinished?.invoke()
        }
        true
    },
)
