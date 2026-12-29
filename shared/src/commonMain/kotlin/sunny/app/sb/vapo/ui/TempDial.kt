package sunny.app.sb.vapo.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.State
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import sunny.app.sb.vapo.ui.theme.DIAL_NUMBER_MAX_SP
import sunny.app.sb.vapo.ui.theme.DIAL_NUMBER_SP
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.theme.cappedSp
import sunny.app.sb.vapo.ui.theme.rememberReducedMotion
import sunny.app.sb.vapo.util.withUnit
import kotlin.math.PI
import kotlin.math.max
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Where the ring starts (degrees, 0 = right, clockwise) and how far it goes: a gap at the bottom. */
private const val START_DEG = 135f
private const val SWEEP_DEG = 270f

/** Share of the radius that counts as "the middle" (tap = heater). */
private const val CENTER_SHARE = 0.6f

/** How far from the middle of the knob a finger still grabs it (a finger covers about 48 dp). */
private val KNOB_REACH = 40.dp

/** Width of the ring, and its distance to the edge of the dial (both also used by the glow). */
private val RING_STROKE = 14.dp

/** Largest text scale of a big dial (480 dp, the largest landscape pane dial, is 1.6 × 300 dp). */
private const val MAX_TEXT_SCALE = 1.6f
private val RING_INSET = 18.dp

/** The light behind the ring: how much wider than the ring it is lit, and how far it is blurred. */
private const val GLOW_WIDTH = 2f
private val GLOW_BLUR = 18.dp

/** The wavy arc: angle of one wave, amplitude as share of the radius, width as share of the ring. */
private const val WAVE_DEG = 24f
private const val WAVE_AMPLITUDE = 0.02f
private const val WAVE_STROKE = 0.75f

/**
 * The segment ring inside the dial's ring (moved inside at the phone test of #52, 06.12.2026): distance
 * from the middle of the main ring inwards, widths, gap between segments.
 */
private val STEP_RING_INSET = 14.dp
private val STEP_STROKE = 4.dp
private val STEP_STROKE_CURRENT = 6.dp
private const val STEP_GAP_DEG = 4f

/** More steps than this are drawn as one progress arc instead of single segments. */
private const val MAX_STEP_SEGMENTS = 30

/** Share of the dial's width the gap slot (start button, − / +) may use. */
const val DIAL_GAP_WIDTH = 0.62f

/**
 * The steps of a running workflow, shown as a segment ring inside the dial's ring (#52): steps before
 * [current] are done (orange), [current] is the light accent, the rest grey.
 *
 * @property total number of steps (the execution plan, repeats unrolled)
 * @property current index of the running step, 0-based
 */
data class DialSteps(val total: Int, val current: Int)

/** Which status color the ring of the dial has. */
enum class DialRole { Off, Heat, Air, Mix }

/**
 * How the dial shows a device state.
 *
 * @property wave the current temperature is drawn as a moving wave: something is happening
 * @property glow soft light around the ring: the heater is on
 * @property pulse the glow breathes gently: the target is reached
 */
data class DialLook(val role: DialRole, val wave: Boolean, val glow: Boolean, val pulse: Boolean) {
    /** The tone of the state line that belongs to this look. */
    fun tone(ready: Boolean): StatusTone = when (role) {
        DialRole.Off -> StatusTone.Neutral
        DialRole.Heat -> if (ready) StatusTone.Ready else StatusTone.Heat
        DialRole.Air -> StatusTone.Air
        DialRole.Mix -> StatusTone.Mix
    }
}

/**
 * The look for a device state: the ring stays orange as long as the heater is on, also once the
 * target is reached (then smooth with a pulsing glow); the pump alone is cyan without glow, heater
 * and pump together are a gradient between the two.
 */
fun dialLook(heaterOn: Boolean, pumpOn: Boolean, ready: Boolean): DialLook = when {
    heaterOn && pumpOn -> DialLook(DialRole.Mix, wave = true, glow = true, pulse = false)
    pumpOn -> DialLook(DialRole.Air, wave = true, glow = false, pulse = false)
    !heaterOn -> DialLook(DialRole.Off, wave = false, glow = false, pulse = false)
    ready -> DialLook(DialRole.Heat, wave = false, glow = true, pulse = true)
    else -> DialLook(DialRole.Heat, wave = true, glow = true, pulse = false)
}

/**
 * Round temperature control: the knob on the ring is the target (drag it or tap anywhere on the ring;
 * sent when the finger lifts, not when the gesture is cancelled; an up or down swipe that starts away
 * from the knob scrolls the page, [awaitTargetGesture]), the colored arc shows the current temperature on the same scale (it
 * reaches the knob when the target is reached), and the middle shows the current temperature, the
 * target and the state. Color, wave and glow follow [look]. A tap in the middle switches the
 * heater. [bottom] fills the gap of the ring (the − / + buttons, or the workflow start of the
 * control page, #52), [bottomWidth] of the dial's width wide.
 *
 * While [locked] (a workflow runs, #54) neither the ring nor a tap in the middle changes anything;
 * the page still scrolls over it. [steps] adds the segment ring of the running workflow (inside the ring).
 *
 * The middle shows the state as one colored line below the target ([shownState], else [stateLine];
 * inbox/vapo-app#58). [stateLine] and [hint] always go to the screen reader, the hint is never shown.
 *
 * All values are in the display unit ([unit] is only its symbol).
 *
 * @param current current temperature, null when the device reports none (Venty): then the target is shown big
 *   and the arc reaches the target
 * @param onTarget a new target chosen on the ring (after the finger lifted)
 * @param onToggleHeater tap in the middle; null = not possible (no connection)
 */
@Composable
fun TempDial(
    current: Double?,
    target: Int,
    min: Int,
    max: Int,
    unit: String,
    heaterOn: Boolean,
    stateLine: String,
    stateHighlighted: Boolean,
    hint: String,
    onTarget: (Int) -> Unit,
    onToggleHeater: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Largest size of the dial (smaller in landscape, so ± and the quick temperatures stay visible). */
    maxSize: Dp = 300.dp,
    /** Color, wave and glow of the ring, see [dialLook]. */
    look: DialLook = dialLook(heaterOn, pumpOn = false, ready = stateHighlighted),
    /** The short line in the middle and its tone ([dialStateLine]); null = [stateLine] in the tone of [look]. */
    shownState: ControlSentence? = null,
    /** Ring and middle do nothing (a running workflow, #54). */
    locked: Boolean = false,
    /** Segment ring of a running workflow, null = none. */
    steps: DialSteps? = null,
    /** Width of the [bottom] slot as a share of the dial. */
    bottomWidth: Float = DIAL_GAP_WIDTH,
    bottom: @Composable () -> Unit = {},
) {
    val s = strings
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    /** Value under the finger while dragging the ring; null = not dragging. */
    var dragging by remember { mutableStateOf<Int?>(null) }
    val shownTarget = dragging ?: target
    val latestShown by rememberUpdatedState(shownTarget)
    val latestTarget by rememberUpdatedState(onTarget)
    val latestToggle by rememberUpdatedState(onToggleHeater)

    // With constraints: a dial bigger than 300 dp scales its texts by its real width (#117)
    BoxWithConstraints(
        modifier
            .widthIn(max = maxSize)
            .fillMaxWidth()
            .aspectRatio(1f)
            .semantics {
                contentDescription = s.targetLine(withUnit(shownTarget, unit)) + " · " + stateLine +
                    if (locked) " · " + s.lockedDuringRun else ""
                if (onToggleHeater != null && !locked)
                    onClick(label = hint) { onToggleHeater(); true }
                // The target as an adjustable value, in whole degrees
                progressBarRangeInfo = ProgressBarRangeInfo(shownTarget.toFloat(), min.toFloat()..max.toFloat(), steps = (max - min - 1).coerceAtLeast(0))
                if (!locked)
                    setProgress { value ->
                        latestTarget(value.roundToInt().coerceIn(min, max))
                        true
                    }
            }
            // A changed range or lock restarts this block and so drops a drag in progress: its value belongs to
            // the old range (°C / °F, other device), or a workflow decides about the target now
            .pointerInput(min, max, locked) {
                // Locked: nothing is consumed, so the page scrolls as if the dial were a picture
                if (locked)
                    return@pointerInput
                val band = 28.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Taken already: by the button in the gap, whose ends reach into the ring's touch band on
                    // a small dial, or by the page, where a touch stops the scrolling
                    if (down.isConsumed)
                        return@awaitEachGesture
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val radius = min(size.width, size.height) / 2f - RING_INSET.toPx()
                    val distance = (down.position - center).getDistance()

                    /** Angle of a position along the ring, 0..SWEEP_DEG on the ring, beyond it in the gap. */
                    fun relAngle(p: Offset): Float {
                        val deg = Math.toDegrees(atan2((p.y - center.y).toDouble(), (p.x - center.x).toDouble())).toFloat()
                        return (deg - START_DEG + 720f) % 360f
                    }

                    /** Target at a touch position: the angle on the ring, the gap snaps to the nearer end. */
                    fun valueAt(p: Offset): Int {
                        var rel = relAngle(p)
                        if (rel > SWEEP_DEG)
                            rel = if (rel > SWEEP_DEG + (360f - SWEEP_DEG) / 2f) 0f else SWEEP_DEG
                        return (min + rel / SWEEP_DEG * (max - min)).roundToInt().coerceIn(min, max)
                    }

                    /** Whether the finger went down on the knob or right next to it. */
                    val atKnob = run {
                        val angle = Math.toRadians(START_DEG + SWEEP_DEG * (latestShown - min).toDouble() / (max - min).coerceAtLeast(1))
                        val knob = center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius
                        (down.position - knob).getDistance() <= KNOB_REACH.toPx()
                    }

                    /**
                     * An up or down swipe scrolls the page, also on the ring's sides, where it runs along the ring:
                     * a thumb scrolling there changed the target by accident (inbox/vapo-app#144). Only from the
                     * knob on it drags the target, unless it goes across the ring.
                     */
                    fun isScroll(moved: Offset): Boolean {
                        if (!atKnob)
                            return abs(moved.y) > abs(moved.x)
                        val outwards = (down.position - center) / distance
                        val across = abs(moved.x * outwards.x + moved.y * outwards.y)
                        val along = abs(moved.x * outwards.y - moved.y * outwards.x)
                        return abs(moved.y) > abs(moved.x) && across > along
                    }

                    // The gap at the bottom belongs to the − / + buttons (they sit at the ring's radius):
                    // touches there are neither the ring nor the heater
                    val inGap = relAngle(down.position) > SWEEP_DEG
                    if (!inGap && abs(distance - radius) <= band) {
                        // On the ring: tap or drag the target; a cancelled gesture sends nothing
                        try {
                            awaitTargetGesture(down, ::valueAt, ::isScroll) { value ->
                                if (dragging != null && dragging != value)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                dragging = value
                            }?.let { latestTarget(it) }
                        } finally {
                            // Also when the gesture is dropped from outside (range, lock, dial gone)
                            dragging = null
                        }
                    } else if (distance < radius * CENTER_SHARE) {
                        // The middle, in any direction (also just below the center)
                        // In the middle: a tap (not a scroll) switches the heater
                        val up = withTimeoutOrNull(600) { waitForUpOrCancellation() }
                        val toggle = latestToggle
                        if (up != null && toggle != null && (up.position - down.position).getDistance() < viewConfiguration.touchSlop) {
                            up.consume()
                            toggle()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        /** Position of a value on the ring, 0..1. */
        fun fractionOf(v: Float) = ((v - min) / (max - min).coerceAtLeast(1)).coerceIn(0f, 1f)
        val reached = fractionOf(current?.toFloat() ?: shownTarget.toFloat())
        val status = VapoTheme.status
        val still = rememberReducedMotion()
        if (look.glow)
            DialGlow(
                heat = glowColor(status.heat.color),
                // Heater and pump: the light runs from orange to cyan like the ring (#41)
                air = if (look.role == DialRole.Mix) glowColor(status.air.color) else null,
                reached = reached,
                pulse = look.pulse && !still,
                modifier = Modifier.matchParentSize(),
            )
        val phase = if (look.wave && !still) rememberWavePhase() else null
        Canvas(Modifier.fillMaxSize()) {
            val stroke = RING_STROKE.toPx()
            val radius = min(size.width, size.height) / 2f - RING_INSET.toPx()
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)

            // Track
            drawArc(colors.surfaceContainerHighest, START_DEG, SWEEP_DEG, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            // Current temperature, drawn from 0° and turned to the start of the ring, so that the
            // gradient of "heater and pump" runs along the arc
            val sweep = (reached * SWEEP_DEG).coerceAtLeast(0.1f)
            val brush = when (look.role) {
                DialRole.Off -> SolidColor(colors.onSurfaceVariant.copy(alpha = 0.45f))
                DialRole.Heat -> SolidColor(status.heat.color)
                DialRole.Air -> SolidColor(status.air.color)
                // The last stop closes the circle: the round cap before 0° stays orange
                DialRole.Mix -> Brush.sweepGradient(
                    0f to status.heat.color,
                    (sweep / 360f) to status.air.color,
                    0.9f to status.air.color,
                    1f to status.heat.color,
                    center = center,
                )
            }
            rotate(START_DEG) {
                if (look.wave)
                    drawPath(
                        wavyArc(center, radius, sweep, radius * WAVE_AMPLITUDE, phase?.value ?: 0f),
                        brush,
                        style = Stroke(stroke * WAVE_STROKE, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                else
                    drawArc(brush, 0f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            // Steps of a running workflow, just inside the ring
            if (steps != null && steps.total > 0)
                drawStepRing(
                    steps,
                    center,
                    radius - STEP_RING_INSET.toPx(),
                    STEP_STROKE.toPx(),
                    STEP_STROKE_CURRENT.toPx(),
                    done = status.heat.color,
                    current = colors.primary,
                    open = colors.surfaceContainerHighest,
                )
            // Knob at the target (faded while locked)
            val angle = (START_DEG + fractionOf(shownTarget.toFloat()) * SWEEP_DEG) * (PI.toFloat() / 180f)
            val knob = Offset(center.x + radius * cos(angle), center.y + radius * sin(angle))
            drawCircle(colors.surface, radius = stroke * 0.92f, center = knob)
            drawCircle(
                when {
                    dragging != null -> colors.primary
                    locked -> colors.onSurfaceVariant.copy(alpha = 0.5f)
                    else -> colors.onSurface
                },
                radius = stroke * 0.67f,
                center = knob,
            )
        }

        // Middle: current temperature (or the target on devices without one), target, state, hint
        // Texts and room scale with the dial, so a smaller dial (landscape) keeps its layout and a
        // bigger one (tablet, desktop window, #117) does not look empty in the middle
        // (up to 300 dp by maxSize as before; beyond by the real width, which toggles beside the
        // dial or a narrow pane may keep below maxSize)
        val f = if (maxSize <= 300.dp)
            (maxSize.value / 300f).coerceIn(0.6f, 1f)
        else
            (minOf(maxSize, maxWidth).value / 300f).coerceIn(1f, MAX_TEXT_SCALE)
        fun TextStyle.scaled() = copy(fontSize = fontSize * f)
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 48.dp * f)) {
            val big = current?.roundToInt() ?: shownTarget
            Text(
                "$big°",
                style = VapoTheme.typography.dialNumber,
                // A large font must not push the number out of the ring
                fontSize = cappedSp(DIAL_NUMBER_SP * f, DIAL_NUMBER_MAX_SP * f, LocalDensity.current.fontScale),
                maxLines = 1,
                color = if (current == null) colors.onSurfaceVariant else colors.onSurface,
            )
            Text(
                s.targetLine(withUnit(shownTarget, unit)),
                style = MaterialTheme.typography.titleMedium.scaled(),
                color = if (dragging != null) colors.primary else colors.onSurfaceVariant,
                fontWeight = if (dragging != null) FontWeight.Bold else FontWeight.Normal,
            )
            // The device state as a plain colored line (mockup B of #58: no surface, the role color)
            Text(
                shownState?.text ?: stateLine,
                Modifier.padding(top = Spacing.xs),
                style = MaterialTheme.typography.titleSmall.scaled(),
                fontWeight = FontWeight.SemiBold,
                color = statusLineColor(shownState?.tone ?: look.tone(stateHighlighted)),
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
        // The gap at the bottom of the ring
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth(bottomWidth).padding(bottom = 6.dp)) { bottom() }
    }
}

/**
 * The segment ring of a running workflow on the same 270° as the dial: one segment per step with a
 * small gap, the running one wider. With more than [MAX_STEP_SEGMENTS] steps the segments would be
 * crumbs, so it becomes one arc: done part orange, rest grey.
 */
private fun DrawScope.drawStepRing(
    steps: DialSteps,
    center: Offset,
    radius: Float,
    stroke: Float,
    strokeCurrent: Float,
    done: Color,
    current: Color,
    open: Color,
) {
    val topLeft = Offset(center.x - radius, center.y - radius)
    val arcSize = Size(radius * 2, radius * 2)
    if (steps.total > MAX_STEP_SEGMENTS) {
        val doneSweep = SWEEP_DEG * steps.current.coerceIn(0, steps.total) / steps.total
        drawArc(open, START_DEG, SWEEP_DEG, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        if (doneSweep > 0f)
            drawArc(done, START_DEG, doneSweep, false, topLeft, arcSize, style = Stroke(strokeCurrent, cap = StrokeCap.Round))
        return
    }
    val each = SWEEP_DEG / steps.total
    for (i in 0 until steps.total) {
        val width = if (i == steps.current) strokeCurrent else stroke
        // A round cap reaches half the stroke past the end: take that off both ends, plus the gap
        val capDeg = Math.toDegrees((width / 2f / radius).toDouble()).toFloat()
        val sweep = each - STEP_GAP_DEG - 2 * capDeg
        val round = sweep > 0f
        val start = START_DEG + i * each + STEP_GAP_DEG / 2f + if (round) capDeg else 0f
        val color = when {
            i < steps.current -> done
            i == steps.current -> current
            else -> open
        }
        drawArc(
            color, start, if (round) sweep else (each - STEP_GAP_DEG).coerceAtLeast(0.5f), false, topLeft, arcSize,
            style = Stroke(width, cap = if (round) StrokeCap.Round else StrokeCap.Butt),
        )
    }
}

/**
 * Soft light behind the ring up to the current temperature, in [heat], or with [air] as a gradient
 * from [heat] to [air] along the arc (heater and pump, the same stops as the ring). The blurred layer
 * is only drawn again when [reached] or the colors change; pulsing changes nothing but the opacity
 * of the layer.
 */
@Composable
private fun DialGlow(heat: Color, air: Color?, reached: Float, pulse: Boolean, modifier: Modifier = Modifier) {
    val breath = rememberGlowBreath(pulse)
    Spacer(
        modifier
            .glowLayer(GLOW_BLUR) { breath?.value ?: glowStrength(reached) }
            .drawWithCache {
                val radius = min(size.width, size.height) / 2f - (GLOW_ROOM + RING_INSET).toPx()
                val topLeft = Offset(size.width / 2f - radius, size.height / 2f - radius)
                val arcSize = Size(radius * 2, radius * 2)
                val stroke = Stroke(RING_STROKE.toPx() * GLOW_WIDTH, cap = StrokeCap.Round)
                val sweep = (reached * SWEEP_DEG).coerceAtLeast(0.1f)
                // Like the ring: drawn from 0° and turned to the start, so the gradient runs along the arc;
                // the last stop closes the circle, the round cap before 0° stays orange
                val brush = if (air == null) SolidColor(heat)
                else Brush.sweepGradient(0f to heat, (sweep / 360f) to air, 0.9f to air, 1f to heat, center = Offset(size.width / 2f, size.height / 2f))
                onDrawBehind {
                    rotate(START_DEG) {
                        drawArc(brush, 0f, sweep, false, topLeft, arcSize, style = stroke)
                    }
                }
            },
    )
}

/** Phase of the wave on the ring, running from 0 to a full turn again and again. */
@Composable
private fun rememberWavePhase(): State<Float> = rememberInfiniteTransition(label = "wave").animateFloat(
    initialValue = 0f,
    targetValue = 2f * PI.toFloat(),
    animationSpec = infiniteRepeatable(tween(1_600, easing = LinearEasing)),
    label = "phase",
)

/** An arc from 0° over [sweep] degrees that swings by [amplitude] around [radius]. */
private fun wavyArc(center: Offset, radius: Float, sweep: Float, amplitude: Float, phase: Float): Path {
    val steps = max(2, (sweep / 2f).roundToInt())
    val path = Path()
    for (i in 0..steps) {
        val degrees = sweep * i / steps
        val r = radius + amplitude * sin(degrees / WAVE_DEG * 2f * PI.toFloat() - phase)
        val angle = degrees * (PI.toFloat() / 180f)
        val x = center.x + r * cos(angle)
        val y = center.y + r * sin(angle)
        if (i == 0)
            path.moveTo(x, y)
        else
            path.lineTo(x, y)
    }
    return path
}
