package sunny.app.sb.vapo.ui

import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.ui.tour.tourTarget
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.theme.StatusRole
import sunny.app.sb.vapo.util.formatDurationReadable

/** Size of a round switch next to the dial (inbox/vapo-app#56). */
val DIAL_TOGGLE_SIZE = 48.dp

/** Size of the round switches next to the start button in the bar layout (large font). */
val BAR_TOGGLE_SIZE = 56.dp

/** Room around a switch for its countdown ring. */
private val COUNTDOWN_PAD = 6.dp
private val COUNTDOWN_STROKE = 3.dp
private val OFF_BORDER = 1.5.dp
private val GLOW = 10.dp
private const val DISABLED_ALPHA = 0.38f

/**
 * Centre of the switches in the dial's square, as a share of its size: just outside the ends of the
 * arc, at the height of the gap button (measured in the accepted mockup, 290 dp dial: (6, 262) and
 * (284, 262)).
 */
internal const val DIAL_TOGGLE_X = 0.02f
internal const val DIAL_TOGGLE_Y = 0.903f

/**
 * Heater and pump as the user changes them: the wanted value at once (sent conflated, see
 * [LiveState]), the state text for the screen reader and the pump's auto-stop countdown. Shared by
 * the big switches and the round ones at the dial, so both behave alike.
 */
class DeviceSwitches(
    val heater: LiveState<Boolean>,
    val pump: LiveState<Boolean>,
    /** "off" / "ready" / "on" of the heater. */
    val heaterState: String,
    /** "off" / "42 s left" / "on" of the pump. */
    val pumpState: String,
    /** Seconds until the pump stops by itself, null = no limit running or pump off. */
    val pumpLeft: Int?,
    /** Full length of that limit in seconds. */
    val pumpTotal: Int?,
)

/** The [DeviceSwitches] of [state]; the pump goes through [VapoController.setPumpManual], so the balloon limit stays. */
@Composable
fun rememberDeviceSwitches(state: VaporizerState, controller: VapoController): DeviceSwitches {
    val s = strings
    val pumpLeft by controller.pumpAutoStopInSec.collectAsState()
    val pumpTotal by controller.pumpAutoStopTotalSec.collectAsState()
    val heater = rememberLiveState(state.heaterOn) { on -> controller.setHeaterOn(on) }
    val pump = rememberLiveState(state.pumpOn) { on -> controller.setPumpManual(on) }
    val left = pumpLeft?.takeIf { state.pumpOn && pump.value }
    val heaterState = when {
        !heater.value -> s.off
        state.heaterOn && state.setpointReached -> s.toggleReady
        else -> s.on
    }
    val pumpState = when {
        !pump.value -> s.off
        left != null -> s.toggleLeft(formatDurationReadable(left))
        else -> s.on
    }
    return DeviceSwitches(heater, pump, heaterState, pumpState, left, pumpTotal)
}

/**
 * A round symbol switch (#56): off = outline in the [role] color, on = filled with the role and a
 * soft glow. [progress] draws a draining ring around it (pump auto-stop); [caption] stands small
 * below it. Disabled (no connection, locked by a workflow) it fades out.
 */
@Composable
fun DialToggle(
    icon: ImageVector,
    role: StatusRole,
    name: String,
    stateText: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pending: Boolean = false,
    caption: String? = null,
    progress: Float? = null,
    size: Dp = DIAL_TOGGLE_SIZE,
) {
    val colors = MaterialTheme.colorScheme
    val track = colors.surfaceContainerHighest
    Column(modifier.alpha(if (enabled) 1f else DISABLED_ALPHA), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size + COUNTDOWN_PAD * 2), contentAlignment = Alignment.Center) {
            if (progress != null)
                Canvas(Modifier.size(size + COUNTDOWN_PAD * 2)) {
                    val stroke = COUNTDOWN_STROKE.toPx()
                    val inset = stroke / 2f
                    val arcSize = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke)
                    val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                    drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
                    drawArc(role.color, -90f, 360f * progress.coerceIn(0f, 1f), false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
            Surface(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier
                    .size(size)
                    .then(if (checked && enabled) Modifier.shadow(GLOW, CircleShape, ambientColor = role.color, spotColor = role.color) else Modifier)
                    .semantics {
                        contentDescription = name
                        stateDescription = stateText
                    },
                enabled = enabled,
                shape = CircleShape,
                color = if (checked) role.color else colors.surfaceContainerHigh,
                contentColor = if (checked) role.onColor else role.color,
                border = if (checked) null else BorderStroke(OFF_BORDER, colors.outlineVariant),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (pending)
                        CircularProgressIndicator(Modifier.size(size * 0.4f), color = if (checked) role.onColor else role.color, strokeWidth = 2.dp)
                    else
                        VIcon(icon, size = size * 0.5f)
                }
            }
        }
        if (caption != null)
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall,
                color = if (checked || progress != null) role.color else colors.onSurfaceVariant,
                maxLines = 1,
            )
    }
}

/** The heater as a [DialToggle]; [captionAlways] off = no caption (bar layout). */
@Composable
fun HeaterDialToggle(switches: DeviceSwitches, enabled: Boolean, size: Dp = DIAL_TOGGLE_SIZE, captionAlways: Boolean = true) {
    val s = strings
    val usage = LocalUsage.current
    val on = switches.heater.value
    Box(Modifier.behindTour().tourTarget(TutorialTargets.HEATER)) { DialToggle(
        if (on) VapoIcons.LocalFireDepartmentFilled else VapoIcons.LocalFireDepartment,
        VapoTheme.status.heat,
        s.heaterName,
        if (switches.heater.isPending) s.sending else switches.heaterState,
        on,
        { v -> usage?.action("heater.ring"); switches.heater.set(v) },
        enabled = enabled,
        pending = switches.heater.isPending,
        caption = if (!captionAlways) null else if (on) switches.heaterState else s.heaterName,
        size = size,
    ) }
}

/**
 * The heater as a pill over the full width with name and state, for the narrow bar layout of a device
 * without a pump (Venty, #121). Same colors, glow and behavior as the round [HeaterDialToggle].
 */
@Composable
fun HeaterWideToggle(switches: DeviceSwitches, enabled: Boolean, modifier: Modifier = Modifier) {
    val s = strings
    val usage = LocalUsage.current
    val colors = MaterialTheme.colorScheme
    val role = VapoTheme.status.heat
    val on = switches.heater.value
    val pending = switches.heater.isPending
    val stateText = if (pending) s.sending else switches.heaterState
    Surface(
        checked = on,
        onCheckedChange = { v -> usage?.action("heater.ring"); switches.heater.set(v) },
        modifier = Modifier.behindTour().then(modifier)
            .tourTarget(TutorialTargets.HEATER)
            .fillMaxWidth()
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .then(if (on && enabled) Modifier.shadow(GLOW, CircleShape, ambientColor = role.color, spotColor = role.color) else Modifier)
            .semantics {
                contentDescription = s.heaterName
                stateDescription = stateText
            },
        enabled = enabled,
        shape = CircleShape,
        color = if (on) role.color else colors.surfaceContainerHigh,
        contentColor = if (on) role.onColor else role.color,
        border = if (on) null else BorderStroke(OFF_BORDER, colors.outlineVariant),
    ) {
        Row(
            Modifier.heightIn(min = BAR_TOGGLE_SIZE).padding(horizontal = Spacing.m),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (pending)
                CircularProgressIndicator(Modifier.size(BAR_TOGGLE_SIZE * 0.4f), color = if (on) role.onColor else role.color, strokeWidth = 2.dp)
            else
                VIcon(if (on) VapoIcons.LocalFireDepartmentFilled else VapoIcons.LocalFireDepartment, size = BAR_TOGGLE_SIZE * 0.5f)
            Text("${s.heaterName} · $stateText", style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
    }
}

/** The pump as a [DialToggle], with the auto-stop countdown as a ring and seconds below. */
@Composable
fun PumpDialToggle(switches: DeviceSwitches, enabled: Boolean, size: Dp = DIAL_TOGGLE_SIZE, captionAlways: Boolean = true) {
    val s = strings
    val usage = LocalUsage.current
    val on = switches.pump.value
    val left = switches.pumpLeft
    val total = switches.pumpTotal
    Box(Modifier.behindTour().tourTarget(TutorialTargets.PUMP)) { DialToggle(
        VapoIcons.Air,
        VapoTheme.status.air,
        s.pumpName,
        if (switches.pump.isPending) s.sending else switches.pumpState,
        on,
        { v -> usage?.action("pump.ring"); switches.pump.set(v) },
        enabled = enabled,
        pending = switches.pump.isPending,
        caption = when {
            left != null -> formatDurationReadable(left)
            !captionAlways -> null
            on -> s.on
            else -> s.pumpName
        },
        progress = if (left != null && total != null && total > 0) left.toFloat() / total else null,
        size = size,
    ) }
}

/**
 * Places [dial] in the middle of the full width and [start] / [end] just outside the ends of its arc,
 * at the height of the gap button (#56, variant A). The switches are part of this layout, not offsets
 * of the dial, so they still get taps where they stick out of the dial's square. The height grows by
 * what hangs below the dial (caption).
 */
@Composable
fun DialWithToggles(start: @Composable () -> Unit, end: (@Composable () -> Unit)?, dial: @Composable () -> Unit) {
    val pad = DIAL_TOGGLE_SIZE / 2 + COUNTDOWN_PAD
    Layout(contents = listOf(dial, start, end ?: {})) { (dialMeasurables, startMeasurables, endMeasurables), constraints ->
        val width = constraints.maxWidth
        val dialPlaceable = dialMeasurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val loose = Constraints(maxWidth = width)
        val startPlaceable = startMeasurables.firstOrNull()?.measure(loose)
        val endPlaceable = endMeasurables.firstOrNull()?.measure(loose)
        val dialSize = dialPlaceable.width
        val dialX = (width - dialSize) / 2
        // The switch's button (not its caption) is centred on the share point
        val top = (dialPlaceable.height * DIAL_TOGGLE_Y).roundToInt() - pad.roundToPx()
        val height = maxOf(dialPlaceable.height, top + (startPlaceable?.height ?: 0), top + (endPlaceable?.height ?: 0))
        /** Left edge of a switch centred at [centreX], kept inside the layout. */
        fun leftOf(placeable: androidx.compose.ui.layout.Placeable, centreX: Int) =
            (centreX - placeable.width / 2).coerceIn(0, (width - placeable.width).coerceAtLeast(0))
        layout(width, height) {
            dialPlaceable.place(dialX, 0)
            startPlaceable?.place(leftOf(startPlaceable, dialX + (dialSize * DIAL_TOGGLE_X).roundToInt()), top)
            endPlaceable?.place(leftOf(endPlaceable, dialX + (dialSize * (1f - DIAL_TOGGLE_X)).roundToInt()), top)
        }
    }
}

/** Narrowest middle of [BarToggleRow] that still shows the workflow name next to the arrow (#121). */
val BAR_START_MIN_WIDTH = 200.dp

/** Width one switch of [BarToggleRow] takes, with the room for its countdown ring. */
private val BAR_TOGGLE_SLOT = BAR_TOGGLE_SIZE + COUNTDOWN_PAD * 2

/**
 * Width the start button gets between heater and pump in a [BarToggleRow] of [rowWidth], with
 * [gap] between the three.
 */
fun barMiddleWidth(rowWidth: Dp, gap: Dp): Dp = (rowWidth - BAR_TOGGLE_SLOT * 2 - gap * 2).coerceAtLeast(0.dp)

/** True if the start button gets its own full-width line below heater and pump in a row of [rowWidth]. */
fun barStartOnOwnLine(rowWidth: Dp, gap: Dp): Boolean = barMiddleWidth(rowWidth, gap) < BAR_START_MIN_WIDTH

/**
 * Bar layout (large font): heater · start · pump in one row (#56). The switches only show a symbol,
 * so they do not grow with the font; [middle] (the workflow start) takes the rest, or a gap when null.
 * When less than [BAR_START_MIN_WIDTH] is left for it (narrow window, #121), the start button takes
 * its own full-width line below heater (left) and pump (right) instead. Without a pump the heater
 * takes the full width of its line there too ([HeaterWideToggle]).
 */
@Composable
fun BarToggleRow(switches: DeviceSwitches, withPump: Boolean, enabled: Boolean, middle: (@Composable (Modifier) -> Unit)?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = barStartOnOwnLine(maxWidth, Spacing.s)
        val ownLine = middle != null && narrow
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            if (narrow && !withPump)
                HeaterWideToggle(switches, enabled)
            else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                HeaterDialToggle(switches, enabled, BAR_TOGGLE_SIZE, captionAlways = false)
                Box(Modifier.weight(1f).heightIn(min = BAR_TOGGLE_SLOT), contentAlignment = Alignment.Center) {
                    if (!ownLine)
                        middle?.invoke(Modifier.fillMaxWidth())
                }
                if (withPump)
                    PumpDialToggle(switches, enabled, BAR_TOGGLE_SIZE, captionAlways = false)
                else
                    Spacer(Modifier.size(BAR_TOGGLE_SLOT))
            }
            if (ownLine)
                middle(Modifier.fillMaxWidth())
        }
    }
}
