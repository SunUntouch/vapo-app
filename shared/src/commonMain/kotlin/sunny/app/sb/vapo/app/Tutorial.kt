package sunny.app.sb.vapo.app

import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.workflow.TimedTarget
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.pumpLengthSec

/*
 * The guided tour for first-time users (inbox/vapo-app#18 concept, #19 engine, #20 texts and the
 * balloon / workflow sections).
 *
 * The tour runs on the simulated demo Volcano (sim/DemoDevices.kt): nothing gets hot and no hardware
 * is needed. A spotlight marks one element of the real interface per step; steps with an action wait
 * until the user did it and then move on by themselves, "next" always works as well.
 *
 * The steps form sections (basics · measure a balloon · build a workflow · settings); ⚙ → "Start the
 * tour" runs the whole tour or a single section. The whole tour leaves out the settings section (#59:
 * reference knowledge, the tour is long enough), it only runs on its own. A section's first step can
 * skip to the next section.
 *
 *   Welcome … Notification │ BalloonOpen … BalloonChoose │ WorkflowsTab … RunOwn │ SettingsOpen … DeviceSettingsSheet │ Done
 *   ─────── Basics ─────── │ ───────── Balloon ───────── │ ──── Workflows ───── │ ─ Settings (only on its own) ─── │ (none)
 *
 * This file holds the plain logic (which steps, where they point, when an action counts as done), so
 * it can be tested without a UI. The overlay is ui/tour/TourOverlay.kt, the wiring ui/Tutorial.kt.
 */

/** Ids of the elements the tour points at (`Modifier.tourTarget(id)` marks them in the UI). */
object TutorialTargets {
    /** The demo Volcano in the device search. */
    const val DEMO_DEVICE = "tour.demo-device"

    /** The temperature dial. */
    const val DIAL = "tour.dial"

    /** The temperature bar that replaces the dial with a large font or a low window. */
    const val BAR = "tour.bar"

    /** The row − · quick temperatures · + below the dial. */
    const val TARGET_ROW = "tour.target-row"

    /** The heater switch (round button beside the dial, or the big switch). */
    const val HEATER = "tour.heater"

    /** The pump switch. */
    const val PUMP = "tour.pump"

    /** The workflow start button in the gap of the dial; while a workflow runs it shows pause / "continue". */
    const val WORKFLOW_START = "tour.workflow-start"

    /** The history tab of the main navigation. */
    const val HISTORY_TAB = "tour.history-tab"

    /** The ⚙ button in the head of the control page. */
    const val APP_SETTINGS = "tour.app-settings"

    /** The balloon choice on the control page (no limit · measured balloons · "Balloons…"). */
    const val BALLOON_CHIPS = "tour.balloon-chips"

    /** "Balloons…" at the end of the balloon choice: opens the balloon sheet. */
    const val BALLOON_MANAGE = "tour.balloon-manage"

    /** The content of the balloon sheet; on screen = the sheet is open. Also the slot of its tour card. */
    const val BALLOON_SHEET = "tour.balloon-sheet"

    /** The workflows tab of the main navigation. */
    const val WORKFLOWS_TAB = "tour.workflows-tab"

    /** "New workflow" in the workflow list. */
    const val NEW_WORKFLOW = "tour.new-workflow"

    /** The editor's chip that adds a temperature step. */
    const val ADD_TARGET = "tour.add-step.target"

    /** The editor's chip that adds a wait. */
    const val ADD_WAIT = "tour.add-step.wait"

    /** The editor's chip that adds a balloon step. */
    const val ADD_BALLOON = "tour.add-step.balloon"

    /** The editor's chip that adds "wait for a tap". */
    const val ADD_WAIT_TAP = "tour.add-step.wait-tap"

    /** The settings of the chosen step in the editor (list and lanes). */
    const val STEP_EDITOR = "tour.step-editor"

    /** "Save" in the editor's toolbar. */
    const val EDITOR_SAVE = "tour.editor-save"

    /** The search field at the top of the app settings. */
    const val SETTINGS_SEARCH = "tour.settings-search"

    /** The group "Control page" of the app settings (quick temperatures, pump burst, screen, ring). */
    const val SETTINGS_CONTROL = "tour.settings-control"

    /** The row "Safety" of the app settings. */
    const val SETTINGS_SAFETY = "tour.settings-safety"

    /** The row "Reminders and maintenance" of the app settings. */
    const val SETTINGS_REMINDERS = "tour.settings-reminders"

    /** The row "Notifications and widgets" of the app settings. */
    const val SETTINGS_NOTIFICATIONS = "tour.settings-notifications"

    /** The row "Back up and restore" of the app settings. */
    const val SETTINGS_BACKUP = "tour.settings-backup"

    /** The card "Limit the target temperature" on the safety page. */
    const val SAFETY_LIMIT = "tour.safety-limit"

    /** The first card of the reminders page (continue reminder, or maintenance where it is missing). */
    const val REMINDERS_CARD = "tour.reminders-card"

    /** The card "Notifications" on the notifications page. */
    const val NOTIFICATIONS_CARD = "tour.notifications-card"

    /** The card "Automatic backup" on the backup page (the backup card where it is missing). */
    const val BACKUP_CARD = "tour.backup-card"

    /** The slider icon in the head of the control page: opens the device sheet. */
    const val DEVICE_SETTINGS = "tour.device-settings"

    /** The content of the device sheet; on screen = the sheet is open. Also the slot of its tour card. */
    const val DEVICE_SHEET = "tour.device-sheet"

    /** The start button of the workflow [id] in the workflow list. */
    fun workflowRun(id: String) = "tour.workflow-run.$id"
}

/** Where the app has to be for a step; the app navigates there when the step begins. */
enum class TutorialScreen {
    /** Stays where it is (only the settings close). */
    Current,

    /** The device search, with the demo devices listed. */
    Scan,

    /** The control page of the demo Volcano (connected first if it is not). */
    Control,

    /** The control page with its balloon part shown (not the hose part). */
    ControlBalloon,

    /** The history tab. */
    History,

    /**
     * The editor of the workflow the tour builds: a new one if none is open (the step before was skipped, or the app was
     * ended in between), with the steps the tour has asked for so far.
     */
    Editor,

    /** The workflow list (the editor closes, if it holds nothing unsaved); the demo Volcano is connected. */
    Workflows,

    /** The app settings page (⚙); the demo Volcano is connected, so "back" leads to its control page. */
    Settings,

    /** The settings sub page "Safety". */
    SettingsSafety,

    /** The settings sub page "Reminders and maintenance". */
    SettingsReminders,

    /** The settings sub page "Notifications and widgets". */
    SettingsNotifications,

    /** The settings sub page "Back up and restore". */
    SettingsBackup,
}

/**
 * The parts of the tour; ⚙ → "Start the tour" offers them one by one as well.
 *
 * @property inWholeTour the whole tour runs this section; one that does not only runs on its own
 */
enum class TutorialSection(val inWholeTour: Boolean = true) {
    Basics,
    Balloon,
    Workflows,

    /** Where what is in the settings (#59): reference knowledge, only on its own. */
    Settings(inWholeTour = false);

    /** The section's first step. */
    val firstStep: TutorialStep get() = TutorialStep.entries.first { it.section == this }

    /** The section's steps, in order. */
    val steps: List<TutorialStep> get() = TutorialStep.entries.filter { it.section == this }

    companion object {
        /** The section stored under [name], null = all of them (or unknown). */
        fun fromName(name: String?): TutorialSection? = entries.firstOrNull { it.name == name }

        /** The sections a tour of [only] runs, in order; null = the whole tour. */
        fun runOf(only: TutorialSection?): List<TutorialSection> = only?.let(::listOf) ?: entries.filter { it.inWholeTour }
    }
}

/**
 * What a step waits for before it moves on by itself.
 *
 * @property opens the settings screen this action opens, null = none
 */
enum class TutorialAction(val opens: TutorialScreen? = null) {
    /** Nothing: the user reads and taps "next". */
    None,
    ConnectDemo,
    ChangeTarget,
    HeaterOn,
    PumpOn,
    StartWorkflow,
    OpenHistory,

    /** The balloon sheet opened. */
    OpenBalloons,

    /** A new balloon was measured and named. */
    MeasureBalloon,

    /** A measured balloon was chosen as the limit of the manual pump. */
    ChooseBalloon,

    /** The workflow list is shown. */
    OpenWorkflows,

    /** The editor of a new workflow opened. */
    NewWorkflow,

    /** A temperature step was added. */
    AddTarget,

    /** The first temperature step is at about [ExampleTemps.targetC] and waits until reached. */
    SetTarget,

    /** A wait was added. */
    AddWait,

    /** A wait is short (at most [TUTORIAL_WAIT_MAX_SEC]). */
    SetWait,

    /** A balloon step was added. */
    AddBalloon,

    /** A balloon step changes to about [ExampleTemps.changeC] while it fills. */
    BalloonChange,

    /** "Wait for a tap" was added. */
    AddWaitTap,

    /** The workflow was saved. */
    SaveWorkflow,

    /** The workflow the tour built runs. */
    StartOwn,

    /** The workflow the tour built is over (finished or cancelled). */
    RunOwnEnds,

    /** The app settings (⚙) are shown. */
    OpenSettings(TutorialScreen.Settings),

    /** The safety page is shown. */
    OpenSafety(TutorialScreen.SettingsSafety),

    /** The reminders page is shown. */
    OpenReminders(TutorialScreen.SettingsReminders),

    /** The notifications page is shown. */
    OpenNotifications(TutorialScreen.SettingsNotifications),

    /** The backup page is shown. */
    OpenBackup(TutorialScreen.SettingsBackup),

    /** The device sheet (slider icon) opened. */
    OpenDeviceSettings,
}

/**
 * The steps of the tour, in order: the basics from #18 (connect, temperature and heater, pump,
 * workflow start, history, notification/widget), measuring a balloon and building a workflow with
 * it (#20, the first-user test).
 *
 * @property section the part of the tour, null = the closing step (shown after every section)
 * @property target the element the spotlight marks, null = the card stands in the middle
 * @property screen where the app has to be
 * @property action what the step waits for
 * @property backAllowed "back" may return to the previous step (not across the connect step: going
 *   back there would mean disconnecting again; not into an editor step that already did its part)
 * @property slot the step's card stands in this sheet instead of over the app, while the sheet is
 *   open (a bottom sheet is a window of its own: the overlay cannot draw into it). Such a step still
 *   names the page below the sheet as its screen: continued after the app was ended, the sheet is
 *   closed and the card points at the button that opens it.
 */
enum class TutorialStep(
    val section: TutorialSection?,
    val target: String?,
    val screen: TutorialScreen,
    val action: TutorialAction,
    val backAllowed: Boolean = true,
    val slot: String? = null,
) {
    Welcome(TutorialSection.Basics, null, TutorialScreen.Current, TutorialAction.None, backAllowed = false),
    Connect(TutorialSection.Basics, TutorialTargets.DEMO_DEVICE, TutorialScreen.Scan, TutorialAction.ConnectDemo),
    Dial(TutorialSection.Basics, TutorialTargets.DIAL, TutorialScreen.Control, TutorialAction.ChangeTarget, backAllowed = false),
    Target(TutorialSection.Basics, TutorialTargets.TARGET_ROW, TutorialScreen.Control, TutorialAction.None),
    Heater(TutorialSection.Basics, TutorialTargets.HEATER, TutorialScreen.Control, TutorialAction.HeaterOn),
    Pump(TutorialSection.Basics, TutorialTargets.PUMP, TutorialScreen.Control, TutorialAction.PumpOn),
    Workflow(TutorialSection.Basics, TutorialTargets.WORKFLOW_START, TutorialScreen.Control, TutorialAction.StartWorkflow),
    HistoryTab(TutorialSection.Basics, TutorialTargets.HISTORY_TAB, TutorialScreen.Control, TutorialAction.OpenHistory),
    History(TutorialSection.Basics, null, TutorialScreen.History, TutorialAction.None),
    Notification(TutorialSection.Basics, TutorialTargets.APP_SETTINGS, TutorialScreen.Control, TutorialAction.None),

    BalloonOpen(TutorialSection.Balloon, TutorialTargets.BALLOON_MANAGE, TutorialScreen.ControlBalloon, TutorialAction.OpenBalloons),
    BalloonMeasure(
        TutorialSection.Balloon, TutorialTargets.BALLOON_MANAGE, TutorialScreen.ControlBalloon, TutorialAction.MeasureBalloon,
        slot = TutorialTargets.BALLOON_SHEET,
    ),
    BalloonMargin(
        TutorialSection.Balloon, TutorialTargets.BALLOON_MANAGE, TutorialScreen.ControlBalloon, TutorialAction.None,
        slot = TutorialTargets.BALLOON_SHEET,
    ),
    BalloonChoose(TutorialSection.Balloon, TutorialTargets.BALLOON_CHIPS, TutorialScreen.ControlBalloon, TutorialAction.ChooseBalloon),

    WorkflowsTab(TutorialSection.Workflows, TutorialTargets.WORKFLOWS_TAB, TutorialScreen.Control, TutorialAction.OpenWorkflows),
    NewWorkflow(TutorialSection.Workflows, TutorialTargets.NEW_WORKFLOW, TutorialScreen.Workflows, TutorialAction.NewWorkflow),
    AddTarget(TutorialSection.Workflows, TutorialTargets.ADD_TARGET, TutorialScreen.Editor, TutorialAction.AddTarget, backAllowed = false),
    SetTarget(TutorialSection.Workflows, TutorialTargets.STEP_EDITOR, TutorialScreen.Editor, TutorialAction.SetTarget),
    AddWait(TutorialSection.Workflows, TutorialTargets.ADD_WAIT, TutorialScreen.Editor, TutorialAction.AddWait),
    SetWait(TutorialSection.Workflows, TutorialTargets.STEP_EDITOR, TutorialScreen.Editor, TutorialAction.SetWait),
    AddBalloon(TutorialSection.Workflows, TutorialTargets.ADD_BALLOON, TutorialScreen.Editor, TutorialAction.AddBalloon),
    BalloonChange(TutorialSection.Workflows, TutorialTargets.STEP_EDITOR, TutorialScreen.Editor, TutorialAction.BalloonChange),
    AddWaitTap(TutorialSection.Workflows, TutorialTargets.ADD_WAIT_TAP, TutorialScreen.Editor, TutorialAction.AddWaitTap),
    Save(TutorialSection.Workflows, TutorialTargets.EDITOR_SAVE, TutorialScreen.Editor, TutorialAction.SaveWorkflow),
    StartOwn(TutorialSection.Workflows, null, TutorialScreen.Workflows, TutorialAction.StartOwn, backAllowed = false),
    RunOwn(TutorialSection.Workflows, TutorialTargets.WORKFLOW_START, TutorialScreen.Control, TutorialAction.RunOwnEnds),

    // Settings (#59): open a page, then a step on it explains it. "Back" from a page step returns to
    // the step that opens it (the page closes again)
    SettingsOpen(TutorialSection.Settings, TutorialTargets.APP_SETTINGS, TutorialScreen.Control, TutorialAction.OpenSettings),
    SettingsSearch(TutorialSection.Settings, TutorialTargets.SETTINGS_SEARCH, TutorialScreen.Settings, TutorialAction.None),
    SettingsControl(TutorialSection.Settings, TutorialTargets.SETTINGS_CONTROL, TutorialScreen.Settings, TutorialAction.None),
    SafetyOpen(TutorialSection.Settings, TutorialTargets.SETTINGS_SAFETY, TutorialScreen.Settings, TutorialAction.OpenSafety),
    SafetyPage(TutorialSection.Settings, TutorialTargets.SAFETY_LIMIT, TutorialScreen.SettingsSafety, TutorialAction.None),
    RemindersOpen(TutorialSection.Settings, TutorialTargets.SETTINGS_REMINDERS, TutorialScreen.Settings, TutorialAction.OpenReminders),
    RemindersPage(TutorialSection.Settings, TutorialTargets.REMINDERS_CARD, TutorialScreen.SettingsReminders, TutorialAction.None),
    NotificationsOpen(TutorialSection.Settings, TutorialTargets.SETTINGS_NOTIFICATIONS, TutorialScreen.Settings, TutorialAction.OpenNotifications),
    NotificationsPage(TutorialSection.Settings, TutorialTargets.NOTIFICATIONS_CARD, TutorialScreen.SettingsNotifications, TutorialAction.None),
    BackupOpen(TutorialSection.Settings, TutorialTargets.SETTINGS_BACKUP, TutorialScreen.Settings, TutorialAction.OpenBackup),
    BackupPage(TutorialSection.Settings, TutorialTargets.BACKUP_CARD, TutorialScreen.SettingsBackup, TutorialAction.None),
    DeviceSettingsOpen(TutorialSection.Settings, TutorialTargets.DEVICE_SETTINGS, TutorialScreen.Control, TutorialAction.OpenDeviceSettings),
    DeviceSettingsSheet(
        TutorialSection.Settings, TutorialTargets.DEVICE_SETTINGS, TutorialScreen.Control, TutorialAction.None,
        slot = TutorialTargets.DEVICE_SHEET,
    ),

    Done(null, null, TutorialScreen.Control, TutorialAction.None);

    /** Position in its section for "x of n", counted from 1 (0 for [Done]). */
    val number: Int get() = section?.steps?.indexOf(this)?.plus(1) ?: 0

    /** Steps in this step's section, the n of "x of n" (0 for [Done]). */
    val sectionSize: Int get() = section?.steps?.size ?: 0

    /**
     * The step after this one, null = this is the last. [only] = the single section that runs, null =
     * the whole tour (its sections are [TutorialSection.runOf]); after the last section comes [Done].
     */
    fun nextIn(only: TutorialSection?): TutorialStep? {
        val following = entries.getOrNull(ordinal + 1) ?: return null
        return if (following.section in TutorialSection.runOf(only)) following else Done.takeIf { this != Done }
    }

    /** The step "back" leads to, null = none (not out of the sections that run). */
    fun previousIn(only: TutorialSection?): TutorialStep? {
        if (!backAllowed)
            return null
        val run = TutorialSection.runOf(only)
        val before = if (this == Done) run.last().steps.last() else entries.getOrNull(ordinal - 1)
        return before?.takeIf { it.section in run }
    }

    /**
     * Where "skip section" leads, null = no such button: only on a section's first step, to the first
     * step of the next section that runs, or to the end after the last one.
     */
    fun skipSectionIn(only: TutorialSection?): TutorialStep? {
        val own = section ?: return null
        if (own.firstStep != this)
            return null
        val run = TutorialSection.runOf(only)
        return run.getOrNull(run.indexOf(own) + 1)?.firstStep ?: Done
    }

    companion object {
        /** The step stored under [name], null = none or unknown (e.g. from a later app version). */
        fun fromName(name: String?): TutorialStep? = entries.firstOrNull { it.name == name }

        /** Where a tour of [only] (null = all of it) begins. */
        fun startOf(only: TutorialSection?): TutorialStep = only?.firstStep ?: Welcome
    }
}

/**
 * What is on screen and differs from the plain step: with the bar layout (large font, low window)
 * the dial step marks the bar; without a measured balloon the balloon steps only explain (their
 * chips are missing); [ownWorkflowId] is the workflow the tour built (its start button is the target).
 */
data class TutorialView(
    val bar: Boolean = false,
    val balloonReady: Boolean = true,
    val ownWorkflowId: String? = null,
    /** The desktop app: no widgets, no control notification (inbox/vapo-app#148). */
    val onPc: Boolean = false,
    /** The unit the temperatures of the example are shown in. */
    val unit: TempUnit = TempUnit.Celsius,
    /** A workflow runs, or ran since the step began; without one there is nothing to wait for. */
    val runs: Boolean = true,
) {
    /** The temperatures of the example as the texts name them. */
    val exampleTarget: String get() = withUnit(ExampleTemps.of(unit).target, unit.symbol)
    val exampleChange: String get() = withUnit(ExampleTemps.of(unit).change, unit.symbol)
}

/** The element a step marks; with the bar layout the dial step marks the bar. */
fun TutorialStep.targetFor(view: TutorialView): String? = when
{
    this == TutorialStep.Dial && view.bar -> TutorialTargets.BAR
    this == TutorialStep.StartOwn -> view.ownWorkflowId?.let(TutorialTargets::workflowRun)
    else -> target
}

/** What a step waits for, after what [view] allows. */
fun TutorialStep.actionFor(view: TutorialView): TutorialAction = when
{
    // Without a measured balloon there is no balloon chip, nor a balloon step to change
    !view.balloonReady && this in BALLOON_DEPENDENT -> TutorialAction.None
    // Nothing saved yet (skipped): there is no own workflow to start
    this == TutorialStep.StartOwn && view.ownWorkflowId == null -> TutorialAction.None
    // Not started (skipped, or the app was ended meanwhile): no run that could come to "continue"
    this == TutorialStep.RunOwn && !view.runs -> TutorialAction.None
    else -> action
}

/** Steps that need a measured balloon. */
private val BALLOON_DEPENDENT = setOf(TutorialStep.BalloonChoose, TutorialStep.AddBalloon, TutorialStep.BalloonChange)

/**
 * The two temperatures of the example workflow in a display unit, both reached with the +5 button (and in °F twice +1):
 * a new temperature step starts at 170 °C = 338 °F.
 */
enum class ExampleTemps(private val unit: TempUnit, val target: Int, val change: Int) {
    Celsius(TempUnit.Celsius, 180, 200),
    Fahrenheit(TempUnit.Fahrenheit, 355, 390);

    val targetC: Double get() = unit.toC(target.toDouble())
    val changeC: Double get() = unit.toC(change.toDouble())

    companion object {
        fun of(unit: TempUnit): ExampleTemps = entries.first { it.unit == unit }
    }
}

/** What a new temperature step and a new wait start with in the editor. */
private const val NEW_TARGET_C = 170.0
private const val NEW_WAIT_SEC = 60

/** The wait of the example. */
private const val EXAMPLE_WAIT_SEC = 5

/**
 * The steps the example workflow has when this step of the tour begins, as somebody made them who did all the tour asked
 * for; empty outside the editor. "Next" without doing anything goes on with them, so no step talks about something that
 * is not there.
 *
 * @param balloon the balloon the example fills, null = none measured (then it has no balloon step)
 * @param tapText the text of a new "wait for a tap"
 */
fun TutorialStep.exampleBefore(unit: TempUnit, balloon: BalloonProfile?, tapText: String): List<WorkflowStep> {
    if (screen != TutorialScreen.Editor)
        return emptyList()
    val temps = ExampleTemps.of(unit)
    val fill = balloon?.let { WorkflowStep.FillBalloon(it.id, it.name, it.stopMs) }
    return listOfNotNull(
        WorkflowStep.SetTarget(if (this > TutorialStep.SetTarget) temps.targetC else NEW_TARGET_C).takeIf { this > TutorialStep.AddTarget },
        WorkflowStep.Wait(if (this > TutorialStep.SetWait) EXAMPLE_WAIT_SEC else NEW_WAIT_SEC).takeIf { this > TutorialStep.AddWait },
        (if (this > TutorialStep.BalloonChange) fill?.copy(during = listOf(TimedTarget((fill.pumpLengthSec ?: 0) / 2, temps.changeC))) else fill)
            .takeIf { this > TutorialStep.AddBalloon },
        WorkflowStep.WaitForTap(tapText).takeIf { this > TutorialStep.AddWaitTap },
    )
}

/** The step of the open workflow whose settings this step of the tour is about; null = none. */
fun TutorialStep.editedIn(steps: List<WorkflowStep>): Int? = when (this)
{
    TutorialStep.SetTarget -> steps.indexOfFirst { it is WorkflowStep.SetTarget }
    TutorialStep.SetWait -> steps.indexOfFirst { it is WorkflowStep.Wait }
    TutorialStep.BalloonChange -> steps.indexOfFirst { it is WorkflowStep.FillBalloon }
    else -> -1
}.takeIf { it >= 0 }

/** A wait of the example counts once it is at most this long (5 s is asked for; holding − may overshoot to 1 s). */
const val TUTORIAL_WAIT_MAX_SEC = 10

/** How far a temperature may be from the asked one, in either unit: the unit may change in between. */
private const val TEMP_TOLERANCE_C = 3.0

/**
 * What the tour can see of the app at one moment, to tell whether a step's action is done.
 * Device values only count for the connected demo device.
 *
 * @property balloonIds the ids of all measured balloons
 * @property editorNew the open editor is the one of a new workflow
 * @property editorSteps the steps in the open editor, null = no editor open
 * @property savedWorkflowId the workflow the editor saved last during this tour, null = none yet
 * @property runningWorkflowId the workflow that runs, null = none
 * @property ownWorkflowId the workflow the tour built (stored), null = none yet
 * @property settingsPage the settings screen that is shown (one of the Settings… screens), null = none of them
 * @property deviceSheetOpen the device sheet (slider icon) is open
 */
@Serializable
data class TutorialObservation(
    val demoConnected: Boolean = false,
    /** Target of the demo device in °C, null = not known yet. */
    val target: Double? = null,
    val heaterOn: Boolean = false,
    val pumpOn: Boolean = false,
    val workflowRunning: Boolean = false,
    val historyOpen: Boolean = false,
    val balloonSheetOpen: Boolean = false,
    val balloonIds: Set<String> = emptySet(),
    val manualBalloonId: String? = null,
    val workflowsOpen: Boolean = false,
    val editorNew: Boolean = false,
    val editorSteps: List<WorkflowStep>? = null,
    val savedWorkflowId: String? = null,
    val runningWorkflowId: String? = null,
    val ownWorkflowId: String? = null,
    val settingsPage: TutorialScreen? = null,
    val deviceSheetOpen: Boolean = false,
)

/** Steps of type [T] in the open editor (0 without editor). */
private inline fun <reified T : WorkflowStep> TutorialObservation.count(): Int = editorSteps?.count { it is T } ?: 0

private fun near(celsius: Double, wanted: (ExampleTemps) -> Double) =
    ExampleTemps.entries.any { kotlin.math.abs(celsius - wanted(it)) <= TEMP_TOLERANCE_C }

/** The first temperature step of the editor has the example's target and waits for it. */
private fun TutorialObservation.targetSet(): Boolean =
    editorSteps?.firstNotNullOfOrNull { it as? WorkflowStep.SetTarget }?.let { near(it.celsius, ExampleTemps::targetC) && it.waitUntilReached } == true

private fun TutorialObservation.waitSet(): Boolean =
    editorSteps?.any { it is WorkflowStep.Wait && it.seconds <= TUTORIAL_WAIT_MAX_SEC } == true

private fun TutorialObservation.balloonChanged(): Boolean =
    editorSteps?.any { step -> step is WorkflowStep.FillBalloon && step.during.any { near(it.celsius, ExampleTemps::changeC) } } == true

/**
 * For an action that brings about a state (switched on, opened, set): whether it is there in [seen]; null = an action of
 * another kind.
 */
// One flat line per action, read as a table "action → the state it asks for"
@Suppress("CyclomaticComplexMethod")
private fun TutorialAction.stateIn(seen: TutorialObservation): Boolean? = when (this)
{
    TutorialAction.ConnectDemo -> seen.demoConnected
    TutorialAction.HeaterOn -> seen.heaterOn
    TutorialAction.PumpOn -> seen.pumpOn
    TutorialAction.StartWorkflow -> seen.workflowRunning
    TutorialAction.OpenHistory -> seen.historyOpen
    TutorialAction.OpenBalloons -> seen.balloonSheetOpen
    TutorialAction.OpenWorkflows -> seen.workflowsOpen
    TutorialAction.NewWorkflow -> seen.editorNew
    TutorialAction.SetTarget -> seen.targetSet()
    TutorialAction.SetWait -> seen.waitSet()
    TutorialAction.BalloonChange -> seen.balloonChanged()
    TutorialAction.StartOwn -> seen.ownWorkflowId != null && seen.runningWorkflowId == seen.ownWorkflowId
    TutorialAction.OpenSettings, TutorialAction.OpenSafety, TutorialAction.OpenReminders,
    TutorialAction.OpenNotifications, TutorialAction.OpenBackup -> seen.settingsPage == opens
    TutorialAction.OpenDeviceSettings -> seen.deviceSheetOpen
    else -> null
}

/** For an action that adds a step to the workflow: how many of them there are in [seen]; null = another kind of action. */
private fun TutorialAction.stepsIn(seen: TutorialObservation): Int? = when (this)
{
    TutorialAction.AddTarget -> seen.count<WorkflowStep.SetTarget>()
    TutorialAction.AddWait -> seen.count<WorkflowStep.Wait>()
    TutorialAction.AddBalloon -> seen.count<WorkflowStep.FillBalloon>()
    TutorialAction.AddWaitTap -> seen.count<WorkflowStep.WaitForTap>()
    else -> null
}

/**
 * The observation to compare against: [entry], or [now] once the app is further away from what the step asks for than
 * when the step began. "Back" returns to a step whose page is still open or whose switch is still on; closed and opened
 * again, off and on again, that must count (inbox/vapo-app#149). The same for a value that was not known yet: the target
 * of a device that was just connected arrives a moment later, which is no change by the user.
 */
fun TutorialAction.baseline(entry: TutorialObservation, now: TutorialObservation): TutorialObservation
{
    val undone = when (this)
    {
        TutorialAction.ChangeTarget -> entry.target == null
        TutorialAction.ChooseBalloon -> now.manualBalloonId == null
        TutorialAction.RunOwnEnds -> entry.runningWorkflowId == null
        else -> (stateIn(entry) == true && stateIn(now) == false) || (stepsIn(now) ?: 0) < (stepsIn(entry) ?: 0)
    }
    return if (undone) now else entry
}

/**
 * The user did what the step asks since [entry] (the moment the step began). A state that was
 * already there when the step began does not count, so going back to a step does not skip it.
 */
fun TutorialAction.doneSince(entry: TutorialObservation, now: TutorialObservation): Boolean = when (this)
{
    TutorialAction.ChangeTarget -> now.target != null && now.target != entry.target
    TutorialAction.MeasureBalloon -> (now.balloonIds - entry.balloonIds).isNotEmpty()
    TutorialAction.ChooseBalloon -> now.manualBalloonId != null && now.manualBalloonId != entry.manualBalloonId
    TutorialAction.SaveWorkflow -> now.savedWorkflowId != null && now.savedWorkflowId != entry.savedWorkflowId
    TutorialAction.RunOwnEnds -> entry.runningWorkflowId != null && now.runningWorkflowId != entry.runningWorkflowId
    else -> (stateIn(now) == true && stateIn(entry) == false) || (stepsIn(now) ?: 0) > (stepsIn(entry) ?: 0)
}

/** How long a finished action stays visible before the tour moves on (and the pause after the last change). */
const val TUTORIAL_ADVANCE_DELAY_MS = 900L

/**
 * The tour's stored state (part of the app settings, but not of a backup: it belongs to this
 * installation).
 *
 * @property offerPending the tour still waits to be offered; set only on a fresh installation, so an
 *   update does not suddenly ask people who know the app
 * @property step the step of a running tour, null = none; kept so a tour the system interrupted can continue
 * @property returnAddress the real device that was connected when the tour began; it is connected
 *   again when the tour ends
 * @property section the single section that runs, null = the whole tour
 * @property balloonIds the practice balloons the tour measured; at the end the user decides whether they stay
 * @property workflowId the practice workflow the tour saved, same question at the end
 */
@Serializable
data class TutorialSettings(
    val offerPending: Boolean = false,
    val step: String? = null,
    val returnAddress: String? = null,
    val section: String? = null,
    val balloonIds: List<String> = emptyList(),
    val workflowId: String? = null,
) {
    /**
     * The tour has begun and is not over, also when the system ended the app in between and the user has not chosen yet whether it
     * goes on: until then its practice items must not reach the other device (inbox/vapo-app#141). Not with a step only another
     * version knows: nobody would be asked then, and the sync and the automatic backup would wait forever.
     */
    val unfinished: Boolean get() = TutorialStep.fromName(step) != null

    /** The tour left something behind the user may want to remove. */
    val createdSomething: Boolean get() = balloonIds.isNotEmpty() || workflowId != null

    /**
     * Remembers what [step]'s action created between [entry] and [now]: a newly measured balloon,
     * a saved workflow. Other steps change nothing.
     */
    fun withCreated(step: TutorialStep, entry: TutorialObservation, now: TutorialObservation): TutorialSettings = when (step)
    {
        TutorialStep.BalloonMeasure -> copy(balloonIds = (balloonIds + (now.balloonIds - entry.balloonIds)).distinct())
        TutorialStep.Save -> copy(workflowId = now.savedWorkflowId ?: workflowId)
        else -> this
    }
}
