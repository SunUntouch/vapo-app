@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package sunny.app.sb.vapo.ui

import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.ui.tour.tourTarget
import kotlinx.coroutines.flow.debounce
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.workflow.pumpLengthSec
import sunny.app.sb.vapo.workflow.withLength
import sunny.app.sb.vapo.workflow.targetBefore
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.discardRecording
import sunny.app.sb.vapo.app.runStepLine
import sunny.app.sb.vapo.app.waitingLine
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.util.formatDuration
import sunny.app.sb.vapo.workflow.RecorderState
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRunner
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.describe
import sunny.app.sb.vapo.workflow.incompatibilityReasons

/*
 * UI for workflows (command chains): status banners and the editor (the list is in WorkflowList.kt).
 * Further operating concepts (timeline, wizard, …) see docs/concepts.md.
 */

/** Does the workflow fit the device (model and capabilities)? */
fun Workflow.isCompatibleWith(device: Vaporizer): Boolean =
    incompatibilityReasons(device.model, device.capabilities).isEmpty()

/** Status banner of a running or just finished workflow, visible on all pages. */
@Composable
fun RunBanner(runner: WorkflowRunner, onOpenRemote: (() -> Unit)? = null) {
    val s = strings
    val usage = LocalUsage.current
    val u = LocalTempUnit.current
    val state by runner.state.collectAsState()
    val st = state
    if (st is RunState.Idle) return
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(12.dp)) {
            when (st) {
                is RunState.Running -> {
                    // The button changes in place: the second tap of a double tap must not undo the first
                    val takesTaps = rememberRoleGuard(runButtonRole(st))
                    BannerRow(
                        text = {
                            IconLabel(if (st.paused) VapoIcons.Pause else VapoIcons.PlayArrow, st.workflow.name, style = MaterialTheme.typography.titleSmall)
                            st.waitingText?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            Text(
                                when {
                                    st.waitingForTap -> s.waitingLine(st)
                                    st.paused -> s.pausedLabel
                                    else -> s.runStepLine(st, st.step.describe(s, u)) +
                                        (st.remainingSec?.let { s.remaining(formatDuration(it)) }.orEmpty())
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        actions = {
                            // Opens the big remote control
                            if (onOpenRemote != null)
                                IconAction(VapoIcons.OpenInFull, s.openRemote, onOpenRemote, size = 20.dp)
                            when {
                                // Marked like the dial's gap button: the tour's run step points at "continue"
                                st.waitingForTap -> Button(
                                    onClick = { if (takesTaps()) { usage?.action("workflow.continue.banner"); runner.continueTap() } },
                                    modifier = Modifier.behindTour().tourTarget(TutorialTargets.WORKFLOW_START),
                                ) { Text(s.continueLabel) }
                                st.paused -> TextButton(
                                    onClick = { if (takesTaps()) { usage?.action("workflow.resume.banner"); runner.resume() } },
                                    modifier = Modifier.behindTour(),
                                ) { IconLabel(VapoIcons.PlayArrow, s.resume) }
                                else -> TextButton(
                                    onClick = { if (takesTaps()) { usage?.action("workflow.pause.banner"); runner.pause() } },
                                    modifier = Modifier.behindTour(),
                                ) { IconLabel(VapoIcons.Pause, s.pause) }
                            }
                            TextButton(modifier = Modifier.behindTour(), onClick = { usage?.action("workflow.stop.banner"); runner.cancel() }) { Text(s.cancel) }
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    // Progress over the unrolled plan, so repeats count too
                    LinearProgressIndicator(
                        progress = { (st.planIndex.toFloat() / st.planSize.coerceAtLeast(1)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is RunState.Finished -> Done(s.finished(st.workflow.name), runner)
                is RunState.Cancelled -> Done(s.cancelled(st.workflow.name), runner)
                is RunState.Failed -> Done(s.failed(st.workflow.name, st.reason, u), runner)
                RunState.Idle -> Unit
            }
        }
    }
}

/**
 * Status banner of the recording mode, visible on all pages: duration, the steps recognized so far
 * and the buttons discard/done. [onDone] has to stop the recording; it may ask something first,
 * so the recording keeps running until then.
 */
@Composable
fun RecordBanner(controller: VapoController, onDone: () -> Unit) {
    val s = strings
    val u = LocalTempUnit.current
    val state by controller.recorder.state.collectAsState()
    val rec = state as? RecorderState.Recording ?: return
    var confirmDiscard by remember { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        BannerRow(
            Modifier.padding(12.dp),
            text = {
                Text(s.recording(formatDuration(rec.elapsedSec), rec.preview.size), style = MaterialTheme.typography.titleSmall)
                // Always exactly one line, so the banner never changes height: a growing banner
                // would push the page down while the user is about to tap something.
                Text(
                    if (rec.preview.isEmpty()) s.recordingHint
                    else rec.preview.takeLast(3).joinToString(" → ") { it.describe(s, u) }.let { if (rec.preview.size > 3) "… → $it" else it },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            actions = {
                if (confirmDiscard) {
                    TextButton(onClick = { controller.discardRecording(); confirmDiscard = false }) { Text(s.reallyQuestion) }
                } else {
                    TextButton(onClick = { confirmDiscard = true }) { Text(s.discard) }
                }
                Button(onClick = onDone) { Text(s.done) }
            },
        )
    }
}

/**
 * Text and buttons of a banner side by side; with a large font the buttons move below the text,
 * which would otherwise be squeezed into a column one letter wide.
 */
@Composable
@Suppress("ComposableParamOrder") // the current order reads better, callers name their arguments
private fun BannerRow(
    modifier: Modifier = Modifier,
    text: @Composable ColumnScope.() -> Unit,
    @Suppress("ContentSlotReused") // one of two layouts by font scale, the slots hold no state
    actions: @Composable () -> Unit,
) {
    if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE)
        Column(modifier.fillMaxWidth()) {
            text()
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalArrangement = Arrangement.Center) {
                actions()
            }
        }
    else
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), content = text)
            actions()
        }
}

@Composable
private fun Done(text: String, runner: WorkflowRunner) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = runner::dismiss, modifier = Modifier.behindTour()) { Text(strings.ok) }
    }
}

/**
 * The editor: name, target device, the option "heater off at the end" and the steps, as a list or as
 * lanes (add, edit, move, remove). A tap chooses a step and shows its settings; undo, redo and save
 * float at the bottom. All edits go into [state], which the caller keeps, so they survive a rebuilt
 * page; only the undo history starts over then. The close cross and "Discard changes" call
 * [onDiscard], which may ask before it closes.
 */
@Composable
fun WorkflowEditorScreen(
    state: WorkflowEditorState,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    title: String,
    /** Measured balloons for the "fill balloon" step. */
    balloons: List<sunny.app.sb.vapo.settings.BalloonProfile> = emptyList(),
    /** App-wide reminder sound while waiting for "continue", switchable right at that step; null = hidden. */
    waitReminder: Boolean? = null,
    onWaitReminder: (Boolean) -> Unit = {},
    /** Steps shown as lanes (sequencer) instead of the list; remembered in the settings. */
    lanes: Boolean = false,
    onLanes: (Boolean) -> Unit = {},
) {
    val s = strings
    val steps = state.steps

    // Undo / redo of the steps. Changes in quick succession (a drag, a held ± button) count as one.
    val undo = remember(state) { mutableStateListOf<List<WorkflowStep>>() }
    val redo = remember(state) { mutableStateListOf<List<WorkflowStep>>() }
    /** The steps as last recorded (what one "undo" returns to when changes are still pending). */
    var stable by remember(state) { mutableStateOf(state.steps.toList()) }
    LaunchedEffect(state) {
        snapshotFlow { steps.toList() }.debounce(UNDO_PAUSE_MS).collect { now ->
            if (now != stable) {
                undo += stable
                if (undo.size > MAX_UNDO)
                    undo.removeAt(0)
                redo.clear()
                stable = now
            }
        }
    }

    /** Shows [to] as the steps, without recording it as a new change. */
    fun restore(to: List<WorkflowStep>) {
        stable = to
        steps.clear()
        steps.addAll(to)
    }
    val doUndo = {
        val now = steps.toList()
        when {
            now != stable -> { redo += now; restore(stable) }
            undo.isNotEmpty() -> { redo += now; restore(undo.removeAt(undo.lastIndex)) }
        }
    }
    val doRedo = {
        if (redo.isNotEmpty()) {
            undo += steps.toList()
            restore(redo.removeAt(redo.lastIndex))
        }
    }

    // The Venty reaches at most 210 °C, the Volcano 230 °C
    val maxTemp = if (state.model == DeviceModel.Venty) 210 else 230
    // The settings of the chosen step show below its row, below the lanes or beside them in landscape
    // A newly added step is chosen right away
    var lastSize by remember(state) { mutableStateOf(steps.size) }
    LaunchedEffect(steps.size) {
        if (steps.size > lastSize)
            state.selected = steps.lastIndex
        lastSize = steps.size
    }
    val usage = LocalUsage.current
    /** Moves a step; the choice stays on the same step. */
    fun move(from: Int, to: Int) {
        if (from !in steps.indices || to !in steps.indices || from == to)
            return
        val step = steps.removeAt(from)
        steps.add(to, step)
        state.selected = state.selected?.let { indexAfterMove(it, from, to) }
    }
    fun delete(i: Int) {
        state.selected = null
        steps.removeAt(i)
    }
    // Landscape: view switch and the steps on the left; name, device and the chosen step on the right
    val wide = isWideLayout()
    val leftScroll = rememberScrollState()
    val reorder = rememberColumnReorderState(leftScroll, Spacing.groupGap, ::move) { usage?.action("workflow.editor.reorder") }
    /** Height of the floating toolbar (it grows with the font); the content keeps this much room free. */
    var toolbarHeight by remember { mutableIntStateOf(0) }
    val toolbarSpace = with(LocalDensity.current) { toolbarHeight.toDp() } + Spacing.m

    /** The settings of step [i]; with a [heading] (name and delete button) where no row has those. */
    val stepEditor: @Composable (Int, String?) -> Unit = { i, heading ->
        StepEditor(
            heading = heading,
            index = i,
            maxTemp = maxTemp,
            step = steps[i],
            onChange = { steps[i] = it },
            onDelete = { delete(i) },
            balloons = balloons,
            targetBefore = steps.targetBefore(i),
            waitReminder = waitReminder,
            onWaitReminder = onWaitReminder,
        )
    }
    /** Name, target device and "heater off at the end". */
    val meta: @Composable () -> Unit = {
        OutlinedTextField(value = state.name, onValueChange = { state.name = it }, label = { Text(s.name) }, singleLine = true, modifier = Modifier.behindTour().fillMaxWidth())

        // Target device: all, or one model
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            GroupLabel(s.editorDevice)
            ChoiceGroup(
                listOf<Pair<DeviceModel?, String>>(null to s.allDevices) +
                    DeviceModel.entries.filter { it != DeviceModel.Unknown }.map { it to s.modelName(it) },
                state.model,
                { state.model = it },
            )
        }

        Surface(shape = RoundedCornerShape(VapoTheme.shapes.large), color = MaterialTheme.colorScheme.surfaceContainer) {
            Box(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs)) {
                SwitchRow(s.heaterOffAtEndTitle, state.heaterOffAtEnd, { state.heaterOffAtEnd = it }, s.heaterOffAtEndHint)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        VapoTopBar(title, onClose = onDiscard) {
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                IconAction(VapoIcons.MoreVert, s.more, { menuOpen = true }, tint = MaterialTheme.colorScheme.onSurface)
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(s.discardChanges) },
                        leadingIcon = { VIcon(VapoIcons.Delete) },
                        onClick = { menuOpen = false; onDiscard() },
                    )
                }
            }
        }

        val toolbarSpacePx = with(LocalDensity.current) { toolbarSpace.toPx() }
        Box(
            Modifier.weight(1f).fillMaxWidth().onGloballyPositioned {
                // A row dragged under the toolbar scrolls the page
                reorder.viewportTop = it.positionInRoot().y
                reorder.viewportBottom = it.positionInRoot().y + it.size.height - toolbarSpacePx
            },
        ) {
            // The tour scrolls its marked elements (chips, step settings) above the floating toolbar
            androidx.compose.runtime.CompositionLocalProvider(sunny.app.sb.vapo.ui.tour.LocalTourCoveredBottom provides toolbarSpace) {
            TwoPane(
                wide,
                leftScroll = leftScroll,
                left = {
                    if (!wide)
                        meta()

                    // List or lanes (sequencer): both edit the same steps
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        GroupLabel(s.editorView)
                        ChoiceGroup(
                            listOf(false to s.editorList, true to s.editorLanes),
                            lanes,
                            onLanes,
                            icon = { if (it) VapoIcons.ViewTimeline else VapoIcons.ViewList },
                        )
                    }

                    if (lanes) {
                        SequencerView(
                            steps = steps,
                            selected = state.selected?.takeIf { it in steps.indices },
                            onSelect = { state.selected = it },
                            onChange = { i, step -> steps[i] = step },
                            maxTemp = maxTemp,
                            modifier = Modifier.behindTour().fillMaxWidth(),
                            // The lanes name the step to insert before
                            onMove = { from, before ->
                                if (before != from && before != from + 1) {
                                    val target = if (before > from) before - 1 else before
                                    move(from, target)
                                    state.selected = target
                                }
                            },
                        )
                    } else
                        StepList(
                            steps = steps,
                            selected = state.selected,
                            onSelect = { state.selected = it },
                            onMove = ::move,
                            onDelete = ::delete,
                            reorder = reorder,
                            // In landscape the settings sit on the right
                            editor = if (wide) null else ({ i -> stepEditor(i, null) }),
                        )
                    // It can be saved, but does not start
                    if (state.edited.hasTooManySteps)
                        Text(
                            s.hasTooManySteps.replaceFirstChar { it.uppercase() } + ".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )

                    if (wide)
                        Spacer(Modifier.height(toolbarSpace))
                },
                right = {
                    if (wide)
                        meta()
                    // The settings of the chosen step, where they are not shown in its row
                    if (lanes || wide) {
                        val i = state.selected?.takeIf { it in steps.indices }
                        if (i != null)
                            VapoCard { stepEditor(i, "${i + 1}. ${steps[i].describe(s, LocalTempUnit.current)}") }
                    }
                    AddStepChips(state.model, steps, maxTemp, balloons)
                    Spacer(Modifier.height(toolbarSpace))
                },
            )
            }
            EditorToolbar(
                canUndo = undo.isNotEmpty() || steps.toList() != stable,
                onUndo = { usage?.action("workflow.editor.undo"); doUndo() },
                canRedo = redo.isNotEmpty(),
                onRedo = { usage?.action("workflow.editor.redo"); doRedo() },
                canSave = state.canSave,
                onSave = onSave,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Spacing.m).onSizeChanged { toolbarHeight = it.height },
            )
        }
    }
}

/** "Add step": one chip per step type that fits the chosen device ([model] null = all). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AddStepChips(
    model: DeviceModel?,
    @Suppress("MutableParams") // the editor's own state list, the chips append to it
    steps: MutableList<WorkflowStep>,
    maxTemp: Int,
    balloons: List<sunny.app.sb.vapo.settings.BalloonProfile>,
) {
    val s = strings
    val allowPump = model == null || model == DeviceModel.VolcanoHybrid
    val allowBoost = model == null || model == DeviceModel.Venty

    /** A chip that appends the step made by [create], with the icon of its type; [tour] = its tour target. */
    @Composable
    fun chip(label: String, tour: String? = null, create: () -> WorkflowStep) =
        AssistChip(
            onClick = { steps += create() },
            label = { Text(label) },
            leadingIcon = { VIcon(create().icon(), size = 18.dp) },
            modifier = Modifier.behindTour().then(if (tour != null) Modifier.tourTarget(tour) else Modifier),
        )

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        GroupLabel(s.addStep)
        // All step types at a glance, wrapped into rows
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            chip(s.chipTemperature, TutorialTargets.ADD_TARGET) { WorkflowStep.SetTarget(lastTarget(steps, maxTemp)) }
            if (allowPump)
                chip(s.chipPump) { WorkflowStep.Pump(30) }
            // Only once a balloon has been measured (control page → 🎈 → Balloons…)
            val firstBalloon = balloons.firstOrNull { it.stopMs > 0 }
            if (allowPump && firstBalloon != null)
                chip(s.chipBalloon, TutorialTargets.ADD_BALLOON) { WorkflowStep.FillBalloon(firstBalloon.id, firstBalloon.name, firstBalloon.stopMs) }
            chip(s.chipWait, TutorialTargets.ADD_WAIT) { WorkflowStep.Wait(60) }
            chip(s.chipHeater) { WorkflowStep.Heater(false) }
            if (allowBoost)
                chip(s.chipBoost) { WorkflowStep.SetHeatMode(HeatMode.Boost) }
            chip(s.chipNotify) { WorkflowStep.Notify(s.defaultNotifyText) }
            chip(s.chipWaitTap, TutorialTargets.ADD_WAIT_TAP) { WorkflowStep.WaitForTap(s.defaultWaitTapText) }
            // A repeat needs steps before it
            if (steps.isNotEmpty())
                chip(s.chipRepeat) { WorkflowStep.Repeat(steps = minOf(2, steps.size), times = 1) }
        }
    }
}

/**
 * Asked when the editor is about to close with unsaved work: keep editing, discard or save.
 * "Save" is disabled for a workflow without steps.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun UnsavedWorkDialog(
    state: WorkflowEditorState,
    onKeepEditing: () -> Unit,
    onDiscard: () -> Unit,
    onSave: () -> Unit,
    keepLabel: String = strings.keepEditing,
) {
    val s = strings
    val recording = state.kind == EditorKind.Recording
    val name = state.name.ifBlank { s.defaultWorkflowName }
    AppDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(if (recording) s.discardRecordingTitle else s.discardChangesTitle) },
        text = { Text(if (recording) s.discardRecordingText(name) else s.discardChangesText(state.changeCount, name)) },
        // All three in one wrapping row, so the order stays the same with large fonts
        confirmButton = {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onKeepEditing) { Text(keepLabel) }
                TextButton(onClick = onDiscard) { Text(s.discard) }
                TextButton(onClick = onSave, enabled = state.canSave) { Text(s.save) }
            }
        },
    )
}

/** Start value of a new target step: the target in force at the end (also one set while pumping). */
private fun lastTarget(steps: List<WorkflowStep>, maxTemp: Int): Double =
    (steps.targetBefore(steps.size) ?: 170.0).coerceAtMost(maxTemp.toDouble())

/**
 * The settings of one step; the controls depend on the step type. Where no row above names the
 * step, [heading] does, with the delete button ([onDelete]) next to it.
 */
@Composable
private fun StepEditor(
    heading: String?,
    index: Int,
    maxTemp: Int,
    step: WorkflowStep,
    onChange: (WorkflowStep) -> Unit,
    onDelete: () -> Unit,
    balloons: List<sunny.app.sb.vapo.settings.BalloonProfile> = emptyList(),
    waitReminder: Boolean? = null,
    onWaitReminder: (Boolean) -> Unit = {},
    /** Target in force before this step; a new target change while pumping starts with it. */
    targetBefore: Double? = null,
) {
    val s = strings
    val u = LocalTempUnit.current
    // Marked here, so the tour finds the settings in the list as well as below the lanes
    Column(Modifier.fillMaxWidth().tourTarget(TutorialTargets.STEP_EDITOR), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (heading != null)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(heading, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconAction(VapoIcons.Delete, s.delete, onDelete, tint = MaterialTheme.colorScheme.error)
            }
        when (step) {
            is WorkflowStep.SetTarget -> {
                // Edited in the display unit, stored in °C
                StepperGroup(
                    u.whole(step.celsius),
                    { onChange(step.copy(celsius = u.toC(it.toDouble()))) },
                    u.wholeRange(40.0..maxTemp.toDouble()),
                    u.symbol,
                    bigStep = 5,
                )
                CheckboxRow(s.waitUntilReached, step.waitUntilReached, { onChange(step.copy(waitUntilReached = it)) })
            }
            is WorkflowStep.Pump -> {
                StepperGroup(step.seconds, { onChange(step.copy(seconds = it)) }, 1..600, "s", bigStep = 10)
                DuringEditor(step.during, step.seconds, maxTemp, targetBefore) { onChange(step.copy(during = it)) }
            }
            is WorkflowStep.Wait -> StepperGroup(step.seconds, { onChange(step.copy(seconds = it)) }, 1..3600, "s", step = 5, bigStep = 60)
            is WorkflowStep.Heater -> ChoiceGroup(
                listOf(true to s.heaterOnStep, false to s.heaterOffStep),
                step.on,
                { onChange(step.copy(on = it)) },
            )
            is WorkflowStep.SetHeatMode -> ChoiceGroup(
                listOf(HeatMode.Normal to s.modeNormal, HeatMode.Boost to s.modeBoost, HeatMode.SuperBoost to s.modeSuperBoost),
                step.mode,
                { onChange(step.copy(mode = it)) },
            )
            is WorkflowStep.Notify -> OutlinedTextField(
                value = step.text,
                onValueChange = { onChange(step.copy(text = it)) },
                label = { Text(s.text) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            is WorkflowStep.Repeat -> Column {
                // How many steps before this one, and how often they run again
                LabeledStepper(s.repeatStepsLabel, step.steps.coerceIn(1, index.coerceAtLeast(1)), { onChange(step.copy(steps = it)) }, 1..index.coerceAtLeast(1), "")
                LabeledStepper(s.repeatTimesLabel, step.times, { onChange(step.copy(times = it)) }, 1..sunny.app.sb.vapo.workflow.MAX_REPEATS, "×")
            }
            is WorkflowStep.FillBalloon -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Linked to the profile; choosing another balloon takes over its name and time (the target
                // changes move along proportionally)
                if (balloons.none { it.id == step.profileId })
                    Text(s.balloonMissing, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    balloons.filter { it.stopMs > 0 }.forEach { b ->
                        FilterChip(
                            selected = b.id == step.profileId,
                            onClick = { onChange(step.withLength(b.id, b.name, b.stopMs)) },
                            label = { Text("${b.name} · ${s.secTenths(b.stopMs)}") },
                        )
                    }
                }
                // Like a pump step: target changes while the balloon fills
                DuringEditor(step.during, step.pumpLengthSec ?: 1, maxTemp, targetBefore) { onChange(step.copy(during = it)) }
            }
            is WorkflowStep.Unknown -> Text(s.unknownStepHint, style = MaterialTheme.typography.bodyMedium)
            is WorkflowStep.WaitForTap -> Column {
                OutlinedTextField(
                    value = step.text,
                    onValueChange = { onChange(step.copy(text = it)) },
                    label = { Text(s.waitTapTextLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // The same app-wide setting as in the app menu (interval and watch option live there)
                if (waitReminder != null)
                    SwitchRow(s.waitReminder, waitReminder, onWaitReminder, if (LocalOnPc.current) s.waitReminderEditorHintPc else s.waitReminderEditorHint)
            }
        }
    }
}

/**
 * Target changes while pumping (pump and balloon steps): an own sub-area with a short explanation;
 * each change has labeled rows (label left, stepper right) so the full width is used. [length] is
 * the step's length in seconds, the range of the changes.
 */
@Composable
private fun DuringEditor(
    during: List<sunny.app.sb.vapo.workflow.TimedTarget>,
    length: Int,
    maxTemp: Int,
    targetBefore: Double?,
    onChange: (List<sunny.app.sb.vapo.workflow.TimedTarget>) -> Unit,
) {
    val s = strings
    val u = LocalTempUnit.current
    if (during.isNotEmpty()) {
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(s.duringTitle, style = MaterialTheme.typography.titleSmall)
        CollapsibleHint(s.duringHint)
    }
    during.forEachIndexed { i, t ->
        fun update(nt: sunny.app.sb.vapo.workflow.TimedTarget) =
            onChange(during.toMutableList().also { it[i] = nt })
        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            LabeledStepper(s.duringAt, t.atSec, { update(t.copy(atSec = it)) }, 0..(length - 1).coerceAtLeast(0), "s")
            LabeledStepper(
                s.duringTemp,
                u.whole(t.celsius),
                { update(t.copy(celsius = u.toC(it.toDouble()))) },
                u.wholeRange(40.0..maxTemp.toDouble()),
                u.symbol,
                bigStep = 5,
            )
            TextButton(
                onClick = { onChange(during.filterIndexed { j, _ -> j != i }) },
                modifier = Modifier.align(Alignment.End),
            ) { IconLabel(VapoIcons.Delete, s.delete) }
        }
    }
    TextButton(onClick = {
        // Halfway through, with the target in force there (the change before it, or the step's start)
        val at = (length / 2).coerceAtLeast(0)
        val celsius = during.filter { it.atSec <= at }.maxByOrNull { it.atSec }?.celsius ?: targetBefore ?: 190.0
        onChange(during + sunny.app.sb.vapo.workflow.TimedTarget(at, celsius.coerceAtMost(maxTemp.toDouble())))
    }) { IconLabel(VapoIcons.Add, s.addDuringTarget) }
}

/** Changes to the steps closer together than this count as one undo step (ms). */
private const val UNDO_PAUSE_MS = 600L

/** Undo steps kept per editing session. */
private const val MAX_UNDO = 50

