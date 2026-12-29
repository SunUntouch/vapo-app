package sunny.app.sb.vapo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.theme.DIAL_NUMBER_MAX_SP
import sunny.app.sb.vapo.ui.theme.DIAL_NUMBER_SP
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.theme.cappedSp
import sunny.app.sb.vapo.ui.theme.rememberReducedMotion
import sunny.app.sb.vapo.util.UNIT_SPACE
import sunny.app.sb.vapo.util.withUnit
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** From this font scale on, and on low windows, a bar replaces the round dial. */
private const val BAR_FONT_SCALE = 1.5f
private val BAR_HEIGHT_LIMIT = 480.dp

/**
 * Narrowest window for the dial with its switches (#121). Below it the round heater switch at the
 * page's edge (54 dp with its ring) covers the start button in the dial's gap: that one begins at
 * 16 % of the 300 dp dial = 48 dp, so 6 dp are needed on each side: 300 + 2 * 6 + 2 * 16 dp page
 * margin. Phones (from 360 dp) keep the dial.
 */
private val DIAL_MIN_WINDOW_WIDTH = 344.dp

/** Smallest dial worth showing; below it the number gets too small and the bar reads better. */
private val MIN_DIAL = 180.dp

/**
 * Largest dial in a landscape pane (portrait: 300 dp). Big enough that a tall tablet or desktop window
 * does not leave most of the pane empty (#117); the pane's width limits it as well.
 */
private val MAX_PANE_DIAL = 480.dp

/** Room the status sentence above the dial takes at font scale 1, with the gap to the dial. */
private val SENTENCE_ROOM = 56.dp

/** The light behind the bar: how far it reaches above and below, and how far it is blurred. */
private val BAR_GLOW_SPREAD = 5.dp
private val BAR_GLOW_BLUR = 16.dp

/**
 * True if the temperature should be shown as [TempBar]: the round dial cannot hold a large font.
 * In the left pane of a landscape layout ([LocalPaneHeight]) the dial is used when it fits there
 * ([paneDialSize]); elsewhere a low (< 480 dp) or very narrow window takes the bar ([windowTakesBar]).
 *
 * Until v0.55.4 every landscape phone got the bar, although its left pane has room for a ~200 dp
 * dial (#17 phone test).
 */
@Composable
fun rememberUseBarLayout(): Boolean {
    val density = LocalDensity.current
    if (density.fontScale >= BAR_FONT_SCALE)
        return true
    val pane = LocalPaneHeight.current
    if (pane != null)
        return paneDialSize(pane, density.fontScale) == null
    val window = LocalWindowInfo.current.containerSize
    return with(density) { windowTakesBar(window.width.toDp(), window.height.toDp()) }
}

/** True if a one-column window of this size is too low or too narrow for the dial with its switches. */
fun windowTakesBar(width: Dp, height: Dp): Boolean = height < BAR_HEIGHT_LIMIT || width < DIAL_MIN_WINDOW_WIDTH

/**
 * Size of the dial in a landscape pane of [paneHeight]: what is left after the status sentence,
 * at most 480 dp; null when less than 180 dp is left (then the bar is used).
 */
fun paneDialSize(paneHeight: Dp, fontScale: Float): Dp? {
    val room = paneHeight - SENTENCE_ROOM * fontScale
    return if (room < MIN_DIAL) null else minOf(room, MAX_PANE_DIAL)
}

/** Height of the touch band around the bar and size of the handle's touch area (Material minimum). */
private val BAR_TOUCH = 48.dp

/** Visible handle at the target mark. */
private val BAR_HANDLE = 22.dp

/**
 * Target for a touch at [x] on a bar of [width] px that runs from [min] to [max] (display unit):
 * whole degrees, positions left or right of the bar clamp to its ends. Null when [locked] (a running
 * workflow, #54) or the bar has no width yet: then a touch sets nothing.
 */
fun barTargetAt(x: Float, width: Float, min: Int, max: Int, locked: Boolean = false): Int? {
    if (locked || width <= 0f)
        return null
    val fraction = (x / width).coerceIn(0f, 1f)
    return (min + fraction * (max - min)).roundToInt().coerceIn(min, max)
}

/**
 * The temperature as a horizontal thermometer: the current value big above a bar from [min] to
 * [max], filled up to the current value, with a mark at the target. Colors and glow follow [look],
 * like the round [TempDial]. All values are in the display unit ([unit] is only its symbol).
 *
 * @param current null when the device reports no current temperature: then the target is shown big
 * @param onTarget a tap or sideways drag on the bar sets the target (#121), like the ring of [TempDial]:
 *   the value follows the finger with a haptic tick per degree and is sent when the finger lifts, not
 *   when the gesture is cancelled; an up or down swipe scrolls the page ([awaitTargetGesture]);
 *   null = display only
 * @param locked a running workflow locks the bar (#54): nothing is consumed, the page scrolls
 */
@Composable
fun TempBar(
    current: Double?,
    target: Int,
    min: Int,
    max: Int,
    unit: String,
    look: DialLook,
    modifier: Modifier = Modifier,
    onTarget: ((Int) -> Unit)? = null,
    locked: Boolean = false,
) {
    val s = strings
    val haptic = LocalHapticFeedback.current
    /** Value under the finger while dragging; null = not dragging. */
    var dragging by remember { mutableStateOf<Int?>(null) }
    val shownTarget = dragging ?: target
    val latestTarget by rememberUpdatedState(onTarget)
    val adjustable = onTarget != null && !locked
    val colors = MaterialTheme.colorScheme
    val status = VapoTheme.status
    val fontScale = LocalDensity.current.fontScale
    fun fractionOf(v: Float) = ((v - min) / (max - min).coerceAtLeast(1)).coerceIn(0f, 1f)
    val shown = current?.roundToInt() ?: target
    val reached = fractionOf(current?.toFloat() ?: shownTarget.toFloat())
    val fill: Brush = when (look.role) {
        DialRole.Off -> SolidColor(colors.onSurfaceVariant.copy(alpha = 0.45f))
        DialRole.Heat -> SolidColor(status.heat.color)
        DialRole.Air -> SolidColor(status.air.color)
        DialRole.Mix -> Brush.horizontalGradient(listOf(status.heat.color, status.air.color))
    }
    val still = rememberReducedMotion()
    val breath = rememberGlowBreath(look.pulse && !still)
    // Heater and pump: the light runs from orange to cyan like the fill (#41)
    val light: Brush = if (look.role == DialRole.Mix) Brush.horizontalGradient(listOf(glowColor(status.heat.color), glowColor(status.air.color)))
    else SolidColor(glowColor(status.heat.color))
    val barHeight = 14.dp * min(fontScale, 1.4f).coerceAtLeast(1f)
    val shape = RoundedCornerShape(50)

    Column(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            if (onTarget == null) {
                progressBarRangeInfo = ProgressBarRangeInfo(shown.toFloat(), min.toFloat()..max.toFloat())
            } else {
                // Adjustable: like the dial, the value is the target in whole degrees. The description replaces
                // the texts below for a screen reader, so it names the current temperature too
                contentDescription = (if (current == null) "" else withUnit(shown, unit) + " · ") + s.targetLine(withUnit(shownTarget, unit)) +
                    if (locked) " · " + s.lockedDuringRun else ""
                progressBarRangeInfo = ProgressBarRangeInfo(shownTarget.toFloat(), min.toFloat()..max.toFloat(), steps = (max - min - 1).coerceAtLeast(0))
                if (!locked)
                    setProgress { value ->
                        latestTarget?.invoke(value.roundToInt().coerceIn(min, max))
                        true
                    }
            }
        },
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        val numberSize = cappedSp(DIAL_NUMBER_SP, DIAL_NUMBER_MAX_SP, fontScale)
        Text(
            buildAnnotatedString {
                append("$shown")
                withStyle(SpanStyle(fontSize = numberSize * 0.38f)) { append("$UNIT_SPACE$unit") }
            },
            style = VapoTheme.typography.dialNumber,
            fontSize = numberSize,
            maxLines = 1,
            color = if (current == null) colors.onSurfaceVariant else colors.onSurface,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        // The touch band: at least 48 dp high around the bar, so the bar is easy to hit
        val band = maxOf(barHeight + 12.dp, BAR_TOUCH)
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(band).then(
                if (onTarget == null) Modifier
                // A changed range or lock restarts this block and so drops a drag in progress: its value belongs
                // to the old range (°C / °F, other device), or a workflow decides about the target now
                else Modifier.pointerInput(min, max, locked) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // Taken already by the page, where a touch stops the scrolling
                        if (down.isConsumed)
                            return@awaitEachGesture
                        val width = size.width.toFloat()
                        // Locked: nothing is consumed, so the page scrolls as if the bar were a picture
                        val touched = barTargetAt(down.position.x, width, min, max, locked) ?: return@awaitEachGesture
                        // Tap jumps, a sideways drag follows, an up or down swipe scrolls the page
                        try {
                            awaitTargetGesture(
                                down,
                                valueAt = { barTargetAt(it.x, width, min, max) ?: touched },
                                isScroll = { moved -> abs(moved.y) > abs(moved.x) },
                            ) { value ->
                                if (dragging != null && dragging != value)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                dragging = value
                            }?.let { latestTarget?.invoke(it) }
                        } finally {
                            // Also when the gesture is dropped from outside (range, lock, bar gone)
                            dragging = null
                        }
                    }
                },
            ),
            contentAlignment = Alignment.CenterStart,
        ) {
            BarTrack(barHeight, maxWidth, reached, fill, light, look.glow, { breath?.value ?: glowStrength(reached) }, shape)
            val width = maxWidth
            val markX = width * fractionOf(shownTarget.toFloat())
            if (adjustable) {
                // The handle: a round knob centered on the target mark (#121)
                Box(
                    Modifier.offset(x = (markX - BAR_HANDLE / 2).coerceIn(0.dp, (width - BAR_HANDLE).coerceAtLeast(0.dp)))
                        .size(BAR_HANDLE)
                        .background(colors.onSurface, CircleShape)
                        .border(3.dp, colors.surface, CircleShape),
                )
            } else {
                // The target mark reaches a little above and below the bar
                Box(
                    Modifier.offset(x = (markX - 2.dp).coerceIn(0.dp, width - 4.dp))
                        .width(4.dp)
                        .requiredHeight(barHeight + 12.dp)
                        .background(colors.onSurface, RoundedCornerShape(2.dp)),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = MaterialTheme.typography.labelMedium
            Text("$min", style = style, color = colors.onSurfaceVariant)
            Text(
                s.targetLine(withUnit(shownTarget, unit)),
                style = style,
                color = if (dragging != null) colors.onSurface else colors.onSurfaceVariant,
            )
            Text("$max", style = style, color = colors.onSurfaceVariant)
        }
    }
}

/** The bar itself: track, glow ([glowLevel] is read only while drawing) and fill up to [reached] (0..1). */
@Composable
private fun BarTrack(
    barHeight: Dp,
    width: Dp,
    reached: Float,
    fill: Brush,
    light: Brush,
    glow: Boolean,
    glowLevel: () -> Float,
    shape: RoundedCornerShape,
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().height(barHeight)) {
        Box(Modifier.fillMaxWidth().fillMaxHeight().clip(shape).background(colors.surfaceContainerHighest))
        if (glow)
            Box(
                Modifier.width(width * reached).fillMaxHeight()
                    .glowLayer(BAR_GLOW_BLUR) { glowLevel() }
                    .drawBehind {
                        // The lit shape reaches a little above and below the bar
                        val side = GLOW_ROOM.toPx()
                        inset(side, side - BAR_GLOW_SPREAD.toPx()) {
                            drawRoundRect(light, cornerRadius = CornerRadius(size.height / 2f))
                        }
                    },
            )
        Box(Modifier.width(width * reached).fillMaxHeight().clip(shape).background(fill))
    }
}
