package sunny.app.sb.vapo.ui

import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.ui.tour.TourSlot
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.ui.tour.tourTarget
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.cancelBalloonMeasure
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.withoutBalloon
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.WorkflowRepository

/** Less room than this for the chips next to "Balloons…", and the button goes below them. */
private val MIN_CHIPS_WIDTH = 180.dp

/**
 * [row], which scrolls sideways, with [button] fixed at its end. Where that would leave the row less than [MIN_CHIPS_WIDTH]
 * (narrow window, large font), the button gets a line of its own. Inside the scrolling row it was out of sight
 * as soon as one balloon was measured (inbox/vapo-app#131).
 */
@Composable
private fun RowWithFixedButton(row: @Composable () -> Unit, button: @Composable () -> Unit, modifier: Modifier = Modifier) =
    Layout(
        content = {
            // One element each, whatever the content is made of
            Box { row() }
            Box { button() }
        },
        modifier = modifier,
    ) { (rowBox, buttonBox), constraints ->
        // As wide as the row runs over its edges, so the chips disappear right at the button
        val gap = Spacing.l.roundToPx()
        val end = buttonBox.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val besideButton = constraints.maxWidth - end.width - gap
        val stacked = besideButton < MIN_CHIPS_WIDTH.roundToPx()
        val chips = rowBox.measure(Constraints(maxWidth = if (stacked) constraints.maxWidth else besideButton))
        val width = constraints.maxWidth
        val height = if (stacked) chips.height + end.height else maxOf(chips.height, end.height)
        layout(width, height) {
            chips.placeRelative(0, if (stacked) 0 else (height - chips.height) / 2)
            end.placeRelative(width - end.width, if (stacked) chips.height else (height - end.height) / 2)
        }
    }

/**
 * Balloon choice for the manual pump on the control page: "no limit" (default), one chip per
 * measured balloon, and "Balloons…" for measuring and managing them, which is always in sight.
 */
@Composable
fun BalloonChips(settings: AppSettings, onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit, onManage: () -> Unit) {
    val s = strings
    val usable = settings.balloons.filter { it.stopMs > 0 }
    val chosen = usable.firstOrNull { it.id == settings.manualBalloonId }
    RowWithFixedButton(
        modifier = Modifier.fillMaxWidth().tourTarget(TutorialTargets.BALLOON_CHIPS),
        row = {
            Row(Modifier.edgeScroll(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                VIcon(VapoIcons.Balloon, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                FilterChip(
                    selected = chosen == null,
                    onClick = { onUpdateSettings { it.copy(manualBalloonId = null) } },
                    modifier = Modifier.behindTour(),
                    label = { Text(s.balloonNoLimit) },
                )
                usable.forEach { b ->
                    FilterChip(
                        selected = chosen?.id == b.id,
                        onClick = { onUpdateSettings { it.copy(manualBalloonId = b.id) } },
                        modifier = Modifier.behindTour(),
                        label = { Text("${b.name} · ${s.secTenths(b.stopMs)}") },
                    )
                }
            }
        },
        button = {
            TextButton(onClick = onManage, modifier = Modifier.behindTour().tourTarget(TutorialTargets.BALLOON_MANAGE)) { Text(s.balloonManage) }
        },
    )
}

/**
 * The [BalloonSheet] while [open]. A running measurement always opens it: the pump runs until somebody taps "full" or
 * "cancel", so both have to be on the screen, also when the app comes back without knowing that the sheet was open.
 *
 * Belongs to the app, not to the control page: a finished recording or an import opens the workflows tab meanwhile, and
 * the sheet has to stay in front of it (inbox/vapo-app#145). Measuring needs a connection and no running workflow.
 */
@Composable
fun BalloonSheetHost(
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    controller: VapoController,
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    workflows: WorkflowRepository,
) {
    val device = controller.activeDevice.collectAsState().value?.takeIf { Capability.Pump in it.capabilities } ?: return
    // Not the time itself, which would build this anew ten times a second
    val measuring by remember(controller) { controller.balloonMeasureMs.map { it != null }.distinctUntilChanged() }
        .collectAsState(controller.balloonMeasureMs.value != null)
    val currentOnOpen by rememberUpdatedState(onOpen)
    LaunchedEffect(measuring) {
        if (measuring)
            currentOnOpen(true)
    }
    if (!open)
        return
    // Per device: collectAsState() would show the connection of the one before for a moment (#17)
    val connection by key(device) { device.connectionState.collectAsState() }
    val run by controller.workflowRunner.state.collectAsState()
    val ready = connection == ConnectionState.Connected && run !is RunState.Running
    BalloonSheet(controller, settings, onUpdateSettings, workflows, ready, onDismiss = { onOpen(false) })
}

/**
 * Measuring and managing balloons. A measurement runs the pump until "full" is tapped; a new
 * balloon then gets a name, an existing one gets the measurement added (averaged). Every change is
 * passed on to the workflows that use the balloon.
 *
 * No cards with switches in this sheet (they froze the sheet on HyperOS, see docs/troubleshooting.md).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BalloonSheet(
    controller: VapoController,
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    workflows: WorkflowRepository,
    connected: Boolean,
    onDismiss: () -> Unit,
) {
    val s = strings
    val measuring by controller.balloonMeasureMs.collectAsState()
    val stands by controller.balloonMeasureStands.collectAsState()
    /** Measured time of a new balloon that waits for its name. */
    var newMs by rememberSaveable { mutableStateOf<Long?>(null) }
    /** The ids of the balloons being renamed and deleted, null = that dialog is closed. */
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }

    /** Stores a changed balloon and updates the workflow steps linked to it. */
    val save: (BalloonProfile) -> Unit = { profile ->
        onUpdateSettings { st -> st.copy(balloons = st.balloons.map { if (it.id == profile.id) profile else it }) }
        workflows.syncBalloon(profile)
    }

    ModalBottomSheet(sheetMaxWidth = Dp.Unspecified, sheetState = rememberPageSheetState(), onDismissRequest = {
        // Closing the sheet must not leave the pump running
        controller.cancelBalloonMeasure()
        onDismiss()
    }) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 24.dp)
                // Seen by the tour: the sheet is open
                .tourTarget(TutorialTargets.BALLOON_SHEET),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The tour's card for the balloon steps (the overlay cannot draw into the sheet); when the
            // tour moves on to the control page, the sheet closes
            TourSlot(TutorialTargets.BALLOON_SHEET) {
                controller.cancelBalloonMeasure()
                onDismiss()
            }
            Text(s.balloons, style = MaterialTheme.typography.headlineSmall)
            val ms = measuring
            if (ms != null) {
                // Running measurement: live time, a big "full" button and cancel
                Text(if (stands) s.balloonMeasureStands else s.balloonMeasuring, style = MaterialTheme.typography.titleMedium)
                Text(s.secTenths(ms), fontSize = 48.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        val measured = settings.balloons.firstOrNull { it.id == controller.measuredBalloonId }
                        val done = controller.finishBalloonMeasure()
                        when {
                            done == null -> Unit
                            // Also when the balloon was removed meanwhile: the time is not lost
                            measured == null -> newMs = done
                            else -> save(measured.withMeasurement(done))
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                ) { IconLabel(VapoIcons.Balloon, s.balloonFull, size = 26.dp, style = MaterialTheme.typography.titleLarge) }
                OutlinedButton(
                    onClick = controller::cancelBalloonMeasure,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.cancel) }
            } else {
                Text(s.balloonLimitHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!connected)
                    Text(s.balloonNeedsConnection, color = MaterialTheme.colorScheme.error)
                settings.balloons.forEach { b ->
                    HorizontalDivider()
                    BalloonEntry(
                        b,
                        connected,
                        onMeasure = { controller.startBalloonMeasure(b.id) },
                        onChange = save,
                        onRename = { renaming = b.id },
                        onDelete = { deleting = b.id },
                    )
                }
                HorizontalDivider()
                Text(s.balloonHowTo, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { controller.startBalloonMeasure() }, enabled = connected, modifier = Modifier.fillMaxWidth()) { Text(s.balloonMeasureNew) }
            }
        }
    }

    newMs?.let { ms ->
        NameDialog(
            initial = s.balloonDefaultName(settings.balloons.size + 1),
            onSave = { name ->
                val profile = BalloonProfile(name = name, measurementsMs = listOf(ms))
                onUpdateSettings { it.copy(balloons = it.balloons + profile) }
                newMs = null
            },
            onDismiss = { newMs = null },
        )
    }
    settings.balloons.firstOrNull { it.id == renaming }?.let { b ->
        NameDialog(
            initial = b.name,
            onSave = { name ->
                save(b.copy(name = name))
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }
    settings.balloons.firstOrNull { it.id == deleting }?.let { b ->
        AppDialog(
            onDismissRequest = { deleting = null },
            text = { Text(s.balloonDeleteQuestion(b.name)) },
            confirmButton = {
                TextButton(onClick = {
                    // Workflows keep the last time of their step, the manual limit falls back to "none";
                    // a deletion marker keeps the history sync from bringing it back
                    onUpdateSettings { st -> st.withoutBalloon(b.id, sunny.app.sb.vapo.util.currentTimeMillis()) }
                    deleting = null
                }) { Text(s.delete) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(s.cancel) } },
        )
    }
}

/** One balloon: name, mean time, stop point with its own margin slider, measurements. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BalloonEntry(
    b: BalloonProfile,
    connected: Boolean,
    onMeasure: () -> Unit,
    onChange: (BalloonProfile) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val s = strings
    // Local slider value; stored (and passed to the workflows) when the finger lifts
    var percent by remember(b.id, b.stopPercent) { mutableStateOf(b.stopPercent.toFloat()) }
    val shown = b.copy(stopPercent = percent.roundToInt())
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(b.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onRename) { Text(s.rename) }
            IconAction(VapoIcons.Delete, s.delete, onDelete, tint = MaterialTheme.colorScheme.error)
        }
        Text(s.balloonSummary(s.secTenths(b.fillMs), b.measurementsMs.size))
        // Safety margin: label with − value + for exact steps, the slider for quick changes
        Text(s.balloonStopPoint, style = MaterialTheme.typography.titleSmall)
        StepperGroup(
            shown.stopPercent,
            { v -> onChange(b.copy(stopPercent = v)) },
            BalloonProfile.MIN_STOP_PERCENT..100,
            "%",
        )
        StepSlider(
            value = percent,
            onValueChange = { percent = it.roundToInt().toFloat() },
            onValueChangeFinished = { onChange(b.copy(stopPercent = percent.roundToInt())) },
            valueRange = BalloonProfile.MIN_STOP_PERCENT.toFloat()..100f,
            step = 1f,
            modifier = Modifier.sliderText(withUnit(percent.roundToInt(), "%"), s.balloonStopPoint),
        )
        Text(
            s.balloonStopsAfter(s.secTenths(shown.stopMs)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(s.balloonMeasurements, style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // Tapping a measurement removes it (the last one stays)
            val removable = b.measurementsMs.size > 1
            b.measurementsMs.forEachIndexed { i, ms ->
                InputChip(
                    selected = false,
                    onClick = { onChange(b.withoutMeasurement(i)) },
                    enabled = removable,
                    label = { Text(s.secTenths(ms)) },
                    trailingIcon = if (removable) ({ VIcon(VapoIcons.Close, size = 16.dp) }) else null,
                )
            }
            AssistChip(onClick = onMeasure, enabled = connected, label = { Text(s.balloonMeasureAgain) })
        }
    }
}

/** Asks for a balloon name. A tap beside it does not close it: the time just measured would be gone. */
@Composable
private fun NameDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val s = strings
    var text by rememberSaveable { mutableStateOf(initial) }
    AppDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(s.balloonName) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onSave(text.trim().ifEmpty { initial }) }) { Text(s.save) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}
