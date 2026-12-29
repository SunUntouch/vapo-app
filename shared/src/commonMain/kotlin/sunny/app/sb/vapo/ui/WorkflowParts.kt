package sunny.app.sb.vapo.ui

import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.util.formatDurationReadable
import sunny.app.sb.vapo.workflow.SegmentKind
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowLock
import sunny.app.sb.vapo.workflow.canStartWithBalloons
import sunny.app.sb.vapo.workflow.sequenceSegments

/*
 * Small building blocks shared by the workflow views of the control page and the workflows tab:
 * temperature profile, stage chips, star, lock and the ⋮ menu.
 */

/** "≥ 2:30" (fixed times without heat-up), or "" when the workflow has no fixed times. */
fun Workflow.durationLabel(): String = if (fixedDurationSec > 0) "≥ " + formatDurationReadable(fixedDurationSec) else ""

/** One line with device, steps, duration and usage, e.g. "Volcano · 4 steps · ≥ 2:30 · used 3×". */
fun Workflow.metaLine(s: Strings): String = listOfNotNull(
    model?.let { s.shortModelName(it) } ?: s.allDevices,
    s.stepCount(steps.size),
    durationLabel().ifEmpty { null },
    runCount.takeIf { it > 0 }?.let { s.usedTimes(it) },
).joinToString(" · ")

/**
 * The target temperatures as small bars (a step chart), so the shape of a workflow (rising stairs,
 * one level, …) is visible at a glance. Nothing is drawn for a workflow without targets.
 */
@Composable
fun TempProfile(profile: List<Double>, modifier: Modifier = Modifier.fillMaxWidth().height(22.dp)) {
    if (profile.isEmpty())
        return
    val bar = MaterialTheme.colorScheme.primary
    // A little room below the lowest and above the highest value, so a single level is half high
    val low = profile.min() - 10
    val high = profile.max() + 5
    Canvas(modifier) {
        val width = size.width / profile.size
        profile.forEachIndexed { i, celsius ->
            val h = (((celsius - low) / (high - low)).toFloat() * size.height).coerceAtLeast(2f)
            // Rounded bars with a small gap, slightly see-through so the card color shines through
            drawRoundRect(
                bar.copy(alpha = 0.85f),
                topLeft = Offset(i * width + 2f, size.height - h),
                size = Size(width - 4f, h),
                cornerRadius = CornerRadius(4.dp.toPx()),
            )
        }
    }
}

/**
 * The steps as a thin colored bar (heating, pumping with or without heat, waiting, boost), each piece as wide as its
 * [sunny.app.sb.vapo.workflow.SequenceSegment.weight]. The tags below name the temperatures, so color is not the only signal.
 */
@Composable
fun SequenceBar(workflow: Workflow, modifier: Modifier = Modifier) {
    val segments = remember(workflow.steps) { workflow.sequenceSegments() }
    if (segments.isEmpty())
        return
    val status = VapoTheme.status
    val waiting = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier.fillMaxWidth().height(SEQUENCE_BAR_HEIGHT)) {
        // Many segments (long repeats) shrink the gap instead of eating the whole bar
        val gap = minOf(SEQUENCE_GAP.toPx(), size.width / segments.size / 3f)
        val unit = (size.width - gap * (segments.size - 1)) / segments.sumOf { it.weight.toDouble() }.toFloat()
        var x = 0f
        segments.forEach { segment ->
            val width = segment.weight * unit
            val brush = when (segment.kind)
            {
                SegmentKind.Heat -> SolidColor(status.heat.color)
                SegmentKind.Air -> SolidColor(status.air.color)
                // Heater and pump together: from orange to cyan, like the ring of the control page
                SegmentKind.HeatAir -> Brush.horizontalGradient(listOf(status.heat.color, status.air.color), startX = x, endX = x + width)
                SegmentKind.Wait -> SolidColor(waiting)
                SegmentKind.Boost -> SolidColor(status.warn.color)
            }
            drawRoundRect(brush, topLeft = Offset(x, 0f), size = Size(width, size.height), cornerRadius = CornerRadius(SEQUENCE_RADIUS.toPx()))
            x += width + gap
        }
    }
}

private val SEQUENCE_BAR_HEIGHT = 10.dp
private val SEQUENCE_GAP = 3.dp
private val SEQUENCE_RADIUS = 3.dp

/** The temperature stages as small tags plus "pump icon n×" for the pump steps. */
@Composable
fun StageChips(workflow: Workflow, unit: TempUnit, modifier: Modifier = Modifier) {
    // Consecutive equal targets are shown once
    val stages = workflow.targetProfile.fold(emptyList<Double>()) { acc, t -> if (acc.lastOrNull() == t) acc else acc + t }
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        stages.forEach { celsius ->
            Tag { Text("${unit.whole(celsius)}°", style = MaterialTheme.typography.labelMedium) }
        }
        if (workflow.pumpCount > 0)
            Tag {
                VIcon(VapoIcons.Air, size = 14.dp)
                Text("${workflow.pumpCount}×", style = MaterialTheme.typography.labelMedium)
            }
    }
}

/** A small label with a soft background, e.g. one temperature of a workflow. */
@Composable
private fun Tag(content: @Composable RowScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(VapoTheme.shapes.extraSmall),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.s, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** Label of the second start mode: the opposite of the workflow's "heater off at the end". */
fun otherStartLabel(workflow: Workflow, s: Strings) = if (workflow.heaterOffAtEnd) s.startKeepHeater else s.startHeaterOff

/** Star toggle (works for every lock level): filled gold = favorite. */
@Composable
fun FavoriteButton(workflow: Workflow, onToggle: (Boolean) -> Unit) =
    IconToggleButton(checked = workflow.favorite, onCheckedChange = onToggle, modifier = Modifier.behindTour()) {
        VIcon(
            if (workflow.favorite) VapoIcons.StarFilled else VapoIcons.Star,
            strings.favorite,
            size = 22.dp,
            tint = if (workflow.favorite) FAVORITE_COLOR else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

/** Gold of the favorite star (the same in light and dark mode, like the star emoji was). */
val FAVORITE_COLOR = androidx.compose.ui.graphics.Color(0xFFF5B400)

/** An entry of a ⋮ menu or a row of buttons: icon, label and what it does. */
class MenuEntry(val icon: ImageVector, val label: String, val action: () -> Unit)

/**
 * Shows how far the workflow is locked and opens the choice of all three levels (like the alarm
 * lock of Smart Sunrise). An unlocked workflow shows the open lock faintly.
 */
@Composable
fun LockButton(lock: WorkflowLock, onChange: (WorkflowLock) -> Unit) {
    val s = strings
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(
            lockIcon(lock),
            lockLabel(lock, s),
            { open = true },
            tint = if (lock == WorkflowLock.None) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f) else MaterialTheme.colorScheme.primary,
            size = 22.dp,
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            WorkflowLock.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(lockLabel(option, s)) },
                    leadingIcon = { VIcon(lockIcon(option)) },
                    trailingIcon = if (option == lock) ({ VIcon(VapoIcons.Check) }) else null,
                    onClick = { onChange(option); open = false },
                )
            }
        }
    }
}

// A shield for what only protects, and a closed lock for what holds the workflow as it is
private fun lockIcon(lock: WorkflowLock) = when (lock) {
    WorkflowLock.None -> VapoIcons.LockOpen
    WorkflowLock.Delete -> VapoIcons.Shield
    WorkflowLock.Full -> VapoIcons.Lock
}

private fun lockLabel(lock: WorkflowLock, s: Strings) = when (lock) {
    WorkflowLock.None -> s.lockNone
    WorkflowLock.Delete -> s.lockDelete
    WorkflowLock.Full -> s.lockFull
}

/**
 * ⋮ menu of a workflow: edit (not when fully locked), copy, delete (not when protected) and, in the
 * own order, move up/down. Null callbacks leave their entry out.
 */
@Composable
fun WorkflowMenu(
    workflow: Workflow,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    /** Second start mode: start once with the opposite "heater off at the end"; null = not possible now. */
    onRunOther: (() -> Unit)? = null,
    runOtherEnabled: Boolean = true,
    /** Further entries (label, action), e.g. share, copy as text, QR code. */
    extra: List<MenuEntry> = emptyList(),
) {
    val s = strings
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(VapoIcons.MoreVert, s.more, { open = true }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onRunOther != null)
                DropdownMenuItem(
                    text = { Text(otherStartLabel(workflow, s)) },
                    leadingIcon = { VIcon(VapoIcons.PlayArrow) },
                    enabled = runOtherEnabled,
                    onClick = { open = false; onRunOther() },
                )
            DropdownMenuItem(text = { Text(s.edit) }, leadingIcon = { VIcon(VapoIcons.Edit) }, enabled = workflow.canEdit, onClick = { open = false; onEdit() })
            DropdownMenuItem(text = { Text(s.copy) }, leadingIcon = { VIcon(VapoIcons.ContentCopy) }, onClick = { open = false; onCopy() })
            DropdownMenuItem(text = { Text(s.delete) }, leadingIcon = { VIcon(VapoIcons.Delete) }, enabled = workflow.canDelete, onClick = { open = false; onDelete() })
            if (onMoveUp != null)
                DropdownMenuItem(text = { Text(s.moveUp) }, leadingIcon = { VIcon(VapoIcons.ArrowUpward) }, onClick = { open = false; onMoveUp() })
            if (onMoveDown != null)
                DropdownMenuItem(text = { Text(s.moveDown) }, leadingIcon = { VIcon(VapoIcons.ArrowDownward) }, onClick = { open = false; onMoveDown() })
            extra.forEach { e ->
                DropdownMenuItem(text = { Text(e.label) }, leadingIcon = { VIcon(e.icon) }, onClick = { open = false; e.action() })
            }
        }
    }
}

/** The running workflow (id) and how to stop it; provided once by VapoApp for every ▶ button. */
class RunningWorkflow(
    val id: String?,
    val stop: () -> Unit,
    /** Third start mode: run, keep heating for the given minutes, then heater off; null = not available. */
    val startThenHeaterOff: ((Workflow, Int) -> Unit)? = null,
    /** Minutes offered in its dialog (the last choice). */
    val lastDelayMin: Int = 5,
)

val LocalRunningWorkflow = androidx.compose.runtime.compositionLocalOf { RunningWorkflow(null, {}) }

/**
 * Start button of a workflow in the lists and on the detail page: [StartSplitButton] with the ways to start in
 * its menu (the workflow's own "heater off at the end" first, marked as default, the opposite one,
 * "heater off later" and, for a workflow with exactly one balloon step, "start with 2…5 balloons").
 * While this workflow runs it becomes a stop button.
 *
 * @param onStartWithBalloons starts once with n balloons (see [canStartWithBalloons]); null = no
 *   such entries.
 * @param fill takes the whole width (detail page) instead of only what it needs (cards).
 * @param iconOnly ▶ without the word, for one-line entries (see [StartSplitButton]).
 * @param tonal the quiet color, for a list with many of them.
 */
@Composable
fun WorkflowStartButton(
    workflow: Workflow,
    enabled: Boolean,
    onStart: () -> Unit,
    /** Starts once with the opposite "heater off at the end". */
    onStartOther: () -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    iconOnly: Boolean = false,
    tonal: Boolean = false,
    onStartWithBalloons: ((Int) -> Unit)? = null,
) {
    val s = strings
    val running = LocalRunningWorkflow.current
    var delayOpen by remember { mutableStateOf(false) }
    val delayed = running.startThenHeaterOff
    val default = if (workflow.heaterOffAtEnd) s.startHeaterOff else s.startKeepHeater
    val variants = listOfNotNull(
        MenuEntry(VapoIcons.PlayArrow, default + s.defaultSuffix, onStart),
        MenuEntry(VapoIcons.PlayArrow, otherStartLabel(workflow, s), onStartOther),
        delayed?.let { MenuEntry(VapoIcons.Timer, s.startHeaterLater) { delayOpen = true } },
    ) + balloonStarts(workflow, s, onStartWithBalloons)
    StartSplitButton(
        s.start,
        onStart,
        variants,
        modifier,
        enabled = enabled,
        running = running.id == workflow.id,
        onStop = running.stop,
        fill = fill,
        iconOnly = iconOnly,
        tonal = tonal,
    )
    if (delayOpen && delayed != null)
        HeaterOffDelayDialog(running.lastDelayMin, onStart = { minutes -> delayOpen = false; delayed(workflow, minutes) }, onDismiss = { delayOpen = false })
}

/** Balloon counts offered in the start menu (#44). */
private val BALLOON_STARTS = 2..5

/** Menu entries "start with n balloons", empty if [onStart] is null or the workflow does not qualify. */
private fun balloonStarts(workflow: Workflow, s: Strings, onStart: ((Int) -> Unit)?): List<MenuEntry> =
    if (onStart == null || !workflow.canStartWithBalloons()) emptyList()
    else BALLOON_STARTS.map { n -> MenuEntry(VapoIcons.Balloon, s.startWithBalloons(n)) { onStart(n) } }

/** Asks how long to keep heating after the run before the heater switches off (1–30 min). */
@Composable
private fun HeaterOffDelayDialog(initial: Int, onStart: (Int) -> Unit, onDismiss: () -> Unit) {
    val s = strings
    var minutes by remember { mutableStateOf(initial.coerceIn(1, 30)) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.heaterOffDelayTitle) },
        text = {
            androidx.compose.foundation.layout.Column {
                Text(s.heaterOffDelayText(minutes))
                androidx.compose.material3.Slider(
                    value = minutes.toFloat(),
                    onValueChange = { minutes = it.roundToInt() },
                    valueRange = 1f..30f,
                    steps = 28,
                    modifier = Modifier.sliderText(s.minutes(minutes), s.heaterOffDelayTitle),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onStart(minutes) }) { Text(s.start) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}
