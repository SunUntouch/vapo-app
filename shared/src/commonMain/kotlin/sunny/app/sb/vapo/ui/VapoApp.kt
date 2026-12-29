package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.exampleBefore
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.ui.tour.TourContent
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.settings.relinkBalloons
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.app.TutorialScreen
import sunny.app.sb.vapo.app.TutorialSection
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.app.cancelReading
import sunny.app.sb.vapo.app.clearImport
import sunny.app.sb.vapo.app.connectTutorialDevice
import sunny.app.sb.vapo.app.consumeAutoRecorded
import sunny.app.sb.vapo.app.discardRecording
import sunny.app.sb.vapo.app.stopRecording
import sunny.app.sb.vapo.ui.tour.LocalTourTargets
import sunny.app.sb.vapo.ui.tour.TourTargets
import sunny.app.sb.vapo.ui.tour.tourTarget

/** Main areas of the app (bottom navigation bar). Design and the other settings open from the app menu. */
enum class Tab(val icon: ImageVector) {
    Device(VapoIcons.LocalFireDepartment),
    Workflows(VapoIcons.Timer),
    History(VapoIcons.History);

    fun label(s: Strings) = when (this) {
        Device -> s.tabDevice
        Workflows -> s.tabWorkflows
        History -> s.history
    }
}

/**
 * Entry point of the shared UI (Android and later desktop).
 *
 * Provides theme and language ([LocalStrings]) from the settings. Navigation deliberately without a
 * library: a [Tab] plus optionally the workflow editor as a full-screen task without the tabs; it
 * never closes with unsaved work without asking ([UnsavedWorkDialog]). On top there is always the
 * [RunBanner] of a running workflow and the [RecordBanner] of the recording mode. Controller
 * messages and notices from workflows appear as a snackbar.
 *
 * @param dynamicColors Material You colors of the platform, null if not available.
 */
@Composable
fun VapoApp(
    controller: VapoController,
    workflows: WorkflowRepository,
    settingsRepo: SettingsRepository,
    dynamicColors: DynamicColorProvider? = null,
    /**
     * Platform back handling (Android: androidx.activity.compose.BackHandler). While `enabled`, the
     * system back gesture calls `onBack` instead of closing the app.
     */
    backHandler: @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit = { _, _ -> },
    /** App version shown in the about dialog. */
    appVersion: String = "",
    /**
     * Who installed the app, for the updates line of the about dialog (inbox/vapo-app#108); null =
     * not known on this platform, the line is left out.
     */
    installSource: InstallSource? = null,
    /**
     * Platform speech recognition: starts listening; the platform hands what it heard to
     * [VapoController.runVoice][sunny.app.sb.vapo.app.runVoice] itself, because this page can be built anew
     * meanwhile and could not take the answer any more. Null = not available on this platform.
     */
    voiceInput: (() -> Unit)? = null,
    /** A voice command was requested from outside (launcher shortcut); [onVoiceRequestHandle] clears it. */
    voiceRequested: Boolean = false,
    /** Places a home screen widget (true = favorites widget); null = not available. */
    pinWidget: ((favorites: Boolean, address: String?) -> Unit)? = null,
    /** File, share and QR actions for workflows; null = not available on this platform. */
    workflowTransfer: WorkflowTransfer? = null,
    /** Creates and restores full backups (together with [workflowTransfer]); null = not available. */
    backupWork: sunny.app.sb.vapo.app.BackupWork? = null,
    /** Offers the quick settings tile through the system dialog; null = not supported. */
    addQuickTile: (() -> Unit)? = null,
    /** The platform can show the heating as a progress bar in the notification (Android 16+). */
    heatProgressNotification: Boolean = false,
    /** Plays the "waiting for continue" reminder once (settings preview); null = not available. */
    tryReminder: (() -> Unit)? = null,
    /** Shows the warning notification of the safety limits once (settings preview); null = not available. */
    trySafetyWarning: (() -> Unit)? = null,
    /** Automatic backup (#4): folder picker and "back up now"; null = not available. */
    chooseBackupFolder: (() -> Unit)? = null,
    backupNow: (() -> Unit)? = null,
    /** History sync with the phone or PC through the backup folder (inbox/vapo-app#123); null = not available. */
    historySync: HistorySyncActions? = null,
    /** Session history (recorder of the running session + stored sessions); null = not available. */
    sessionRecorder: sunny.app.sb.vapo.history.SessionRecorder? = null,
    sessions: sunny.app.sb.vapo.history.SessionRepository? = null,
    /** Colors of a widget style on this platform (for the widget preview); null = default look. */
    widgetColors: ((sunny.app.sb.vapo.settings.AppSettings) -> WidgetColors)? = null,
    /** The home screen widgets placed now; null = no widgets on this platform. */
    placedWidgets: (() -> List<PlacedWidget>)? = null,
    /** Usage statistics (inbox/vapo-app#3); null = not counted. */
    usage: sunny.app.sb.vapo.usage.UsageTracker? = null,
    /** Damaged local files found at start, told once (inbox/vapo-app#100); null = not tracked. */
    damagedFiles: sunny.app.sb.vapo.storage.DamagedFiles? = null,
    /** Failures to read or save local files, each told once (inbox/vapo-app#138); null = not tracked. */
    storageProblems: sunny.app.sb.vapo.storage.StorageProblems? = null,
    /** Offers developer pages (the component gallery); set by the platform for debug builds. */
    devTools: Boolean = false,
    /** Asks about unsaved work before the platform closes the window; null = the platform does not need it. */
    closeGuard: CloseGuard? = null,
    onVoiceRequestHandle: () -> Unit = {},
    /** Workflow starts from widgets and shortcuts, which may have a question (inbox/vapo-app#148); null = none here. */
    outsideStarts: sunny.app.sb.vapo.app.OutsideStarts? = null,
    /** The desktop app, see [LocalOnPc]. */
    onPc: Boolean = false,
) {
    val appScope = rememberCoroutineScope()
    val settings by settingsRepo.settings.collectAsState()
    val s = stringsFor(settings.language)
    // "Like device" follows the display unit of the connected device
    val activeDevice by controller.activeDevice.collectAsState()
    val deviceState = activeDevice?.state?.collectAsState()
    // Only a change of the unit counts here: read directly, every report of the device would compose the whole app again
    val deviceFahrenheit by remember(deviceState) { derivedStateOf { deviceState?.value?.fahrenheit } }
    val unit = TempUnit.resolve(settings.tempUnit, deviceFahrenheit)

    // Every ▶ button knows the running workflow and can stop it
    val runState by controller.workflowRunner.state.collectAsState()
    val running = RunningWorkflow(
        (runState as? sunny.app.sb.vapo.workflow.RunState.Running)?.workflow?.id,
        { usage?.action("workflow.stop.button"); controller.workflowRunner.cancel() },
        startThenHeaterOff = { w, minutes -> usage?.action("workflow.start.heater-later"); controller.startThenHeaterOff(w, minutes) },
        lastDelayMin = controller.lastHeaterOffDelayMin,
    )
    val widgetSupport = remember(placedWidgets, workflows) { placedWidgets?.let { WidgetSupport(it, workflows) } }
    // The guided tour (#18): the marked elements and the tour's start and end
    val tourTargets = remember { TourTargets() }
    val tutorial = remember(controller, settingsRepo, workflows) { Tutorial(controller, settingsRepo, workflows) }
    val tutorialActive by controller.tutorialActive.collectAsState()
    /** The step on screen, null = no tour running. */
    val tourStep = TutorialStep.fromName(settings.tutorial.step)?.takeIf { tutorialActive }
    val snackbar = remember { SnackbarHostState() }
    val offerUndo: (String, () -> Unit) -> Unit = remember(s) {
        { text, undo ->
            appScope.launch {
                if (snackbar.showSnackbar(text, s.undo, withDismissAction = true, SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
                    undo()
            }
        }
    }
    CompositionLocalProvider(
        LocalUndoOffer provides offerUndo,
        LocalStrings provides s,
        LocalTempUnit provides unit,
        LocalOnPc provides onPc,
        LocalRunningWorkflow provides running,
        LocalWidgetSupport provides widgetSupport,
        LocalSessions provides sessions,
        LocalUsage provides usage,
        LocalTourTargets provides tourTargets,
    ) {
        VapoTheme(settings.theme, dynamicColors) {
            val message by controller.message.collectAsState()
            LaunchedEffect(message) {
                message?.let {
                    snackbar.showSnackbar(s.message(it, unit))
                    controller.clearMessage()
                }
            }
            // Only while the page can be seen: the notices of the last minutes would come one after the other on
            // coming back, long after they mattered (inbox/vapo-app#145)
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(lifecycle) {
                lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { visible ->
                    if (visible)
                        controller.workflowRunner.events.collect { snackbar.showSnackbar(it) }
                }
            }
            outsideStarts?.let { StartQuestionDialog(it) }

            var tab by rememberSaveable { mutableStateOf(Tab.Device) }
            /** The open workflow editor with its unsaved edits, null = closed. */
            var editor by rememberSaveable(stateSaver = WorkflowEditorState.Saver) { mutableStateOf<WorkflowEditorState?>(null) }
            /** Set while the user is asked about unsaved work; runs after "discard" or "save". */
            var afterEditor by remember { mutableStateOf<(() -> Unit)?>(null) }
            /** Same for a running recording when the window closes ([closeGuard]). */
            var afterRecording by remember { mutableStateOf<(() -> Unit)?>(null) }
            /** id of the workflow on the detail page (compact/grouped list), null = list. */
            var viewing by rememberSaveable { mutableStateOf<String?>(null) }
            /** [viewing] while that workflow exists: the sync may delete it, then the list shows. */
            val workflowList = workflows.workflows.collectAsState()
            val viewed by remember(workflowList) { derivedStateOf { viewing?.takeIf { id -> workflowList.value.any { it.id == id } } } }
            /** The scan ("+ add device") is open on top of the start screen. */
            var addingDevice by rememberSaveable { mutableStateOf(false) }
            /** The overview is shown although a device is active ("back" from the control page). */
            var showOverview by rememberSaveable { mutableStateOf(false) }
            /** The "Devices" sheet behind the device chip of the control page is open (#39). */
            var devicesOpen by rememberSaveable { mutableStateOf(false) }
            /** The balloons ([BalloonSheetHost]) are open, also over another tab. */
            var balloonsOpen by rememberSaveable { mutableStateOf(false) }
            /** The app settings (⚙) and their sub pages (design, widgets, usage, …), empty = closed. */
            val settingsNav = rememberSaveable(saver = SettingsNav.Saver) { SettingsNav() }
            /** Sub page of the history tab and the pages on top of it. */
            val historyNav = rememberSaveable(saver = HistoryNav.Saver) { HistoryNav() }
            /** The workflow "remote control" sheet is open. */
            var remoteOpen by rememberSaveable { mutableStateOf(false) }
            /** The run ([startedRuns][sunny.app.sb.vapo.workflow.WorkflowRunner.startedRuns]) seen last, 0 = none is running. */
            var seenRun by rememberSaveable { mutableIntStateOf(0) }
            // Opens with a starting workflow (setting) and closes when the run ends. A page built anew (turned phone)
            // knows the run already and leaves the sheet as the user left it
            val runState by controller.workflowRunner.state.collectAsState()
            val running = runState is sunny.app.sb.vapo.workflow.RunState.Running
            val startedRuns by controller.workflowRunner.startedRuns.collectAsState()
            LaunchedEffect(running, startedRuns) {
                if (!running) {
                    seenRun = 0
                    remoteOpen = false
                } else if (seenRun != startedRuns) {
                    seenRun = startedRuns
                    // Not during the tour: the sheet would cover it
                    if (settings.remoteOnStart && !tutorialActive)
                        remoteOpen = true
                }
            }
            if (remoteOpen && running)
                RemoteSheet(controller, onDismiss = { remoteOpen = false })
            val updateHistory: ((sunny.app.sb.vapo.settings.HistorySettings) -> sunny.app.sb.vapo.settings.HistorySettings) -> Unit =
                { block -> settingsRepo.update { it.copy(history = block(it.history)) } }
            // Without a history store there is nothing a history tab could show
            val tabs = Tab.entries.filter { it != Tab.History || sessions != null }
            val activeForBack by controller.activeDevice.collectAsState()
            /** The device the pages above belong to; a page built anew (turned phone) leaves them as they are. */
            var shownFor by rememberSaveable { mutableStateOf<String?>(null) }
            LaunchedEffect(activeForBack?.address) {
                val address = activeForBack?.address
                if (address == shownFor)
                    return@LaunchedEffect
                shownFor = address
                if (address != null) {
                    showOverview = false
                    addingDevice = false
                }
                // Another device (or none): these sheets belonged to the previous one
                devicesOpen = false
                balloonsOpen = controller.balloonMeasureMs.value != null
            }

            /** Opens a device from the overview/scan: connects it (or reopens the active one). */
            val openDevice: (FoundDevice) -> Unit = { found ->
                controller.connect(found)
                // Refused (unknown model): the page stays, a message says why
                if (controller.activeDevice.value?.address == found.address) {
                    showOverview = false
                    addingDevice = false
                }
            }

            /** 🎤: listen once and run what was heard on the active device. */
            val startVoice: (() -> Unit)? = if (settings.voiceControl && voiceInput != null) ({
                usage?.action("voice.listen")
                voiceInput()
            }) else null
            // A voice command requested by a launcher shortcut: consumed right away, so it does not
            // fire again when this screen is composed anew (e.g. after the Bluetooth gate)
            val voiceHandled by rememberUpdatedState(onVoiceRequestHandle)
            LaunchedEffect(voiceRequested) {
                if (voiceRequested)
                {
                    voiceHandled()
                    startVoice?.invoke()
                }
            }

            /** The workflow the editor saved last while the tour runs (the tour's "save" step watches it). */
            var tourSavedWorkflowId by rememberSaveable { mutableStateOf<String?>(null) }
            /** Writes the edits and closes the editor. */
            val saveEditor: () -> Unit = {
                editor?.let {
                    // The same name as a copy made by the sync, when there is one
                    val copySuffix = historySync?.let { sync -> " (${s.deviceKind(sync.other.other)})" } ?: s.copySuffix
                    val edited = it.toSave(workflows.get(it.original.id), s.defaultWorkflowName)
                    val saved = workflows.saveEdit(it.original, edited, copySuffix)
                    if (saved.id != edited.id)
                        controller.report(sunny.app.sb.vapo.app.AppMessage.EditsSavedAsCopy(saved.name))
                    usage?.action(it.kind.saveAction)
                    // Only one the tour built itself: it is replaced and removed as the practice workflow
                    if (tutorialActive && it.kind == EditorKind.New) {
                        tourSavedWorkflowId = saved.id
                        tutorial.replaceSaved(saved.id)
                    }
                    editor = null
                }
            }
            /** Throws the edits away and closes the editor. */
            val discardEditor: () -> Unit = {
                editor?.let {
                    usage?.action(it.kind.discardAction)
                    editor = null
                }
            }
            /** Closes the editor and runs [then]; asks first if that would lose unsaved work. */
            val leaveEditor: (then: () -> Unit) -> Unit = { then ->
                if (editor?.hasUnsavedWork == true)
                    afterEditor = then
                else {
                    editor = null
                    then()
                }
            }
            /** Opens the draft of a finished recording in the editor, in front of every other page. */
            val openRecording: (Workflow) -> Unit = { recorded ->
                editor = WorkflowEditorState(EditorKind.Recording, recorded.copy(name = s.recordingName(recorded.model)))
                tab = Tab.Workflows
                settingsNav.close()
            }
            /**
             * Empties the editor for the tour. A finished recording that waits for it is the user's: it opens and is asked about
             * as well, otherwise it would open during the tour and become its practice workflow.
             */
            fun freeEditorForTour(then: () -> Unit) {
                val recorded = controller.autoRecorded.value
                when {
                    editor?.hasUnsavedWork == true -> afterEditor = { freeEditorForTour(then) }
                    recorded != null -> {
                        controller.consumeAutoRecorded()
                        openRecording(recorded)
                        afterEditor = { freeEditorForTour(then) }
                    }
                    else -> {
                        editor = null
                        then()
                    }
                }
            }
            androidx.compose.runtime.SideEffect { tutorial.freeEditor = ::freeEditorForTour }

            /** Opens the editor for a stored workflow, "" = a new one. */
            val openEditor: (String) -> Unit = { id ->
                val stored = if (id.isEmpty()) null else workflows.get(id)
                editor = WorkflowEditorState(
                    if (stored == null) EditorKind.New else EditorKind.Existing,
                    stored ?: Workflow(name = s.defaultWorkflowName),
                )
            }

            /** The device tab shows the overview or the scan, not the control page. */
            val noControlPage = activeForBack == null || showOverview
            /**
             * What system back does now, innermost first: editor → other tab → scan → control page; null = there is nothing to
             * go back from and the app closes. One list for "is there something" and "do it", so no press goes nowhere.
             */
            val goBack: (() -> Unit)? = when {
                // During the tour it is the tour's "back" (the first step: end the tour; no way back: nothing)
                tourStep != null -> ({
                    val only = TutorialSection.fromName(settings.tutorial.section)
                    val previous = tourStep.previousIn(only)
                    when {
                        previous != null -> tutorial.goTo(previous)
                        tourStep == TutorialStep.startOf(only) -> tutorial.requestFinish()
                    }
                })
                settingsNav.isOpen -> settingsNav::back
                tab == Tab.History && historyNav.canGoBack -> historyNav::back
                tab == Tab.Workflows && editor != null -> ({ leaveEditor {} })
                tab == Tab.Workflows && viewed != null -> ({ viewing = null })
                tab != Tab.Device -> ({ tab = Tab.Device })
                // Without any device the scan is the start page
                noControlPage && addingDevice && (settings.knownDevices.isNotEmpty() || activeForBack != null) -> ({ addingDevice = false })
                !noControlPage -> ({ showOverview = true })
                // An editor left open behind this tab (by the tour): its edits must not end with the app
                editor?.hasUnsavedWork == true -> ({ tab = Tab.Workflows })
                else -> null
            }
            backHandler(goBack != null) {
                usage?.action("nav.back.system")
                goBack?.invoke()
            }

            closeGuard?.let { guard ->
                /** Asks about the editor, then about recordings, one after the other; true = there is a question now. */
                fun askUnsaved(then: () -> Unit): Boolean {
                    val recorded = controller.autoRecorded.value
                    val recording = controller.recorder.state.value as? sunny.app.sb.vapo.workflow.RecorderState.Recording
                    when {
                        editor?.hasUnsavedWork == true -> afterEditor = { askUnsaved(then) }
                        // Ended by itself and waited for the editor
                        recorded != null -> {
                            controller.consumeAutoRecorded()
                            openRecording(recorded)
                            afterEditor = { askUnsaved(then) }
                        }
                        !recording?.preview.isNullOrEmpty() -> afterRecording = { askUnsaved(then) }
                        else -> {
                            then()
                            return false
                        }
                    }
                    return true
                }
                androidx.compose.runtime.SideEffect { guard.question = ::askUnsaved }
                androidx.compose.runtime.DisposableEffect(guard) { onDispose { guard.question = null } }
            }

            // A recording that ended by itself (heater off) opens in the editor like "Done". While
            // the editor holds unsaved work, it waits until that is saved or discarded.
            val autoRecorded by controller.autoRecorded.collectAsState()
            val editorBusy = editor?.hasUnsavedWork == true
            LaunchedEffect(autoRecorded, editorBusy) {
                val recorded = autoRecorded ?: return@LaunchedEffect
                // The tour does not end with a surprise in the editor: it was a practice on the demo device
                if (tutorialActive) {
                    controller.consumeAutoRecorded()
                    return@LaunchedEffect
                }
                if (editorBusy)
                    return@LaunchedEffect
                openRecording(recorded)
                controller.consumeAutoRecorded()
            }
            // Say so, otherwise the recording seems to be gone
            LaunchedEffect(autoRecorded) {
                if (autoRecorded != null && editor?.hasUnsavedWork == true)
                    snackbar.showSnackbar(s.recordingWaitsForEditor)
            }

            /** What the settings pages can trigger outside themselves (tile, backup, …). */
            val settingsActions = SettingsActions(
                appVersion = appVersion,
                installSource = installSource,
                addTile = addQuickTile,
                heatProgress = heatProgressNotification,
                tryReminder = tryReminder,
                trySafetyWarning = trySafetyWarning,
                chooseBackupFolder = chooseBackupFolder,
                backupNow = backupNow,
                historySync = historySync,
                backup = backupWork?.takeIf { workflowTransfer != null }?.let { work ->
                    {
                        usage?.action("backup.create")
                        work.create()
                    }
                },
                restore = workflowTransfer?.takeIf { backupWork != null }?.let { t -> { t.open() } },
                usage = usage != null,
                gallery = devTools,
                startTutorial = tutorial::choose,
            )

            // Usage statistics: one stable key per page (logical names, they outlive a redesign)
            val screenKey = when {
                remoteOpen && running -> "sheet.remote"
                settingsNav.isOpen -> settingsNav.current?.screenKey.orEmpty()
                devicesOpen && tab == Tab.Device -> "sheet.devices"
                tab == Tab.Workflows -> editor?.kind?.screenKey
                    ?: if (viewed != null) "screen.workflows.detail" else "screen.workflows"
                tab == Tab.History -> historyNav.screenKey
                activeForBack == null || showOverview -> when {
                    (settings.knownDevices.isEmpty() && activeForBack == null) || addingDevice -> "screen.scan"
                    else -> "screen.overview"
                }
                else -> "screen.control." + activeForBack?.model?.name.orEmpty().lowercase()
            }
            LaunchedEffect(screenKey) { usage?.screen(screenKey) }

            /** The demo device for a tour step; false: a real device would stay on, so the tour ends on its page. */
            fun useTourDevice(): Boolean {
                if (controller.connectTutorialDevice())
                    return true
                tab = Tab.Device
                showOverview = false
                addingDevice = false
                settingsNav.close()
                controller.activeDevice.value?.let { tutorial.endFor(it, s) }
                return false
            }

            /** Takes the app to the screen a tour step needs (the step's own navigation, no questions asked). */
            val tourNavigate: (TutorialStep) -> Unit = { step ->
                val screen = step.screen
                settingsNav.close()
                devicesOpen = false
                // The balloons belong to the control page; a pump that runs for them keeps its "full" and "cancel"
                if (screen !in listOf(TutorialScreen.Current, TutorialScreen.Control, TutorialScreen.ControlBalloon) && controller.balloonMeasureMs.value == null)
                    balloonsOpen = false
                when (screen)
                {
                    TutorialScreen.Current -> {}
                    TutorialScreen.Scan -> {
                        tab = Tab.Device
                        showOverview = true
                        addingDevice = true
                        // A new search, so the demo devices the tour unlocked are listed
                        controller.rescan()
                    }
                    TutorialScreen.Control, TutorialScreen.ControlBalloon -> {
                        tab = Tab.Device
                        showOverview = false
                        addingDevice = false
                        useTourDevice()
                        // The balloon steps need the balloon part, not the hose part
                        if (screen == TutorialScreen.ControlBalloon)
                            settingsRepo.updateUncounted { it.copy(controlTab = sunny.app.sb.vapo.settings.ControlTab.Balloon) }
                    }
                    TutorialScreen.Editor -> {
                        // The practice balloon first, like the "Balloon" chip of the editor
                        val balloon = settings.tourBalloons().firstOrNull { it.stopMs > 0 }
                        editor = tourEditor(editor, step, step.exampleBefore(unit, balloon, s.defaultWaitTapText), s.defaultWorkflowName)
                        tab = Tab.Workflows
                        viewing = null
                    }
                    TutorialScreen.Workflows -> {
                        // "Next" instead of "Save": what the user built is kept and goes on like a saved one
                        if (step == TutorialStep.StartOwn && editor?.hasUnsavedWork == true && editor?.canSave == true) {
                            saveEditor()
                        }
                        // An untouched editor closes; one with edits stays (nothing gets lost)
                        if (editor?.hasUnsavedWork != true || step == TutorialStep.StartOwn)
                            editor = null
                        tab = Tab.Workflows
                        viewing = null
                        // Starting needs the demo device (also when the tour continues after a restart)
                        useTourDevice()
                    }
                    TutorialScreen.History -> {
                        tab = Tab.History
                        historyNav.closePages()
                    }
                    // The settings over the demo device's control page, so "back" from there leads to it
                    TutorialScreen.Settings, TutorialScreen.SettingsSafety, TutorialScreen.SettingsReminders,
                    TutorialScreen.SettingsNotifications, TutorialScreen.SettingsBackup -> {
                        tab = Tab.Device
                        showOverview = false
                        addingDevice = false
                        if (useTourDevice()) {
                            settingsNav.open(SettingsPage.Main)
                            settingsPageOf(screen)?.let(settingsNav::open)
                        }
                    }
                }
            }

            val wide = isWideLayout()
            val selectTab: (Tab) -> Unit = { t ->
                leaveEditor {
                    tab = t; viewing = null; settingsNav.close()
                    historyNav.closePages()
                }
            }
            // The editor is a task of its own: no tabs while it is shown, so no accidental tab switch
            val editorShown = tab == Tab.Workflows && editor != null &&
                !settingsNav.isOpen
            Box(Modifier.fillMaxSize()) {
            TourContent(tourTargets) {
            AppScaffold(
                tabs = tabs.map { t ->
                    AppTab(
                        label = t.label(s),
                        icon = t.icon,
                        selected = tab == t && !settingsNav.isOpen,
                        onClick = { selectTab(t) },
                        modifier = when (t) {
                            Tab.History -> Modifier.tourTarget(TutorialTargets.HISTORY_TAB)
                            Tab.Workflows -> Modifier.tourTarget(TutorialTargets.WORKFLOWS_TAB)
                            else -> Modifier
                        },
                    )
                },
                wide = wide,
                navigationShown = !editorShown,
                // While the remote control is open, steam rises over the dimmed app above the sheet
                modifier = Modifier.steam(remoteOpen && running && settings.steamAnimation, onTop = true, strengthPercent = settings.steamStrength),
            ) {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbar) },
            ) { padding ->
                // Big windows (desktop maximized, tablets): the pages keep at most MAX_CONTENT_WIDTH,
                // centered on the normal background (#117); snackbars and dialogs stay window-wide
                Row(Modifier.padding(padding).fillMaxSize(), horizontalArrangement = Arrangement.Center) {
                Column(Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxWidth().fillMaxHeight()) {
                    // On the control page the dial carries the run already (pause/continue in its gap,
                    // the steps as a ring, cancel and the remote below it): the banner only elsewhere
                    // (#55, #58). Without the ring start the page has no run controls, so it stays. The dial does
                    // not say that a run failed: that is the banner's part everywhere (inbox/vapo-app#145)
                    val activeDevice by controller.activeDevice.collectAsState()
                    val onControlPage = tab == Tab.Device && !settingsNav.isOpen && !showOverview && activeDevice != null
                    if (!(onControlPage && settings.ringStart) || runState is sunny.app.sb.vapo.workflow.RunState.Failed)
                        RunBanner(controller.workflowRunner, onOpenRemote = { remoteOpen = true })
                    // The recording is only stopped after the question about an open editor
                    RecordBanner(controller, onDone = {
                        val recording = controller.recorder.state.value as? sunny.app.sb.vapo.workflow.RecorderState.Recording
                        // Nothing recorded: just end it, there is no draft that would need the editor
                        if (recording?.preview.isNullOrEmpty())
                            controller.stopRecording()
                        else
                            leaveEditor { controller.stopRecording()?.let(openRecording) }
                    })
                    Box(Modifier.weight(1f)) {
                        val settingsPage = settingsNav.current
                        if (settingsPage != null)
                            SettingsPages(settingsPage, settingsNav, settings, settingsRepo, settingsActions, dynamicAvailable = dynamicColors != null) { page, back ->
                                when (page) {
                                    SettingsPage.Design -> DesignScreen(settingsRepo, dynamicAvailable = dynamicColors != null, onBack = back)
                                    SettingsPage.Widgets -> WidgetSettingsScreen(settingsRepo, workflows, widgetColors, pinWidget, onBack = back)
                                    SettingsPage.Usage -> if (usage != null)
                                        UsageScreen(usage, onBack = back, counting = settings.usageLog, onCounting = { on -> settingsRepo.update { it.copy(usageLog = on) } })
                                    SettingsPage.Gallery -> ComponentGallery(onBack = back)
                                    else -> {}
                                }
                            }
                        else when (tab) {
                            Tab.Device -> {
                                val active by controller.activeDevice.collectAsState()
                                val device = active
                                if (device == null || showOverview) {
                                    // Known devices → start screen; the scan only on demand (or when none is known)
                                    val noOverview = settings.knownDevices.isEmpty() && device == null
                                    if (noOverview || addingDevice) {
                                        ScanScreen(
                                            controller,
                                            settingsRepo,
                                            onBack = if (noOverview) null else ({ addingDevice = false }),
                                            onConnect = openDevice,
                                            onOpenMenu = if (noOverview) ({ settingsNav.open(SettingsPage.Main) }) else null,
                                        )
                                    } else {
                                        HomeScreen(controller, settingsRepo, onAddDevice = { addingDevice = true }, onOpen = openDevice, onOpenMenu = { settingsNav.open(SettingsPage.Main) })
                                    }
                                } else DeviceScreen(
                                    device, controller, workflows, settings,
                                    onUpdateSettings = settingsRepo::update,
                                    onVoice = startVoice,
                                    history = sessionRecorder,
                                    onOpenHistory = { historyNav.openSessions(); tab = Tab.History },
                                    onOpenAppSettings = { settingsNav.open(SettingsPage.Main) },
                                    onOpenDevices = { devicesOpen = true },
                                    onOpenRemote = { remoteOpen = true },
                                    onManageBalloons = { balloonsOpen = true },
                                )
                                if (devicesOpen && device != null && !showOverview)
                                    DevicesSheet(
                                        controller, settings,
                                        onOpen = { found -> devicesOpen = false; openDevice(found) },
                                        onAddDevice = { devicesOpen = false; showOverview = true; addingDevice = true },
                                        onDisconnect = { devicesOpen = false; controller.disconnect() },
                                        onDismiss = { devicesOpen = false },
                                    )
                            }
                            Tab.Workflows -> {
                                val open = editor
                                if (open == null) {
                                    WorkflowListScreen(
                                        controller, workflows, settingsRepo,
                                        onEdit = openEditor,
                                        onNew = { openEditor("") },
                                        viewing = viewed,
                                        onView = { viewing = it },
                                        transfer = workflowTransfer,
                                    )
                                } else {
                                    WorkflowEditorScreen(
                                        state = open,
                                        title = when (open.kind) {
                                            EditorKind.New -> s.newWorkflow
                                            EditorKind.Existing -> s.editWorkflow
                                            EditorKind.Recording -> s.saveRecording
                                        },
                                        onSave = saveEditor,
                                        onDiscard = {
                                            if (open.hasUnsavedWork)
                                                afterEditor = {}
                                            else
                                                discardEditor()
                                        },
                                        // During the tour its practice balloon comes first (the "Balloon" chip takes the first)
                                        balloons = if (tutorialActive) settings.tourBalloons() else settings.balloons,
                                        waitReminder = settings.waitReminder.takeIf { tryReminder != null },
                                        onWaitReminder = { on -> settingsRepo.update { it.copy(waitReminder = on) } },
                                        lanes = settings.editorLanes,
                                        onLanes = { on -> settingsRepo.update { it.copy(editorLanes = on) } },
                                    )
                                }
                            }
                            Tab.History -> sessions?.let {
                                HistoryTab(historyNav, sessionRecorder, it, controller.bleLog, settings.history, updateHistory, backHandler)
                            }
                        }
                    }
                }
                }
            }
            }
            }
            // On top of everything: the tour (and its offer / questions)
            TutorialHost(
                tutorial, controller, settings, tourTargets,
                app = TutorialAppState(
                    historyOpen = tab == Tab.History && !settingsNav.isOpen,
                    workflowsOpen = tab == Tab.Workflows && editor == null && !settingsNav.isOpen,
                    editor = editor.takeIf { tab == Tab.Workflows && !settingsNav.isOpen },
                    savedWorkflowId = tourSavedWorkflowId,
                    settingsPage = tutorialScreenOf(settingsNav.current),
                ),
                navigate = tourNavigate,
            )
            }

            // The editor is about to close with unsaved work
            afterEditor?.let { then ->
                editor?.let { open ->
                    UnsavedWorkDialog(
                        open,
                        onKeepEditing = {
                            afterEditor = null
                            tutorial.cancelStart()
                        },
                        onDiscard = {
                            afterEditor = null
                            if (tutorial.mayDiscardEditor(s)) {
                                discardEditor()
                                then()
                            }
                        },
                        onSave = {
                            afterEditor = null
                            saveEditor()
                            then()
                        },
                    )
                }
            }

            // The window is about to close while a recording runs: it goes on until the user has decided
            afterRecording?.let { then ->
                val recording = remember { controller.recorder.state.value as? sunny.app.sb.vapo.workflow.RecorderState.Recording }
                val draft = remember {
                    val model = recording?.model ?: sunny.app.sb.vapo.device.DeviceModel.Unknown
                    WorkflowEditorState(
                        EditorKind.Recording,
                        Workflow(name = s.recordingName(model), model = model, steps = recording?.preview.orEmpty()),
                    )
                }
                UnsavedWorkDialog(
                    draft,
                    keepLabel = s.keepRecording,
                    onKeepEditing = { afterRecording = null },
                    onDiscard = {
                        afterRecording = null
                        usage?.action(EditorKind.Recording.discardAction)
                        controller.discardRecording()
                        then()
                    },
                    onSave = {
                        afterRecording = null
                        usage?.action(EditorKind.Recording.saveAction)
                        controller.stopRecording()?.let { workflows.save(it.copy(name = draft.name)) }
                        then()
                    },
                )
            }

            // Damaged local files were reset to defaults at start: tell it once, but not while an interrupted restore still goes
            // on: it may bring back what is missing
            val dataReady = backupWork?.ready?.collectAsState()?.value != false
            damagedFiles?.takeIf { dataReady }?.let { files ->
                val damaged by files.pending.collectAsState()
                val partly by files.partlyRead.collectAsState()
                val rebuilt by files.rebuilt.collectAsState()
                if (damaged.isNotEmpty() || partly.isNotEmpty() || rebuilt.isNotEmpty())
                    DamagedFilesDialog(
                        damaged - rebuilt, partly, isHistoryRebuilt = rebuilt.isNotEmpty(),
                        keptBackup = historySync?.other?.other?.keptPrefix?.takeIf { settings.autoBackup.ready },
                        onDismiss = { appScope.launch { files.dismiss() } },
                    )
            }

            // Local files that could not be read or saved: tell it once
            storageProblems?.let { problems ->
                val notice by problems.notice.collectAsState()
                if (!notice.isEmpty)
                    StorageProblemDialog(notice, onDismiss = problems::dismiss)
            }

            val readingFile by controller.readingFile.collectAsState()
            ReadingFileDialog(readingFile, onCancel = controller::cancelReading)

            // A full backup opened, being created or restored
            backupWork?.let { work ->
                BackupDialogs(
                    controller, work, workflowTransfer,
                    // An untouched editor would still show the replaced version
                    onReplace = {
                        if (editor?.hasUnsavedWork != true)
                            editor = null
                    },
                )
            }

            BalloonSheetHost(balloonsOpen, { balloonsOpen = it }, controller, settings, settingsRepo::update, workflows)

            // Workflows offered for import (file, share sheet, clipboard, QR code)
            val offered by controller.pendingImport.collectAsState()
            offered?.let { list ->
                ImportDialog(
                    list,
                    onImport = { chosen ->
                        // Balloon steps take the own balloon of the same name, if there is one
                        chosen.forEach { workflows.save(it.relinkBalloons(settings.balloons)) }
                        usage?.action("workflow.import")
                        controller.clearImport()
                        controller.report(sunny.app.sb.vapo.app.AppMessage.Imported(chosen.size))
                        // Show the imported workflows, unless that would interrupt unsaved work or the tour
                        if (editor?.hasUnsavedWork != true && !tutorialActive) {
                            editor = null
                            tab = Tab.Workflows
                            viewing = null
                            settingsNav.close()
                        }
                    },
                    onDismiss = { usage?.action("workflow.import-cancel"); controller.clearImport() },
                )
            }

        }
    }
}

/** The balloons with the ones the tour measured first. */
private fun AppSettings.tourBalloons() = balloons.sortedByDescending { it.id in tutorial.balloonIds }

/** The settings sub page a tour [screen] shows on top of the settings page, null = none (#59). */
private fun settingsPageOf(screen: TutorialScreen): SettingsPage? = when (screen)
{
    TutorialScreen.SettingsSafety -> SettingsPage.Safety
    TutorialScreen.SettingsReminders -> SettingsPage.Reminders
    TutorialScreen.SettingsNotifications -> SettingsPage.Notifications
    TutorialScreen.SettingsBackup -> SettingsPage.Backup
    else -> null
}

/** The tour screen of the shown settings [page], null = settings closed or a page the tour does not visit. */
private fun tutorialScreenOf(page: SettingsPage?): TutorialScreen? = when (page)
{
    SettingsPage.Main -> TutorialScreen.Settings
    SettingsPage.Safety -> TutorialScreen.SettingsSafety
    SettingsPage.Reminders -> TutorialScreen.SettingsReminders
    SettingsPage.Notifications -> TutorialScreen.SettingsNotifications
    SettingsPage.Backup -> TutorialScreen.SettingsBackup
    else -> null
}

/**
 * Tells once that local files could not be read and were reset (inbox/vapo-app#100), with an extra
 * warning for the settings, whose safety limits are off again. The same for data of a newer app version of which only
 * a part could be read ([partly], inbox/vapo-app#140): there the safety limits may be incomplete. [isHistoryRebuilt] = the list of
 * sessions was lost and made anew from the curves (inbox/vapo-app#142); [keptBackup] = how the names of the files begin that the
 * automatic backup sets aside then, null while it is off.
 */
@Composable
private fun DamagedFilesDialog(
    data: Set<sunny.app.sb.vapo.storage.StoredData>,
    partly: Set<sunny.app.sb.vapo.storage.StoredData>,
    isHistoryRebuilt: Boolean,
    keptBackup: String?,
    onDismiss: () -> Unit,
) {
    val s = strings
    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    data.isNotEmpty() -> s.damagedFilesTitle
                    partly.isNotEmpty() -> s.partlyReadTitle
                    else -> s.historyRebuiltTitle
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (isHistoryRebuilt)
                    Text(s.historyRebuiltText(keptBackup))
                if (data.isNotEmpty())
                    Text(s.damagedFilesText(data.sorted()))
                if (partly.isNotEmpty())
                    Text(s.partlyReadText(partly.sorted()))
                if (sunny.app.sb.vapo.storage.StoredData.Settings in data + partly)
                    Text(
                        if (sunny.app.sb.vapo.storage.StoredData.Settings in data) s.damagedFilesSafety else s.partlyReadSafety,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    )
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(s.ok) } },
    )
}

/**
 * Tells that local files could not be read at start (the app then never writes them in this run) or that
 * changes could not be saved yet (inbox/vapo-app#138). Without the settings the safety limits are off.
 */
@Composable
private fun StorageProblemDialog(notice: sunny.app.sb.vapo.storage.StorageNotice, onDismiss: () -> Unit) {
    val s = strings
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (notice.unreadable.isEmpty()) s.notSavedTitle else s.unreadableTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (notice.unreadable.isNotEmpty())
                    Text(s.unreadableText(notice.unreadable.sorted()))
                if (sunny.app.sb.vapo.storage.StoredData.Settings in notice.unreadable)
                    Text(
                        s.unreadableSafety,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    )
                if (notice.unsaved.isNotEmpty())
                    Text(s.notSavedText(notice.unsaved.sorted()))
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(s.ok) } },
    )
}
