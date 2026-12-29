package sunny.app.sb.vapo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.TUTORIAL_ADVANCE_DELAY_MS
import sunny.app.sb.vapo.app.TutorialAction
import sunny.app.sb.vapo.app.TutorialObservation
import sunny.app.sb.vapo.app.TutorialScreen
import sunny.app.sb.vapo.app.TutorialSection
import sunny.app.sb.vapo.app.TutorialSettings
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.app.TutorialView
import sunny.app.sb.vapo.app.actionFor
import sunny.app.sb.vapo.app.editedIn
import sunny.app.sb.vapo.app.targetFor
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.baseline
import sunny.app.sb.vapo.app.discardRecording
import sunny.app.sb.vapo.app.doneSince
import sunny.app.sb.vapo.app.endTutorial
import sunny.app.sb.vapo.app.setTutorialActive
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.deviceLabel
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.ui.tour.TourCard
import sunny.app.sb.vapo.ui.tour.TourLabels
import sunny.app.sb.vapo.ui.tour.TourOverlay
import sunny.app.sb.vapo.ui.tour.TourTargets
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * Starts and ends the guided tour (inbox/vapo-app#18). Where the tour stands lives in the settings
 * ([TutorialSettings.step]), so it survives a rotation and, after the system ended the app, can be
 * continued; whether it runs in this process is [VapoController.tutorialActive].
 *
 * State changes go through [SettingsRepository.updateUncounted]: the tour is no setting the user
 * chose, the usage statistics should not see it.
 */
@Stable
class Tutorial(
    private val controller: VapoController,
    private val settingsRepo: SettingsRepository,
    private val workflows: WorkflowRepository,
) {
    /** Name of the real device the user is asked about ("it will be disconnected"), null = no question open. */
    var confirmDisconnect: String? by mutableStateOf(null)
        private set

    /** The choice "whole tour or one section" (⚙ → Start the tour) is open. */
    var choosing: Boolean by mutableStateOf(false)
        private set

    /** The question whether the practice balloon / workflow stay is open (the tour is about to end). */
    var askCleanup: Boolean by mutableStateOf(false)
        private set

    /** The user was told that the tour is over; the question is only about what stays. */
    private var endsAnyway = false

    /** The section the start waits for (while a question is open), null = all. */
    private var pendingSection: TutorialSection? = null

    /** The real device the user has agreed to disconnect for the start. */
    private var agreedAddress: String? = null

    /** The start waits for the question about the open editor. */
    private var waitsForEditor = false

    /**
     * Empties the editor for the tour, which builds a workflow there, and runs `then`; asks first about unsaved work and
     * a finished recording that waits for the editor. Set by the app, which owns the editor.
     */
    var freeEditor: (then: () -> Unit) -> Unit = { then -> then() }

    /** ⚙ → "Start the tour": first the choice of what to show. */
    fun choose() {
        if (!isBusy())
            choosing = true
    }

    fun cancelChoice() {
        choosing = false
    }

    /**
     * "Start the tour" ([only] = one section, null = all): not while a workflow runs or a recording is
     * on (snackbar); with a connected real device only after the question about disconnecting it. The open
     * editor is asked about last, so its edits are only thrown away for a tour that really starts.
     */
    fun requestStart(s: Strings, only: TutorialSection? = null) {
        choosing = false
        pendingSection = only
        agreedAddress = null
        goOn(s)
    }

    /** The user agreed to disconnecting the real device. */
    fun confirmStart(s: Strings) {
        confirmDisconnect = null
        agreedAddress = controller.activeDevice.value?.address
        goOn(s)
    }

    /** The user keeps the connection, or goes on in the editor: no tour. */
    fun cancelStart() {
        confirmDisconnect = null
        waitsForEditor = false
    }

    /** Before the edits are thrown away: false when they were asked about for a tour that cannot start any more. */
    fun mayDiscardEditor(s: Strings): Boolean {
        if (!waitsForEditor || isFree(s))
            return true
        waitsForEditor = false
        return false
    }

    private fun goOn(s: Strings) {
        if (!isFree(s))
            return
        waitsForEditor = true
        freeEditor {
            waitsForEditor = false
            // The questions may have been open for a while
            if (isFree(s))
                begin()
        }
    }

    /** Nothing but the editor stands against the start; otherwise says what, or asks about the real device. */
    private fun isFree(s: Strings): Boolean {
        if (isBusy())
            return false
        val device = controller.activeDevice.value
        if (device == null || DemoBlePlatform.isDemo(device.address) || device.address == agreedAddress ||
            device.connectionState.value != ConnectionState.Connected)
            return true
        confirmDisconnect = settingsRepo.settings.value.deviceLabel(device.address, device.model, s)
        return false
    }

    /** A workflow runs or a recording is on; says so. */
    private fun isBusy(): Boolean {
        val busy = controller.workflowRunner.isRunning || controller.recorder.isRecording
        if (busy)
            controller.report(AppMessage.TutorialBusy)
        return busy
    }

    /** Remembers a real device (to connect it again at the end), lets it go and opens the first step. */
    private fun begin() {
        val device = controller.activeDevice.value
        val returnAddress = device?.address?.takeUnless { DemoBlePlatform.isDemo(it) }
        // Also a real device that is only trying to connect gives way to the demo device
        if (returnAddress != null)
            controller.disconnect()
        controller.setTutorialActive(true)
        val only = pendingSection
        store {
            TutorialSettings(step = TutorialStep.startOf(only).name, returnAddress = returnAddress, section = only?.name)
        }
    }

    /** The single section that runs, null = the whole tour. */
    val section: TutorialSection? get() = TutorialSection.fromName(settingsRepo.settings.value.tutorial.section)

    fun goTo(step: TutorialStep) = store { it.copy(step = step.name) }

    /** The step after [step], or the end after the last one. */
    fun advance(step: TutorialStep) {
        val next = step.nextIn(section)
        if (next != null)
            goTo(next)
        else
            requestFinish()
    }

    /** Keeps what [step]'s action created (practice balloon, practice workflow) for the question at the end. */
    fun recordCreated(step: TutorialStep, entry: TutorialObservation, now: TutorialObservation) =
        store { it.withCreated(step, entry, now) }

    /** Ends the tour, because [device] (a real one) would stay switched on when the tour went on with the demo device. */
    fun endFor(device: Vaporizer, s: Strings) {
        controller.report(AppMessage.TutorialEndedFor(settingsRepo.settings.value.deviceLabel(device.address, device.model, s)))
        requestFinish()
        endsAnyway = askCleanup
    }

    /**
     * The tour has saved the workflow [id]. One it had saved before (the user went back and built it again) goes:
     * otherwise it would stay in the list as if the user had made it, and nobody would ask about it at the end.
     */
    fun replaceSaved(id: String) {
        val earlier = settingsRepo.settings.value.tutorial.workflowId
        if (earlier != null && earlier != id)
            workflows.delete(earlier, mark = false)
        store { it.copy(workflowId = id) }
    }

    /** Continues a tour the system interrupted, at its stored step. */
    fun resume() = controller.setTutorialActive(true)

    /** The offer on first start was declined: it does not come again (⚙ still has the tour). */
    fun declineOffer() = store { it.copy(offerPending = false) }

    /**
     * The tour is to end (done, skipped or not continued): when it created a practice balloon or
     * workflow, first the question whether they stay.
     */
    fun requestFinish() {
        if (settingsRepo.settings.value.tutorial.createdSomething)
            askCleanup = true
        else
            finish(removeCreated = false)
    }

    /** The question was dismissed: the tour goes on where it was, unless it has ended already ([endFor]). */
    fun cancelFinish() {
        if (endsAnyway)
            finish(removeCreated = false)
        askCleanup = false
    }

    /**
     * Ends the tour: removes the practice balloon / workflow when asked to, forgets its step, cleans
     * up the demo device and connects the real device of before again.
     */
    fun finish(removeCreated: Boolean) {
        askCleanup = false
        endsAnyway = false
        val settings = settingsRepo.settings.value
        val created = settings.tutorial
        if (removeCreated)
        {
            // No deletion marker: the other device never saw the tour's workflow (inbox/vapo-app#128)
            created.workflowId?.let { workflows.delete(it, mark = false) }
            // Like deleting in the balloon sheet: the manual limit falls back to "none"
            settingsRepo.updateUncounted { st ->
                st.copy(
                    balloons = st.balloons.filter { it.id !in created.balloonIds },
                    manualBalloonId = st.manualBalloonId.takeIf { it !in created.balloonIds },
                )
            }
        }
        // Started from the menu of the ring button: a practice on the demo device, nobody waits for it
        if (controller.tutorialActive.value)
            controller.discardRecording()
        val returnTo = settings.knownDevices.firstOrNull { it.address == created.returnAddress }
            ?.let { FoundDevice(it.address, it.name, RETURN_RSSI, it.model) }
        store { TutorialSettings() }
        controller.endTutorial(returnTo)
    }

    /** Names of what the tour created, for the question at the end: balloons, then the workflow. */
    fun createdNames(): List<String> {
        val settings = settingsRepo.settings.value
        val created = settings.tutorial
        val balloons = settings.balloons.filter { it.id in created.balloonIds }.map { it.name }
        return balloons + listOfNotNull(created.workflowId?.let(workflows::get)?.name)
    }

    private fun store(change: (TutorialSettings) -> TutorialSettings) =
        settingsRepo.updateUncounted { it.copy(tutorial = change(it.tutorial)) }

    private companion object {
        /** A remembered device was not seen by a scan: the field only needs some value. */
        const val RETURN_RSSI = -60
    }
}

/**
 * What the app shows besides the device, for the tour's observation (VapoApp owns this state).
 *
 * @property historyOpen the history tab is shown
 * @property workflowsOpen the workflow list is shown (not the editor)
 * @property editor the open workflow editor, null = none
 * @property savedWorkflowId the workflow the editor saved last during this tour
 * @property settingsPage the settings screen that is shown, null = none the tour knows (#59)
 */
class TutorialAppState(
    val historyOpen: Boolean,
    val workflowsOpen: Boolean,
    val editor: WorkflowEditorState?,
    val savedWorkflowId: String?,
    val settingsPage: TutorialScreen? = null,
)

/**
 * Shows the tour: the offer on first start, the choice of a section, the question to continue an
 * interrupted tour, the question about disconnecting a real device, the question whether practice
 * balloon and workflow stay, and while it runs the [TourOverlay] of the current step. Place it as
 * the last child of a full-size Box over the app.
 *
 * When a step begins, [navigate] takes the app to the step's screen; not again when only the page is built anew (turned
 * phone): the pages stay as they were by themselves. Steps with an action move on by
 * themselves [TUTORIAL_ADVANCE_DELAY_MS] after it is done (after the last change, so dragging the
 * dial does not jump away mid-drag).
 */
@Composable
fun TutorialHost(
    tutorial: Tutorial,
    controller: VapoController,
    settings: AppSettings,
    targets: TourTargets,
    app: TutorialAppState,
    navigate: (TutorialStep) -> Unit,
) {
    val s = strings
    val active by controller.tutorialActive.collectAsState()
    val stored = TutorialStep.fromName(settings.tutorial.step)
    val only = TutorialSection.fromName(settings.tutorial.section)

    tutorial.confirmDisconnect?.let { name ->
        AppDialog(
            onDismissRequest = tutorial::cancelStart,
            title = { Text(s.tutorialDisconnectTitle) },
            text = { Text(s.tutorialDisconnectText(name)) },
            confirmButton = { TextButton(onClick = { tutorial.confirmStart(s) }) { Text(s.tutorialDisconnectStart) } },
            dismissButton = { TextButton(onClick = tutorial::cancelStart) { Text(s.cancel) } },
        )
    }
    if (tutorial.choosing)
        SectionChoice(onChoose = { tutorial.requestStart(s, it) }, onDismiss = tutorial::cancelChoice)
    if (tutorial.askCleanup)
        AppDialog(
            onDismissRequest = tutorial::cancelFinish,
            title = { Text(s.tutorialCleanupTitle) },
            text = { Text(s.tutorialCleanupText(tutorial.createdNames())) },
            confirmButton = { TextButton(onClick = { tutorial.finish(removeCreated = false) }) { Text(s.tutorialCleanupKeep) } },
            dismissButton = { TextButton(onClick = { tutorial.finish(removeCreated = true) }) { Text(s.tutorialCleanupRemove) } },
        )
    /** The step that has begun; survives turning the phone, but not the end of the app. */
    var begun by rememberSaveable(stateSaver = BegunStep.Saver) { mutableStateOf<BegunStep?>(null) }
    if (!active)
    {
        LaunchedEffect(Unit) { begun = null }
        when
        {
            tutorial.askCleanup -> {}
            // The app was ended mid-tour: continue or end it (ending also cleans up)
            stored != null -> AppDialog(
                onDismissRequest = {},
                title = { Text(s.tutorialResumeTitle) },
                text = { Text(s.tutorialResumeText) },
                confirmButton = { TextButton(onClick = tutorial::resume) { Text(s.tutorialResume) } },
                dismissButton = { TextButton(onClick = tutorial::requestFinish) { Text(s.tutorialEnd) } },
            )
            settings.tutorial.offerPending -> AppDialog(
                onDismissRequest = tutorial::declineOffer,
                title = { Text(s.tutorialOfferTitle) },
                text = { Text(s.tutorialOfferText) },
                confirmButton = { TextButton(onClick = { tutorial.requestStart(s) }) { Text(s.tutorialOfferStart) } },
                dismissButton = { TextButton(onClick = tutorial::declineOffer) { Text(s.tutorialOfferLater) } },
            )
        }
        return
    }
    // Active, but the step is already forgotten: the end is being cleaned up
    val step = stored ?: return

    val now = observeTutorial(controller, settings, targets, app)
    val goTo by rememberUpdatedState(navigate)
    LaunchedEffect(step) {
        if (begun?.step == step)
            return@LaunchedEffect
        begun = BegunStep(step, now)
        goTo(step)
        // A workflow still running from the basics would lock the pump the balloon section needs; one on a real device
        // is none of the tour's business
        val onDemo = controller.activeDevice.value?.let { DemoBlePlatform.isDemo(it.address) } == true
        if (step == TutorialSection.Balloon.firstStep && onDemo && controller.workflowRunner.isRunning)
            controller.workflowRunner.cancel()
    }
    /** What the tour saw when the step began. */
    val entry = begun?.takeIf { it.step == step }?.entry ?: now
    val view = TutorialView(
        // Large font or a low window: the control page shows the bar instead of the dial
        bar = targets.isOnPage(TutorialTargets.BAR),
        balloonReady = settings.balloons.any { it.stopMs > 0 },
        ownWorkflowId = settings.tutorial.workflowId,
        onPc = LocalOnPc.current,
        unit = LocalTempUnit.current,
        runs = (now.runningWorkflowId ?: entry.runningWorkflowId) != null,
    )
    val action = step.actionFor(view)
    LaunchedEffect(step, action, now, begun) {
        val since = action.baseline(begun?.takeIf { it.step == step }?.entry ?: return@LaunchedEffect, now)
        begun = BegunStep(step, since)
        if (action.doneSince(since, now))
        {
            // Kept right away, so a quick "next" does not lose the practice balloon / workflow
            tutorial.recordCreated(step, since, now)
            delay(TUTORIAL_ADVANCE_DELAY_MS)
            tutorial.advance(step)
        }
    }

    // Connected from outside (widget, shortcut) while the tour runs: a step must not switch on a real device
    val device by controller.activeDevice.collectAsState()
    val onRealDevice = device?.let { !DemoBlePlatform.isDemo(it.address) } == true
    val next = step.nextIn(only)
    val section = step.section
    TourOverlay(
        targets = targets,
        targetId = step.targetFor(view).takeUnless { onRealDevice },
        card = TourCard(
            counter = section?.let { s.tutorialCounter(it, step.number, step.sectionSize) }.orEmpty(),
            title = s.tutorialTitle(step, view),
            text = s.tutorialText(step, view),
            action = s.tutorialAction(step, view),
        ),
        labels = TourLabels(
            next = if (next == null) s.tutorialFinish else s.tutorialNext,
            back = s.back,
            skip = s.tutorialSkip,
            skipSection = s.tutorialSkipSection,
        ),
        passThrough = action != TutorialAction.None,
        onNext = { tutorial.advance(step) },
        onBack = step.previousIn(only)?.let { previous -> { tutorial.goTo(previous) } },
        onSkip = if (next == null) null else tutorial::requestFinish,
        onSkipSection = step.skipSectionIn(only)?.let { to -> { tutorial.goTo(to) } },
        slot = step.slot,
    )
}

/** A step of the tour and what the tour saw when it began (moved on by [baseline]). */
@Serializable
private data class BegunStep(val step: TutorialStep, val entry: TutorialObservation) {
    companion object {
        val Saver: Saver<BegunStep?, String> = Saver(
            save = { begun -> begun?.let { VapoJson.encodeToString(serializer(), it) }.orEmpty() },
            restore = { text -> runCatching { VapoJson.decodeFromString(serializer(), text) }.getOrNull() },
        )
    }
}

/**
 * The editor for an editor step of the tour: [open] as it is when it is the user's, otherwise with the steps the
 * example has [before] this step of the tour. What only the tour put in is no unsaved work.
 */
internal fun tourEditor(open: WorkflowEditorState?, step: TutorialStep, before: List<WorkflowStep>, name: String): WorkflowEditorState {
    val inUse = open?.takeIf { it.kind == EditorKind.New || it.hasUnsavedWork }
    if (inUse != null && inUse.kind != EditorKind.New)
        return inUse
    val steps = inUse?.steps.orEmpty()
    val missing = before.filter { wanted -> steps.none { it::class == wanted::class } }
    val editor = when {
        inUse != null && (missing.isEmpty() || inUse.hasUnsavedWork) -> inUse.also { it.steps += missing }
        else -> WorkflowEditorState(EditorKind.New, Workflow(name = name, steps = steps + missing))
    }
    step.editedIn(editor.steps)?.let { editor.selected = it }
    return editor
}

/** ⚙ → "Start the tour": the whole tour or one section. */
@Composable
private fun SectionChoice(onChoose: (TutorialSection?) -> Unit, onDismiss: () -> Unit) {
    val s = strings
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.tutorialChooseTitle) },
        text = {
            Column {
                ChoiceRow(s.tutorialAll, s.tutorialAllSummary) { onChoose(null) }
                TutorialSection.entries.forEach { section ->
                    ChoiceRow(s.tutorialSectionName(section), s.tutorialSectionSummary(section)) { onChoose(section) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}

/** One option of the choice: name and one line on what it shows, the whole row tappable. */
@Composable
private fun ChoiceRow(title: String, summary: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What the tour sees right now; device values only for the connected demo device. */
@Composable
private fun observeTutorial(controller: VapoController, settings: AppSettings, targets: TourTargets, app: TutorialAppState): TutorialObservation {
    val device by controller.activeDevice.collectAsState()
    val current = device
    val connection = current?.connectionState?.collectAsState()?.value
    val state = current?.state?.collectAsState()?.value
    val run by controller.workflowRunner.state.collectAsState()
    val demo = current != null && DemoBlePlatform.isDemo(current.address) && connection == ConnectionState.Connected
    val editor = app.editor
    return TutorialObservation(
        demoConnected = demo,
        target = state?.targetTemp?.takeIf { demo },
        heaterOn = demo && state?.heaterOn == true,
        pumpOn = demo && state?.pumpOn == true,
        workflowRunning = run is RunState.Running,
        historyOpen = app.historyOpen,
        balloonSheetOpen = targets.boundsOf(TutorialTargets.BALLOON_SHEET) != null,
        balloonIds = settings.balloons.filter { it.stopMs > 0 }.map { it.id }.toSet(),
        manualBalloonId = settings.manualBalloonId,
        workflowsOpen = app.workflowsOpen,
        editorNew = editor?.kind == EditorKind.New,
        // Read in composition: a new or changed step is seen at once
        editorSteps = editor?.steps?.toList(),
        savedWorkflowId = app.savedWorkflowId,
        runningWorkflowId = (run as? RunState.Running)?.workflow?.id,
        ownWorkflowId = settings.tutorial.workflowId,
        settingsPage = app.settingsPage,
        deviceSheetOpen = targets.boundsOf(TutorialTargets.DEVICE_SHEET) != null,
    )
}
