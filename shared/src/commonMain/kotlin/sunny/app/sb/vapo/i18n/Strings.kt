package sunny.app.sb.vapo.i18n

import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.BackupTask
import sunny.app.sb.vapo.app.SetUpAgain
import sunny.app.sb.vapo.app.SkipReason
import sunny.app.sb.vapo.app.SyncResult
import sunny.app.sb.vapo.app.TutorialAction
import sunny.app.sb.vapo.app.TutorialSection
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.TutorialView
import sunny.app.sb.vapo.app.actionFor
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.InfoKey
import sunny.app.sb.vapo.device.InfoValue
import sunny.app.sb.vapo.device.LimitRefusal
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.SessionEvent
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.SyncCount
import sunny.app.sb.vapo.util.fmt1
import sunny.app.sb.vapo.util.fmtShort
import sunny.app.sb.vapo.util.formatDurationReadable
import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.workflow.MAX_PLAN_STEPS
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.WorkflowRunner

/*
 * Localization (German + English).
 *
 * Every user-visible text lives in the [Strings] interface; [En] and [De] implement it. A missing
 * translation is therefore a compile error, not a runtime surprise. The approach is plain Kotlin,
 * so it works identically on Android and desktop without a resource plugin, and the language can be
 * switched inside the app without restarting.
 *
 * The core (controller, workflow runner, devices) never produces finished sentences. It reports
 * typed values ([AppMessage], [RunFailure], [InfoKey], …) that are turned into text here.
 *
 * Not localized on purpose: the BLE debug log (a technical tool, always English), brand and model
 * names, and texts the user typed (workflow names, notify texts).
 *
 * Adding a language: implement [Strings], add an [AppLanguage] entry and extend [stringsFor].
 */

/** Language choice in the settings. [System] follows the device language (fallback English). */
@Serializable
enum class AppLanguage { System, German, English }

/** Returns the strings for [language]; [systemLanguage] is an ISO 639 code such as "de". */
fun stringsFor(language: AppLanguage, systemLanguage: String = systemLanguage()): Strings = when (language) {
    AppLanguage.German -> De
    AppLanguage.English -> En
    AppLanguage.System -> if (systemLanguage.lowercase().startsWith("de")) De else En
}

/** ISO 639 code of the device/OS language, e.g. "de" or "en". */
expect fun systemLanguage(): String

interface Strings {
    // ---------------------------------------------------------------- formatting
    val decimalSeparator: Char

    /** Live value from °C with one fixed decimal ("185.0 °C" / "365,0 °F"); "– °C" if unknown. */
    fun temp(c: Double?, unit: TempUnit = TempUnit.Celsius): String =
        c?.let { withUnit(unit.fromC(it).fmt1(decimalSeparator), unit.symbol) } ?: withUnit("–", unit.symbol)

    /**
     * Temperature from °C for sentences, without a trailing ".0" ("185 °C", "185.5 °C", "365 °F"). °F in whole degrees, as
     * they are set and as the device's display shows them (see [TempUnit.whole]).
     */
    fun degrees(c: Double, unit: TempUnit = TempUnit.Celsius): String = withUnit(degreesNumber(c, unit), unit.symbol)

    /** The number of [degrees] without its unit, for "180 → 185 °C". */
    fun degreesNumber(c: Double, unit: TempUnit): String =
        num(if (unit == TempUnit.Fahrenheit) unit.whole(c).toDouble() else unit.fromC(c))

    /** Like [degrees] for the safety limit [c], never rounded up (see [TempUnit.limitFromC]). */
    fun limitDegrees(c: Double, unit: TempUnit = TempUnit.Celsius): String = withUnit(num(unit.limitFromC(c)), unit.symbol)

    /** [degrees] for a value that may be missing ("– °C"): widgets, tile and notification write it like the app. */
    fun degreesOrDash(c: Double?, unit: TempUnit = TempUnit.Celsius): String = c?.let { degrees(it, unit) } ?: withUnit("–", unit.symbol)

    /** Number for sentences, without a trailing ".0". */
    fun num(c: Double): String = c.fmtShort(decimalSeparator)

    /** Milliseconds as seconds with two decimals ("5.49 s" / "5,49 s"), for the run log. */
    fun secondsMs(ms: Long): String =
        "${ms / 1000}$decimalSeparator${((ms % 1000) / 10).toString().padStart(2, '0')} s"

    fun minutes(min: Long): String = if (min < 60) withUnit(min, "min") else formatDurationReadable((min * 60).toInt())

    // ---------------------------------------------------------------- general
    val ok: String
    val cancel: String
    val save: String
    val discard: String
    val reallyQuestion: String
    val on: String
    val off: String

    // ---------------------------------------------------------------- navigation
    val tabDevice: String
    val tabWorkflows: String

    // ---------------------------------------------------------------- platform gate (Android)
    val permissionText: String
    val grantPermission: String
    val bluetoothOff: String
    val enableBluetooth: String

    // ---------------------------------------------------------------- scan
    val scanHint: String
    val scanning: String
    val stop: String
    fun devicesFound(n: Int): String
    val searchAgain: String
    val demoDevices: String
    val demoDevicesHint: String
    val demoSuffix: String

    // ---------------------------------------------------------------- guided tour (#18, #20)
    /** Entry in ⚙ → More. */
    val tutorialOpen: String
    val tutorialOpenSummary: String
    /** First start: the offer. */
    val tutorialOfferTitle: String
    val tutorialOfferText: String
    val tutorialOfferStart: String
    val tutorialOfferLater: String
    /** A tour the system interrupted. */
    val tutorialResumeTitle: String
    val tutorialResumeText: String
    val tutorialResume: String
    val tutorialEnd: String
    /** A real device is connected when the tour should start. */
    val tutorialDisconnectTitle: String
    fun tutorialDisconnectText(device: String): String
    val tutorialDisconnectStart: String
    /** ⚙ → Start the tour: whole tour or one section. */
    val tutorialChooseTitle: String
    val tutorialAll: String
    val tutorialAllSummary: String
    fun tutorialSectionName(section: TutorialSection): String
    fun tutorialSectionSummary(section: TutorialSection): String
    /** The end of a tour that created a practice balloon / workflow (`names` of them). */
    val tutorialCleanupTitle: String
    fun tutorialCleanupText(names: List<String>): String
    val tutorialCleanupKeep: String
    val tutorialCleanupRemove: String
    /** The card: "section · x of n". */
    fun tutorialCounter(section: TutorialSection, number: Int, count: Int): String
    val tutorialNext: String
    val tutorialFinish: String
    /** Ends the whole tour. */
    val tutorialSkip: String
    /** On a section's first step: on to the next section. */
    val tutorialSkipSection: String
    /**
     * [view]: what differs on screen, e.g. the temperature bar instead of the dial (large font, low
     * window) or no measured balloon yet.
     */
    fun tutorialTitle(step: TutorialStep, view: TutorialView): String
    fun tutorialText(step: TutorialStep, view: TutorialView): String
    /** What to do in this step, null = nothing (the user reads and goes on). */
    fun tutorialAction(step: TutorialStep, view: TutorialView): String?
    val connect: String
    /** Heading of the device overview (start screen and the sheet behind the device chip). */
    val devicesTitle: String
    /** Screen reader text of the device chip on the control page. */
    val switchDevice: String
    /** Screen reader text of the check mark at the active device in the list. */
    val currentDevice: String
    /** "zuletzt heute 20:41" / "last seen today 8:41 PM"; [daysAgo] 0 = today, 1 = yesterday, else [date]. */
    fun lastSeen(daysAgo: Int, time: String, date: String): String
    /** Signal of a found device in words ("Signal gut"). */
    fun signal(level: sunny.app.sb.vapo.app.SignalLevel): String
    val open: String
    val appSettings: String
    val history: String
    val historySettings: String
    val chartSection: String
    val showCurrent: String
    val showTarget: String
    val showPump: String
    val showHeater: String
    val showMarkers: String
    val smoothing: String
    val smoothCurrent: String
    val smoothTarget: String
    val figures: String
    val controlPageCard: String
    val cardWindow: String
    val defaultWindow: String
    val statistics: String
    fun statsSessions(n: Int): String
    val favoriteTemps: String
    /** The busiest hours of the day, [from] and [to] by the clock rule of the app ([formatHour]). */
    fun timeOfDaySummary(from: String, to: String, day: String): String
    val perDevice: String
    val historyEmpty: String
    val historyRecording: String
    val noSessions: String
    val sectionSessions: String
    val sectionProtocol: String
    val runningNow: String
    val selectAll: String
    val compareSessions: String
    val resetFilter: String
    val protocolEmpty: String
    val bleLogEmpty: String
    /** The run log is off and there is nothing to show; the button next to it leads to the switch. */
    val protocolOff: String
    val protocolNoMatch: String
    val errorsOnly: String
    val technicalEntries: String
    val loadOlder: String
    val legendCurrent: String
    val legendTarget: String
    val legendPump: String
    val legendHeater: String
    val bleRaw: String
    fun selectedCount(n: Int): String
    val rangeAll: String
    fun minutes(n: Int): String
    val now: String
    val statDuration: String
    val statHeating: String
    val statPump: String
    fun pumpPhases(n: Int): String
    val statAvg: String
    val statMax: String
    val statMaxTarget: String
    val ventyHistoryNote: String
    val chartPosition: String
    val rename: String
    val editDevice: String
    val tileTapToConnect: String
    val tileConnecting: String
    val tileHeaterOff: String
    val addQuickTile: String
    val ownColor: String
    val colorBrightness: String
    val forgetDevice: String
    val badgeSymbol: String
    val badgeColor: String
    val badgeDefaultColor: String
    val renameHint: String
    fun readyCooldown(sec: Int): String
    val readyCooldownHint: String
    val widgets: String
    val widgetChooseDevice: String
    val widgetFollowActive: String
    val widgetFollowActiveHint: String
    fun widgetMore(n: Int): String
    val widgetColorTitle: String
    val widgetStyleCustom: String
    val widgetManyEntries: String
    val widgetManyEntriesHint: String
    val widgetModeList: String
    val widgetModeGrid: String
    val widgetModeCompact: String
    val widgetAddTitle: String
    val customizeWidgets: String
    val widgetsHint: String
    val widgetStyleApp: String
    val widgetOpacity: String
    val widgetAddControl: String
    val widgetAddFavorites: String
    val widgetNoFavorites: String
    /** Favorites widget: every fitting favorite is hidden in this widget (#40). */
    val widgetFavoritesHidden: String
    /** Favorites widget: starred workflows exist, but none fits [device] (#40). */
    fun widgetNoFavoritesFor(device: String): String
    val views: String
    val workflowListView: String
    val viewCards: String
    val viewCompact: String
    val viewGrouped: String
    val sortRecent: String
    val sortUsage: String
    val search: String
    val noSearchResults: String
    fun usedTimes(n: Int): String
    val favorite: String
    val more: String
    val lockNone: String
    val lockDelete: String
    val lockFull: String
    val lockedHint: String
    val deleteProtected: String
    fun deleted(name: String): String
    val undo: String
    val stepsTitle: String
    val voiceControl: String
    val voiceControlHint: String
    val launcherShortcuts: String
    val launcherShortcutsHint: String
    val voiceButton: String
    fun shortcutConnect(model: String): String
    fun shortcutStart(name: String): String
    val about: String
    fun aboutVersion(version: String): String
    val aboutDescription: String
    val aboutPrivacy: String
    val aboutGithub: String
    val aboutDonate: String
    /** Updates line of the about dialog after an installation by hand: opens the latest release (#108). */
    val aboutUpdatesLook: String
    /** Hint under [aboutUpdatesLook]: what the link does, and Obtainium. */
    val aboutUpdatesTip: String
    /** Updates line after an installation from F-Droid or one of its clients. */
    val aboutUpdatesFdroid: String
    /** Updates line after an installation from Google Play. */
    val aboutUpdatesPlay: String
    /** Updates line after an installation by Obtainium. */
    val aboutUpdatesObtainium: String
    val aboutBuiltWith: String
    /** Third-party code bundled with the app (licence notice). */
    val aboutThirdParty: String
    val aboutDisclaimer: String
    /** Link to the privacy policy. */
    val aboutPrivacyPolicy: String
    /** The app's licence, as a link to its text. */
    val aboutLicense: String
    /** Heater warning and own responsibility, with the way to the safety limits. */
    val aboutSafety: String
    val close: String
    val sortBy: String
    val sortCustom: String
    val sortName: String
    val sortDevice: String
    val sortDuration: String
    val onlyMatching: String
    val moveUp: String
    val moveDown: String
    val noWorkflowsMatch: String
    val forget: String
    val reallyForget: String
    val addDeviceTitle: String
    val back: String
    val notConnectedTitle: String
    fun retryIn(sec: Int): String
    val connectNow: String
    /** Connection line while Bluetooth is off; the app connects by itself once it is back. */
    val waitingForBluetooth: String
    val notConnectedSettingsHint: String

    // ---------------------------------------------------------------- device
    fun modelName(model: DeviceModel): String = when (model) {
        DeviceModel.VolcanoHybrid -> "Volcano Hybrid"
        DeviceModel.Venty -> "Venty"
        DeviceModel.Unknown -> unknownDevice
    }
    val unknownDevice: String
    /** Name without model line, for tight places such as chips and list facts. */
    fun shortModelName(model: DeviceModel): String =
        if (model == DeviceModel.VolcanoHybrid) "Volcano" else modelName(model)
    fun connection(state: ConnectionState): String
    val connecting: String
    val notConnected: String
    /** Status dot of a bound widget whose connection failed while the app tries again (no seconds). */
    val widgetLinkRetrying: String
    val reconnect: String
    val disconnect: String
    fun targetLine(target: String): String
    val heaterOffSuffix: String
    val readySuffix: String
    val coolingSuffix: String
    val heatingSuffix: String
    val modeNormal: String
    val modeBoost: String
    val modeSuperBoostShort: String
    val modeSuperBoost: String

    /** Name of a boost mode in full. */
    fun boostName(mode: HeatMode): String = if (mode == HeatMode.SuperBoost) modeSuperBoost else modeBoost

    /** The same for the number in a run log entry, see [LimitRefusal.LOG_MODE]. */
    fun boostName(ordinal: Long?): String = boostName(if (ordinal == HeatMode.SuperBoost.ordinal.toLong()) HeatMode.SuperBoost else HeatMode.Boost)
    fun offset(label: String): String
    val manage: String
    val recordButton: String
    /** Short label of the record button on the workflow list (its description stays [recordButton]). */
    val recordShort: String
    val deviceInfo: String
    val battery: String
    val chargingSuffix: String
    val autoOffIn: String
    val serial: String
    val firmware: String
    fun infoKey(key: InfoKey): String
    fun infoValue(value: InfoValue): String = when (value) {
        is InfoValue.Text -> value.text
        is InfoValue.Minutes -> minutes(value.minutes)
        is InfoValue.Flag -> if (value.on) on else off
    }
    fun capability(c: Capability): String
    val deviceSettings: String

    // ---------------------------------------------------------------- notifications (Android)
    val channelControl: String
    val channelReady: String
    val channelEvents: String
    val notifications: String
    val notificationsHint: String
    val notifyWorkflowEnd: String
    val notifyWorkflowHints: String
    val notifyConnectionLost: String
    /** Switch: heating as a progress bar in the notification (Android 16+, #40). */
    val heatProgress: String
    val heatProgressHint: String
    val connectionLostTitle: String
    fun connectionLostText(model: String): String
    val actionHeaterOff: String
    val actionStopWorkflow: String
    val actionMinus: String
    val actionPlus: String
    /** Shown for a few seconds when a heating button is tapped on a locked phone (inbox/vapo-app#87). */
    val unlockToHeat: String

    /** Screen reader text of the lock in a bound widget. */
    val widgetUnbind: String
    val readyTitle: String
    fun readyText(model: String, temp: String): String
    val readyNotification: String
    val readyNotificationHint: String
    val keepAlive: String
    val keepAliveHint: String
    fun autoOffInShort(duration: String): String
    val autoOff: String
    val brightness: String
    val vibration: String
    val displayOnCooling: String

    // ---------------------------------------------------------------- messages from the core
    fun message(m: AppMessage, unit: TempUnit = TempUnit.Celsius): String

    // ---------------------------------------------------------------- recording
    fun recording(elapsed: String, steps: Int): String
    val recordingHint: String
    val done: String
    fun recordingName(model: DeviceModel?): String
    val saveRecording: String

    // ---------------------------------------------------------------- running workflows
    fun stepOf(index: Int, total: Int, label: String): String
    fun remaining(duration: String): String
    fun finished(name: String): String
    fun cancelled(name: String): String
    fun failed(name: String, reason: RunFailure, unit: TempUnit = TempUnit.Celsius): String = "✗ $name: " + failure(reason, unit)
    /** Why a workflow failed, as the rest of a sentence. */
    fun failure(reason: RunFailure, unit: TempUnit): String

    // ---------------------------------------------------------------- workflow list / editor
    val workflows: String
    val noWorkflowsYet: String
    /** Device filter chip, e.g. "Fits Venty". */
    fun onlyMatchingFor(model: String): String
    /** Head of the folded section with the workflows that do not fit the connected device. */
    fun forOtherDevices(count: Int): String
    fun forOtherDevicesHint(model: String): String
    /** Line on a workflow that cannot run here; [reason] is one of the sentences below. */
    fun doesNotFit(reason: String): String
    fun needsPump(model: String): String
    val needsBoost: String
    fun madeFor(model: String): String
    /** Why a workflow with an [unknownStep] cannot run, as a sentence part. */
    val hasUnknownStep: String

    /** Why a workflow does not run or is not imported: its repeats unroll to more than [MAX_PLAN_STEPS] steps. */
    val hasTooManySteps: String
    val startOptions: String
    val connectToStart: String
    fun connectedTo(model: String): String
    val allDevices: String
    fun stepCount(n: Int): String
    val start: String
    val edit: String
    val copy: String
    val delete: String
    val copySuffix: String
    val newWorkflow: String
    val editWorkflow: String

    // Leaving the editor with unsaved work
    val discardChangesTitle: String
    fun discardChangesText(count: Int, name: String): String
    val discardRecordingTitle: String
    fun discardRecordingText(name: String): String
    val keepEditing: String
    /** The same button while the recording still runs (closing the desktop window). */
    val keepRecording: String
    /** A recording ended on its own while the editor holds unsaved work. */
    val recordingWaitsForEditor: String
    /** Menu entry of the editor that throws the edits away. */
    val discardChanges: String

    val name: String
    val defaultWorkflowName: String
    /** Switch row of the editor: title and what it covers below. */
    val heaterOffAtEndTitle: String
    val heaterOffAtEndHint: String
    /** Group labels of the editor: target device, and list or lanes. */
    val editorDevice: String
    val editorView: String
    val sortRating: String
    val allRatings: String
    fun minStars(n: Int): String
    val sessionNote: String
    val sessionNoteHint: String
    val addNote: String
    val editNote: String
    fun rateStars(n: Int): String
    fun ratingLabel(n: Int): String
    val maintenanceTitle: String
    val maintenanceFromStart: String
    val maintenanceSwitch: String
    val maintenanceHint: String
    val maintenanceDone: String
    val maintenanceAdd: String
    val maintenanceSuggest: String
    val maintenanceEdit: String
    /** Title of the dialog for a new task. */
    val maintenanceNew: String
    /** The snackbar with "undo" after the task [name] was marked as done. */
    fun maintenanceMarkedDone(name: String): String
    val maintenanceName: String
    /** Label above the interval stepper, e.g. "Every … sessions". */
    fun maintenanceEvery(unit: MaintenanceUnit): String
    /** Label above the unit choice (heating hours / days / sessions). */
    val maintenanceCountBy: String
    /** Name of a unit on its segmented button. */
    fun maintenanceUnit(unit: MaintenanceUnit): String
    /** Unit after the number in the stepper: "h" for hours, empty where the label names it. */
    fun maintenanceUnitShort(unit: MaintenanceUnit): String
    /** Progress line, [used] as made by MaintenanceStatus.usedText. */
    fun maintenanceProgress(unit: MaintenanceUnit, used: String, every: Int): String
    fun maintenanceDue(name: String): String
    /** What has passed since last time, [used] as made by MaintenanceStatus.usedText. */
    fun maintenanceDueText(unit: MaintenanceUnit, used: String): String
    val taskCleanScreens: String
    val taskCleanChamber: String
    val taskCleanCooling: String
    val taskChangeFilterWater: String
    val backupTitle: String
    val backupHint: String
    val backupCreate: String
    val backupRestore: String

    // ---------------------------------------------------------------- automatic backup (#4)
    val autoBackupTitle: String
    val autoBackupSwitch: String
    val autoBackupHint: String
    fun autoBackupFolder(name: String): String
    val autoBackupNoFolder: String
    val autoBackupChooseFolder: String
    val autoBackupNow: String
    fun autoBackupKeep(count: Int): String
    /** "Last backup today 20:41" ([daysAgo] = calendar days, [date] for older ones). */
    fun autoBackupLast(daysAgo: Int, time: String, date: String): String
    val autoBackupNever: String
    fun autoBackupError(detail: String): String

    /** Why nothing is written any more while [fileName] holds data of another device. */
    fun autoBackupRefused(fileName: String): String
    val autoBackupFolderHint: String

    // ---------------------------------------------------------------- history sync phone/PC (inbox/vapo-app#123)
    /** "phone" or "PC", also the suffix of a workflow copy. */
    fun deviceKind(source: BackupSource): String
    fun syncTitle(other: BackupSource): String
    val syncSwitch: String
    fun syncHint(other: BackupSource): String
    /** What wins, what is deleted and what stays separate (shown while the sync is on). */
    val syncRules: String
    val syncNeedsFolder: String
    val syncNow: String
    fun syncNever(other: BackupSource): String
    /**
     * The newest backup of the other device ([file], null = not named) could not be read (inbox/vapo-app#140), or a backup is dated in
     * the future, so nobody knows which one is the newest (inbox/vapo-app#141).
     */
    fun syncSkipped(reason: SkipReason, other: BackupSource, file: String? = null): String
    /** [at] and [fileAt] from [dayAndTime]. */
    fun syncLast(at: String, other: BackupSource, fileAt: String): String
    /** [what] from [syncResult]. */
    fun syncLastChange(at: String, what: String): String
    /** "Sessions: 2 new, 1 deleted. Workflows: 1 changed." */
    fun syncResult(result: SyncResult): String
    /** "today 20:41" ([daysAgo] = calendar days, [date] for older ones). */
    fun dayAndTime(daysAgo: Int, time: String, date: String): String

    val restoreTitle: String
    /** Restore dialog: what the opened backup holds. */
    fun restoreContents(date: String, workflows: Int, balloons: Int, sessions: Int): String
    /** Restore dialog on a device that holds nothing yet: why "Replace" is suggested. */
    val restoreEmptyDevice: String
    /** Restore dialog: what "Replace" brings and what it does not. */
    val restoreReplaceText: String
    /** Restore dialog: what "Merge" brings and what it does not. */
    val restoreMergeText: String
    /** Restore dialog, added when the backup holds values this version does not know (inbox/vapo-app#140). */
    val restoreIncomplete: String
    /** While a large file is being opened. */
    val readingFile: String
    val backupReplace: String
    /** Restore dialog: add what is missing here (inbox/vapo-app#122). */
    val backupMerge: String

    // ---------------------------------------------------------------- creating and restoring (inbox/vapo-app#139)
    /** Shown while [task] runs. */
    fun backupRunning(task: BackupTask): String
    /** Title after [task] failed. */
    fun backupFailedTitle(task: BackupTask): String
    /** Nothing has changed; [detail] = the technical reason. */
    fun backupFailedText(task: BackupTask, detail: String): String
    /** [task] needs more memory than the system gives the app. */
    fun notEnoughMemory(task: BackupTask): String
    /** A restore could not be finished after several starts. */
    val restoreGaveUp: String
    val restoreWaitingTitle: String
    val restoreWaitingText: String
    val restoreNotSavedTitle: String
    /** [data] of the restored backup is not on the disk yet. */
    fun restoreNotSavedText(data: List<StoredData>): String
    val restoredTitle: String
    /** Introduces the list of [setUpAgain]. */
    val restoredText: String
    fun setUpAgain(what: SetUpAgain): String
    /** Damaged local files found at start (inbox/vapo-app#100): dialog title. */
    val damagedFilesTitle: String
    /** Which data could not be read and was reset; the damaged files were kept as copies. */
    fun damagedFilesText(data: List<StoredData>): String
    /** Extra warning when the settings were damaged: the safety limits are off again. */
    val damagedFilesSafety: String
    /** The list of sessions was lost and made anew from the curves (inbox/vapo-app#142): dialog title. */
    val historyRebuiltTitle: String
    /**
     * What is missing now and how it comes back. [keptBackup] = how the names of the files begin that the automatic backup sets
     * aside when they hold more than the device; null = it is off.
     */
    fun historyRebuiltText(keptBackup: String?): String
    /** Local files of a newer app version that could be read in part (inbox/vapo-app#140): dialog title. */
    val partlyReadTitle: String
    /** Which data is incomplete, and that the original was kept as a copy. */
    fun partlyReadText(data: List<StoredData>): String
    /** Extra warning when the settings are incomplete: safety limits may be missing. */
    val partlyReadSafety: String
    /** Local files that could not be read at start (inbox/vapo-app#138): dialog title. */
    val unreadableTitle: String
    /** Which data is missing in this run, that nothing is lost, and what to do. */
    fun unreadableText(data: List<StoredData>): String
    /** Extra warning when the settings could not be read: the safety limits are off for now. */
    val unreadableSafety: String
    /** Changes that could not be saved (inbox/vapo-app#138): dialog title. */
    val notSavedTitle: String
    /** Which data is not saved yet, and that the app keeps trying. */
    fun notSavedText(data: List<StoredData>): String
    val steamAnimation: String
    val steamAnimationHint: String
    fun sequencerA11y(steps: String): String
    val redo: String
    val deviceWidgetsTitle: String
    val deviceWidgetsHint: String
    val widgetKindControl: String
    val widgetKindFavorites: String
    val widgetFollowsActive: String
    val functionColorsTitle: String
    fun screenOnLabel(mode: sunny.app.sb.vapo.settings.ScreenOnMode): String
    /** Explains the short "while active" choice of [screenOnLabel] under the button group. */
    val screenOnActiveHint: String
    /** Screen reader labels of the fold arrow of a session group (history). */
    val groupExpand: String
    val groupCollapse: String
    /** For screen readers: how something that folds stands right now. */
    val stateOpen: String
    val stateFolded: String
    /** For screen readers: what a symbol of a device badge shows. */
    fun badgeIconName(icon: BadgeIcon): String
    /** For screen readers: name of a color offered for badges and widgets ("#RRGGBB"); any other color is its code. */
    fun colorName(hex: String): String
    /** For screen readers: the two actions of the color wheel. */
    val moreSaturation: String
    val lessSaturation: String
    /** For screen readers: a chart of the heating time in words, its [strongest] entries first ("Mon 21:00 2 h 10 min"). */
    fun chartSummary(strongest: List<String>): String
    /** Remote control: the pump is running right now. */
    val pumpRunning: String
    /** Shown at a session group that cannot be compared because none of its sessions kept a curve. */
    val groupNoCurves: String
    val widgetLayoutTitle: String
    val widgetShowFavorites: String
    val widgetShowFavoritesHint: String
    val widgetSpacing: String
    val spacingCompact: String
    val spacingNormal: String
    val spacingAiry: String
    val widgetColorByFunction: String
    val widgetColorByFunctionHint: String
    val fnTemperature: String
    val fnHeater: String
    val fnPump: String
    val fnConnect: String
    val fnFavorites: String
    val resetColors: String
    /** Title of the favorites widget when it is not bound to a device. */
    val favoritesTitle: String
    val howItWorks: String
    val sectionControl: String
    val sectionRecording: String
    val sectionAppearance: String
    val sectionShortcuts: String
    val resetCounter: String
    val settingsLabel: String
    val clearText: String
    val previous: String
    val next: String
    val openRemote: String
    val editorList: String
    val editorLanes: String
    val sequencerHint: String
    fun remotePosition(step: Int, steps: Int, planPos: Int, planSize: Int): String
    val remoteHeatingUp: String
    val remoteNext: String
    val remoteOnStart: String
    val remoteOnStartHint: String
    /** Switch: the workflow start in the gap of the dial (#52). */
    val ringStart: String
    val ringStartHint: String
    val dialToggles: String
    val dialTogglesHint: String
    /** Line under the dial: "Favorit · 102 Starts · zuletzt heute 18:09"; [lastRun] null = never. */
    fun ringInfo(favorite: Boolean, runs: Int, lastRun: String?): String
    /** "zuletzt heute 18:09" / "last run today 6:09 PM"; [daysAgo] 0 = today, 1 = yesterday, else [date]. */
    fun lastRun(daysAgo: Int, time: String, date: String): String
    /** Line under the dial while a workflow runs: "Schritt 4 von 5 · Bong Instant · danach Ballon 2". */
    fun ringStepLine(step: Int, steps: Int, name: String, next: String?): String
    /** Short label of the button that opens the remote control sheet. */
    val remoteShort: String
    /** Controls locked while a workflow runs (#54). */
    val lockedDuringRun: String
    val lockedNotice: String
    val unlockedNotice: String
    val unlock: String
    val lockAgain: String
    val tabBalloon: String
    val tabHose: String
    val dialHeaterOff: String
    val dialHeating: String
    val dialCooling: String
    val dialReady: String

    /** Fixed names of the two device functions (toggles). */
    val heaterName: String
    val pumpName: String

    /** The component gallery of debug builds (design system preview). */
    val galleryTitle: String
    val galleryOpen: String
    val galleryHeating: String
    val galleryReady: String
    val galleryBoth: String
    val galleryMix: String
    val galleryTarget: String
    val galleryLists: String

    /** A device toggle whose state the device has not confirmed yet. */
    val sending: String

    /** Spoken names of the −/+ buttons of a stepper; [amount] includes the unit. */
    fun increaseBy(amount: String): String
    fun decreaseBy(amount: String): String

    /** Spoken direction of the chosen sort key. */
    val sortAscendingState: String
    val sortDescendingState: String
    val dialTapOn: String
    val dialTapOff: String
    val pumpBurst: String
    val pumpBurstLength: String
    fun hoseHits(n: Int): String
    val hoseHit: String
    fun hoseHitLeft(sec: Int): String
    fun hoseStairsLine(step: Int, unit: String, every: Int, max: String): String
    fun hoseIdleIn(time: String): String
    val hoseHitLength: String
    val hoseStairs: String
    val hoseStairsHint: String
    val hoseStairStep: String
    val hoseStairEvery: String
    val hoseStairMax: String
    val hoseCelsiusNote: String
    val hoseIdleOff: String
    val hoseIdleOffHint: String
    val hoseIdleMinutes: String
    val statHits: String
    /** Asked in the app when a widget or shortcut starts a workflow and the device is not clear (inbox/vapo-app#148). */
    fun startOnWhich(workflow: String): String
    val startOnWhichHint: String

    /** Notification after a widget tap that started nothing; a tap on it opens the app. */
    val startNeedsApp: String
    val widgetNoDevice: String

    /** State of a not connected device in the smallest widget; at most 7 letters fit. */
    val widgetOffline: String
    val widgetChooseButton: String

    /** Label of the heater button in the one-line control widget. */
    val widgetHeat: String
    val widgetChooseTitle: String
    val widgetChooseHint: String
    val widgetNoKnownDevice: String
    val widgetOpenApp: String
    val colorsDistinct: String
    val colorsSingle: String
    val colorsGrouped: String
    val chooseColor: String
    val groupDays: String
    val groupWeeks: String
    val groupMonths: String
    fun compareSelected(n: Int): String
    /** Shown while choosing, once [max] sessions are ticked and more are there. */
    fun compareLimit(max: Int): String
    val compareTitle: String
    /** Head of the card with the controls below the comparison chart. */
    val compareDisplay: String
    val compareAlignLabel: String
    val compareCurves: String
    val compareColorsLabel: String
    /** Spoken for the mark of a highlighted session in the legend. */
    val highlighted: String
    val compareLoading: String
    val compareNone: String
    val alignHeater: String
    val alignStart: String
    val alignWorkflow: String
    val compareHint: String
    val clearHighlight: String
    val periodWeek: String
    val periodMonth: String
    val periodYear: String
    val periodAll: String
    val statsNoData: String
    val statsHeatingOverTime: String
    /** Below the columns of a month: the day with the most heating time. */
    fun statsPeak(day: String, duration: String): String
    /** Below the year × month map, whose cells hold bare numbers. */
    val heatHoursInCells: String
    val heatmaps: String
    val heatCalendar: String
    val heatYearMonth: String
    val heatDayHour: String
    val heatWeekdayHour: String
    val legendLess: String
    val legendMore: String
    val kpiSessions: String
    val kpiHeating: String
    val kpiMeanSession: String
    val kpiPump: String
    val kpiFavoriteTemp: String
    val kpiMeanTemp: String
    /** Change against the period before; while the period still runs ([running]) only against its same days so far. */
    fun vsBefore(percent: Int, running: Boolean): String
    fun dayMonth(day: Int, month: String): String
    fun weekLabel(week: Int, from: String, to: String): String
    val today: String
    val yesterday: String
    val earlierThisWeek: String
    val earlierThisMonth: String
    val searchWorkflow: String
    val sortNewest: String
    val sortHeating: String
    val sortTemperature: String
    fun showMore(n: Int): String
    val sessionsNoMatch: String
    val noCurveShort: String
    val curveGone: String
    /** The stored curve ends before the session does ([length] from formatDuration). */
    fun curveOfFirstPart(length: String): String
    val storageSection: String
    fun keepCurves(n: Int): String
    val keepCurvesHint: String
    /** The user's limit was lost with a damaged settings file. */
    val curveLimitLost: String
    /** [count] = curves that a lower limit deletes; in the title, so it is seen in any window and font size. */
    fun deleteCurvesTitle(count: Int): String
    /** [keep] = the new limit. */
    fun deleteCurvesText(keep: Int): String
    /** The curve of the open session cannot be read right now. */
    val curveUnreadable: String
    /** [count] sessions on a page over several ones cannot be read right now. */
    fun sessionsUnreadable(count: Int): String
    val tryAgain: String
    /** Snackbar with "undo" after deleting the session that started at [start]. */
    fun sessionDeleted(start: String): String
    val deleteSessionTitle: String
    /** Asked only when the curve cannot be read, so that deleting has no undo. */
    val deleteSessionNoUndo: String
    val runLogSetting: String
    val runLogSettingHint: String
    fun runLogTitle(entries: Int): String
    /** The run log is on now, but this session has no entries. */
    val runLogEmpty: String

    /**
     * One line of the run log. [step] = description of the workflow step for [EventKind.StepStart]
     * (null if unknown).
     */
    fun event(e: SessionEvent, unit: TempUnit, step: String?): String
    val keepScreenOnToggle: String
    val waitReminder: String
    val waitReminderHint: String
    fun waitReminderInterval(text: String): String
    val tryIt: String
    val waitReminderWatch: String
    val waitReminderEditorHint: String
    val waitReminderWatchHint: String
    val recordLongPauseAsTap: String
    val recordLongPauseAsTapHint: String
    val recordLongPauseFrom: String
    /** Milliseconds as seconds with one decimal ("41.2 s"). */
    fun secTenths(ms: Long): String = "${(ms / 1_000.0).fmt1(decimalSeparator)} s"
    fun balloonStep(name: String, time: String): String
    val chipBalloon: String
    val balloons: String
    val balloonNoLimit: String
    val balloonManage: String
    val balloonMeasureNew: String
    val balloonMeasureAgain: String
    val balloonMeasuring: String
    val balloonMeasureStands: String
    val balloonFull: String
    val balloonHowTo: String
    fun balloonSummary(avg: String, n: Int): String
    val balloonStopPoint: String
    fun balloonStopsAfter(time: String): String
    val balloonName: String
    fun balloonDefaultName(n: Int): String
    fun balloonDeleteQuestion(name: String): String
    val balloonNeedsConnection: String
    val balloonMissing: String
    val balloonMeasurements: String
    val balloonLimitHint: String
    val importFile: String
    val importClipboard: String
    val importQr: String
    val exportAllFile: String
    val shareAll: String
    val importTitle: String
    fun importButton(n: Int): String
    val shareWorkflow: String
    val copyAsText: String
    val showQr: String
    val saveAsFile: String
    val qrTooBig: String
    val qrHint: String
    fun repeatStep(steps: Int, times: Int): String
    fun waitTapStep(text: String): String
    /** A step only a newer app version knows (inbox/vapo-app#140), in place of its description. */
    val unknownStep: String
    /** In the editor in place of the step's settings. */
    val unknownStepHint: String
    val chipRepeat: String
    val chipWaitTap: String
    val repeatStepsLabel: String
    val repeatTimesLabel: String
    val waitTapTextLabel: String
    val defaultWaitTapText: String
    val pause: String
    val resume: String
    val continueLabel: String
    val pausedLabel: String
    val waitingForTap: String
    val startKeepHeater: String
    val startHeaterOff: String
    val defaultSuffix: String
    val startHeaterLater: String
    /** Start menu entry: run the one balloon step [n] times, a balloon change between two (#44). */
    fun startWithBalloons(n: Int): String
    /** Hint of the pause between two balloons of such a start. */
    val changeBalloonHint: String
    /** Replaces "step x/y" while balloons of such a start run: "Ballon 2 von 4". */
    fun balloonOf(number: Int, total: Int): String
    val heaterOffDelayTitle: String
    fun heaterOffDelayText(minutes: Int): String
    val waitUntilReached: String
    val addStep: String
    val chipTemperature: String
    val chipPump: String
    val chipWait: String
    val chipHeater: String
    val chipBoost: String
    val chipNotify: String
    val defaultNotifyText: String
    val text: String

    // ---------------------------------------------------------------- step descriptions
    fun heatTo(t: String): String
    fun setTo(t: String): String
    val heaterOnStep: String
    val heaterOffStep: String
    fun waitSeconds(n: Int): String
    fun pumpSeconds(n: Int): String
    /** Target change during a pump step, e.g. "after 10 s → 200 °C". */
    fun pumpDuring(atSec: Int, temp: String): String
    /** Button that adds a target change while pumping (shown with a plus icon). */
    val addDuringTarget: String
    val duringTitle: String
    val duringHint: String
    val duringAt: String
    val duringTemp: String
    val recordStopOnHeaterOff: String
    val recordStopOnHeaterOffHint: String
    val normalModeStep: String
    fun notifyStep(text: String): String

    // ---------------------------------------------------------------- built-in example workflows
    val exampleBalloonStairs: String
    val exampleThreeBalloons: String
    val exampleVentyBoost: String
    val exampleReady: String

    // ---------------------------------------------------------------- design
    val design: String
    val appearance: String
    val modeSystem: String
    val modeLight: String
    val modeDark: String
    val pureBlack: String
    val pureBlackHint: String
    val highContrast: String
    /** Why the switch [highContrast] is off limits: Material You is on. */
    val highContrastFixed: String
    val materialYouHint: String
    val notAvailable: String
    val palettes: String
    fun presetName(id: String): String
    val ownColors: String
    val roleAccent: String
    val roleSelection: String
    val roleExtra: String
    val hue: String
    val saturation: String
    val shapeAndFont: String
    fun corners(dp: Int): String
    fun fontSize(percent: Int): String
    val operation: String
    val quickTemps: String
    val keepScreenOn: String
    val language: String
    val tempUnit: String
    val unitLikeDevice: String
    val languageSystem: String
    val preview: String
    val previewHeat: String
    val previewTonal: String
    val previewOutlined: String
    val previewReady: String
    val previewPump: String
    val resetDesign: String

    // ---------------------------------------------------------------- log
    val copyLog: String
    val clearLog: String
    val hidePolls: String
    val onlyChanges: String
    fun logSummary(visible: Int, total: Int): String

    // ---------------------------------------------------------------- usage statistics (#3)
    val usageTitle: String
    val usageOpen: String
    val usageSetting: String
    val usageSettingHint: String
    val usageHint: String
    fun usageSince(date: String, version: String): String
    val usageEmpty: String
    /** Instead of [usageEmpty] while the counting is off; the switch is right above it. */
    val usageOff: String
    val usageScreens: String
    val usageActions: String
    val usageSettings: String
    val usageQuickExits: String
    val usageSortCount: String
    val usageSortTime: String
    val usageSortName: String
    fun usageScreenLine(opens: Int, time: String, quick: Int): String
    fun usageCount(count: Int): String
    fun usageSettingLine(changes: Int, value: String): String
    fun usageQuickLine(quick: Int, opens: Int): String
    val usageCopy: String
    val usageReset: String
    val usageResetText: String

    // ---------------------------------------------------------------- control page (#35)
    /** Parts of the status sentence above the dial; [target]/[temp] already carry their unit. */
    fun sentencePreset(target: String): String
    val sentencePump: String
    fun sentenceLeft(time: String): String
    /** Heater part while the pump runs (lower case, follows "Pump running · …"). */
    fun sentencePumpHeater(target: String, ready: Boolean): String
    fun sentencePumpCooling(target: String): String
    val sentenceHeaterOff: String
    fun sentenceNow(temp: String): String
    fun sentenceReady(target: String): String
    fun sentenceCooling(target: String): String
    fun sentenceHeating(target: String): String
    fun sentenceEta(time: String): String
    /** Short state line inside the dial (#58): no target, the dial shows it already. */
    val dialPreset: String
    val dialPump: String
    val dialHeatingUp: String
    fun dialEta(time: String): String

    /** State lines of the heater and pump toggles (besides [on] / [off]). */
    val toggleReady: String
    fun toggleLeft(time: String): String

    /** Small labels above the groups of the control page. */
    val targetTemperature: String
    val heatMode: String

    /** Card with the two boost offsets in the ⚙ sheet (Venty). */
    val boostOffsets: String

    /** Steam behind the control page while heating (Design page). */
    val steamOnControl: String
    val steamOnControlHint: String
    /** Slider for how clearly the steam shows: its name (search) and the name with the value ("Dampf-Stärke 125 %"). */
    val steamStrength: String
    fun steamStrengthValue(percent: Int): String
    val steamStrengthHint: String

    // App settings page (inbox/vapo-app#38)
    /** Title of the app settings page. */
    val settingsTitle: String
    /** Placeholder of the search field on the settings page. */
    val settingsSearch: String
    /** The search found no setting. */
    val settingsNoResults: String
    /** Group with the sub pages at the end of the settings page. */
    val sectionMore: String
    /** Short corner radius for the design summary, "Corners 16". */
    fun cornersShort(dp: Int): String
    /** Sub page: workflow list, remote control, recording. */
    val pageWorkflowsRecording: String
    val pageWorkflowsRecordingSummary: String
    /** Sub page: "continue" reminder and maintenance per device. */
    val pageReminders: String
    val pageRemindersSummary: String

    // ---------------------------------------------------------------- safety limits (#11)
    val pageSafety: String
    val pageSafetySummary: String
    val safetyIntro: String
    val safetyMaxTarget: String
    val safetyMaxTargetHint: String
    /** One device's limit, e.g. "Volcano: at most 210 °C". */
    fun safetyLimitFor(device: String, temp: String): String
    /** No device known yet: the limits that apply by default. */
    fun safetyDefaults(volcano: String, venty: String): String
    val safetyHeatWarn: String
    val safetyHeatWarnHint: String
    fun safetyWarnAfter(minutes: Int): String
    val safetyHeatOff: String
    val safetyHeatOffHint: String
    fun safetyOffAfter(minutes: Int): String
    /** Title of the warning notification. */
    fun safetyWarnTitle(minutes: Int): String
    val safetyWarnText: String
    fun safetyWarnTextOff(minutes: Int): String
    val safetyHeaterOffTitle: String
    val safetyHeaterOffText: String

    /** [safetyHeaterOffText], and that [workflow] has ended with it (null = none was running). */
    fun safetyHeaterOffText(workflow: String?): String = listOfNotNull(safetyHeaterOffText, workflow?.let(::workflowEndedToo)).joinToString(" ")
    /** Notification action that switches the heater off. */
    val safetyHeaterOffAction: String
    val safetyKeepHeating: String
    /** Title of the notification when the device does not confirm that [part] is off (#134). */
    fun switchOffOpenTitle(part: SwitchPart): String
    val switchOffOpenText: String
    /** [part] is off after all, later than it should have been. */
    fun switchedOffLate(part: SwitchPart): String
    val switchedOffLateText: String

    // Closing the window of the desktop app (#137)
    /** Asked when the heater would stay on. */
    val closeHeaterTitle: String
    val closeHeaterText: String
    val closeHeaterOff: String
    val closeHeaterKeep: String
    /** Shown while the last switch-offs are sent, and while the data is saved. */
    val closeSwitchingOff: String
    val closeSaving: String
    /** The device did not confirm; the title is [switchOffOpenTitle]. */
    val closeOpenText: String
    val closeReconnect: String
    val closeAnyway: String
    /** Second start of the desktop app while its window could not be brought to the front. */
    val alreadyRunning: String
    val bluetoothUnavailable: String
    /** Sub page: notifications, widgets, tile, voice, launcher shortcuts. */
    val pageNotifications: String
    val pageNotificationsSummary: String

    // The same places in the desktop app, which has no widgets, watch or vibration (inbox/vapo-app#148)
    val pageNotificationsSummaryPc: String
    val notificationsHintPc: String
    val notifyWorkflowHintsPc: String
    val waitReminderHintPc: String
    val aboutPrivacyPc: String
    val waitReminderEditorHintPc: String

    /** Added to [connectionLostText] on the PC, which shows one message for both. */
    fun workflowEndedToo(name: String): String
    /** Sub page: full backup and restore. */
    val pageBackup: String
    val pageBackupSummary: String
    /** Summary of the usage statistics row. */
    val pageUsageSummary: String
    /** Row "About Vapo" and its summary. */
    val pageAbout: String
    val pageAboutSummary: String
    /** Row "Help / Manual" (opens the user manual in the browser) and its summary. */
    val helpManual: String
    val helpManualSummary: String
    /** Folder of the manual in this language under docs/manual ("en" / "de"); not shown, picks the link. */
    val manualFolder: String
    /** Note at the end of the settings page: where the device settings are. */
    val deviceSettingsWhere: String
    /** First line of the device settings sheet. */
    val deviceStoredHint: String
    /** Added to the keep-alive hint in the device sheet: this one is an app setting. */
    val storedInApp: String
    /** Unit the device itself shows (°C / °F group in the device sheet). */
    val deviceDisplayUnit: String
    /** "+ Add" chip of the quick temperatures. */
    val quickTempAdd: String
    /** Content description of a quick temperature chip's cross. */
    fun quickTempRemove(temp: String): String
    /** Dialog to add a quick temperature, with its allowed range. */
    val quickTempAddTitle: String
    fun quickTempRange(min: Int, max: Int, unit: String): String
    /** Maintenance page without a known device. */
    val noKnownDevices: String
}

object En : Strings {
    override val decimalSeparator = '.'

    override val ok = "OK"
    override val cancel = "Cancel"
    override val save = "Save"
    override val discard = "Discard"
    override val reallyQuestion = "Really?"
    override val on = "on"
    override val off = "off"

    override val tabDevice = "Device"
    override val tabWorkflows = "Workflows"

    override val permissionText = "Vapo needs the Bluetooth permission to find and control your devices."
    override val grantPermission = "Grant permission"
    override val bluetoothOff = "Bluetooth is turned off."
    override val enableBluetooth = "Turn on Bluetooth"

    override val scanHint = "Turn your device on and keep it close."
    override val scanning = "Searching for devices …"
    override val stop = "Stop"
    override fun devicesFound(n: Int) = if (n == 1) "1 device found" else "$n devices found"
    override val searchAgain = "Search again"
    override val demoDevices = "Demo devices"
    override val demoDevicesHint = "Simulated Volcano and Venty to try the app without hardware"
    override val demoSuffix = " (demo)"

    override val tutorialOpen = "Start the tour"
    override val tutorialOpenSummary = "A short introduction on a demo device"
    override val tutorialOfferTitle = "A short tour?"
    override val tutorialOfferText = "In a few minutes the app shows you the basics, how to measure a balloon and how to build your own workflow, on a simulated Volcano: no device needed, nothing gets hot. You can skip it at any time and start it, or single sections, later in ⚙ → Start the tour."
    override val tutorialOfferStart = "Start the tour"
    override val tutorialOfferLater = "No, thanks"
    override val tutorialResumeTitle = "Continue the tour?"
    override val tutorialResumeText = "The tour was interrupted. You can continue where you left off."
    override val tutorialResume = "Continue"
    override val tutorialEnd = "End"
    override val tutorialDisconnectTitle = "Start the tour?"
    override fun tutorialDisconnectText(device: String) =
        "The tour runs on a demo device. The connection to $device is ended for it and restored afterwards. The device itself stays as it is: a heater that is on keeps heating."
    override val tutorialDisconnectStart = "Start"
    override val tutorialChooseTitle = "What would you like to see?"
    override val tutorialAll = "Whole tour"
    override val tutorialAllSummary = "All three sections in a row"
    override fun tutorialSectionName(section: TutorialSection) = when (section)
    {
        TutorialSection.Basics -> "Basics"
        TutorialSection.Balloon -> "Measure a balloon"
        TutorialSection.Workflows -> "Build a workflow"
        TutorialSection.Settings -> "Settings"
    }
    override fun tutorialSectionSummary(section: TutorialSection) = when (section)
    {
        TutorialSection.Basics -> "Connect, temperature, heater, pump, history"
        TutorialSection.Balloon -> "How long your balloon takes, so the pump stops in time"
        TutorialSection.Workflows -> "Your own workflow with temperature, a pause and a balloon"
        TutorialSection.Settings -> "Where what is: app, safety, reminders, backup, device"
    }
    override val tutorialCleanupTitle = "Keep the practice items?"
    override fun tutorialCleanupText(names: List<String>) =
        "The tour created ${names.joinToString(", ") { "“$it”" }} for you. Keep or remove?"
    override val tutorialCleanupKeep = "Keep"
    override val tutorialCleanupRemove = "Remove"
    override fun tutorialCounter(section: TutorialSection, number: Int, count: Int) = "${tutorialSectionName(section)} · $number of $count"
    override val tutorialNext = "Next"
    override val tutorialFinish = "Done"
    override val tutorialSkip = "End tour"
    override val tutorialSkipSection = "Skip section"
    override fun tutorialTitle(step: TutorialStep, view: TutorialView) = when (step)
    {
        TutorialStep.Welcome -> "Welcome!"
        TutorialStep.Connect -> "Connect a device"
        TutorialStep.Dial -> if (view.bar) "The temperature bar" else "The temperature dial"
        TutorialStep.Target -> "Setting the target exactly"
        TutorialStep.Heater -> "Heater"
        TutorialStep.Pump -> "Pump"
        TutorialStep.Workflow -> "Workflows"
        TutorialStep.HistoryTab -> "History"
        TutorialStep.History -> "Your sessions"
        TutorialStep.Notification -> if (view.onPc) "Reminders and notifications" else "Notification and widgets"
        TutorialStep.BalloonOpen -> "Measure a balloon"
        TutorialStep.BalloonMeasure -> "Measuring"
        TutorialStep.BalloonMargin -> "The safety margin"
        TutorialStep.BalloonChoose -> "Choose a balloon"
        TutorialStep.WorkflowsTab -> "Your own workflow"
        TutorialStep.NewWorkflow -> "New workflow"
        TutorialStep.AddTarget -> "Adding steps"
        TutorialStep.SetTarget -> "Setting the temperature"
        TutorialStep.AddWait -> "A pause"
        TutorialStep.SetWait -> "Waiting time"
        TutorialStep.AddBalloon -> "Fill a balloon"
        TutorialStep.BalloonChange -> "Temperature while pumping"
        TutorialStep.AddWaitTap -> "Waiting for you"
        TutorialStep.Save -> "Save"
        TutorialStep.StartOwn -> "Start it"
        TutorialStep.RunOwn -> "Your workflow runs"
        TutorialStep.SettingsOpen -> "The settings"
        TutorialStep.SettingsSearch -> "Search"
        TutorialStep.SettingsControl -> "Control page"
        TutorialStep.SafetyOpen -> "Safety"
        TutorialStep.SafetyPage -> "Optional limits"
        TutorialStep.RemindersOpen -> "Reminders and maintenance"
        TutorialStep.RemindersPage -> "Reminders"
        TutorialStep.NotificationsOpen -> if (view.onPc) notifications else pageNotifications
        TutorialStep.NotificationsPage -> "Notifications"
        TutorialStep.BackupOpen -> "Back up and restore"
        TutorialStep.BackupPage -> "Backup"
        TutorialStep.DeviceSettingsOpen -> "Device settings"
        TutorialStep.DeviceSettingsSheet -> "Stored in the device"
        TutorialStep.Done -> "All set!"
    }
    override fun tutorialText(step: TutorialStep, view: TutorialView) = when (step)
    {
        TutorialStep.Dial if view.bar -> "The bar shows the current temperature and the target. Below it you read what the device is doing right now. (In a bigger window or with a smaller font the bar is a round dial.)"
        TutorialStep.Heater if view.bar -> "This button switches the heater on and off. Once the target is reached, the bar glows."
        TutorialStep.Pump if view.bar -> "The pump fills the balloon. While it runs, the bar shows it in colour."
        TutorialStep.Workflow if view.bar -> "A workflow does several steps by itself: temperature, pump, waiting. The button between heater and pump starts the suggested one. You build or record your own in the Workflows tab."
        TutorialStep.BalloonChoose if !view.balloonReady -> "Here you choose which balloon limits the pump. “No limit” means: the pump runs until you switch it off. Once you have measured a balloon, it shows up here."
        TutorialStep.AddBalloon if !view.balloonReady -> "A balloon step runs the pump as long as a measured balloon needs. You have not measured one yet, so the “Balloon” chip is missing; the section “Measure a balloon” shows how. The tour goes on without it."
        TutorialStep.BalloonChange if !view.balloonReady -> "While a balloon or the pump fills, a workflow can change the temperature. Without a balloon step there is nothing to do here; in a pump step it works the same way."
        TutorialStep.StartOwn if view.ownWorkflowId == null -> "You did not save a workflow, so there is nothing of yours to start here. Any workflow in the list starts with its start button."
        TutorialStep.RunOwn if view.bar -> "While your workflow runs, the button between heater and pump shows it. When “Wait for tap” comes, it says “Continue”: tap it, and the workflow is done."
        TutorialStep.Welcome -> "This tour shows you, on a demo Volcano, the basics, how to measure a balloon and how to build your own workflow. It is only simulated: nothing gets hot, and you need no device. You can skip each section."
        TutorialStep.Connect -> "Here the app finds devices near you. Real devices show up the same way: switch them on and tap them."
        TutorialStep.Dial -> "The dial shows the current temperature and the target. Its middle says what the device is doing right now."
        TutorialStep.Target -> "− and + change the target by one degree; hold them to repeat. The quick temperatures jump straight to your favourites; you choose them in ⚙."
        TutorialStep.Heater -> "This button switches the heater on and off; a tap in the middle of the dial does the same. Once the target is reached, the dial glows."
        TutorialStep.Pump -> "The pump fills the balloon. While it runs, the dial shows it in colour."
        TutorialStep.Workflow -> "A workflow does several steps by itself: temperature, pump, waiting. The button in the dial starts the suggested one, and the dial then shows its progress. You build or record your own in the Workflows tab."
        TutorialStep.HistoryTab -> "Every session is saved with its temperature curve."
        TutorialStep.History -> "Here you find every session with its curve, duration and statistics, and you can compare sessions. The tour itself is not saved."
        TutorialStep.Notification -> if (view.onPc) "Reminders, notifications, the backup and much more are in ⚙."
        else "While a device is connected, you also control the heater and pump from the notification. Home screen widgets, reminders and much more are in ⚙."
        TutorialStep.BalloonOpen -> "With a measured balloon the pump stops by itself shortly before the balloon is full. For that you measure once how long filling takes."
        TutorialStep.BalloonMeasure -> "Tap “+ Measure a new balloon”: the pump runs and the time counts. The demo device fills nothing, so just wait about 10 seconds and tap “Full”. Then give the balloon a name."
        TutorialStep.BalloonMargin -> "The pump does not stop at the very end but at the stop point: 95 % by default, so after 9.5 s for a 10 s balloon. Nothing bursts. Measure the same balloon again (+ Measurement) and the app averages the times."
        TutorialStep.BalloonChoose -> "Here you choose which balloon limits the pump. “No limit” means: the pump runs until you switch it off."
        TutorialStep.WorkflowsTab -> "Now you build a small workflow: heat to ${view.exampleTarget}, wait briefly, fill a balloon and go up to ${view.exampleChange} halfway, then wait for you. Workflows live in this tab."
        TutorialStep.NewWorkflow -> "Here are your workflows. You start them here or with the button in the dial."
        TutorialStep.AddTarget -> "A workflow is a list of steps. These chips add a step at the end. The first one: a temperature."
        TutorialStep.SetTarget -> "Here you set the chosen step. With “Wait until reached” the workflow goes on only once the temperature is there."
        TutorialStep.AddWait -> "Next, a short pause."
        TutorialStep.SetWait -> "A new wait starts at 60 s. − and + change it by 5 s, −60 and +60 by a minute; holding repeats."
        TutorialStep.AddBalloon -> "A balloon step runs the pump as long as your measured balloon needs. The chip takes one of your balloons; in the step you can choose another."
        TutorialStep.BalloonChange -> "While the balloon fills, the workflow can change the temperature. The time counts in seconds from the start of pumping; a new change lands in the middle by itself, at 5 s for a 10 s balloon."
        TutorialStep.AddWaitTap -> "“Wait for tap” holds the workflow until you tap “Continue”, for example to change the balloon."
        TutorialStep.Save -> "Your workflow is built."
        TutorialStep.StartOwn -> "Your workflow is in the list now."
        TutorialStep.RunOwn -> "While your workflow runs, the dial shows the steps and the progress. When “Wait for tap” comes, the button in its gap says “Continue”: tap it, and the workflow is done."
        TutorialStep.SettingsOpen -> "⚙ holds the settings of the app: how it looks and how it behaves. What is stored in the device itself has a place of its own; that comes at the end."
        TutorialStep.SettingsSearch -> "Looking for one setting? Type a word here, e.g. “pump”, and tap a hit: it opens the page the setting is on."
        TutorialStep.SettingsControl -> "This group shapes the control page: your quick temperatures, the length of a pump burst${if (view.onPc) "" else ", whether the screen stays on"}, and what the dial shows and switches."
        TutorialStep.SafetyOpen -> "Further down are pages for single topics. First: safety."
        TutorialStep.SafetyPage -> "Here you cap the target temperature, and the app warns you when the device heats for a long time without anyone using it; if you like, it then switches the heater off. Everything stays off until you switch it on."
        TutorialStep.RemindersOpen -> "Next: reminders and maintenance."
        TutorialStep.RemindersPage -> "If you like, a reminder sound beeps while a workflow waits for “Continue”, e.g. for a forgotten balloon. Below, maintenance counts heating hours, days or sessions per device and reminds you of tasks like “Clean the screens” or “Change the water filter water”."
        TutorialStep.NotificationsOpen -> if (view.onPc) "What the app tells you while its window is in the background is on one page."
        else "Notifications, home screen widgets and quick ways into the app are on one page."
        TutorialStep.NotificationsPage -> "Choose which notifications the app sends: temperature reached, workflow finished, connection lost." +
            if (view.onPc) "" else " Further down: widgets, the quick settings tile and voice control."
        TutorialStep.BackupOpen -> "Your workflows, balloons and history belong to you: here you back them up."
        TutorialStep.BackupPage -> "One file holds workflows, balloons, settings, devices and the history, e.g. for a new ${if (view.onPc) "computer" else "phone"}. The automatic backup writes it daily into a folder you choose, e.g. one that Nextcloud uploads."
        TutorialStep.DeviceSettingsOpen -> "Back on the control page: the slider icon opens the settings stored in the device itself."
        TutorialStep.DeviceSettingsSheet -> "These values live in the device, e.g. auto-off, display brightness and vibration: they stay when you change the ${if (view.onPc) "computer" else "phone"}. Below them is the device info."
        TutorialStep.Done -> "That's it. The demo device is disconnected now. You can repeat the tour or single sections any time in ⚙ → Start the tour. Enjoy!"
    }
    override fun tutorialAction(step: TutorialStep, view: TutorialView) = when (step.actionFor(view))
    {
        TutorialAction.None -> null
        else -> when (step)
        {
            TutorialStep.Connect -> "Tap the demo Volcano."
            TutorialStep.Dial -> "Drag the ${if (view.bar) "bar" else "dial"} to change the target temperature."
            TutorialStep.Heater -> "Switch the heater on."
            TutorialStep.Pump -> "Switch the pump on."
            TutorialStep.Workflow -> "Start the workflow."
            TutorialStep.HistoryTab -> "Open the history."
            TutorialStep.BalloonOpen -> "Tap “Balloons…”."
            TutorialStep.BalloonMeasure -> "Measure a balloon and save it."
            TutorialStep.BalloonChoose -> "Tap your new balloon."
            TutorialStep.WorkflowsTab -> "Open the Workflows tab."
            TutorialStep.NewWorkflow -> "Tap “New workflow”."
            TutorialStep.AddTarget -> "Tap “Temperature”."
            TutorialStep.SetTarget -> "Set ${view.exampleTarget} (${if (view.unit == TempUnit.Celsius) "+5 twice" else "+5 three times, + twice"}); “Wait until reached” stays ticked."
            TutorialStep.AddWait -> "Tap “Wait”."
            TutorialStep.SetWait -> "Set 5 s: hold − until it shows 5 s."
            TutorialStep.AddBalloon -> "Tap “Balloon”."
            TutorialStep.BalloonChange -> "Tap “Temperature while pumping” and set the new target to ${view.exampleChange} (+5 ${if (view.unit == TempUnit.Celsius) "four" else "seven"} times)."
            TutorialStep.AddWaitTap -> "Tap “Wait for tap”."
            TutorialStep.Save -> "Tap “Save”."
            TutorialStep.StartOwn -> "Start your workflow."
            TutorialStep.RunOwn -> "Wait for “Continue” and tap it."
            TutorialStep.SettingsOpen -> "Tap ⚙."
            TutorialStep.SafetyOpen -> "Tap “Safety”."
            TutorialStep.RemindersOpen -> "Tap “Reminders and maintenance”."
            TutorialStep.NotificationsOpen -> "Tap “${if (view.onPc) notifications else pageNotifications}”."
            TutorialStep.BackupOpen -> "Tap “Back up and restore”."
            TutorialStep.DeviceSettingsOpen -> "Tap the slider icon."
            else -> null
        }
    }
    override val connect = "Connect"
    override val devicesTitle = "Devices"
    override val switchDevice = "Switch device"
    override val currentDevice = "Current device"
    override fun lastSeen(daysAgo: Int, time: String, date: String) = when (daysAgo) {
        0 -> "last seen today $time"
        1 -> "last seen yesterday $time"
        else -> "last seen $date"
    }
    override fun signal(level: sunny.app.sb.vapo.app.SignalLevel) = when (level) {
        sunny.app.sb.vapo.app.SignalLevel.Good -> "Signal good"
        sunny.app.sb.vapo.app.SignalLevel.Medium -> "Signal medium"
        sunny.app.sb.vapo.app.SignalLevel.Weak -> "Signal weak"
    }
    override val open = "Open"
    override val appSettings = "App settings"
    override val history = "History"
    override val historySettings = "Customize history"
    override val chartSection = "Chart"
    override val showCurrent = "Current temperature"
    override val showTarget = "Target temperature"
    override val showPump = "Pump phases"
    override val showHeater = "Heating phases"
    override val showMarkers = "Workflow steps"
    override val smoothing = "Smoothing"
    override val smoothCurrent = "Smooth the temperature curve"
    override val smoothTarget = "Smooth the target line"
    override val figures = "Key figures"
    override val controlPageCard = "Card on the control page"
    override val cardWindow = "Time window of the card"
    override val defaultWindow = "Time window when opening"
    override val statistics = "Statistics"
    override fun statsSessions(n: Int) = counted(n, "session", "sessions")
    private fun workflows(n: Int) = counted(n, "workflow", "workflows")
    private fun balloonCount(n: Int) = counted(n, "balloon", "balloons")
    override val favoriteTemps = "Favorite temperatures"
    override fun timeOfDaySummary(from: String, to: String, day: String) = "Most often $from–$to · mostly on $day"
    override val perDevice = "Per device"
    override val historyEmpty = "No course yet: it starts as soon as a device is connected."
    override val historyRecording = "Recording… the course appears with the next values."
    override val noSessions = "No saved sessions yet."
    override val sectionSessions = "Sessions"
    override val sectionProtocol = "Log"
    override val runningNow = "Running now"
    override val selectAll = "Select all"
    override val compareSessions = "Compare sessions"
    override val resetFilter = "Reset filter"
    override val protocolEmpty = "No events yet."
    override val bleLogEmpty = "No Bluetooth data yet. It appears once a device is connected."
    override val protocolOff = "The run log is switched off, so nothing is written down here. You can switch it on under “$historySettings”."
    override val protocolNoMatch = "Nothing matches this filter."
    override val errorsOnly = "Errors only"
    override val technicalEntries = "Technical"
    override val loadOlder = "Load older"
    override val legendCurrent = "Current"
    override val legendTarget = "Target"
    override val legendPump = "Pump"
    override val legendHeater = "Heater"
    override val bleRaw = "Raw Bluetooth data"
    override fun selectedCount(n: Int) = "$n selected"
    override val rangeAll = "All"
    override fun minutes(n: Int) = "$n min"
    override val now = "now"
    override val statDuration = "Duration"
    override val statHeating = "Heating"
    override val statPump = "Pump"
    override fun pumpPhases(n: Int) = if (n == 1) "1 phase" else "$n phases"
    override val statAvg = "Average while heating"
    override val statMax = "Highest"
    override val statMaxTarget = "Highest target"
    override val ventyHistoryNote = "The Venty reports no current temperature: the chart shows the target, heating and pump phases."
    override val chartPosition = "Section"
    override val rename = "Rename"
    override val editDevice = "Edit device"
    override val tileTapToConnect = "Tap: connect & heat"
    override val tileConnecting = "Connecting…"
    override val tileHeaterOff = "off"
    override val addQuickTile = "Add the quick settings tile"
    override val ownColor = "Own color"
    override val colorBrightness = "Brightness"
    override val forgetDevice = "Forget device"
    override val badgeSymbol = "Symbol"
    override val badgeColor = "Color"
    override val badgeDefaultColor = "Default"
    override val renameHint = "Own name, e.g. \"Volcano kitchen\""
    override fun readyCooldown(sec: Int) = "Wait before notifying: $sec s"
    override val readyCooldownHint = "Raising the target step by step gives one notification for the last target"
    override val widgets = "Home screen widgets"
    override val widgetChooseDevice = "Which device should the widget show?"
    override val widgetFollowActive = "Active device"
    override val widgetFollowActiveHint = "Follows the device connected in the app"
    override fun widgetMore(n: Int) = "+$n more ›"
    override val widgetColorTitle = "Colors"
    override val widgetStyleCustom = "Own color"
    override val widgetManyEntries = "Many favorites"
    override val widgetManyEntriesHint = "All variants scroll when the widget is too small for every entry."
    override val widgetModeList = "List"
    override val widgetModeGrid = "Grid (2 columns)"
    override val widgetModeCompact = "Compact"
    override val widgetAddTitle = "Add to the home screen"
    override val customizeWidgets = "Customize widgets…"
    override val widgetsHint = "Add them with a long press on the home screen or with the buttons below."
    override val widgetStyleApp = "Like the app"
    override val widgetOpacity = "Background opacity"
    override val widgetAddControl = "+ Control widget"
    override val widgetAddFavorites = "+ Favorites widget"
    override val widgetNoFavorites = "Mark workflows with the star in the app."
    override val widgetFavoritesHidden get() = "All favorites are hidden in this widget. Show them: ⚙ → $pageNotifications"
    override fun widgetNoFavoritesFor(device: String) = "No favorites for $device. Mark matching workflows with the star in the app."
    override val views = "Views"
    override val workflowListView = "Workflow list"
    override val viewCards = "Cards"
    override val viewCompact = "Compact"
    override val viewGrouped = "By device"
    override val sortRecent = "Recent"
    override val sortUsage = "Most used"
    override val search = "Search"
    override val noSearchResults = "No workflow matches the search."
    override fun usedTimes(n: Int) = "used ${n}×"
    override val favorite = "Favorite"
    override val more = "More"
    override val lockNone = "Not locked"
    override val lockDelete = "Protected from deleting"
    override val lockFull = "Locked completely"
    override val lockedHint = "Locked. Unlock it with its lock to change it."
    override val deleteProtected = "Protected from deleting. Unlock it with its lock first."
    override fun deleted(name: String) = "\"$name\" deleted"
    override val undo = "Undo"
    override val stepsTitle = "Steps"
    override val voiceControl = "Voice control"
    override val voiceControlHint = "Microphone on the control page, e.g. \"185 degrees\", \"pump on\", \"heater off\", \"5 degrees warmer\" or a workflow name"
    override val launcherShortcuts = "App icon shortcuts"
    override val launcherShortcutsHint = "Long press the app icon: connect the last device, start workflows, voice command"
    override val voiceButton = "Voice command"
    override fun shortcutConnect(model: String) = "Connect $model"
    override fun shortcutStart(name: String) = "Start $name"
    override val about = "About $APP_NAME"
    override fun aboutVersion(version: String) = "Version $version"
    override val aboutDescription = "Controls the Storz & Bickel Volcano Hybrid and Venty over Bluetooth, with workflows and recording."
    override val aboutPrivacy = "Works without internet access. Your data leaves this phone only when you pass it on: with a backup, the sync or a shared workflow."
    override val aboutGithub = "Source code on GitHub"
    override val aboutDonate = "Donate (Liberapay)"
    override val aboutUpdatesLook = "Look for a new version"
    override val aboutUpdatesTip = "Opens the releases page in your browser. The free app Obtainium can report and install new versions by itself."
    override val aboutUpdatesFdroid = "Updates come through F-Droid."
    override val aboutUpdatesPlay = "Updates come through Google Play."
    override val aboutUpdatesObtainium = "Updates come through Obtainium."
    override val aboutPrivacyPolicy = "Privacy policy"
    override val aboutLicense = "License: GPL-3.0-or-later"
    override val aboutSafety = "A vaporizer is a heater: never leave it heating unattended. Use at your own risk. Optional limits: ⚙ → Safety."
    override val aboutBuiltWith = "Built with Kotlin Multiplatform and Compose Multiplatform."
    override val aboutThirdParty = "QR codes: ZXing and ZXing Android Embedded, Apache License 2.0 · Icons: Material Symbols by Google, Apache License 2.0 · File dialogs (Windows): FileKit, MIT License, with JNA, Apache License 2.0 · Windows app: Java runtime (OpenJDK, GPL 2 with Classpath Exception), Skia (BSD), .NET (MIT)"
    override val aboutDisclaimer = "A private hobby project, not affiliated with Storz & Bickel. Volcano and Venty are trademarks of their owner."
    override val close = "Close"
    override val sortBy = "Sort"
    override val sortCustom = "Own order"
    override val sortName = "Name"
    override val sortDevice = "Device"
    override val sortDuration = "Duration"
    override val onlyMatching = "Only matching"
    override val moveUp = "Move up"
    override val moveDown = "Move down"
    override val noWorkflowsMatch = "No workflow fits the connected device."
    override val forget = "Forget"
    override val reallyForget = "Really forget?"
    override val addDeviceTitle = "Add device"
    override val back = "Back"
    override val notConnectedTitle = "Device not connected"
    override fun retryIn(sec: Int) = "next try in $sec s"
    override val connectNow = "Connect now"
    override val waitingForBluetooth = "Bluetooth is off · connects as soon as it is back on"
    override val notConnectedSettingsHint = "Device settings and info are available once it is connected. Everything below can be changed now."

    override val unknownDevice = "Unknown"
    override fun connection(state: ConnectionState) = when (state) {
        ConnectionState.Connected -> "connected"
        ConnectionState.Connecting -> "connecting …"
        ConnectionState.Disconnecting -> "disconnecting …"
        ConnectionState.Disconnected -> "disconnected"
    }
    override val connecting = "Connecting …"
    override val notConnected = "Not connected."
    override val widgetLinkRetrying = "Connection failed, trying again"
    override val reconnect = "Reconnect"
    override val disconnect = "Disconnect"
    override fun targetLine(target: String) = "Target $target"
    override val heaterOffSuffix = " · heater off"
    override val readySuffix = " · ready ✓"
    override val coolingSuffix = " · cooling …"
    override val heatingSuffix = " · heating …"
    override val modeNormal = "Normal"
    override val modeBoost = "Boost"
    override val modeSuperBoostShort = "Super"
    override val modeSuperBoost = "Superboost"
    override fun offset(label: String) = "$label offset"
    override val manage = "Manage"
    override val recordButton = "Record your session"
    override val recordShort = "Record"
    override val deviceInfo = "Device"
    override val battery = "Battery"
    override val chargingSuffix = " (charging)"
    override val autoOffIn = "Auto-off in"
    override val serial = "Serial number"
    override val firmware = "Firmware"
    override fun infoKey(key: InfoKey) = when (key) {
        InfoKey.BleFirmware -> "BLE firmware"
        InfoKey.OperatingTime -> "Operating time"
        InfoKey.AutoOffAfter -> "Auto-off after"
        InfoKey.Bootloader -> "Bootloader"
        InfoKey.HeaterTime -> "Heating time"
        InfoKey.ChargingTime -> "Charging time"
        InfoKey.Brightness -> "Brightness"
        InfoKey.Vibration -> "Vibration"
    }
    override val deviceSettings = "Device settings"
    override val channelControl = "Device control"
    override val channelReady = "Temperature reached"
    override val channelEvents = "Workflow and connection events"
    override val notifications = "Notifications"
    override val notificationsHint = "Short notifications that fitness watches (e.g. Mi Fitness) pass on too"
    override val notifyWorkflowEnd = "Workflow finished or cancelled"
    override val notifyWorkflowHints = "Notices of a workflow"
    override val notifyConnectionLost = "Connection lost while heating"
    override val heatProgress = "Heating progress in the notification"
    override val heatProgressHint = "A bar from switching on to ready, with the target at its end."
    override val connectionLostTitle = "Connection lost"
    override fun connectionLostText(model: String) = "$model is no longer connected while heating."
    override val actionHeaterOff = "Heater off"
    override val actionStopWorkflow = "Stop workflow"
    override val actionMinus = "Lower"
    override val actionPlus = "Higher"
    override val unlockToHeat = "Unlock the phone first"
    override val widgetUnbind = "Unbind the widget from this device"
    override val readyTitle = "Temperature reached"
    override fun readyText(model: String, temp: String) = "$model is ready at $temp"
    override val readyNotification = "Notify when the temperature is reached"
    override val readyNotificationHint = "With vibration, also while the screen is off"
    override val keepAlive = "Keep on while the app is connected"
    override val keepAliveHint = "Pushes the automatic shutdown back while heating, but not while a workflow is paused or waits for you (experimental)"
    override fun autoOffInShort(duration: String) = " · off in $duration"
    override val autoOff = "Auto-off after"
    override val brightness = "Display brightness"
    override val vibration = "Vibration"
    override val displayOnCooling = "Display on while cooling"
    override fun capability(c: Capability) = when (c) {
        Capability.Pump -> "pump"
        Capability.BoostModes -> "boost modes"
        Capability.Battery -> "battery"
    }

    override fun message(m: AppMessage, unit: TempUnit) = when (m) {
        is AppMessage.ScanFailed -> "Scan failed: ${m.detail}"
        is AppMessage.ConnectFailed -> "Connection failed: ${m.detail}"
        is AppMessage.CommandFailed -> "Command failed: ${m.detail}"
        AppMessage.NoDevice -> "No device connected"
        is AppMessage.NoPump -> "The ${modelName(m.model)} has no pump"
        AppMessage.BusyRecording -> "A workflow cannot run while recording"
        AppMessage.BusyWorkflow -> "Stop the running workflow first"
        AppMessage.TutorialBusy -> "The tour can start once the workflow or recording has ended"
        is AppMessage.TutorialEndedFor -> "The tour ends here: ${m.device} is switched on and would stay on without being seen."
        AppMessage.NothingRecorded -> "Nothing was recorded"
        is AppMessage.VoiceHeard -> if (m.understood) "🎤 \"${m.heard}\"" else "🎤 Not understood: \"${m.heard}\""
        AppMessage.VoiceUnavailable -> "No speech recognition available on this device"
        AppMessage.TileAlreadyAdded -> "The tile is already in the quick settings"
        AppMessage.ImportNothing -> "No workflows found in it"
        is AppMessage.Imported -> if (m.count == 1) "1 workflow imported" else "${m.count} workflows imported"
        is AppMessage.EditsSavedAsCopy -> "This workflow was changed meanwhile. Your version is saved as “${m.name}”."
        AppMessage.CopiedToClipboard -> "Copied to the clipboard"
        is AppMessage.BackupSaved -> "Backup saved: ${statsSessions(m.sessions)}, ${workflows(m.workflows)}, ${balloonCount(m.balloons)}."
        AppMessage.BackupRestored -> "Backup restored"
        is AppMessage.BackupMerged -> "Merged: ${counted(m.sessions, "new session", "new sessions")}, ${workflows(m.workflows)}, ${balloonCount(m.balloons)}."
        AppMessage.BackupTooNew -> "This backup comes from a newer app version. Update the app first."
        is AppMessage.UnknownModel -> "This app version does not know the model of “${m.name}” and cannot connect it. Please update the app."
        is AppMessage.WorkflowNotUnderstood -> "${m.name} $hasUnknownStep. Please update the app."
        is AppMessage.WorkflowTooLong -> "“${m.name}” was not started: $hasTooManySteps."
        is AppMessage.ImportTooLong -> m.names.joinToString { "“$it”" } + (if (m.names.size == 1) " was" else " were") + " left out: $hasTooManySteps."
        is AppMessage.WorkflowOtherDevice -> "“${m.name}” was not started: it is made for ${modelName(m.needed)}."
        is AppMessage.NoFittingDevice -> "“${m.name}” was not started: it fits none of your devices."
        AppMessage.WorkflowsTooNew -> "These workflows come from a newer app version. Update the app first."
        AppMessage.FileNewerOrDamaged -> "This cannot be read: it comes from a newer app version or is damaged"
        AppMessage.FileTooLarge -> "This file is too large for the memory of this device"
        is AppMessage.AutoBackupWritten -> "Saved: ${m.fileName}"
        is AppMessage.AutoBackupFailed -> "Automatic backup failed: ${m.detail}"
        is AppMessage.AutoBackupKept -> "The backup folder holds data that is not on this device. It was kept as ${m.fileName}."
        is AppMessage.AutoBackupLeftAlone -> "The backup folder holds a backup with your data (${m.fileName}). Restore it first; until then it is not overwritten."
        is AppMessage.Synced -> "Synced with the ${deviceKind(m.other)}. ${syncResult(m.result)}"
        is AppMessage.SyncNoFile -> "No backup of the ${deviceKind(m.other)} in this folder yet."
        is AppMessage.SyncSkipped -> syncSkipped(m.reason, m.other)
        is AppMessage.SyncFailed -> "Sync failed: ${m.detail}"
        AppMessage.SaveFailed -> "The file could not be saved"
        AppMessage.ReadFailed -> "The file could not be read"
        AppMessage.PumpAutoStopped -> "Balloon full – pump stopped"
        AppMessage.HoseIdleOff -> "No draw for a while – heater switched off"
        AppMessage.BalloonMeasureTooLong -> "Measurement stopped after 3 minutes"
        is AppMessage.TargetLimited -> "Target limited to ${limitDegrees(m.limitC, unit)} (safety limit)"
        is AppMessage.LimitRefused -> (m.workflow?.let { "\"$it\" not started. " }.orEmpty()) + limitRefused(m.refusal, unit)
        is AppMessage.BoostEnded -> "Back to normal: with your offsets ${tooHot(m.refusal, unit)}"
        is AppMessage.SafetyHeaterOff -> "Long without operation – heater switched off" + m.workflow?.let { ". ${workflowEndedToo(it)}" }.orEmpty()
        is AppMessage.SwitchOffOpen -> "${switchOffOpenTitle(m.part)}. ${switchOffOpenText}"
        is AppMessage.SwitchedOffLate -> switchedOffLate(m.part)
        AppMessage.BluetoothUnavailable -> bluetoothUnavailable
    }

    private fun limitRefused(refusal: LimitRefusal, unit: TempUnit) =
        if (refusal.byOffset) "Offset refused: with it, ${tooHot(refusal, unit)}"
        else "${boostName(refusal.mode)} refused: with your offsets it would heat to at least ${degrees(refusal.coolestC, unit)}, " +
            "above your limit of ${limitDegrees(refusal.limitC, unit)}. Choose smaller offsets."

    private fun tooHot(refusal: LimitRefusal, unit: TempUnit) =
        "${boostName(refusal.mode)} would heat to at least ${degrees(refusal.coolestC, unit)}, above your limit of ${limitDegrees(refusal.limitC, unit)}."

    override fun recording(elapsed: String, steps: Int) = "⏺ Recording · $elapsed · " + stepCount(steps)
    override val recordingHint = "Use the device – in the app or on the device itself."
    override val done = "Done"
    override fun recordingName(model: DeviceModel?) = "Recording" + (model?.let { " " + modelName(it) }.orEmpty())
    override val saveRecording = "Save recording"

    override fun stepOf(index: Int, total: Int, label: String) = "Step $index/$total: $label"
    override fun remaining(duration: String) = " · $duration left"
    override fun finished(name: String) = "✓ $name finished"
    override fun cancelled(name: String) = "■ $name cancelled"
    override fun failure(reason: RunFailure, unit: TempUnit) = when (reason) {
        is RunFailure.Unsupported -> "${modelName(reason.model)} does not support ${reason.missing.joinToString { capability(it) }}"
        RunFailure.Disconnected -> "connection lost"
        RunFailure.UnknownStep -> hasUnknownStep
        is RunFailure.HeatTimeout -> "${degrees(reason.celsius, unit)} not reached (timeout)"
        RunFailure.SafetyOff -> "heater switched off by the safety limits (long without operation)"
        RunFailure.HoseIdle -> "heater switched off, no draw for a while"
        RunFailure.HeaterStaysOff -> "the device did not switch the heater on"
        RunFailure.HeaterOffInWait -> "the heater went off while the workflow was waiting"
        RunFailure.HeaterSwitchedOff -> "the heater was switched off"
        RunFailure.TooManySteps -> hasTooManySteps
        is RunFailure.AboveLimit -> limitRefused(reason.refusal, unit)
        is RunFailure.Error -> reason.detail
    }

    override val workflows = "Workflows"
    override val noWorkflowsYet = "No workflows yet"
    override fun onlyMatchingFor(model: String) = "Fits $model"
    override fun forOtherDevices(count: Int) = "For other devices ($count)"
    override fun forOtherDevicesHint(model: String) = "They do not fit the $model"
    override fun doesNotFit(reason: String) = "Doesn't fit: $reason"
    override fun needsPump(model: String) = "needs the pump – the $model has none"
    override val needsBoost = "uses boost mode, which only the Venty has"
    override fun madeFor(model: String) = "is made for the $model"
    override val hasUnknownStep = "has a step this app version does not know"
    override val hasTooManySteps = "with its repeats it has more than $MAX_PLAN_STEPS steps"
    override val startOptions = "Start options"
    override val connectToStart = "Connect a device to start workflows."
    override fun connectedTo(model: String) = "Connected: $model"
    override val allDevices = "All devices"
    override fun stepCount(n: Int) = if (n == 1) "1 step" else "$n steps"
    override val start = "Start"
    override val edit = "Edit"
    override val copy = "Copy"
    override val delete = "Delete"
    override val copySuffix = " (copy)"
    override val newWorkflow = "New workflow"
    override val editWorkflow = "Edit workflow"
    override val discardChangesTitle = "Discard changes?"
    override fun discardChangesText(count: Int, name: String) =
        "You have $count unsaved ${if (count == 1) "change" else "changes"} in “$name”."
    override val discardRecordingTitle = "Discard recording?"
    override fun discardRecordingText(name: String) = "“$name” is not saved yet."
    override val keepEditing = "Keep editing"
    override val keepRecording = "Keep recording"
    override val recordingWaitsForEditor = "Recording finished. It opens when you leave the editor."
    override val name = "Name"
    override val defaultWorkflowName = "New workflow"
    override val heaterOffAtEndTitle = "Turn the heater off at the end"
    override val heaterOffAtEndHint = "also when cancelled"
    override val editorDevice = "Device"
    override val editorView = "View"
    override val discardChanges = "Discard changes"
    override val sortRating = "Rating"
    override val allRatings = "All"
    override fun minStars(n: Int) = "$n ★ +"
    override val sessionNote = "Note"
    override val sessionNoteHint = "e.g. strain, effect, taste"
    override val addNote = "Add note"
    override val editNote = "Edit note"
    override fun rateStars(n: Int) = if (n == 1) "Rate 1 star" else "Rate $n stars"
    override fun ratingLabel(n: Int) = "Rating: $n of 5"
    override val maintenanceTitle = "Maintenance"
    override val maintenanceFromStart = "Count the whole history (since the first session)"
    override val maintenanceSwitch = "Maintenance reminders"
    override val maintenanceHint = "Reminds you after the set heating hours, days or sessions; counted from the history (it needs the history switched on). The notification comes when the device connects."
    override val maintenanceDone = "Done"
    override val maintenanceAdd = "+ Task"
    override val maintenanceSuggest = "Add suggestions"
    override val maintenanceEdit = "Edit task"
    override val maintenanceNew = "New task"
    override fun maintenanceMarkedDone(name: String) = "“$name” is done, counting starts again"
    override val maintenanceName = "Name"
    override fun maintenanceEvery(unit: MaintenanceUnit) = when (unit) {
        MaintenanceUnit.HeatingHours -> "Every … heating hours"
        MaintenanceUnit.Days -> "Every … days"
        MaintenanceUnit.Sessions -> "Every … sessions"
    }
    override val maintenanceCountBy = "Count by"
    override fun maintenanceUnit(unit: MaintenanceUnit) = when (unit) {
        MaintenanceUnit.HeatingHours -> "Heat time"
        MaintenanceUnit.Days -> "Days"
        MaintenanceUnit.Sessions -> "Sessions"
    }
    override fun maintenanceUnitShort(unit: MaintenanceUnit) = when (unit) {
        MaintenanceUnit.HeatingHours -> "h"
        MaintenanceUnit.Days -> ""
        MaintenanceUnit.Sessions -> ""
    }
    override fun maintenanceProgress(unit: MaintenanceUnit, used: String, every: Int) = when (unit) {
        MaintenanceUnit.HeatingHours -> "$used of $every h heated"
        MaintenanceUnit.Days -> "$used of ${counted(every, "day", "days")}"
        MaintenanceUnit.Sessions -> "$used of ${counted(every, "session", "sessions")}"
    }
    override fun maintenanceDue(name: String) = "Maintenance due: $name"
    override fun maintenanceDueText(unit: MaintenanceUnit, used: String) = when (unit) {
        MaintenanceUnit.HeatingHours -> "$used of heating since last time"
        MaintenanceUnit.Days -> "${if (used == "1") "1 day" else "$used days"} since last time"
        MaintenanceUnit.Sessions -> "${if (used == "1") "1 session" else "$used sessions"} since last time"
    }
    override val taskCleanScreens = "Clean the screens"
    override val taskCleanChamber = "Clean the filling chamber"
    override val taskCleanCooling = "Clean the cooling unit"
    override val taskChangeFilterWater = "Change the water filter water"
    override val backupTitle = "Backup"
    override val backupHint = "Workflows, balloons, settings, devices, the history and the usage statistics in one file, e.g. before changing the phone. Never taken from a backup: safety limits, automatic backup, sync and widgets."
    override val backupCreate = "Create backup"
    override val backupRestore = "Restore"
    override val autoBackupTitle = "Automatic backup"
    override val autoBackupSwitch = "Back up daily into a folder"
    override val autoBackupHint = "When the app starts, goes to the background and after a session. One file per day, rewritten when something changed."
    override fun autoBackupFolder(name: String) = "Folder: $name"
    override val autoBackupNoFolder = "No folder chosen yet"
    override val autoBackupChooseFolder = "Choose folder"
    override val autoBackupNow = "Back up now"
    override fun autoBackupKeep(count: Int) = if (count == 1) "Keep only the newest file" else "Keep the newest $count files"
    override fun autoBackupLast(daysAgo: Int, time: String, date: String) = when (daysAgo) {
        0 -> "Last backup today $time"
        1 -> "Last backup yesterday $time"
        else -> "Last backup on $date"
    }
    override val autoBackupNever = "No automatic backup yet"
    override fun autoBackupError(detail: String) = "Last attempt failed: $detail"
    override fun autoBackupRefused(fileName: String) =
        "$fileName holds data that is not on this device, and there are already enough copies of such files. " +
            "Does another device back up into this folder? Then choose a folder of its own for one of them. Otherwise delete old “kept-backup” files."
    override val autoBackupFolderHint = "Tip: choose a folder that the Nextcloud app uploads, or pick the Nextcloud storage itself in the folder dialog. The app itself needs no internet access for this."
    override fun deviceKind(source: BackupSource) = if (source == BackupSource.Phone) "phone" else "PC"
    override fun syncTitle(other: BackupSource) = "Sync with the ${deviceKind(other)}"
    override val syncSwitch = "Sync history and workflows"
    override fun syncHint(other: BackupSource) = "Reads the newest backup of the ${deviceKind(other)} from the same folder: when the app starts, when you come back to it and with “Sync now”. Switch it on there as well."
    override val syncRules = "Sessions, notes, stars and workflows: the newer change counts. If you change the same workflow on both devices, both versions stay. Whatever you delete from now on is deleted on both devices. Settings, balloons, safety limits and sessions with demo devices stay separate."
    override val syncNeedsFolder = "Needs the automatic backup with a folder that both devices share."
    override val syncNow = "Sync now"
    override fun syncSkipped(reason: SkipReason, other: BackupSource, file: String?) =
        (if (reason == SkipReason.WrongClock) "A backup" else "The newest backup of the ${deviceKind(other)}") + file?.let { " ($it)" }.orEmpty() + when (reason) {
            SkipReason.TooNew -> " comes from a newer app version. Update the app here."
            SkipReason.Unreadable -> " cannot be read. It is damaged, not fully uploaded yet, or from a newer app version."
            SkipReason.TooLarge -> " is too large for the memory of this device."
            SkipReason.WrongClock -> " is dated in the future. The clock of one device is or was wrong, so the sync may have read an older state. " +
                "Check date and time on both devices. If they are right, delete this file in the backup folder."
        }
    override fun syncNever(other: BackupSource) = "No backup of the ${deviceKind(other)} read yet"
    override fun syncLast(at: String, other: BackupSource, fileAt: String) = "Synced $at, state of the ${deviceKind(other)}: $fileAt"
    override fun syncLastChange(at: String, what: String) = "Last change $at. $what"
    override fun syncResult(result: SyncResult) = syncSummary(result, "Sessions", "Workflows", "Balloons", "new", "changed", "deleted", "Nothing new.")
    override fun dayAndTime(daysAgo: Int, time: String, date: String) = when (daysAgo) {
        0 -> "today $time"
        1 -> "yesterday $time"
        else -> "$date $time"
    }
    override val restoreTitle = "Open the backup?"
    override fun restoreContents(date: String, workflows: Int, balloons: Int, sessions: Int) =
        "Backup of $date: ${workflows(workflows)}, ${balloonCount(balloons)}, ${statsSessions(sessions)}."
    override val restoreEmptyDevice = "There is nothing of yours on this device yet, so “Replace” is the right choice."
    override val restoreReplaceText = "Workflows, balloons, history, settings, remembered devices, maintenance tasks and usage statistics come from the backup. " +
        "What is only here is deleted. Never taken from a backup: safety limits, automatic backup, sync and widgets; they stay as they are here."
    override val restoreMergeText = "Sessions, workflows and balloons missing here are added, nothing is deleted. " +
        "Settings, remembered devices, maintenance tasks and usage statistics do not come along."
    override val restoreIncomplete = "This backup holds data of a newer app version. What this version does not know is left out."
    override val readingFile = "Reading the file …"
    override val backupReplace = "Replace"
    override val backupMerge = "Merge"
    override fun backupRunning(task: BackupTask) = if (task == BackupTask.Create) "Creating backup…" else "Restoring backup…"
    override fun backupFailedTitle(task: BackupTask) = if (task == BackupTask.Create) "No backup created" else "Backup not restored"
    override fun backupFailedText(task: BackupTask, detail: String) =
        (if (task == BackupTask.Create) "Some of your data could not be read" else "Nothing was changed. Maybe the storage is full") + ".\n\n$detail"
    override fun notEnoughMemory(task: BackupTask) = "This device does not have enough memory for a backup of this size. " +
        if (task == BackupTask.Create) "Choose fewer curves to keep in the history settings, then try again." else "Nothing was changed."
    override val restoreGaveUp = "Restoring was interrupted several times and is incomplete. Please restore the backup once more."
    override val restoreWaitingTitle = "Restoring is not finished yet"
    override val restoreWaitingText = "The app cannot read all of its data right now. It goes on restoring at the next start: " +
        "please close the app completely and open it again. What you record until then stays."
    override val restoreNotSavedTitle = "Not everything saved yet"
    override fun restoreNotSavedText(data: List<StoredData>) =
        "The backup is there, but this could not be saved yet: " + names(data) + ". Maybe the storage is full.\n\n" +
            "The app keeps trying, also at the next three starts."
    override val restoredTitle = "Backup restored"
    override val restoredText = "These are never taken from a backup. If you want them, please set them up again:"
    override fun setUpAgain(what: SetUpAgain) = when (what) {
        SetUpAgain.Safety -> "Safety limits: $sectionMore → $pageSafety"
        SetUpAgain.AutoBackup -> "Automatic backup and its folder: $sectionMore → $pageBackup"
        SetUpAgain.Sync -> "Sync between phone and PC: $sectionMore → $pageBackup"
    }
    override val damagedFilesTitle = "Damaged data reset"
    override fun damagedFilesText(data: List<StoredData>) =
        "These files could not be read and were started anew: " +
            names(data) + ".\n\nThe damaged files were kept in the app's storage (ending .damaged). " +
            "A backup restores the previous state."
    override val historyRebuiltTitle = "History rebuilt"
    override fun historyRebuiltText(keptBackup: String?) =
        "The list of your sessions was missing or damaged, for example after a sudden power failure. " +
            "The app has rebuilt it from the stored curves.\n\nNotes, stars and older sessions without a curve are missing. " +
            "If you have a backup from before that, open it and choose “Merge” to get them back." +
            keptBackup?.let { " If your last automatic backup still holds them, the app puts it aside in the backup folder: the name then begins with “$it”." }.orEmpty()
    override val partlyReadTitle = "Data of a newer app version"
    override fun partlyReadText(data: List<StoredData>) =
        "This app version could read only a part of these files: " + names(data) + ".\n\nThe rest was left out. " +
            "The original files were kept in the app's storage (ending .damaged)."
    override val partlyReadSafety = "Safety limits may be missing. Please check them in the settings."
    override val damagedFilesSafety = "The safety limits were reset and are off now. Please check them in the settings."
    private fun names(data: List<StoredData>) = data.joinToString(", ") {
        when (it) {
            StoredData.History -> "history"
            StoredData.Settings -> "settings"
            StoredData.Workflows -> "workflows"
            StoredData.Usage -> "usage statistics"
        }
    }
    override val unreadableTitle = "Data could not be read"
    override fun unreadableText(data: List<StoredData>) =
        "The app could not open these files: " + names(data) + ".\n\nNothing was deleted. The app runs without this data " +
            "for now and does not save changes to it, so the files stay as they are. Please close the app completely and " +
            "start it again."
    override val unreadableSafety = "Your safety limits are off until then."
    override val notSavedTitle = "Changes not saved"
    override fun notSavedText(data: List<StoredData>) =
        "The latest changes could not be saved: " + names(data) + ". Maybe the storage is full, or another program " +
            "is using the file.\n\nThe app keeps trying. Until it works, please leave the app open, or these changes are lost."
    override val steamAnimation = "Steam animation"
    override val steamAnimationHint = "Rising steam on the start screen and above the remote control"
    override fun sequencerA11y(steps: String) = "Workflow as lanes. For screen readers the list view is easier to edit. Steps: $steps"
    override val redo = "Redo"
    override val deviceWidgetsTitle = "Widgets of this device"
    override val deviceWidgetsHint = "Which favorites each widget shows; untick to leave one out (it stays a favorite)."
    override val widgetKindControl = "Control widget"
    override val widgetKindFavorites = "Favorites widget"
    override val widgetFollowsActive = "follows the active device"
    override val functionColorsTitle = "Function colors"
    override fun screenOnLabel(mode: sunny.app.sb.vapo.settings.ScreenOnMode) = when (mode) {
        sunny.app.sb.vapo.settings.ScreenOnMode.Off -> "Off"
        sunny.app.sb.vapo.settings.ScreenOnMode.Connected -> "While connected"
        sunny.app.sb.vapo.settings.ScreenOnMode.Active -> "While active"
    }
    override val screenOnActiveHint = "While active: while heating, pumping or running a workflow."
    override val groupExpand = "Expand"
    override val groupCollapse = "Collapse"
    override val stateOpen = "expanded"
    override val stateFolded = "collapsed"
    @Suppress("CyclomaticComplexMethod") // one flat branch per symbol
    override fun badgeIconName(icon: BadgeIcon) = when (icon) {
        BadgeIcon.Auto -> badgeDefaultColor
        BadgeIcon.Desktop -> "Desktop vaporizer"
        BadgeIcon.Portable -> "Portable vaporizer"
        BadgeIcon.Letters -> "Letters"
        BadgeIcon.Hemp -> "Hemp leaf"
        BadgeIcon.Peace -> "Peace sign"
        BadgeIcon.Flame -> "Flame"
        BadgeIcon.Leaf -> "Leaf"
        BadgeIcon.Cloud -> "Cloud"
        BadgeIcon.Balloon -> "Balloon"
        BadgeIcon.Drop -> "Drop"
        BadgeIcon.Star -> "Star"
        BadgeIcon.Moon -> "Moon"
        BadgeIcon.Sun -> "Sun"
        BadgeIcon.Heart -> "Heart"
        BadgeIcon.Bolt -> "Lightning bolt"
        BadgeIcon.Mountain -> "Mountain"
        BadgeIcon.Snowflake -> "Snowflake"
        BadgeIcon.Music -> "Music note"
        BadgeIcon.Diamond -> "Diamond"
        BadgeIcon.Clover -> "Clover"
    }
    @Suppress("CyclomaticComplexMethod") // one flat branch per color
    override fun colorName(hex: String) = when (hex.uppercase()) {
        "#C2410C" -> "Orange"
        "#B91C1C" -> "Red"
        "#7C3AED" -> "Violet"
        "#2563EB" -> "Blue"
        "#0F766E" -> "Teal"
        "#15803D" -> "Green"
        "#A16207" -> "Ochre"
        "#475569" -> "Slate gray"
        "#1E1916" -> "Dark brown"
        "#000000" -> "Black"
        "#263238" -> "Anthracite"
        "#1A237E" -> "Navy blue"
        "#1B5E20" -> "Dark green"
        "#4A148C" -> "Dark violet"
        "#B71C1C" -> "Dark red"
        "#F5F0EB" -> "Cream"
        else -> hex
    }
    override val moreSaturation = "Stronger color"
    override val lessSaturation = "Paler color"
    override fun chartSummary(strongest: List<String>) = "Most heating: " + strongest.joinToString("; ")
    override val pumpRunning = "pumping"
    override val groupNoCurves = "No curves kept, cannot be compared"
    override val widgetLayoutTitle = "Layout"
    override val widgetShowFavorites = "Favorites in the control widget"
    override val widgetShowFavoritesHint = "Off: the controls fill the widget"
    override val widgetSpacing = "Spacing"
    override val spacingCompact = "Compact"
    override val spacingNormal = "Normal"
    override val spacingAiry = "Airy"
    override val widgetColorByFunction = "Color buttons by function"
    override val widgetColorByFunctionHint = "Heater, pump, temperature, connect and favorites each get their own color; tap a color to change it"
    override val fnTemperature = "Temperature −/+"
    override val fnHeater = "Heater"
    override val fnPump = "Pump"
    override val fnConnect = "Connect"
    override val fnFavorites = "Favorites"
    override val resetColors = "Default colors"
    override val favoritesTitle = "Favorites"
    override val howItWorks = "How it works"
    override val sectionControl = "Control page"
    override val sectionRecording = "Recording"
    override val sectionAppearance = "Appearance"
    override val sectionShortcuts = "Shortcuts"
    override val resetCounter = "Reset the counter"
    override val settingsLabel = "Settings"
    override val clearText = "Clear"
    override val previous = "Previous"
    override val next = "Next"
    override val openRemote = "Open the remote control"
    override val editorList = "List"
    override val editorLanes = "Lanes"
    override val sequencerHint = "Tap a block to edit it · long press and drag a block to move it · tap a temperature to set it right there · drag the end of a block to change its length · tap the temperature lane above a pump or balloon block to change the temperature there while pumping · two fingers zoom"
    override fun remotePosition(step: Int, steps: Int, planPos: Int, planSize: Int) =
        "Step $step/$steps" + if (planSize != steps) " · overall $planPos/$planSize" else ""
    override val remoteHeatingUp = "heating up …"
    override val remoteNext = "Next"
    override val remoteOnStart = "Remote control when a workflow starts"
    override val remoteOnStartHint = "Opens a big control sheet (step, time, pause, cancel); the enlarge icon in the banner opens it any time."
    override val ringStart = "Workflow start in the dial"
    override val dialToggles = "Switches at the dial"
    override val dialTogglesHint = "Heater and pump as round buttons left and right of the dial's gap, instead of the big switches further down"
    override val ringStartHint = "The last used workflow starts from the gap at the bottom of the dial; while it runs: continue / pause there and the steps as a ring"
    override fun ringInfo(favorite: Boolean, runs: Int, lastRun: String?) =
        listOfNotNull(
            "Favorite".takeIf { favorite },
            (if (runs == 1) "1 start" else "$runs starts").takeIf { runs > 0 },
            lastRun,
        ).joinToString(" · ")
    override fun lastRun(daysAgo: Int, time: String, date: String) = when (daysAgo) {
        0 -> "last run today $time"
        1 -> "last run yesterday $time"
        else -> "last run $date"
    }
    override fun ringStepLine(step: Int, steps: Int, name: String, next: String?) =
        "Step $step of $steps · $name" + (next?.let { " · then $it" }.orEmpty())
    override val remoteShort = "Remote"
    override val lockedDuringRun = "locked while the workflow runs"
    override val lockedNotice = "Locked while the workflow runs"
    override val unlockedNotice = "Unlocked for this run"
    override val unlock = "Unlock"
    override val lockAgain = "Lock"
    override val tabBalloon = "Balloon"
    override val tabHose = "Hose"
    override val dialHeaterOff = "heater off"
    override val dialHeating = "heating …"
    override val dialCooling = "cooling …"
    override val dialReady = "ready"
    override val heaterName = "Heater"
    override val pumpName = "Pump"
    override val galleryTitle = "Building blocks"
    override val galleryOpen = "Building blocks (debug)"
    override val galleryHeating = "Heats"
    override val galleryReady = "Ready"
    override val galleryBoth = "Both"
    override val galleryMix = "heater and pump"
    override val galleryTarget = "Target temperature"
    override val galleryLists = "Chips and lists"
    override val sending = "sending …"
    override fun increaseBy(amount: String) = "Increase by $amount"
    override fun decreaseBy(amount: String) = "Decrease by $amount"
    override val sortAscendingState = "ascending"
    override val sortDescendingState = "descending"
    override val dialTapOn = "tap to heat"
    override val dialTapOff = "tap to switch off"
    override val pumpBurst = "Pump burst"
    override val pumpBurstLength = "Pump burst length"
    override fun hoseHits(n: Int) = if (n == 1) "1 draw" else "$n draws"
    override val hoseHit = "Draw"
    override fun hoseHitLeft(sec: Int) = "$sec s"
    override fun hoseStairsLine(step: Int, unit: String, every: Int, max: String) = "Stairs: +$step $unit " + (if (every == 1) "per draw" else "every $every draws") + ", up to $max"
    override fun hoseIdleIn(time: String) = "Heater off without a draw in $time"
    override val hoseHitLength = "Length of a draw"
    override val hoseStairs = "Temperature stairs"
    override val hoseStairsHint = "Raises the target after draws, up to an upper limit."
    override val hoseStairStep = "Step"
    override val hoseStairEvery = "After every … draws"
    override val hoseStairMax = "Up to"
    override val hoseCelsiusNote = "Step and limit are set in °C."
    override val hoseIdleOff = "Heater off when idle"
    override val hoseIdleOffHint = "Switches the heater off after a while without a draw."
    override val hoseIdleMinutes = "After"
    override val statHits = "Draws"
    override fun startOnWhich(workflow: String) = "Start “$workflow” on which device?"
    override val startOnWhichHint = "The app connects the device and starts the workflow right away."
    override val startNeedsApp = "Not started. Tap to go on in the app."
    override val widgetNoDevice = "No device chosen"
    override val widgetOffline = "Offline"
    override val widgetChooseButton = "Choose device"
    override val widgetHeat = "Heat"
    override val widgetChooseTitle = "Device for this widget"
    override val widgetChooseHint = "Tap a device: the widget connects it and stays bound to it (lock symbol). The lock in the widget unbinds it again."
    override val widgetNoKnownDevice = "No device remembered yet – connect it once in the app."
    override val widgetOpenApp = "Open the app"
    override val colorsDistinct = "Colorful"
    override val colorsSingle = "One color"
    override val colorsGrouped = "By group"
    override val chooseColor = "Choose color"
    override val groupDays = "Days"
    override val groupWeeks = "Weeks"
    override val groupMonths = "Months"
    override fun compareSelected(n: Int) = "Compare ($n)"
    override fun compareLimit(max: Int) = "At most $max sessions can be compared at once."
    override val compareTitle = "Comparison"
    override val compareDisplay = "Display"
    override val compareAlignLabel = "Alignment"
    override val compareCurves = "Curves"
    override val compareColorsLabel = "Colors"
    override val highlighted = "Highlighted"
    override val compareLoading = "Loading sessions …"
    override val compareNone = "None of these sessions has its curve any more."
    override val alignHeater = "From heater on"
    override val alignStart = "From session start"
    override val alignWorkflow = "From first workflow"
    override val compareHint = "Tap sessions below to highlight them. Older sessions are fainter; the target is dashed, pump phases are the lanes at the bottom. In the chart: pinch to zoom, drag sideways to move, double tap shows everything."
    override val clearHighlight = "Clear highlight"
    override val periodWeek = "Week"
    override val periodMonth = "Month"
    override val periodYear = "Year"
    override val periodAll = "All"
    override val statsNoData = "No sessions in this period."
    override val statsHeatingOverTime = "Heating time over time"
    override fun statsPeak(day: String, duration: String) = "Most on $day · $duration"
    override val heatHoursInCells = "The numbers are hours of heating."
    override val heatmaps = "Heat maps"
    override val heatCalendar = "Calendar"
    override val heatYearMonth = "Year × month"
    override val heatDayHour = "Day × hour"
    override val heatWeekdayHour = "Weekday × hour"
    override val legendLess = "less"
    override val legendMore = "more"
    override val kpiSessions = "Sessions"
    override val kpiHeating = "Heating"
    override val kpiMeanSession = "⌀ session"
    override val kpiPump = "Pumping"
    override val kpiFavoriteTemp = "Favorite temp."
    override val kpiMeanTemp = "⌀ temperature"
    override fun vsBefore(percent: Int, running: Boolean) =
        (if (percent >= 0) "+" else "−") + "${kotlin.math.abs(percent)} % vs. " + if (running) "same days before" else "before"
    override fun dayMonth(day: Int, month: String) = "$month $day"
    override fun weekLabel(week: Int, from: String, to: String) = "Week $week · $from – $to"
    override val today = "Today"
    override val yesterday = "Yesterday"
    override val earlierThisWeek = "Earlier this week"
    override val earlierThisMonth = "Earlier this month"
    override val searchWorkflow = "Search workflow or note"
    override val sortNewest = "Date"
    override val sortHeating = "Heating time"
    override val sortTemperature = "Temperature"
    override fun showMore(n: Int) = "Show more ($n)"
    override val sessionsNoMatch = "Nothing matches this filter."
    override val noCurveShort = "no curve"
    override fun curveOfFirstPart(length: String) = "The curve covers only the first $length of this session."
    override val curveGone = "The temperature curve of this session is no longer stored – only its key figures."
    override val storageSection = "Storage"
    override fun keepCurves(n: Int) = "Keep the curves of the last $n sessions"
    override val keepCurvesHint = "The key figures of all sessions stay for the statistics; only older curves are deleted."
    override val curveLimitLost = "Your own limit could not be read from the settings file or the backup. All curves stay until you set it here again."
    override fun deleteCurvesTitle(count: Int) = if (count == 1) "Delete 1 older curve?" else "Delete $count older curves?"
    override fun deleteCurvesText(keep: Int) =
        "Only the last $keep sessions keep their curve and run log, the older ones are deleted for good. All key figures stay."
    override val curveUnreadable = "The curve of this session could not be read."
    override fun sessionsUnreadable(count: Int) = if (count == 1) "1 session could not be read." else "$count sessions could not be read."
    override val tryAgain = "Try again"
    override fun sessionDeleted(start: String) = "Session of $start deleted"
    override val deleteSessionTitle = "Delete for good?"
    override val deleteSessionNoUndo = "The curve of this session cannot be read right now, so deleting it could not be undone."
    override val runLogSetting = "Record a run log"
    override val runLogSettingHint = "Stores with each session what the app sent and what the device reported (workflow steps, temperature changes, pauses, errors). Stays in your history and its backups; shown in the session details and under History › Log."
    override fun runLogTitle(entries: Int) = "Run log (${counted(entries, "entry", "entries")})"
    override val runLogEmpty = "No entries: the run log was switched off during this session."
    @Suppress("CyclomaticComplexMethod") // one flat branch per event kind
    override fun event(e: SessionEvent, unit: TempUnit, step: String?): String {
        val t = e.celsius?.let { degrees(it, unit) } ?: "?"
        val r = e.reported?.let { degrees(it, unit) } ?: "?"
        val onOff = if (e.number == 1L) "on" else "off"
        return when (e.kind) {
            EventKind.RunStart -> "Workflow \u201c${e.text}\u201d starts (${stepCount((e.number ?: 0).toInt())})"
            EventKind.RunFinished -> "Workflow finished"
            EventKind.RunCancelled -> "Workflow stopped"
            EventKind.RunFailed -> "Workflow failed: ${failure(e.runFailure, unit)}"
            EventKind.StepStart -> "Step ${(e.number ?: 0) + 1}" + (step?.let { ": $it" }.orEmpty())
            EventKind.TargetSent ->
                if (e.number != null) "Change at ${e.number} s: $t sent (${secondsMs(e.ms ?: 0)} into the step)"
                else "Target $t sent"
            EventKind.TargetConfirmed ->
                if ((e.number ?: 1) <= 1) "Device confirms $t (after ${secondsMs(e.ms ?: 0)})"
                else "Device confirms $t after attempt ${e.number}"
            EventKind.TargetMismatch -> "Device still reports $r instead of $t (attempt ${e.number})"
            EventKind.TargetRetry -> "Sending $t again (attempt ${e.number})"
            EventKind.TargetGaveUp -> "Gave up: the device kept $r, $t did not arrive"
            EventKind.TargetOverridden -> "Target changed elsewhere to $r, so $t is not sent again"
            EventKind.TargetStillSet -> "Checked again: device still at $t (${secondsMs(e.ms ?: 0)} after sending)"
            EventKind.TargetReverted -> "Checked again: device is back at $r, $t was dropped"
            EventKind.Pause -> "Paused"
            EventKind.Resume -> "Continued"
            EventKind.TapContinue -> "\u201cContinue\u201d tapped"
            EventKind.TickGap -> "Countdown woke up late: ${secondsMs(e.ms ?: 0)} without a tick (phone asleep or busy)"
            EventKind.ManualTarget -> "By hand: target $t" + when (e.text) {
                "hose" -> " (hose stairs)"
                "preset" -> " (chosen before connecting)"
                else -> ""
            }
            EventKind.ManualHeater -> "By hand: heater $onOff"
            EventKind.ManualPump -> "By hand: pump $onOff" + if (e.text == "burst") " (burst)" else ""
            EventKind.DeviceTarget -> "Device: target $t"
            EventKind.DeviceHeater -> "Device: heater $onOff"
            EventKind.DevicePump -> "Device: pump $onOff"
            EventKind.BleWrite -> "Bluetooth → ${e.text}"
            EventKind.Connected -> "Connected"
            EventKind.Disconnected -> "Disconnected"
            EventKind.Error ->
                when (e.text) {
                    "safety-off" -> "Safety: heater off after ${e.number} min without operation"
                    OwedOff.LATE_HEATER_OFF -> "Heater switched off after reconnecting (the switch-off did not arrive before)"
                    OwedOff.LATE_PUMP_OFF -> "Pump switched off after reconnecting (the switch-off did not arrive before)"
                    WorkflowRunner.LOG_HEATER_STILL_OFF -> "Device: heater still off (attempt ${e.number})"
                    LimitRefusal.LOG_MODE -> "Safety limit $t: ${boostName(e.number)} refused, it would heat to at least $r"
                    LimitRefusal.LOG_OFFSET -> "Safety limit $t: offset refused, ${boostName(e.number)} would heat to at least $r"
                    LimitRefusal.LOG_LEFT -> "Safety limit $t: ${boostName(e.number)} ended, it would heat to at least $r"
                    else -> "Error: ${e.text}"
                }
        }
    }
    override val keepScreenOnToggle = "Keep the screen on"
    override val waitReminder = "Reminder sound while waiting for \"Continue\""
    override val waitReminderHint = "A short beep and vibration, repeated until \"Continue\" is tapped – e.g. for a forgotten balloon. Follows the phone's sound mode."
    override fun waitReminderInterval(text: String) = "Repeat every $text"
    override val tryIt = "Try it"
    override val waitReminderWatch = "Also on the watch"
    override val waitReminderEditorHint = "Applies to all workflows. Interval and watch: Settings → Reminders and maintenance."
    override val waitReminderWatchHint = "Sends each reminder as a short notification as well, which watch apps such as Mi Fitness pass on (the watch vibrates)."
    override val recordLongPauseAsTap = "Long pauses as \"wait for tap\""
    override val recordLongPauseAsTapHint = "When recording, a long pause (no pump, same temperature) becomes a step that waits for \"Continue\" instead of the exact time."
    override val recordLongPauseFrom = "Counts as a long pause from"
    override fun balloonStep(name: String, time: String) = "Fill balloon: $name ($time)"
    override val chipBalloon = "Balloon"
    override val balloons = "Balloons"
    override val balloonNoLimit = "No limit"
    override val balloonManage = "Balloons…"
    override val balloonMeasureNew = "+ Measure a new balloon"
    override val balloonMeasureAgain = "+ Measurement"
    override val balloonMeasuring = "Measuring – the pump is running"
    override val balloonMeasureStands = "The pump is off – the time stands still"
    override val balloonFull = "Full"
    override val balloonHowTo = "Put an empty balloon on, start the measurement and tap \"Full\" as soon as the balloon is full. More measurements can be added later; they are averaged."
    override fun balloonSummary(avg: String, n: Int) = "⌀ $avg from " + if (n == 1) "1 measurement" else "$n measurements"
    override val balloonStopPoint = "Stop point (safety margin)"
    override fun balloonStopsAfter(time: String) = "The pump stops after $time (share of the mean fill time)"
    override val balloonName = "Name of the balloon"
    override fun balloonDefaultName(n: Int) = "Balloon $n"
    override fun balloonDeleteQuestion(name: String) = "Delete \"$name\"? Workflows using it keep their last time."
    override val balloonNeedsConnection = "Connect the Volcano to measure."
    override val balloonMissing = "Balloon not found here – the step uses the time it was saved with."
    override val balloonMeasurements = "Measurements"
    override val balloonLimitHint = "With a balloon chosen, the pump stops by itself when it is full."
    override val importFile = "Import from file"
    override val importClipboard = "Paste from clipboard"
    override val importQr = "Scan QR code"
    override val exportAllFile = "Save all as file"
    override val shareAll = "Share all"
    override val importTitle = "Import workflows"
    override fun importButton(n: Int) = if (n == 1) "Import 1" else "Import $n"
    override val shareWorkflow = "Share"
    override val copyAsText = "Copy as text"
    override val showQr = "Show QR code"
    override val saveAsFile = "Save as file"
    override val qrTooBig = "This workflow is too long for a QR code. Share it as a file instead."
    override val qrHint = "Scan it in Vapo Control on another phone: workflows tab → ⋮ menu → Scan QR code."
    override fun repeatStep(steps: Int, times: Int) = (if (steps == 1) "Repeat the step before" else "Repeat the $steps steps before") + " $times× more"
    override val unknownStep = "Unknown step (newer app version)"
    override val unknownStepHint = "This app version does not know this step. The workflow does not start until you update the app or delete the step."
    override fun waitTapStep(text: String) = "Wait for \"Continue\"" + if (text.isBlank()) "" else ": $text"
    override val chipRepeat = "Repeat"
    override val chipWaitTap = "Wait for tap"
    override val repeatStepsLabel = "Steps before"
    override val repeatTimesLabel = "Repeat"
    override val waitTapTextLabel = "Hint (optional)"
    override val defaultWaitTapText = "Change the balloon"
    override val pause = "Pause"
    override val resume = "Continue"
    override val continueLabel = "Continue"
    override val pausedLabel = "Paused (pump off)"
    override val waitingForTap = "Waiting for \"Continue\""
    override val startKeepHeater = "Start · heater stays on"
    override val startHeaterOff = "Start · heater off afterwards"
    override val defaultSuffix = " (default)"
    override val startHeaterLater = "Start · heater off later…"
    override fun startWithBalloons(n: Int) = "Start with $n balloons"
    override val changeBalloonHint = "Change the balloon, then tap \"Continue\""
    override fun balloonOf(number: Int, total: Int) = "Balloon $number of $total"
    override val heaterOffDelayTitle = "Heater off later"
    override fun heaterOffDelayText(minutes: Int) = "After the workflow keep heating for $minutes min, then switch the heater off."
    override val waitUntilReached = "Wait until reached"
    override val addStep = "Add step"
    override val chipTemperature = "Temperature"
    override val chipPump = "Pump"
    override val chipWait = "Wait"
    override val chipHeater = "Heater"
    override val chipBoost = "Boost"
    override val chipNotify = "Notice"
    override val defaultNotifyText = "Notice"
    override val text = "Text"

    override fun heatTo(t: String) = "Heat to $t"
    override fun setTo(t: String) = "Set $t"
    override val heaterOnStep = "Heater on"
    override val heaterOffStep = "Heater off"
    override fun waitSeconds(n: Int) = "Wait $n s"
    override fun pumpSeconds(n: Int) = "Pump $n s"
    override fun pumpDuring(atSec: Int, temp: String) = "after $atSec s → $temp"
    override val addDuringTarget = "Temperature while pumping"
    override val duringTitle = "While pumping"
    override val duringHint = "Changes the target while the pump is still running, so the device already heats up for the next balloon."
    override val duringAt = "After"
    override val duringTemp = "New target"
    override val recordStopOnHeaterOff = "End recording when the heater goes off"
    override val recordStopOnHeaterOffHint = "Opens the recorded workflow right away"
    override val normalModeStep = "Normal mode"
    override fun notifyStep(text: String) = "Notice: $text"

    override val exampleBalloonStairs = "Balloon stairs"
    override val exampleThreeBalloons = "Done – three balloons"
    override val exampleVentyBoost = "Venty with boost"
    override val exampleReady = "Ready"

    override val design = "Design"
    override val appearance = "Appearance"
    override val modeSystem = "System"
    override val modeLight = "Light"
    override val modeDark = "Dark"
    override val pureBlack = "Pure black (AMOLED)"
    override val pureBlackHint = "Dark mode only"
    override val highContrast = "High contrast"
    override val highContrastFixed = "Only with the colors of the app: with Material You the system decides about the contrast."
    override val materialYouHint = "Colors from your wallpaper, replaces your own colors"
    override val notAvailable = "Not available on this device"
    override val palettes = "Color palettes"
    override fun presetName(id: String) = when (id) {
        "ember" -> "Ember"
        "volcano" -> "Volcano"
        "ocean" -> "Ocean"
        "forest" -> "Forest"
        "lavender" -> "Lavender"
        "graphite" -> "Graphite"
        "sunset" -> "Sunset"
        "mint" -> "Mint"
        "rose" -> "Rose"
        "amber" -> "Amber"
        "midnight" -> "Midnight"
        "sand" -> "Sand"
        else -> id
    }
    override val ownColors = "Your colors"
    override val roleAccent = "Accent"
    override val roleSelection = "Selection"
    override val roleExtra = "Second accent"
    override val hue = "Hue"
    override val saturation = "Saturation"
    override val shapeAndFont = "Shape & font"
    override fun corners(dp: Int) = "Corners: $dp dp"
    override fun fontSize(percent: Int) = "Font size: $percent %"
    override val operation = "Controls"
    override val quickTemps = "Quick temperatures"
    override val keepScreenOn = "Keep screen on"
    override val language = "Language"
    override val tempUnit = "Temperature unit"
    override val unitLikeDevice = "Like device"
    override val languageSystem = "System"
    override val preview = "Preview"
    override val previewHeat = "Heater"
    override val previewTonal = "Tonal"
    override val previewOutlined = "Outlined"
    override val previewReady = "ready"
    override val previewPump = "Pump running"
    override val resetDesign = "Reset design"

    override val copyLog = "Copy"
    override val clearLog = "Clear"
    override val hidePolls = "Hide polls"
    override val onlyChanges = "Changes only"
    override fun logSummary(visible: Int, total: Int) = "$visible of ${counted(total, "entry", "entries")} · → write · ← read · ⇠ notification"

    override val usageTitle = "Usage"
    override val usageOpen = "Usage statistics"
    override val usageSetting = "Count app usage"
    override val usageSettingHint = "Counts which screens, buttons and settings you use, to improve the app later. Only counters, no times of day, no device or workflow names. They leave the app only when you copy them or with a backup, which also holds what was counted before you switched this off."
    override val usageHint = "Names are technical keys: screen.* = pages, target.dial / target.bar = set by the dial or the bar, *.widget / *.notification = from outside the app. A quick exit is a visit shorter than 2 s."
    override fun usageSince(date: String, version: String) = "Counting since $date" + if (version.isNotEmpty()) " (version $version)" else ""
    override val usageEmpty = "Nothing counted yet."
    override val usageOff = "Counting is switched off, so there is nothing to see yet. You can switch it on above."
    override val usageScreens = "Screens"
    override val usageActions = "Actions"
    override val usageSettings = "Settings"
    override val usageQuickExits = "Quick exits"
    override val usageSortCount = "Count"
    override val usageSortTime = "Time"
    override val usageSortName = "Name"
    override fun usageScreenLine(opens: Int, time: String, quick: Int) = "${opens}× · $time" + if (quick > 0) " · $quick quick exits" else ""
    override fun usageCount(count: Int) = "${count}×"
    override fun usageSettingLine(changes: Int, value: String) = "${changes}× changed · now: $value"
    override fun usageQuickLine(quick: Int, opens: Int) = "$quick of $opens visits"
    override val usageCopy = "Copy as JSON"
    override val usageReset = "Reset"
    override val usageResetText = "Forget all counts and start again?"

    override fun sentencePreset(target: String) = "Target $target is set when connected"
    override val sentencePump = "Pump running"
    override fun sentenceLeft(time: String) = "$time left"
    override fun sentencePumpHeater(target: String, ready: Boolean) = if (ready) "holding $target" else "heating to $target"
    override fun sentencePumpCooling(target: String) = "cooling to $target"
    override val sentenceHeaterOff = "Heater off"
    override fun sentenceNow(temp: String) = "now $temp"
    override fun sentenceReady(target: String) = "Ready · $target"
    override fun sentenceCooling(target: String) = "Cooling to $target"
    override fun sentenceHeating(target: String) = "Heating to $target"
    override fun sentenceEta(time: String) = "about $time left"
    override val dialPreset = "set when connected"
    override val dialPump = "Pump"
    override val dialHeatingUp = "heating up"
    override fun dialEta(time: String) = "about $time to ready"
    override val toggleReady = "on · ready"
    override fun toggleLeft(time: String) = "on · $time left"
    override val targetTemperature = "Target temperature"
    override val heatMode = "Heat mode"
    override val boostOffsets = "Boost offsets"
    override val steamOnControl = "Steam on the control page"
    override val steamOnControlHint = "Rises while the heater is on, denser while pumping"
    override val steamStrength = "Steam strength"
    override fun steamStrengthValue(percent: Int) = "$steamStrength ${withUnit(percent, "%")}"
    override val steamStrengthHint = "How clearly the steam shows, in light and dark mode"

    override val settingsTitle = "Settings"
    override val settingsSearch = "Search settings"
    override val settingsNoResults = "No setting found"
    override val sectionMore = "More"
    override fun cornersShort(dp: Int) = "Corners $dp"
    override val pageWorkflowsRecording = "Workflows and recording"
    override val pageWorkflowsRecordingSummary = "List, remote control, recording"
    override val pageReminders = "Reminders and maintenance"
    override val pageRemindersSummary = "Continue reminder, water filter, screens"
    override val pageSafety = "Safety"
    override val pageSafetySummary = "Temperature limit, long heating"
    override val safetyIntro = "Optional limits, e.g. when friends use the app without an introduction. Everything stays off until you switch it on."
    override val safetyMaxTarget = "Limit the target temperature"
    override val safetyMaxTargetHint = "Applies to the slider, workflows, the hose mode and targets set on the device itself. On the Venty the boost counts too."
    override fun safetyLimitFor(device: String, temp: String) = "$device: at most $temp"
    override fun safetyDefaults(volcano: String, venty: String) = "No device known yet. Until then: Volcano $volcano, Venty $venty."
    override val safetyHeatWarn = "Warn after long heating without operation"
    override val safetyHeatWarnHint = "A notification when the heater runs this long and nobody changes anything (target, heater, pump, a workflow step)."
    override fun safetyWarnAfter(minutes: Int) = "Warn after ${withUnit(minutes, "min")}"
    override val safetyHeatOff = "Then switch the heater off"
    override val safetyHeatOffHint = "When nobody reacts to the warning. A running workflow ends then."
    override fun safetyOffAfter(minutes: Int) = "Switch off ${withUnit(minutes, "min")} after the warning"
    override fun safetyWarnTitle(minutes: Int) = "Heating for ${withUnit(minutes, "min")} without operation"
    override val safetyWarnText = "Still in use? Otherwise switch the heater off."
    override fun safetyWarnTextOff(minutes: Int) = "Without a reaction the heater goes off in ${withUnit(minutes, "min")}."
    override val safetyHeaterOffTitle = "Heater switched off"
    override val safetyHeaterOffText = "It ran long without operation (safety limit)."
    override val safetyHeaterOffAction = "Heater off"
    override val safetyKeepHeating = "Keep heating"
    override fun switchOffOpenTitle(part: SwitchPart) = when (part) {
        SwitchPart.Pump -> "Pump may still be running"
        SwitchPart.Heater -> "Heater may still be on"
    }
    override val switchOffOpenText = "The device has not confirmed the switch-off. Please check it; the app tries again while it is connected."
    override fun switchedOffLate(part: SwitchPart) = when (part) {
        SwitchPart.Pump -> "Pump is off now"
        SwitchPart.Heater -> "Heater is off now"
    }
    override val switchedOffLateText = "The switch-off got through late."
    override val closeHeaterTitle = "The heater is still on"
    override val closeHeaterText = "Once the app is closed it cannot switch the heater off any more. It then stays on until the device switches itself off."
    override val closeHeaterOff = "Switch off and quit"
    override val closeHeaterKeep = "Leave on and quit"
    override val closeSwitchingOff = "Switching off and disconnecting …"
    override val closeSaving = "Saving …"
    override val closeOpenText = "The device has not confirmed the switch-off. Please check it on the device. With \"Reconnect\" the app stays open and tries again."
    override val closeReconnect = "Reconnect"
    override val closeAnyway = "Quit anyway"
    override val alreadyRunning = "The app is running already. Please use its open window."
    override val bluetoothUnavailable = "The app cannot use Bluetooth on this computer right now: its helper program is missing or has stopped. On Windows a restart of the app usually helps."
    override val pageNotifications = "Notifications and widgets"
    override val pageNotificationsSummary = "Ready, workflow end, widgets, tile, voice"
    override val pageNotificationsSummaryPc = "Ready, workflow end, connection lost"
    override val notificationsHintPc = "Short system messages, also while the window is in the background"
    override val notifyWorkflowHintsPc = "While you use the window, the text appears there instead"
    override val waitReminderHintPc = "A short beep, repeated until \"Continue\" is clicked – e.g. for a forgotten balloon."
    override val aboutPrivacyPc = "Works without internet access. Your data leaves this PC only when you pass it on: with a backup, the sync or an exported workflow."
    override val waitReminderEditorHintPc = "Applies to all workflows. Interval: Settings → Reminders and maintenance."
    override fun workflowEndedToo(name: String) = "The workflow “$name” has ended."
    override val pageBackup = "Back up and restore"
    override val pageBackupSummary = "Workflows, history, settings"
    override val pageUsageSummary = "Only counters, help improve the app"
    override val pageAbout = "About $APP_NAME"
    override val pageAboutSummary = "Version, licenses, notes"
    override val helpManual = "Help / Manual"
    override val helpManualSummary = "Step-by-step guide in the browser"
    override val manualFolder = "en"
    override val deviceSettingsWhere = "Device settings (stored in the device) open on the control page with the slider icon."
    override val deviceStoredHint = "These settings are stored in the device."
    override val storedInApp = "Stored in the app"
    override val deviceDisplayUnit = "Display on the device"
    override val quickTempAdd = "Add"
    override fun quickTempRemove(temp: String) = "Remove $temp"
    override val quickTempAddTitle = "Add quick temperature"
    override fun quickTempRange(min: Int, max: Int, unit: String) = "$min to $max $unit"
    override val noKnownDevices = "No device known yet. Connect one first."
}

object De : Strings {
    override val decimalSeparator = ','

    override val ok = "OK"
    override val cancel = "Abbrechen"
    override val save = "Speichern"
    override val discard = "Verwerfen"
    override val reallyQuestion = "Wirklich?"
    override val on = "an"
    override val off = "aus"

    override val tabDevice = "Gerät"
    override val tabWorkflows = "Abläufe"

    override val permissionText = "Vapo braucht die Bluetooth-Berechtigung, um deine Geräte zu finden und zu steuern."
    override val grantPermission = "Berechtigung erteilen"
    override val bluetoothOff = "Bluetooth ist ausgeschaltet."
    override val enableBluetooth = "Bluetooth einschalten"

    override val scanHint = "Gerät einschalten und in der Nähe halten."
    override val scanning = "Suche Geräte …"
    override val stop = "Stopp"
    override fun devicesFound(n: Int) = if (n == 1) "1 Gerät gefunden" else "$n Geräte gefunden"
    override val searchAgain = "Erneut suchen"
    override val demoDevices = "Demo-Geräte"
    override val demoDevicesHint = "Simulierter Volcano und Venty zum Ausprobieren ohne Hardware"
    override val demoSuffix = " (Demo)"

    override val tutorialOpen = "Tour starten"
    override val tutorialOpenSummary = "Kurze Einführung an einem Demo-Gerät"
    override val tutorialOfferTitle = "Kurze Tour?"
    override val tutorialOfferText = "In ein paar Minuten zeigt dir die App die Grundlagen, das Einmessen eines Ballons und wie du einen eigenen Ablauf baust, an einem simulierten Volcano: Du brauchst kein Gerät, und nichts wird heiß. Du kannst die Tour jederzeit beenden und später, auch abschnittsweise, unter ⚙ → Tour starten nachholen."
    override val tutorialOfferStart = "Tour starten"
    override val tutorialOfferLater = "Nein danke"
    override val tutorialResumeTitle = "Tour fortsetzen?"
    override val tutorialResumeText = "Die Tour wurde unterbrochen. Du kannst dort weitermachen, wo du aufgehört hast."
    override val tutorialResume = "Fortsetzen"
    override val tutorialEnd = "Beenden"
    override val tutorialDisconnectTitle = "Tour starten?"
    override fun tutorialDisconnectText(device: String) =
        "Die Tour läuft an einem Demo-Gerät. Die Verbindung zu $device wird dafür getrennt und danach wiederhergestellt. Das Gerät selbst bleibt, wie es ist: Eine eingeschaltete Heizung heizt weiter."
    override val tutorialDisconnectStart = "Starten"
    override val tutorialChooseTitle = "Was möchtest du sehen?"
    override val tutorialAll = "Ganze Tour"
    override val tutorialAllSummary = "Alle drei Abschnitte nacheinander"
    override fun tutorialSectionName(section: TutorialSection) = when (section)
    {
        TutorialSection.Basics -> "Grundlagen"
        TutorialSection.Balloon -> "Ballon einmessen"
        TutorialSection.Workflows -> "Ablauf bauen"
        TutorialSection.Settings -> "Einstellungen"
    }
    override fun tutorialSectionSummary(section: TutorialSection) = when (section)
    {
        TutorialSection.Basics -> "Verbinden, Temperatur, Heizung, Pumpe, Verlauf"
        TutorialSection.Balloon -> "Wie lange dein Ballon braucht, damit die Pumpe rechtzeitig stoppt"
        TutorialSection.Workflows -> "Ein eigener Ablauf mit Temperatur, Pause und Ballon"
        TutorialSection.Settings -> "Wo was steht: App, Sicherheit, Erinnerungen, Sichern, Gerät"
    }
    override val tutorialCleanupTitle = "Übungssachen behalten?"
    override fun tutorialCleanupText(names: List<String>) =
        "Die Tour hat für dich ${names.joinToString(", ") { "„$it“" }} angelegt. Behalten oder entfernen?"
    override val tutorialCleanupKeep = "Behalten"
    override val tutorialCleanupRemove = "Entfernen"
    override fun tutorialCounter(section: TutorialSection, number: Int, count: Int) = "${tutorialSectionName(section)} · $number von $count"
    override val tutorialNext = "Weiter"
    override val tutorialFinish = "Fertig"
    override val tutorialSkip = "Tour beenden"
    override val tutorialSkipSection = "Abschnitt überspringen"
    override fun tutorialTitle(step: TutorialStep, view: TutorialView) = when (step)
    {
        TutorialStep.Welcome -> "Willkommen!"
        TutorialStep.Connect -> "Gerät verbinden"
        TutorialStep.Dial -> if (view.bar) "Die Temperaturanzeige" else "Der Temperaturring"
        TutorialStep.Target -> "Ziel genau einstellen"
        TutorialStep.Heater -> "Heizung"
        TutorialStep.Pump -> "Pumpe"
        TutorialStep.Workflow -> "Abläufe"
        TutorialStep.HistoryTab -> "Verlauf"
        TutorialStep.History -> "Deine Sitzungen"
        TutorialStep.Notification -> if (view.onPc) "Erinnerungen und Benachrichtigungen" else "Benachrichtigung und Widgets"
        TutorialStep.BalloonOpen -> "Ballon einmessen"
        TutorialStep.BalloonMeasure -> "Messen"
        TutorialStep.BalloonMargin -> "Der Sicherheitspuffer"
        TutorialStep.BalloonChoose -> "Ballon wählen"
        TutorialStep.WorkflowsTab -> "Dein eigener Ablauf"
        TutorialStep.NewWorkflow -> "Neuer Ablauf"
        TutorialStep.AddTarget -> "Schritte hinzufügen"
        TutorialStep.SetTarget -> "Temperatur einstellen"
        TutorialStep.AddWait -> "Eine Pause"
        TutorialStep.SetWait -> "Wartezeit"
        TutorialStep.AddBalloon -> "Ballon füllen"
        TutorialStep.BalloonChange -> "Temperatur beim Pumpen"
        TutorialStep.AddWaitTap -> "Warten auf dich"
        TutorialStep.Save -> "Speichern"
        TutorialStep.StartOwn -> "Starten"
        TutorialStep.RunOwn -> "Dein Ablauf läuft"
        TutorialStep.SettingsOpen -> "Die Einstellungen"
        TutorialStep.SettingsSearch -> "Suchen"
        TutorialStep.SettingsControl -> "Steuerseite"
        TutorialStep.SafetyOpen -> "Sicherheit"
        TutorialStep.SafetyPage -> "Optionale Grenzen"
        TutorialStep.RemindersOpen -> "Erinnerungen und Wartung"
        TutorialStep.RemindersPage -> "Erinnerungen"
        TutorialStep.NotificationsOpen -> if (view.onPc) notifications else pageNotifications
        TutorialStep.NotificationsPage -> "Benachrichtigungen"
        TutorialStep.BackupOpen -> "Sichern und Wiederherstellen"
        TutorialStep.BackupPage -> "Backup"
        TutorialStep.DeviceSettingsOpen -> "Geräte-Einstellungen"
        TutorialStep.DeviceSettingsSheet -> "Im Gerät gespeichert"
        TutorialStep.Done -> "Geschafft!"
    }
    override fun tutorialText(step: TutorialStep, view: TutorialView) = when (step)
    {
        TutorialStep.Dial if view.bar -> "Der Balken zeigt die aktuelle Temperatur und das Ziel. Darunter steht, was das Gerät gerade tut. (In einem größeren Fenster oder mit kleinerer Schrift ist es ein runder Ring.)"
        TutorialStep.Heater if view.bar -> "Dieser Knopf schaltet die Heizung ein und aus. Ist das Ziel erreicht, leuchtet der Balken."
        TutorialStep.Pump if view.bar -> "Die Pumpe füllt den Ballon. Solange sie läuft, zeigt der Balken es farbig an."
        TutorialStep.Workflow if view.bar -> "Ein Ablauf erledigt mehrere Schritte von allein: Temperatur, Pumpe, Warten. Der Knopf zwischen Heizung und Pumpe startet den vorgeschlagenen Ablauf. Eigene Abläufe baust oder nimmst du im Tab „Abläufe“ auf."
        TutorialStep.BalloonChoose if !view.balloonReady -> "Hier wählst du, welcher Ballon für die Pumpe gilt. „Kein Limit“ heißt: Die Pumpe läuft, bis du sie ausschaltest. Sobald du einen Ballon gemessen hast, steht er hier zur Wahl."
        TutorialStep.AddBalloon if !view.balloonReady -> "Ein Ballon-Schritt lässt die Pumpe so lange laufen, wie ein eingemessener Ballon braucht. Du hast noch keinen gemessen, deshalb fehlt der Chip „Ballon“; wie das geht, zeigt der Abschnitt „Ballon einmessen“. Hier geht es ohne ihn weiter."
        TutorialStep.BalloonChange if !view.balloonReady -> "Während ein Ballon oder die Pumpe füllt, kann ein Ablauf die Temperatur ändern. Ohne Ballon-Schritt gibt es hier nichts zu tun; in einem Pumpen-Schritt geht es genauso."
        TutorialStep.StartOwn if view.ownWorkflowId == null -> "Du hast keinen Ablauf gespeichert, deshalb gibt es hier nichts Eigenes zu starten. Jeder Ablauf in der Liste startet mit seinem Start-Knopf."
        TutorialStep.RunOwn if view.bar -> "Solange dein Ablauf läuft, zeigt ihn der Knopf zwischen Heizung und Pumpe. Kommt „Warten auf Tippen“, steht dort „Weiter“: Tippe darauf, dann ist der Ablauf fertig."
        TutorialStep.Welcome -> "Diese Tour zeigt dir an einem Demo-Volcano die Grundlagen, das Einmessen eines Ballons und wie du einen eigenen Ablauf baust. Er ist nur simuliert: Nichts wird heiß, und du brauchst kein Gerät. Jeden Abschnitt kannst du überspringen."
        TutorialStep.Connect -> "Hier findet die App Geräte in deiner Nähe. Echte Geräte erscheinen genauso: einschalten und antippen."
        TutorialStep.Dial -> "Der Ring zeigt die aktuelle Temperatur und das Ziel. In der Mitte steht, was das Gerät gerade tut."
        TutorialStep.Target -> "Mit − und + änderst du das Ziel um ein Grad, gedrückt halten wiederholt. Die Schnellwahl springt direkt auf deine Lieblingstemperaturen; welche das sind, legst du in ⚙ fest."
        TutorialStep.Heater -> "Dieser Knopf schaltet die Heizung ein und aus, ein Tipp in die Mitte des Rings auch. Ist das Ziel erreicht, leuchtet der Ring."
        TutorialStep.Pump -> "Die Pumpe füllt den Ballon. Solange sie läuft, zeigt der Ring es farbig an."
        TutorialStep.Workflow -> "Ein Ablauf erledigt mehrere Schritte von allein: Temperatur, Pumpe, Warten. Der Knopf im Ring startet den vorgeschlagenen Ablauf, danach zeigt der Ring den Fortschritt. Eigene Abläufe baust oder nimmst du im Tab „Abläufe“ auf."
        TutorialStep.HistoryTab -> "Jede Sitzung wird mit ihrer Temperaturkurve gespeichert."
        TutorialStep.History -> "Hier findest du jede Sitzung mit Kurve, Dauer und Statistik und kannst Sitzungen vergleichen. Die Tour selbst wird nicht gespeichert."
        TutorialStep.Notification -> if (view.onPc) "Erinnerungen, Benachrichtigungen, das Backup und vieles mehr findest du unter ⚙."
        else "Solange ein Gerät verbunden ist, steuerst du Heizung und Pumpe auch aus der Benachrichtigung. Widgets für den Startbildschirm, Erinnerungen und vieles mehr findest du unter ⚙."
        TutorialStep.BalloonOpen -> "Mit einem eingemessenen Ballon stoppt die Pumpe von selbst, kurz bevor er voll ist. Dafür misst du einmal, wie lange das Füllen dauert."
        TutorialStep.BalloonMeasure -> "Tippe auf „+ Neuen Ballon messen“: Die Pumpe läuft, die Zeit zählt mit. Beim Demo-Gerät füllt sich nichts, warte einfach etwa 10 Sekunden und tippe dann auf „Voll“. Danach gibst du dem Ballon einen Namen."
        TutorialStep.BalloonMargin -> "Die Pumpe stoppt nicht ganz am Ende, sondern am Stopp-Punkt: Standard sind 95 %, bei einem 10-s-Ballon also nach 9,5 s. So platzt nichts. Misst du denselben Ballon noch einmal (+ Messung), mittelt die App die Zeiten."
        TutorialStep.BalloonChoose -> "Hier wählst du, welcher Ballon für die Pumpe gilt. „Kein Limit“ heißt: Die Pumpe läuft, bis du sie ausschaltest."
        TutorialStep.WorkflowsTab -> "Jetzt baust du einen kleinen Ablauf: auf ${view.exampleTarget} heizen, kurz warten, einen Ballon füllen und dabei in der Mitte auf ${view.exampleChange} erhöhen, dann auf dich warten. Abläufe findest du in diesem Tab."
        TutorialStep.NewWorkflow -> "Hier stehen deine Abläufe. Du startest sie hier oder mit dem Knopf im Ring."
        TutorialStep.AddTarget -> "Ein Ablauf ist eine Liste von Schritten. Mit diesen Chips hängst du einen Schritt ans Ende. Der erste: eine Temperatur."
        TutorialStep.SetTarget -> "Hier stellst du den gewählten Schritt ein. Mit „Warten, bis erreicht“ geht der Ablauf erst weiter, wenn die Temperatur da ist."
        TutorialStep.AddWait -> "Als Nächstes eine kurze Pause."
        TutorialStep.SetWait -> "Eine neue Wartezeit beginnt bei 60 s. − und + ändern sie um 5 s, −60 und +60 um eine Minute; gedrückt halten wiederholt."
        TutorialStep.AddBalloon -> "Ein Ballon-Schritt lässt die Pumpe so lange laufen, wie dein eingemessener Ballon braucht. Der Chip nimmt einen deiner Ballons; im Schritt kannst du einen anderen wählen."
        TutorialStep.BalloonChange -> "Während sich der Ballon füllt, kann der Ablauf die Temperatur ändern. Der Zeitpunkt zählt in Sekunden ab Pumpbeginn; ein neuer Wechsel landet von selbst in der Mitte, bei einem 10-s-Ballon also bei 5 s."
        TutorialStep.AddWaitTap -> "„Warten auf Tippen“ hält den Ablauf an, bis du auf „Weiter“ tippst, zum Beispiel um den Ballon zu wechseln."
        TutorialStep.Save -> "Dein Ablauf ist fertig gebaut."
        TutorialStep.StartOwn -> "Dein Ablauf steht jetzt in der Liste."
        TutorialStep.RunOwn -> "Solange dein Ablauf läuft, zeigt der Ring die Schritte und den Fortschritt. Kommt „Warten auf Tippen“, steht im Knopf in der Lücke „Weiter“: Tippe darauf, dann ist der Ablauf fertig."
        TutorialStep.SettingsOpen -> "Unter ⚙ stehen die Einstellungen der App: wie sie aussieht und wie sie sich verhält. Was im Gerät selbst gespeichert wird, hat einen eigenen Platz; der kommt am Schluss."
        TutorialStep.SettingsSearch -> "Du suchst eine bestimmte Einstellung? Tippe hier ein Wort ein, z. B. „Pumpe“, und tippe auf einen Treffer: Er öffnet die Seite, auf der die Einstellung steht."
        TutorialStep.SettingsControl -> "Diese Gruppe formt die Steuerseite: deine Schnellwahl-Temperaturen, die Länge eines Pumpstoßes${if (view.onPc) "" else ", ob der Bildschirm anbleibt"} und was der Ring zeigt und schaltet."
        TutorialStep.SafetyOpen -> "Weiter unten liegen Seiten zu einzelnen Themen. Zuerst: Sicherheit."
        TutorialStep.SafetyPage -> "Hier begrenzt du die Zieltemperatur, und die App warnt, wenn das Gerät lange heizt, ohne dass jemand es bedient; auf Wunsch schaltet sie dann die Heizung aus. Alles bleibt aus, bis du es einschaltest."
        TutorialStep.RemindersOpen -> "Als Nächstes: Erinnerungen und Wartung."
        TutorialStep.RemindersPage -> "Auf Wunsch piept ein Erinnerungston, solange ein Ablauf auf „Weiter“ wartet, z. B. wenn der Ballon vergessen wurde. Darunter zählt die Wartung Heizstunden, Tage oder Sitzungen pro Gerät und erinnert an Aufgaben wie „Siebe reinigen“ oder „Wasser im Wasserfilter wechseln“."
        TutorialStep.NotificationsOpen -> if (view.onPc) "Was dir die App meldet, während ihr Fenster im Hintergrund ist, steht auf einer Seite."
        else "Benachrichtigungen, Startbildschirm-Widgets und schnelle Wege in die App stehen auf einer Seite."
        TutorialStep.NotificationsPage -> "Hier wählst du, was die App meldet: Temperatur erreicht, Ablauf fertig, Verbindung verloren." +
            if (view.onPc) "" else " Weiter unten: Widgets, die Schnelleinstellungs-Kachel und die Sprachsteuerung."
        TutorialStep.BackupOpen -> "Deine Abläufe, Ballons und dein Verlauf gehören dir: Hier sicherst du sie."
        TutorialStep.BackupPage -> "Eine Datei enthält Abläufe, Ballons, Einstellungen, Geräte und den Verlauf, z. B. für ${if (view.onPc) "einen neuen Computer" else "ein neues Handy"}. Das automatische Backup schreibt sie täglich in einen Ordner deiner Wahl, z. B. einen, den Nextcloud hochlädt."
        TutorialStep.DeviceSettingsOpen -> "Zurück auf der Steuerseite: Das Regler-Symbol öffnet die Einstellungen, die im Gerät selbst gespeichert sind."
        TutorialStep.DeviceSettingsSheet -> "Diese Werte liegen im Gerät, z. B. Auto-Off, Displayhelligkeit und Vibration: Sie bleiben auch bei einem ${if (view.onPc) "Computerwechsel" else "Handywechsel"}. Darunter stehen die Geräteinfos."
        TutorialStep.Done -> "Das war's. Das Demo-Gerät wird jetzt getrennt. Die Tour oder einzelne Abschnitte kannst du jederzeit unter ⚙ → Tour starten wiederholen. Viel Spaß!"
    }
    override fun tutorialAction(step: TutorialStep, view: TutorialView) = when (step.actionFor(view))
    {
        TutorialAction.None -> null
        else -> when (step)
        {
            TutorialStep.Connect -> "Tippe auf den Demo-Volcano."
            TutorialStep.Dial -> "Zieh am ${if (view.bar) "Balken" else "Ring"}, um die Zieltemperatur zu ändern."
            TutorialStep.Heater -> "Schalte die Heizung ein."
            TutorialStep.Pump -> "Schalte die Pumpe ein."
            TutorialStep.Workflow -> "Starte den Ablauf."
            TutorialStep.HistoryTab -> "Öffne den Verlauf."
            TutorialStep.BalloonOpen -> "Tippe auf „Ballons …“."
            TutorialStep.BalloonMeasure -> "Miss einen Ballon und speichere ihn."
            TutorialStep.BalloonChoose -> "Tippe auf deinen neuen Ballon."
            TutorialStep.WorkflowsTab -> "Öffne den Tab „Abläufe“."
            TutorialStep.NewWorkflow -> "Tippe auf „Neuer Ablauf“."
            TutorialStep.AddTarget -> "Tippe auf „Temperatur“."
            TutorialStep.SetTarget -> "Stell ${view.exampleTarget} ein (${if (view.unit == TempUnit.Celsius) "zweimal +5" else "dreimal +5, zweimal +"}); „Warten, bis erreicht“ bleibt angehakt."
            TutorialStep.AddWait -> "Tippe auf „Warten“."
            TutorialStep.SetWait -> "Stell 5 s ein: Halte − gedrückt, bis 5 s dasteht."
            TutorialStep.AddBalloon -> "Tippe auf „Ballon“."
            TutorialStep.BalloonChange -> "Tippe auf „Temperatur beim Pumpen“ und stell das neue Ziel auf ${view.exampleChange} (${if (view.unit == TempUnit.Celsius) "vier" else "sieben"}mal +5)."
            TutorialStep.AddWaitTap -> "Tippe auf „Warten auf Tippen“."
            TutorialStep.Save -> "Tippe auf „Speichern“."
            TutorialStep.StartOwn -> "Starte deinen Ablauf."
            TutorialStep.RunOwn -> "Warte, bis „Weiter“ kommt, und tippe darauf."
            TutorialStep.SettingsOpen -> "Tippe auf ⚙."
            TutorialStep.SafetyOpen -> "Tippe auf „Sicherheit“."
            TutorialStep.RemindersOpen -> "Tippe auf „Erinnerungen und Wartung“."
            TutorialStep.NotificationsOpen -> "Tippe auf „${if (view.onPc) notifications else pageNotifications}“."
            TutorialStep.BackupOpen -> "Tippe auf „Sichern und Wiederherstellen“."
            TutorialStep.DeviceSettingsOpen -> "Tippe auf das Regler-Symbol."
            else -> null
        }
    }
    override val connect = "Verbinden"
    override val devicesTitle = "Geräte"
    override val switchDevice = "Gerät wechseln"
    override val currentDevice = "Aktuelles Gerät"
    override fun lastSeen(daysAgo: Int, time: String, date: String) = when (daysAgo) {
        0 -> "zuletzt heute $time"
        1 -> "zuletzt gestern $time"
        else -> "zuletzt am $date"
    }
    override fun signal(level: sunny.app.sb.vapo.app.SignalLevel) = when (level) {
        sunny.app.sb.vapo.app.SignalLevel.Good -> "Signal gut"
        sunny.app.sb.vapo.app.SignalLevel.Medium -> "Signal mittel"
        sunny.app.sb.vapo.app.SignalLevel.Weak -> "Signal schwach"
    }
    override val open = "Öffnen"
    override val appSettings = "App-Einstellungen"
    override val history = "Verlauf"
    override val historySettings = "Verlauf anpassen"
    override val chartSection = "Diagramm"
    override val showCurrent = "Ist-Temperatur"
    override val showTarget = "Zieltemperatur"
    override val showPump = "Pumpphasen"
    override val showHeater = "Heizphasen"
    override val showMarkers = "Ablaufschritte"
    override val smoothing = "Glätten"
    override val smoothCurrent = "Temperaturkurve glätten"
    override val smoothTarget = "Ziellinie glätten"
    override val figures = "Kennzahlen"
    override val controlPageCard = "Karte auf der Steuerseite"
    override val cardWindow = "Zeitraum der Karte"
    override val defaultWindow = "Zeitraum beim Öffnen"
    override val statistics = "Statistik"
    override fun statsSessions(n: Int) = counted(n, "Sitzung", "Sitzungen")
    private fun workflows(n: Int) = counted(n, "Ablauf", "Abläufe")
    private fun balloonCount(n: Int) = counted(n, "Ballon", "Ballons")
    override val favoriteTemps = "Lieblingstemperaturen"
    override fun timeOfDaySummary(from: String, to: String, day: String) = "Am häufigsten $from–$to · meist am $day"
    override val perDevice = "Pro Gerät"
    override val historyEmpty = "Noch kein Verlauf: er beginnt, sobald ein Gerät verbunden ist."
    override val historyRecording = "Aufzeichnung läuft … der Verlauf erscheint mit den nächsten Werten."
    override val noSessions = "Noch keine gespeicherten Sitzungen."
    override val sectionSessions = "Sitzungen"
    override val sectionProtocol = "Protokoll"
    override val runningNow = "Läuft gerade"
    override val selectAll = "Alle auswählen"
    override val compareSessions = "Sitzungen vergleichen"
    override val resetFilter = "Filter zurücksetzen"
    override val protocolEmpty = "Noch keine Ereignisse."
    override val bleLogEmpty = "Noch keine Bluetooth-Daten. Sie erscheinen, sobald ein Gerät verbunden ist."
    override val protocolOff = "Das Ablauf-Protokoll ist ausgeschaltet, deshalb wird hier nichts notiert. Einschalten kannst du es unter „$historySettings“."
    override val protocolNoMatch = "Kein Eintrag für diesen Filter."
    override val errorsOnly = "Nur Fehler"
    override val technicalEntries = "Technik"
    override val loadOlder = "Ältere laden"
    override val legendCurrent = "Ist"
    override val legendTarget = "Ziel"
    override val legendPump = "Pumpe"
    override val legendHeater = "Heizung"
    override val bleRaw = "Bluetooth-Rohdaten"
    override fun selectedCount(n: Int) = "$n ausgewählt"
    override val rangeAll = "Alles"
    override fun minutes(n: Int) = "$n min"
    override val now = "jetzt"
    override val statDuration = "Dauer"
    override val statHeating = "Heizzeit"
    override val statPump = "Pumpzeit"
    override fun pumpPhases(n: Int) = if (n == 1) "1 Phase" else "$n Phasen"
    override val statAvg = "Durchschnitt beim Heizen"
    override val statMax = "Höchstwert"
    override val statMaxTarget = "Höchstes Ziel"
    override val ventyHistoryNote = "Der Venty meldet keine aktuelle Temperatur: Das Diagramm zeigt Ziel, Heiz- und Pumpphasen."
    override val chartPosition = "Ausschnitt"
    override val rename = "Umbenennen"
    override val editDevice = "Gerät bearbeiten"
    override val tileTapToConnect = "Tippen: verbinden & heizen"
    override val tileConnecting = "Verbinde …"
    override val tileHeaterOff = "aus"
    override val addQuickTile = "Kachel zu den Schnelleinstellungen"
    override val ownColor = "Eigene Farbe"
    override val colorBrightness = "Helligkeit"
    override val forgetDevice = "Gerät vergessen"
    override val badgeSymbol = "Symbol"
    override val badgeColor = "Farbe"
    override val badgeDefaultColor = "Standard"
    override val renameHint = "Eigener Name, z. B. „Volcano Küche“"
    override fun readyCooldown(sec: Int) = "Wartezeit vor der Meldung: $sec s"
    override val readyCooldownHint = "Wer das Ziel stufenweise erhöht, bekommt nur eine Meldung für das letzte Ziel"
    override val widgets = "Widgets"
    override val widgetChooseDevice = "Welches Gerät soll das Widget zeigen?"
    override val widgetFollowActive = "Aktives Gerät"
    override val widgetFollowActiveHint = "Folgt dem in der App verbundenen Gerät"
    override fun widgetMore(n: Int) = "+$n weitere ›"
    override val widgetColorTitle = "Farben"
    override val widgetStyleCustom = "Eigene Farbe"
    override val widgetManyEntries = "Viele Favoriten"
    override val widgetManyEntriesHint = "Alle Varianten scrollen, wenn das Widget für alle Einträge zu klein ist."
    override val widgetModeList = "Liste"
    override val widgetModeGrid = "Raster (2 Spalten)"
    override val widgetModeCompact = "Kompakt"
    override val widgetAddTitle = "Zum Startbildschirm hinzufügen"
    override val customizeWidgets = "Widgets anpassen…"
    override val widgetsHint = "Hinzufügen per langem Drücken auf dem Startbildschirm oder mit den Knöpfen unten."
    override val widgetStyleApp = "Wie die App"
    override val widgetOpacity = "Deckkraft des Hintergrunds"
    override val widgetAddControl = "+ Steuer-Widget"
    override val widgetAddFavorites = "+ Favoriten-Widget"
    override val widgetNoFavorites = "Markiere Abläufe in der App mit dem Stern."
    override val widgetFavoritesHidden get() = "Alle Favoriten sind in diesem Widget ausgeblendet. Einblenden: ⚙ → $pageNotifications"
    override fun widgetNoFavoritesFor(device: String) = "Keine Favoriten für $device. Markiere passende Abläufe in der App mit dem Stern."
    override val views = "Ansichten"
    override val workflowListView = "Ablauf-Liste"
    override val viewCards = "Karten"
    override val viewCompact = "Kompakt"
    override val viewGrouped = "Nach Gerät"
    override val sortRecent = "Zuletzt"
    override val sortUsage = "Häufigkeit"
    override val search = "Suchen"
    override val noSearchResults = "Kein Ablauf passt zur Suche."
    override fun usedTimes(n: Int) = "${n}× genutzt"
    override val favorite = "Favorit"
    override val more = "Mehr"
    override val lockNone = "Nicht gesperrt"
    override val lockDelete = "Löschschutz"
    override val lockFull = "Komplett gesperrt"
    override val lockedHint = "Gesperrt. Über das Schloss entsperren, um ihn zu ändern."
    override val deleteProtected = "Löschschutz ist an. Erst über das Schloss entsperren."
    override fun deleted(name: String) = "„$name“ gelöscht"
    override val undo = "Rückgängig"
    override val stepsTitle = "Schritte"
    override val voiceControl = "Sprachsteuerung"
    override val voiceControlHint = "Mikrofon auf der Steuerseite, z. B. „185 Grad“, „Pumpe an“, „Heizung aus“, „5 Grad wärmer“ oder ein Ablaufname"
    override val launcherShortcuts = "Verknüpfungen am App-Icon"
    override val launcherShortcutsHint = "Lange auf das App-Icon drücken: letztes Gerät verbinden, Abläufe starten, Sprachbefehl"
    override val voiceButton = "Sprachbefehl"
    override fun shortcutConnect(model: String) = "$model verbinden"
    override fun shortcutStart(name: String) = "$name starten"
    override val about = "Über $APP_NAME"
    override fun aboutVersion(version: String) = "Version $version"
    override val aboutDescription = "Steuert Volcano Hybrid und Venty von Storz & Bickel über Bluetooth, mit Abläufen und Aufnahme."
    override val aboutPrivacy = "Funktioniert ohne Internetzugriff. Deine Daten verlassen dieses Handy nur, wenn du sie weitergibst: mit einem Backup, dem Abgleich oder einem geteilten Ablauf."
    override val aboutGithub = "Quellcode auf GitHub"
    override val aboutDonate = "Spenden (Liberapay)"
    override val aboutUpdatesLook = "Neue Version suchen"
    override val aboutUpdatesTip = "Öffnet die Seite mit den Versionen im Browser. Die freie App Obtainium kann neue Versionen von selbst melden und installieren."
    override val aboutUpdatesFdroid = "Updates kommen über F-Droid."
    override val aboutUpdatesPlay = "Updates kommen über Google Play."
    override val aboutUpdatesObtainium = "Updates kommen über Obtainium."
    override val aboutPrivacyPolicy = "Datenschutzerklärung"
    override val aboutLicense = "Lizenz: GPL-3.0-or-later"
    override val aboutSafety = "Ein Verdampfer ist ein Heizgerät: nie unbeaufsichtigt heizen lassen. Nutzung auf eigene Verantwortung. Optionale Grenzen: ⚙ → Sicherheit."
    override val aboutBuiltWith = "Entwickelt mit Kotlin Multiplatform und Compose Multiplatform."
    override val aboutThirdParty = "QR-Codes: ZXing und ZXing Android Embedded, Apache License 2.0 · Icons: Material Symbols von Google, Apache License 2.0 · Dateidialoge (Windows): FileKit, MIT License, mit JNA, Apache License 2.0 · Windows-App: Java-Laufzeit (OpenJDK, GPL 2 mit Classpath-Ausnahme), Skia (BSD), .NET (MIT)"
    override val aboutDisclaimer = "Ein privates Hobbyprojekt, nicht verbunden mit Storz & Bickel. Volcano und Venty sind Marken ihres Inhabers."
    override val close = "Schließen"
    override val sortBy = "Sortieren"
    override val sortCustom = "Eigene Reihenfolge"
    override val sortName = "Name"
    override val sortDevice = "Gerät"
    override val sortDuration = "Dauer"
    override val onlyMatching = "Nur passende"
    override val moveUp = "Nach oben"
    override val moveDown = "Nach unten"
    override val noWorkflowsMatch = "Kein Ablauf passt zum verbundenen Gerät."
    override val forget = "Vergessen"
    override val reallyForget = "Wirklich vergessen?"
    override val addDeviceTitle = "Gerät hinzufügen"
    override val back = "Zurück"
    override val notConnectedTitle = "Gerät nicht verbunden"
    override fun retryIn(sec: Int) = "neuer Versuch in $sec s"
    override val connectNow = "Jetzt verbinden"
    override val waitingForBluetooth = "Bluetooth ist aus · verbindet, sobald es wieder an ist"
    override val notConnectedSettingsHint = "Geräte-Einstellungen und Infos gibt es, sobald es verbunden ist. Alles darunter lässt sich schon jetzt ändern."

    override val unknownDevice = "Unbekannt"
    override fun connection(state: ConnectionState) = when (state) {
        ConnectionState.Connected -> "verbunden"
        ConnectionState.Connecting -> "verbinde …"
        ConnectionState.Disconnecting -> "trenne …"
        ConnectionState.Disconnected -> "getrennt"
    }
    override val connecting = "Verbinde …"
    override val notConnected = "Nicht verbunden."
    override val widgetLinkRetrying = "Verbindung fehlgeschlagen, neuer Versuch"
    override val reconnect = "Neu verbinden"
    override val disconnect = "Trennen"
    override fun targetLine(target: String) = "Ziel $target"
    override val heaterOffSuffix = " · Heizung aus"
    override val readySuffix = " · bereit ✓"
    override val coolingSuffix = " · kühlt ab …"
    override val heatingSuffix = " · heizt …"
    override val modeNormal = "Normal"
    override val modeBoost = "Boost"
    override val modeSuperBoostShort = "Super"
    override val modeSuperBoost = "Superboost"
    override fun offset(label: String) = "$label-Aufschlag"
    override val manage = "Verwalten"
    override val recordButton = "Bedienung aufnehmen"
    override val recordShort = "Aufnehmen"
    override val deviceInfo = "Gerät"
    override val battery = "Akku"
    override val chargingSuffix = " (lädt)"
    override val autoOffIn = "Auto-Off in"
    override val serial = "Seriennummer"
    override val firmware = "Firmware"
    override fun infoKey(key: InfoKey) = when (key) {
        InfoKey.BleFirmware -> "BLE-Firmware"
        InfoKey.OperatingTime -> "Betriebszeit"
        InfoKey.AutoOffAfter -> "Auto-Off nach"
        InfoKey.Bootloader -> "Bootloader"
        InfoKey.HeaterTime -> "Heizzeit"
        InfoKey.ChargingTime -> "Ladezeit"
        InfoKey.Brightness -> "Helligkeit"
        InfoKey.Vibration -> "Vibration"
    }
    override val deviceSettings = "Geräte-Einstellungen"
    override val channelControl = "Gerätesteuerung"
    override val channelReady = "Temperatur erreicht"
    override val channelEvents = "Ablauf- und Verbindungsereignisse"
    override val notifications = "Benachrichtigungen"
    override val notificationsHint = "Kurze Benachrichtigungen, die auch Fitnessuhren (z. B. Mi Fitness) weitergeben"
    override val notifyWorkflowEnd = "Ablauf fertig oder abgebrochen"
    override val notifyWorkflowHints = "Hinweise eines Ablaufs"
    override val notifyConnectionLost = "Verbindung beim Heizen verloren"
    override val heatProgress = "Heizfortschritt in der Benachrichtigung"
    override val heatProgressHint = "Ein Balken vom Einschalten bis bereit, am Ende das Ziel."
    override val connectionLostTitle = "Verbindung verloren"
    override fun connectionLostText(model: String) = "$model ist beim Heizen nicht mehr verbunden."
    override val actionHeaterOff = "Heizung aus"
    override val actionStopWorkflow = "Ablauf stoppen"
    override val actionMinus = "Kälter"
    override val actionPlus = "Wärmer"
    override val unlockToHeat = "Erst Handy entsperren"
    override val widgetUnbind = "Widget von diesem Gerät lösen"
    override val readyTitle = "Temperatur erreicht"
    override fun readyText(model: String, temp: String) = "$model ist bereit bei $temp"
    override val readyNotification = "Benachrichtigen, wenn die Temperatur erreicht ist"
    override val readyNotificationHint = "Mit Vibration, auch bei ausgeschaltetem Display"
    override val keepAlive = "Anlassen, solange die App verbunden ist"
    override val keepAliveHint = "Schiebt die automatische Abschaltung beim Heizen hinaus, aber nicht, solange ein Ablauf pausiert ist oder auf dich wartet (experimentell)"
    override fun autoOffInShort(duration: String) = " · aus in $duration"
    override val autoOff = "Abschalten nach"
    override val brightness = "Display-Helligkeit"
    override val vibration = "Vibration"
    override val displayOnCooling = "Display beim Abkühlen an"
    override fun capability(c: Capability) = when (c) {
        Capability.Pump -> "Pumpe"
        Capability.BoostModes -> "Boost-Modi"
        Capability.Battery -> "Akku"
    }

    override fun message(m: AppMessage, unit: TempUnit) = when (m) {
        is AppMessage.ScanFailed -> "Suche fehlgeschlagen: ${m.detail}"
        is AppMessage.ConnectFailed -> "Verbindung fehlgeschlagen: ${m.detail}"
        is AppMessage.CommandFailed -> "Befehl fehlgeschlagen: ${m.detail}"
        AppMessage.NoDevice -> "Kein Gerät verbunden"
        is AppMessage.NoPump -> "Der ${modelName(m.model)} hat keine Pumpe"
        AppMessage.BusyRecording -> "Während einer Aufnahme kann kein Ablauf laufen"
        AppMessage.BusyWorkflow -> "Erst den laufenden Ablauf beenden"
        AppMessage.TutorialBusy -> "Die Tour startet, sobald der Ablauf oder die Aufnahme beendet ist"
        is AppMessage.TutorialEndedFor -> "Die Tour endet hier: ${m.device} ist eingeschaltet und bliebe sonst unbemerkt an."
        AppMessage.NothingRecorded -> "Nichts aufgezeichnet"
        is AppMessage.VoiceHeard -> if (m.understood) "🎤 „${m.heard}“" else "🎤 Nicht verstanden: „${m.heard}“"
        AppMessage.VoiceUnavailable -> "Keine Spracherkennung auf diesem Gerät verfügbar"
        AppMessage.TileAlreadyAdded -> "Die Kachel ist schon in den Schnelleinstellungen"
        AppMessage.ImportNothing -> "Darin wurden keine Abläufe gefunden"
        is AppMessage.Imported -> if (m.count == 1) "1 Ablauf importiert" else "${m.count} Abläufe importiert"
        is AppMessage.EditsSavedAsCopy -> "Dieser Ablauf wurde inzwischen geändert. Deine Fassung ist als „${m.name}“ gespeichert."
        AppMessage.CopiedToClipboard -> "In die Zwischenablage kopiert"
        is AppMessage.BackupSaved -> "Backup gespeichert: ${statsSessions(m.sessions)}, ${workflows(m.workflows)}, ${balloonCount(m.balloons)}."
        AppMessage.BackupRestored -> "Backup wiederhergestellt"
        is AppMessage.BackupMerged -> "Zusammengeführt: ${statsSessions(m.sessions)}, ${workflows(m.workflows)}, ${balloonCount(m.balloons)} neu."
        AppMessage.BackupTooNew -> "Dieses Backup stammt aus einer neueren App-Version. Bitte zuerst die App aktualisieren."
        is AppMessage.UnknownModel -> "Diese App-Version kennt das Modell von „${m.name}“ nicht und kann es nicht verbinden. Bitte aktualisiere die App."
        is AppMessage.WorkflowNotUnderstood -> "${m.name} $hasUnknownStep. Bitte aktualisiere die App."
        is AppMessage.WorkflowTooLong -> "„${m.name}“ wurde nicht gestartet: $hasTooManySteps."
        is AppMessage.ImportTooLong -> m.names.joinToString { "„$it“" } + (if (m.names.size == 1) " wurde" else " wurden") + " weggelassen: $hasTooManySteps."
        is AppMessage.WorkflowOtherDevice -> "„${m.name}“ wurde nicht gestartet: Der Ablauf ist für ${modelName(m.needed)} gemacht."
        is AppMessage.NoFittingDevice -> "„${m.name}“ wurde nicht gestartet: Der Ablauf passt zu keinem deiner Geräte."
        AppMessage.WorkflowsTooNew -> "Diese Abläufe stammen aus einer neueren App-Version. Bitte zuerst die App aktualisieren."
        AppMessage.FileNewerOrDamaged -> "Das lässt sich nicht lesen: Es stammt aus einer neueren App-Version oder ist beschädigt"
        AppMessage.FileTooLarge -> "Diese Datei ist zu groß für den Speicher dieses Geräts"
        is AppMessage.AutoBackupWritten -> "Gesichert: ${m.fileName}"
        is AppMessage.AutoBackupFailed -> "Automatisches Backup fehlgeschlagen: ${m.detail}"
        is AppMessage.AutoBackupKept -> "Im Backup-Ordner liegen Daten, die auf diesem Gerät fehlen. Sie bleiben dort als ${m.fileName}."
        is AppMessage.AutoBackupLeftAlone -> "Im Backup-Ordner liegt ein Backup mit deinen Daten (${m.fileName}). Stelle es zuerst wieder her; bis dahin wird es nicht überschrieben."
        is AppMessage.Synced -> "Abgleich mit dem ${deviceKind(m.other)}. ${syncResult(m.result)}"
        is AppMessage.SyncNoFile -> "Noch kein Backup vom ${deviceKind(m.other)} in diesem Ordner."
        is AppMessage.SyncSkipped -> syncSkipped(m.reason, m.other)
        is AppMessage.SyncFailed -> "Abgleich fehlgeschlagen: ${m.detail}"
        AppMessage.SaveFailed -> "Die Datei konnte nicht gespeichert werden"
        AppMessage.ReadFailed -> "Die Datei konnte nicht gelesen werden"
        AppMessage.PumpAutoStopped -> "Ballon voll – Pumpe gestoppt"
        AppMessage.HoseIdleOff -> "Länger kein Zug – Heizung ausgeschaltet"
        AppMessage.BalloonMeasureTooLong -> "Messung nach 3 Minuten beendet"
        is AppMessage.TargetLimited -> "Ziel auf ${limitDegrees(m.limitC, unit)} begrenzt (Sicherheitsgrenze)"
        is AppMessage.LimitRefused -> (m.workflow?.let { "„$it“ nicht gestartet. " }.orEmpty()) + limitRefused(m.refusal, unit)
        is AppMessage.BoostEnded -> "Zurück auf Normal: Mit deinen Aufschlägen ${tooHot(m.refusal, unit)}"
        is AppMessage.SafetyHeaterOff -> "Lange nicht bedient – Heizung ausgeschaltet" + m.workflow?.let { ". ${workflowEndedToo(it)}" }.orEmpty()
        is AppMessage.SwitchOffOpen -> "${switchOffOpenTitle(m.part)}. ${switchOffOpenText}"
        is AppMessage.SwitchedOffLate -> switchedOffLate(m.part)
        AppMessage.BluetoothUnavailable -> bluetoothUnavailable
    }

    private fun limitRefused(refusal: LimitRefusal, unit: TempUnit) =
        if (refusal.byOffset) "Aufschlag abgelehnt: Damit ${tooHot(refusal, unit)}"
        else "${boostName(refusal.mode)} abgelehnt: Mit deinen Aufschlägen würde er auf mindestens ${degrees(refusal.coolestC, unit)} heizen, " +
            "deine Grenze ist ${limitDegrees(refusal.limitC, unit)}. Wähle kleinere Aufschläge."

    private fun tooHot(refusal: LimitRefusal, unit: TempUnit) =
        "würde ${boostName(refusal.mode)} auf mindestens ${degrees(refusal.coolestC, unit)} heizen, deine Grenze ist ${limitDegrees(refusal.limitC, unit)}."

    override fun recording(elapsed: String, steps: Int) = "⏺ Aufnahme · $elapsed · " + stepCount(steps)
    override val recordingHint = "Bediene das Gerät – in der App oder direkt am Gerät."
    override val done = "Fertig"
    override fun recordingName(model: DeviceModel?) = "Aufnahme" + (model?.let { " " + modelName(it) }.orEmpty())
    override val saveRecording = "Aufnahme speichern"

    override fun stepOf(index: Int, total: Int, label: String) = "Schritt $index/$total: $label"
    override fun remaining(duration: String) = " · noch $duration"
    override fun finished(name: String) = "✓ $name abgeschlossen"
    override fun cancelled(name: String) = "■ $name abgebrochen"
    override fun failure(reason: RunFailure, unit: TempUnit) = when (reason) {
        is RunFailure.Unsupported -> "${modelName(reason.model)} unterstützt nicht: ${reason.missing.joinToString { capability(it) }}"
        RunFailure.Disconnected -> "Verbindung getrennt"
        RunFailure.UnknownStep -> hasUnknownStep
        is RunFailure.HeatTimeout -> "${degrees(reason.celsius, unit)} nicht erreicht (Zeitüberschreitung)"
        RunFailure.SafetyOff -> "Heizung durch die Sicherheitsgrenzen ausgeschaltet (lange nicht bedient)"
        RunFailure.HoseIdle -> "Heizung ausgeschaltet, länger kein Zug"
        RunFailure.HeaterStaysOff -> "Das Gerät hat die Heizung nicht eingeschaltet"
        RunFailure.HeaterOffInWait -> "Die Heizung ist ausgegangen, während der Ablauf gewartet hat"
        RunFailure.HeaterSwitchedOff -> "Die Heizung wurde ausgeschaltet"
        RunFailure.TooManySteps -> hasTooManySteps
        is RunFailure.AboveLimit -> limitRefused(reason.refusal, unit)
        is RunFailure.Error -> reason.detail
    }

    override val workflows = "Abläufe"
    override val noWorkflowsYet = "Noch keine Abläufe"
    override fun onlyMatchingFor(model: String) = "Passend für $model"
    override fun forOtherDevices(count: Int) = "Für andere Geräte ($count)"
    override fun forOtherDevicesHint(model: String) = "Passen nicht zum $model"
    override fun doesNotFit(reason: String) = "Passt nicht: $reason"
    override fun needsPump(model: String) = "braucht die Pumpe – der $model hat keine"
    override val needsBoost = "nutzt den Boost-Modus, den nur der Venty hat"
    override fun madeFor(model: String) = "ist für den $model gedacht"
    override val hasUnknownStep = "hat einen Schritt, den diese App-Version nicht kennt"
    override val hasTooManySteps = "Mit den Wiederholungen sind es mehr als $MAX_PLAN_STEPS Schritte"
    override val startOptions = "Startoptionen"
    override val connectToStart = "Verbinde ein Gerät, um Abläufe zu starten."
    override fun connectedTo(model: String) = "Verbunden: $model"
    override val allDevices = "Alle Geräte"
    override fun stepCount(n: Int) = if (n == 1) "1 Schritt" else "$n Schritte"
    override val start = "Start"
    override val edit = "Bearbeiten"
    override val copy = "Kopieren"
    override val delete = "Löschen"
    override val copySuffix = " (Kopie)"
    override val newWorkflow = "Neuer Ablauf"
    override val editWorkflow = "Ablauf bearbeiten"
    override val discardChangesTitle = "Änderungen verwerfen?"
    override fun discardChangesText(count: Int, name: String) =
        "Du hast $count ungespeicherte ${if (count == 1) "Änderung" else "Änderungen"} an „$name“."
    override val discardRecordingTitle = "Aufnahme verwerfen?"
    override fun discardRecordingText(name: String) = "„$name“ ist noch nicht gespeichert."
    override val keepEditing = "Weiter bearbeiten"
    override val keepRecording = "Weiter aufnehmen"
    override val recordingWaitsForEditor = "Aufnahme beendet. Sie öffnet sich, wenn du den Editor verlässt."
    override val name = "Name"
    override val defaultWorkflowName = "Neuer Ablauf"
    override val heaterOffAtEndTitle = "Heizung am Ende ausschalten"
    override val heaterOffAtEndHint = "auch bei Abbruch"
    override val editorDevice = "Gerät"
    override val editorView = "Ansicht"
    override val discardChanges = "Änderungen verwerfen"
    override val sortRating = "Bewertung"
    override val allRatings = "Alle"
    override fun minStars(n: Int) = "ab $n ★"
    override val sessionNote = "Notiz"
    override val sessionNoteHint = "z. B. Sorte, Wirkung, Geschmack"
    override val addNote = "Notiz hinzufügen"
    override val editNote = "Notiz bearbeiten"
    override fun rateStars(n: Int) = if (n == 1) "Mit 1 Stern bewerten" else "Mit $n Sternen bewerten"
    override fun ratingLabel(n: Int) = "Bewertung: $n von 5"
    override val maintenanceTitle = "Wartung"
    override val maintenanceFromStart = "Ganzen Verlauf mitzählen (seit der ersten Sitzung)"
    override val maintenanceSwitch = "Wartungserinnerungen"
    override val maintenanceHint = "Erinnert nach den eingestellten Heizstunden, Tagen oder Sitzungen; gezählt aus dem Verlauf (der dafür eingeschaltet sein muss). Die Benachrichtigung kommt, wenn sich das Gerät verbindet."
    override val maintenanceDone = "Erledigt"
    override val maintenanceAdd = "+ Aufgabe"
    override val maintenanceSuggest = "Vorschläge hinzufügen"
    override val maintenanceEdit = "Aufgabe bearbeiten"
    override val maintenanceNew = "Neue Aufgabe"
    override fun maintenanceMarkedDone(name: String) = "„$name“ ist erledigt, die Zählung beginnt von vorn"
    override val maintenanceName = "Name"
    override fun maintenanceEvery(unit: MaintenanceUnit) = when (unit) {
        MaintenanceUnit.HeatingHours -> "Alle … Heizstunden"
        MaintenanceUnit.Days -> "Alle … Tage"
        MaintenanceUnit.Sessions -> "Alle … Sitzungen"
    }
    override val maintenanceCountBy = "Zählen nach"
    override fun maintenanceUnit(unit: MaintenanceUnit) = when (unit) {
        MaintenanceUnit.HeatingHours -> "Heizzeit"
        MaintenanceUnit.Days -> "Tagen"
        MaintenanceUnit.Sessions -> "Sitzungen"
    }
    override fun maintenanceUnitShort(unit: MaintenanceUnit) = when (unit) {
        MaintenanceUnit.HeatingHours -> "h"
        MaintenanceUnit.Days -> ""
        MaintenanceUnit.Sessions -> ""
    }
    override fun maintenanceProgress(unit: MaintenanceUnit, used: String, every: Int) = when (unit) {
        MaintenanceUnit.HeatingHours -> "$used von $every h geheizt"
        MaintenanceUnit.Days -> "$used von ${counted(every, "Tag", "Tagen")}"
        MaintenanceUnit.Sessions -> "$used von ${counted(every, "Sitzung", "Sitzungen")}"
    }
    override fun maintenanceDue(name: String) = "Wartung fällig: $name"
    override fun maintenanceDueText(unit: MaintenanceUnit, used: String) = when (unit) {
        MaintenanceUnit.HeatingHours -> "$used geheizt seit dem letzten Mal"
        MaintenanceUnit.Days -> "${if (used == "1") "1 Tag" else "$used Tage"} seit dem letzten Mal"
        MaintenanceUnit.Sessions -> "${if (used == "1") "1 Sitzung" else "$used Sitzungen"} seit dem letzten Mal"
    }
    override val taskCleanScreens = "Siebe reinigen"
    override val taskCleanChamber = "Füllkammer reinigen"
    override val taskCleanCooling = "Kühleinheit reinigen"
    override val taskChangeFilterWater = "Wasser im Wasserfilter wechseln"
    override val backupTitle = "Backup"
    override val backupHint = "Abläufe, Ballons, Einstellungen, Geräte, Verlauf und Nutzungsstatistik in einer Datei, z. B. vor einem Handywechsel. Nie aus einem Backup kommen: Sicherheitsgrenzen, automatisches Backup, Abgleich und Widgets."
    override val backupCreate = "Backup erstellen"
    override val backupRestore = "Wiederherstellen"
    override val autoBackupTitle = "Automatisches Backup"
    override val autoBackupSwitch = "Täglich in einen Ordner sichern"
    override val autoBackupHint = "Beim App-Start, beim Wechsel in den Hintergrund und nach einer Sitzung. Eine Datei pro Tag, neu geschrieben, wenn sich etwas geändert hat."
    override fun autoBackupFolder(name: String) = "Ordner: $name"
    override val autoBackupNoFolder = "Noch kein Ordner gewählt"
    override val autoBackupChooseFolder = "Ordner wählen"
    override val autoBackupNow = "Jetzt sichern"
    override fun autoBackupKeep(count: Int) = if (count == 1) "Nur die neueste Datei behalten" else "Die neuesten $count Dateien behalten"
    override fun autoBackupLast(daysAgo: Int, time: String, date: String) = when (daysAgo) {
        0 -> "Letztes Backup heute $time"
        1 -> "Letztes Backup gestern $time"
        else -> "Letztes Backup am $date"
    }
    override val autoBackupNever = "Noch kein automatisches Backup"
    override fun autoBackupError(detail: String) = "Letzter Versuch fehlgeschlagen: $detail"
    override fun autoBackupRefused(fileName: String) =
        "In $fileName liegen Daten, die auf diesem Gerät fehlen, und es gibt schon genug Kopien solcher Dateien. " +
            "Sichert noch ein Gerät in diesen Ordner? Dann wähle für eines einen eigenen Ordner. Sonst lösche alte „kept-backup“-Dateien."
    override val autoBackupFolderHint = "Tipp: einen Ordner wählen, den die Nextcloud-App hochlädt, oder im Ordner-Dialog direkt den Nextcloud-Speicher. Die App selbst braucht dafür kein Internet."
    override fun deviceKind(source: BackupSource) = if (source == BackupSource.Phone) "Handy" else "PC"
    override fun syncTitle(other: BackupSource) = "Abgleich mit dem ${deviceKind(other)}"
    override val syncSwitch = "Verlauf und Abläufe abgleichen"
    override fun syncHint(other: BackupSource) = "Liest das neueste Backup vom ${deviceKind(other)} aus demselben Ordner: beim App-Start, wenn du zur App zurückkehrst und mit „Jetzt abgleichen“. Schalte es dort ebenfalls ein."
    override val syncRules = "Sitzungen, Notizen, Sterne und Abläufe: Die neuere Änderung gilt. Änderst du denselben Ablauf auf beiden Geräten, bleiben beide Fassungen. Was du ab jetzt löschst, verschwindet auf beiden Geräten. Einstellungen, Ballons, Sicherheitsgrenzen und Sitzungen mit Demo-Geräten bleiben getrennt."
    override val syncNeedsFolder = "Braucht das automatische Backup mit einem Ordner, den beide Geräte nutzen."
    override val syncNow = "Jetzt abgleichen"
    override fun syncSkipped(reason: SkipReason, other: BackupSource, file: String?) =
        (if (reason == SkipReason.WrongClock) "Ein Backup" else "Das neueste Backup vom ${deviceKind(other)}") + file?.let { " ($it)" }.orEmpty() + when (reason) {
            SkipReason.TooNew -> " stammt aus einer neueren App-Version. Aktualisiere die App hier."
            SkipReason.Unreadable -> " ist nicht lesbar. Es ist beschädigt, noch nicht ganz hochgeladen oder aus einer neueren App-Version."
            SkipReason.TooLarge -> " ist zu groß für den Speicher dieses Geräts."
            SkipReason.WrongClock -> " ist in die Zukunft datiert. Die Uhr eines Geräts geht oder ging falsch, der Abgleich hat deshalb vielleicht einen älteren Stand gelesen. " +
                "Prüfe Datum und Uhrzeit auf beiden Geräten. Stimmen sie, lösche diese Datei im Backup-Ordner."
        }
    override fun syncNever(other: BackupSource) = "Noch kein Backup vom ${deviceKind(other)} gelesen"
    override fun syncLast(at: String, other: BackupSource, fileAt: String) = "Abgeglichen $at, Stand vom ${deviceKind(other)}: $fileAt"
    override fun syncLastChange(at: String, what: String) = "Letzte Änderung $at. $what"
    override fun syncResult(result: SyncResult) = syncSummary(result, "Sitzungen", "Abläufe", "Ballons", "neu", "geändert", "gelöscht", "Nichts Neues.")
    override fun dayAndTime(daysAgo: Int, time: String, date: String) = when (daysAgo) {
        0 -> "heute $time"
        1 -> "gestern $time"
        else -> "$date $time"
    }
    override val restoreTitle = "Backup öffnen?"
    override fun restoreContents(date: String, workflows: Int, balloons: Int, sessions: Int) =
        "Backup vom $date: ${workflows(workflows)}, ${balloonCount(balloons)}, ${statsSessions(sessions)}."
    override val restoreEmptyDevice = "Auf diesem Gerät ist noch nichts von dir, deshalb ist „Ersetzen“ hier richtig."
    override val restoreReplaceText = "Abläufe, Ballons, Verlauf, Einstellungen, gemerkte Geräte, Wartungsaufgaben und Nutzungsstatistik kommen aus dem Backup. " +
        "Was es nur hier gibt, wird gelöscht. Nie aus einem Backup kommen: Sicherheitsgrenzen, automatisches Backup, Abgleich und Widgets; sie bleiben, wie sie hier sind."
    override val restoreMergeText = "Sitzungen, Abläufe und Ballons, die hier fehlen, kommen dazu, gelöscht wird nichts. " +
        "Einstellungen, gemerkte Geräte, Wartungsaufgaben und Nutzungsstatistik kommen nicht mit."
    override val restoreIncomplete = "Dieses Backup enthält Daten einer neueren App-Version. Was diese Version nicht kennt, wird weggelassen."
    override val readingFile = "Datei wird gelesen …"
    override val backupReplace = "Ersetzen"
    override val backupMerge = "Zusammenführen"
    override fun backupRunning(task: BackupTask) = if (task == BackupTask.Create) "Backup wird erstellt…" else "Backup wird wiederhergestellt…"
    override fun backupFailedTitle(task: BackupTask) = if (task == BackupTask.Create) "Kein Backup erstellt" else "Backup nicht wiederhergestellt"
    override fun backupFailedText(task: BackupTask, detail: String) =
        (if (task == BackupTask.Create) "Ein Teil deiner Daten ließ sich nicht lesen" else "Es wurde nichts geändert. Vielleicht ist der Speicher voll") + ".\n\n$detail"
    override fun notEnoughMemory(task: BackupTask) = "Der Speicher dieses Geräts reicht für ein Backup dieser Größe nicht. " +
        if (task == BackupTask.Create) "Lass in den Einstellungen des Verlaufs weniger Kurven behalten und versuche es noch einmal." else "Es wurde nichts geändert."
    override val restoreGaveUp = "Das Wiederherstellen wurde mehrmals unterbrochen und ist unvollständig. Bitte stelle das Backup noch einmal wieder her."
    override val restoreWaitingTitle = "Das Wiederherstellen ist noch nicht fertig"
    override val restoreWaitingText = "Die App kann gerade nicht alle ihre Daten lesen. Beim nächsten Start stellt sie weiter wieder her: " +
        "Bitte schließe die App ganz und öffne sie wieder. Was du bis dahin aufzeichnest, bleibt."
    override val restoreNotSavedTitle = "Noch nicht alles gespeichert"
    override fun restoreNotSavedText(data: List<StoredData>) =
        "Das Backup ist da, aber das hier ließ sich noch nicht speichern: " + names(data) + ". Vielleicht ist der Speicher voll.\n\n" +
            "Die App versucht es weiter, auch bei den nächsten drei Starts."
    override val restoredTitle = "Backup wiederhergestellt"
    override val restoredText = "Das hier kommt nie aus einem Backup. Wenn du es nutzen möchtest, richte es bitte neu ein:"
    override fun setUpAgain(what: SetUpAgain) = when (what) {
        SetUpAgain.Safety -> "Sicherheitsgrenzen: $sectionMore → $pageSafety"
        SetUpAgain.AutoBackup -> "Automatisches Backup und sein Ordner: $sectionMore → $pageBackup"
        SetUpAgain.Sync -> "Abgleich zwischen Handy und PC: $sectionMore → $pageBackup"
    }
    override val damagedFilesTitle = "Beschädigte Daten zurückgesetzt"
    override fun damagedFilesText(data: List<StoredData>) =
        "Diese Dateien ließen sich nicht lesen und wurden neu angelegt: " +
            names(data) + ".\n\nDie beschädigten Dateien wurden im App-Speicher aufbewahrt (Endung .damaged). " +
            "Ein Backup stellt den vorherigen Stand wieder her."
    override val historyRebuiltTitle = "Verlauf wieder aufgebaut"
    override fun historyRebuiltText(keptBackup: String?) =
        "Die Liste deiner Sitzungen fehlte oder war beschädigt, zum Beispiel nach einem Stromausfall. " +
            "Die App hat sie aus den gespeicherten Kurven neu aufgebaut.\n\nEs fehlen Notizen, Sterne und ältere Sitzungen ohne Kurve. " +
            "Hast du ein Backup von davor, öffne es und wähle „Zusammenführen“, dann bekommst du sie zurück." +
            keptBackup?.let { " Enthält dein letztes automatisches Backup sie noch, hebt die App es im Backup-Ordner auf: Der Name beginnt dann mit „$it“." }.orEmpty()
    override val partlyReadTitle = "Daten einer neueren App-Version"
    override fun partlyReadText(data: List<StoredData>) =
        "Diese App-Version konnte nur einen Teil dieser Dateien lesen: " + names(data) + ".\n\nDer Rest wurde weggelassen. " +
            "Die ursprünglichen Dateien wurden im App-Speicher aufbewahrt (Endung .damaged)."
    override val partlyReadSafety = "Sicherheitsgrenzen können fehlen. Bitte in den Einstellungen prüfen."
    override val damagedFilesSafety = "Die Sicherheitsgrenzen wurden zurückgesetzt und sind jetzt aus. Bitte in den Einstellungen prüfen."
    private fun names(data: List<StoredData>) = data.joinToString(", ") {
        when (it) {
            StoredData.History -> "Verlauf"
            StoredData.Settings -> "Einstellungen"
            StoredData.Workflows -> "Abläufe"
            StoredData.Usage -> "Nutzungsstatistik"
        }
    }
    override val unreadableTitle = "Daten nicht lesbar"
    override fun unreadableText(data: List<StoredData>) =
        "Die App konnte diese Dateien nicht öffnen: " + names(data) + ".\n\nEs wurde nichts gelöscht. Die App läuft vorerst " +
            "ohne diese Daten und speichert keine Änderungen daran, damit die Dateien bleiben, wie sie sind. Bitte die App " +
            "ganz beenden und neu starten."
    override val unreadableSafety = "Deine Sicherheitsgrenzen sind bis dahin aus."
    override val notSavedTitle = "Änderungen nicht gespeichert"
    override fun notSavedText(data: List<StoredData>) =
        "Die letzten Änderungen ließen sich nicht speichern: " + names(data) + ". Vielleicht ist der Speicher voll, oder " +
            "ein anderes Programm benutzt die Datei.\n\nDie App versucht es weiter. Bitte bis dahin offen lassen, sonst " +
            "gehen diese Änderungen verloren."
    override val steamAnimation = "Dampf-Animation"
    override val steamAnimationHint = "Aufsteigender Dampf auf der Startseite und über der Fernbedienung"
    override fun sequencerA11y(steps: String) = "Ablauf als Spuren. Mit Screenreader lässt er sich in der Liste leichter bearbeiten. Schritte: $steps"
    override val redo = "Wiederholen"
    override val deviceWidgetsTitle = "Widgets dieses Geräts"
    override val deviceWidgetsHint = "Welche Favoriten jedes Widget zeigt; Häkchen weg lässt einen aus (er bleibt Favorit)."
    override val widgetKindControl = "Steuer-Widget"
    override val widgetKindFavorites = "Favoriten-Widget"
    override val widgetFollowsActive = "folgt dem aktiven Gerät"
    override val functionColorsTitle = "Funktionsfarben"
    override fun screenOnLabel(mode: sunny.app.sb.vapo.settings.ScreenOnMode) = when (mode) {
        sunny.app.sb.vapo.settings.ScreenOnMode.Off -> "Aus"
        sunny.app.sb.vapo.settings.ScreenOnMode.Connected -> "Solange verbunden"
        sunny.app.sb.vapo.settings.ScreenOnMode.Active -> "Bei Aktivität"
    }
    override val screenOnActiveHint = "Bei Aktivität: beim Heizen, Pumpen oder während eines Ablaufs."
    override val groupExpand = "Aufklappen"
    override val groupCollapse = "Zuklappen"
    override val stateOpen = "aufgeklappt"
    override val stateFolded = "zugeklappt"
    @Suppress("CyclomaticComplexMethod") // one flat branch per symbol
    override fun badgeIconName(icon: BadgeIcon) = when (icon) {
        BadgeIcon.Auto -> badgeDefaultColor
        BadgeIcon.Desktop -> "Tischgerät"
        BadgeIcon.Portable -> "Tragbares Gerät"
        BadgeIcon.Letters -> "Buchstaben"
        BadgeIcon.Hemp -> "Hanfblatt"
        BadgeIcon.Peace -> "Peace-Zeichen"
        BadgeIcon.Flame -> "Flamme"
        BadgeIcon.Leaf -> "Blatt"
        BadgeIcon.Cloud -> "Wolke"
        BadgeIcon.Balloon -> "Ballon"
        BadgeIcon.Drop -> "Tropfen"
        BadgeIcon.Star -> "Stern"
        BadgeIcon.Moon -> "Mond"
        BadgeIcon.Sun -> "Sonne"
        BadgeIcon.Heart -> "Herz"
        BadgeIcon.Bolt -> "Blitz"
        BadgeIcon.Mountain -> "Berg"
        BadgeIcon.Snowflake -> "Schneeflocke"
        BadgeIcon.Music -> "Musiknote"
        BadgeIcon.Diamond -> "Diamant"
        BadgeIcon.Clover -> "Kleeblatt"
    }
    @Suppress("CyclomaticComplexMethod") // one flat branch per color
    override fun colorName(hex: String) = when (hex.uppercase()) {
        "#C2410C" -> "Orange"
        "#B91C1C" -> "Rot"
        "#7C3AED" -> "Violett"
        "#2563EB" -> "Blau"
        "#0F766E" -> "Petrol"
        "#15803D" -> "Grün"
        "#A16207" -> "Ocker"
        "#475569" -> "Schiefergrau"
        "#1E1916" -> "Dunkelbraun"
        "#000000" -> "Schwarz"
        "#263238" -> "Anthrazit"
        "#1A237E" -> "Marineblau"
        "#1B5E20" -> "Dunkelgrün"
        "#4A148C" -> "Dunkelviolett"
        "#B71C1C" -> "Dunkelrot"
        "#F5F0EB" -> "Creme"
        else -> hex
    }
    override val moreSaturation = "Kräftigere Farbe"
    override val lessSaturation = "Blassere Farbe"
    override fun chartSummary(strongest: List<String>) = "Am meisten geheizt: " + strongest.joinToString("; ")
    override val pumpRunning = "Pumpe läuft"
    override val groupNoCurves = "Ohne gespeicherte Kurven, nicht vergleichbar"
    override val widgetLayoutTitle = "Aufbau"
    override val widgetShowFavorites = "Favoriten im Steuer-Widget"
    override val widgetShowFavoritesHint = "Aus: Die Bedienung füllt das Widget"
    override val widgetSpacing = "Abstände"
    override val spacingCompact = "Kompakt"
    override val spacingNormal = "Normal"
    override val spacingAiry = "Luftig"
    override val widgetColorByFunction = "Buttons nach Funktion färben"
    override val widgetColorByFunctionHint = "Heizung, Pumpe, Temperatur, Verbinden und Favoriten bekommen eigene Farben; Farbe antippen zum Ändern"
    override val fnTemperature = "Temperatur −/+"
    override val fnHeater = "Heizung"
    override val fnPump = "Pumpe"
    override val fnConnect = "Verbinden"
    override val fnFavorites = "Favoriten"
    override val resetColors = "Standardfarben"
    override val favoritesTitle = "Favoriten"
    override val howItWorks = "So geht's"
    override val sectionControl = "Steuerseite"
    override val sectionRecording = "Aufnahme"
    override val sectionAppearance = "Darstellung"
    override val sectionShortcuts = "Kurzbefehle"
    override val resetCounter = "Zähler zurücksetzen"
    override val settingsLabel = "Einstellungen"
    override val clearText = "Leeren"
    override val previous = "Zurück"
    override val next = "Weiter"
    override val openRemote = "Fernbedienung öffnen"
    override val editorList = "Liste"
    override val editorLanes = "Spuren"
    override val sequencerHint = "Block antippen zum Bearbeiten · Block lange drücken und ziehen verschiebt ihn · Temperatur antippen stellt sie direkt dort ein · Ende eines Blocks ziehen ändert die Dauer · Temperatur-Spur über einem Pump- oder Ballonblock antippen setzt dort einen Temperaturwechsel während des Pumpens · zwei Finger zoomen"
    override fun remotePosition(step: Int, steps: Int, planPos: Int, planSize: Int) =
        "Schritt $step/$steps" + if (planSize != steps) " · insgesamt $planPos/$planSize" else ""
    override val remoteHeatingUp = "heizt auf …"
    override val remoteNext = "Danach"
    override val remoteOnStart = "Fernbedienung beim Ablaufstart"
    override val remoteOnStartHint = "Öffnet ein großes Bedienfeld (Schritt, Zeit, Pause, Abbruch); das Vergrößern-Symbol im Banner öffnet es jederzeit."
    override val ringStart = "Ablauf-Start im Ring"
    override val dialToggles = "Schalter am Ring"
    override val dialTogglesHint = "Heizung und Pumpe als runde Knöpfe links und rechts der Lücke im Ring, statt der großen Schalter weiter unten"
    override val ringStartHint = "Der zuletzt genutzte Ablauf startet aus der Lücke unten im Ring; während des Laufs dort Weiter / Pause und die Schritte als Ring"
    override fun ringInfo(favorite: Boolean, runs: Int, lastRun: String?) =
        listOfNotNull(
            "Favorit".takeIf { favorite },
            (if (runs == 1) "1 Start" else "$runs Starts").takeIf { runs > 0 },
            lastRun,
        ).joinToString(" · ")
    override fun lastRun(daysAgo: Int, time: String, date: String) = when (daysAgo) {
        0 -> "zuletzt heute $time"
        1 -> "zuletzt gestern $time"
        else -> "zuletzt am $date"
    }
    override fun ringStepLine(step: Int, steps: Int, name: String, next: String?) =
        "Schritt $step von $steps · $name" + (next?.let { " · danach $it" }.orEmpty())
    override val remoteShort = "Fernbedienung"
    override val lockedDuringRun = "gesperrt, solange der Ablauf läuft"
    override val lockedNotice = "Gesperrt, solange der Ablauf läuft"
    override val unlockedNotice = "Entsperrt für diesen Lauf"
    override val unlock = "Entsperren"
    override val lockAgain = "Sperren"
    override val tabBalloon = "Ballon"
    override val tabHose = "Schlauch"
    override val dialHeaterOff = "Heizung aus"
    override val dialHeating = "heizt …"
    override val dialCooling = "kühlt ab …"
    override val dialReady = "bereit"
    override val heaterName = "Heizung"
    override val pumpName = "Pumpe"
    override val galleryTitle = "Bausteine"
    override val galleryOpen = "Bausteine (Debug)"
    override val galleryHeating = "Heizt"
    override val galleryReady = "Bereit"
    override val galleryBoth = "Beides"
    override val galleryMix = "Heizung und Pumpe"
    override val galleryTarget = "Zieltemperatur"
    override val galleryLists = "Chips und Listen"
    override val sending = "sendet …"
    override fun increaseBy(amount: String) = "$amount mehr"
    override fun decreaseBy(amount: String) = "$amount weniger"
    override val sortAscendingState = "aufsteigend"
    override val sortDescendingState = "absteigend"
    override val dialTapOn = "Tippen zum Heizen"
    override val dialTapOff = "Tippen zum Ausschalten"
    override val pumpBurst = "Pumpstoß"
    override val pumpBurstLength = "Länge des Pumpstoßes"
    override fun hoseHits(n: Int) = if (n == 1) "1 Zug" else "$n Züge"
    override val hoseHit = "Zug"
    override fun hoseHitLeft(sec: Int) = "$sec s"
    override fun hoseStairsLine(step: Int, unit: String, every: Int, max: String) = "Treppe: +$step $unit " + (if (every == 1) "je Zug" else "alle $every Züge") + ", bis $max"
    override fun hoseIdleIn(time: String) = "Heizung aus ohne Zug in $time"
    override val hoseHitLength = "Länge eines Zugs"
    override val hoseStairs = "Temperatur-Treppe"
    override val hoseStairsHint = "Erhöht das Ziel nach Zügen, bis zu einer Obergrenze."
    override val hoseStairStep = "Schritt"
    override val hoseStairEvery = "Nach jedem … Zug"
    override val hoseStairMax = "Bis"
    override val hoseCelsiusNote = "Schritt und Grenze werden in °C eingestellt."
    override val hoseIdleOff = "Heizung aus bei Leerlauf"
    override val hoseIdleOffHint = "Schaltet die Heizung nach einer Weile ohne Zug aus."
    override val hoseIdleMinutes = "Nach"
    override val statHits = "Züge"
    override fun startOnWhich(workflow: String) = "„$workflow“ auf welchem Gerät starten?"
    override val startOnWhichHint = "Die App verbindet das Gerät und startet den Ablauf sofort."
    override val startNeedsApp = "Nicht gestartet. Tippe hier, um in der App weiterzumachen."
    override val widgetNoDevice = "Kein Gerät gewählt"
    override val widgetOffline = "Offline"
    override val widgetChooseButton = "Gerät wählen"
    override val widgetHeat = "Heizen"
    override val widgetChooseTitle = "Gerät für dieses Widget"
    override val widgetChooseHint = "Tippe auf ein Gerät: Das Widget verbindet es und bleibt an dieses Gerät gebunden (Schloss-Symbol). Das Schloss im Widget löst die Bindung wieder."
    override val widgetNoKnownDevice = "Noch kein Gerät gemerkt – verbinde es einmal in der App."
    override val widgetOpenApp = "App öffnen"
    override val colorsDistinct = "Bunt"
    override val colorsSingle = "Eine Farbe"
    override val colorsGrouped = "Nach Gruppe"
    override val chooseColor = "Farbe wählen"
    override val groupDays = "Tage"
    override val groupWeeks = "Wochen"
    override val groupMonths = "Monate"
    override fun compareSelected(n: Int) = "Vergleichen ($n)"
    override fun compareLimit(max: Int) = "Höchstens $max Sitzungen lassen sich auf einmal vergleichen."
    override val compareTitle = "Vergleich"
    override val compareDisplay = "Darstellung"
    override val compareAlignLabel = "Ausrichtung"
    override val compareCurves = "Kurven"
    override val compareColorsLabel = "Farben"
    override val highlighted = "Hervorgehoben"
    override val compareLoading = "Lade Sitzungen …"
    override val compareNone = "Keine dieser Sitzungen hat noch ihre Kurve."
    override val alignHeater = "Ab Heizung an"
    override val alignStart = "Ab Sitzungsbeginn"
    override val alignWorkflow = "Ab erstem Ablauf"
    override val compareHint = "Tippe unten auf Sitzungen, um sie hervorzuheben. Ältere Sitzungen sind blasser; das Ziel ist gestrichelt, Pumpphasen sind die Spuren unten. Im Graphen: zwei Finger zoomen, seitlich wischen verschiebt, Doppeltipp zeigt alles."
    override val clearHighlight = "Hervorhebung aufheben"
    override val periodWeek = "Woche"
    override val periodMonth = "Monat"
    override val periodYear = "Jahr"
    override val periodAll = "Gesamt"
    override val statsNoData = "Keine Sitzungen in diesem Zeitraum."
    override val statsHeatingOverTime = "Heizzeit im Verlauf"
    override fun statsPeak(day: String, duration: String) = "Am meisten am $day · $duration"
    override val heatHoursInCells = "Die Zahlen sind Stunden Heizzeit."
    override val heatmaps = "Heatmaps"
    override val heatCalendar = "Kalender"
    override val heatYearMonth = "Jahr × Monat"
    override val heatDayHour = "Tag × Stunde"
    override val heatWeekdayHour = "Wochentag × Stunde"
    override val legendLess = "weniger"
    override val legendMore = "mehr"
    override val kpiSessions = "Sitzungen"
    override val kpiHeating = "Heizzeit"
    override val kpiMeanSession = "⌀ Sitzung"
    override val kpiPump = "Pumpzeit"
    override val kpiFavoriteTemp = "Lieblingstemp."
    override val kpiMeanTemp = "⌀ Temperatur"
    override fun vsBefore(percent: Int, running: Boolean) =
        (if (percent >= 0) "+" else "−") + "${kotlin.math.abs(percent)} % ggü. " + if (running) "gleichen Tagen davor" else "davor"
    override fun dayMonth(day: Int, month: String) = "$day. $month"
    override fun weekLabel(week: Int, from: String, to: String) = "KW $week · $from – $to"
    override val today = "Heute"
    override val yesterday = "Gestern"
    override val earlierThisWeek = "Diese Woche"
    override val earlierThisMonth = "Diesen Monat"
    override val searchWorkflow = "Ablauf oder Notiz suchen"
    override val sortNewest = "Datum"
    override val sortHeating = "Heizzeit"
    override val sortTemperature = "Temperatur"
    override fun showMore(n: Int) = "Mehr anzeigen ($n)"
    override val sessionsNoMatch = "Kein Eintrag für diesen Filter."
    override val noCurveShort = "ohne Kurve"
    override fun curveOfFirstPart(length: String) = "Die Kurve reicht nur über die ersten $length dieser Sitzung."
    override val curveGone = "Die Temperaturkurve dieser Sitzung ist nicht mehr gespeichert – nur ihre Kennzahlen."
    override val storageSection = "Speicher"
    override fun keepCurves(n: Int) = "Kurven der letzten $n Sitzungen behalten"
    override val keepCurvesHint = "Die Kennzahlen aller Sitzungen bleiben für die Statistik erhalten; nur ältere Kurven werden gelöscht."
    override val curveLimitLost = "Deine eigene Grenze war in der Einstellungsdatei oder im Backup nicht lesbar. Alle Kurven bleiben, bis du sie hier neu einstellst."
    override fun deleteCurvesTitle(count: Int) = if (count == 1) "1 ältere Kurve löschen?" else "$count ältere Kurven löschen?"
    override fun deleteCurvesText(keep: Int) =
        "Nur die letzten $keep Sitzungen behalten Kurve und Protokoll, die älteren werden endgültig gelöscht. Alle Kennzahlen bleiben."
    override val curveUnreadable = "Die Kurve dieser Sitzung konnte nicht gelesen werden."
    override fun sessionsUnreadable(count: Int) = if (count == 1) "1 Sitzung konnte nicht gelesen werden." else "$count Sitzungen konnten nicht gelesen werden."
    override val tryAgain = "Erneut versuchen"
    override fun sessionDeleted(start: String) = "Sitzung vom $start gelöscht"
    override val deleteSessionTitle = "Endgültig löschen?"
    override val deleteSessionNoUndo = "Die Kurve dieser Sitzung lässt sich gerade nicht lesen, das Löschen könnte also nicht rückgängig gemacht werden."
    override val runLogSetting = "Ablauf-Protokoll aufzeichnen"
    override val runLogSettingHint = "Speichert zu jeder Sitzung, was die App gesendet und was das Gerät gemeldet hat (Ablauf-Schritte, Temperatur-Wechsel, Pausen, Fehler). Bleibt in deinem Verlauf und seinen Backups; zu sehen in den Sitzungsdetails und unter Verlauf › Protokoll."
    override fun runLogTitle(entries: Int) = "Ablauf-Protokoll (${counted(entries, "Eintrag", "Einträge")})"
    override val runLogEmpty = "Keine Einträge: Das Ablauf-Protokoll war während dieser Sitzung ausgeschaltet."
    @Suppress("CyclomaticComplexMethod") // one flat branch per event kind
    override fun event(e: SessionEvent, unit: TempUnit, step: String?): String {
        val t = e.celsius?.let { degrees(it, unit) } ?: "?"
        val r = e.reported?.let { degrees(it, unit) } ?: "?"
        val onOff = if (e.number == 1L) "an" else "aus"
        return when (e.kind) {
            EventKind.RunStart -> "Ablauf \u201e${e.text}\u201c startet (${stepCount((e.number ?: 0).toInt())})"
            EventKind.RunFinished -> "Ablauf fertig"
            EventKind.RunCancelled -> "Ablauf gestoppt"
            EventKind.RunFailed -> "Ablauf fehlgeschlagen: ${failure(e.runFailure, unit)}"
            EventKind.StepStart -> "Schritt ${(e.number ?: 0) + 1}" + (step?.let { ": $it" }.orEmpty())
            EventKind.TargetSent ->
                if (e.number != null) "Wechsel bei ${e.number} s: $t gesendet (${secondsMs(e.ms ?: 0)} nach Schrittbeginn)"
                else "Ziel $t gesendet"
            EventKind.TargetConfirmed ->
                if ((e.number ?: 1) <= 1) "Gerät bestätigt $t (nach ${secondsMs(e.ms ?: 0)})"
                else "Gerät bestätigt $t nach Versuch ${e.number}"
            EventKind.TargetMismatch -> "Gerät meldet noch $r statt $t (Versuch ${e.number})"
            EventKind.TargetRetry -> "Sende $t erneut (Versuch ${e.number})"
            EventKind.TargetGaveUp -> "Aufgegeben: Gerät blieb bei $r, $t kam nicht an"
            EventKind.TargetOverridden -> "Ziel wurde anderswo auf $r geändert, $t wird nicht erneut gesendet"
            EventKind.TargetStillSet -> "Nachkontrolle: Gerät steht weiter auf $t (${secondsMs(e.ms ?: 0)} nach dem Senden)"
            EventKind.TargetReverted -> "Nachkontrolle: Gerät steht wieder auf $r, $t wurde verworfen"
            EventKind.Pause -> "Pausiert"
            EventKind.Resume -> "Fortgesetzt"
            EventKind.TapContinue -> "\u201eWeiter\u201c getippt"
            EventKind.TickGap -> "Countdown verspätet: ${secondsMs(e.ms ?: 0)} ohne Tick (Handy schlief oder war beschäftigt)"
            EventKind.ManualTarget -> "Von Hand: Ziel $t" + when (e.text) {
                "hose" -> " (Schlauch-Treppe)"
                "preset" -> " (vor dem Verbinden gewählt)"
                else -> ""
            }
            EventKind.ManualHeater -> "Von Hand: Heizung $onOff"
            EventKind.ManualPump -> "Von Hand: Pumpe $onOff" + if (e.text == "burst") " (Stoß)" else ""
            EventKind.DeviceTarget -> "Gerät: Ziel $t"
            EventKind.DeviceHeater -> "Gerät: Heizung $onOff"
            EventKind.DevicePump -> "Gerät: Pumpe $onOff"
            EventKind.BleWrite -> "Bluetooth → ${e.text}"
            EventKind.Connected -> "Verbunden"
            EventKind.Disconnected -> "Verbindung getrennt"
            EventKind.Error ->
                when (e.text) {
                    "safety-off" -> "Sicherheit: Heizung aus nach ${e.number} min ohne Bedienung"
                    OwedOff.LATE_HEATER_OFF -> "Heizung nach dem Wiederverbinden ausgeschaltet (das Ausschalten kam vorher nicht an)"
                    OwedOff.LATE_PUMP_OFF -> "Pumpe nach dem Wiederverbinden ausgeschaltet (das Ausschalten kam vorher nicht an)"
                    WorkflowRunner.LOG_HEATER_STILL_OFF -> "Gerät: Heizung noch aus (Versuch ${e.number})"
                    LimitRefusal.LOG_MODE -> "Sicherheitsgrenze $t: ${boostName(e.number)} abgelehnt, er würde auf mindestens $r heizen"
                    LimitRefusal.LOG_OFFSET -> "Sicherheitsgrenze $t: Aufschlag abgelehnt, ${boostName(e.number)} würde auf mindestens $r heizen"
                    LimitRefusal.LOG_LEFT -> "Sicherheitsgrenze $t: ${boostName(e.number)} beendet, er würde auf mindestens $r heizen"
                    else -> "Fehler: ${e.text}"
                }
        }
    }
    override val keepScreenOnToggle = "Bildschirm anlassen"
    override val waitReminder = "Erinnerungston beim Warten auf „Weiter“"
    override val waitReminderHint = "Ein kurzer Piepton mit Vibration, wiederholt bis „Weiter“ getippt wird – z. B. wenn der Ballon vergessen wurde. Folgt dem Tonmodus des Handys."
    override fun waitReminderInterval(text: String) = "Wiederholen alle $text"
    override val tryIt = "Ausprobieren"
    override val waitReminderWatch = "Auch auf der Uhr"
    override val waitReminderEditorHint = "Gilt für alle Abläufe. Intervall und Uhr: Einstellungen → Erinnerungen und Wartung."
    override val waitReminderWatchHint = "Schickt jede Erinnerung zusätzlich als kurze Benachrichtigung, die Uhr-Apps wie Mi Fitness weitergeben (die Uhr vibriert)."
    override val recordLongPauseAsTap = "Lange Pausen als „Warten auf Tippen“"
    override val recordLongPauseAsTapHint = "Beim Aufzeichnen wird eine lange Pause (ohne Pumpe, gleiche Temperatur) zu einem Schritt, der auf „Weiter“ wartet, statt die genaue Zeit zu übernehmen."
    override val recordLongPauseFrom = "Als lange Pause gilt ab"
    override fun balloonStep(name: String, time: String) = "Ballon füllen: $name ($time)"
    override val chipBalloon = "Ballon"
    override val balloons = "Ballons"
    override val balloonNoLimit = "Kein Limit"
    override val balloonManage = "Ballons …"
    override val balloonMeasureNew = "+ Neuen Ballon messen"
    override val balloonMeasureAgain = "+ Messung"
    override val balloonMeasuring = "Messung läuft – die Pumpe ist an"
    override val balloonMeasureStands = "Die Pumpe ist aus – die Zeit steht"
    override val balloonFull = "Voll"
    override val balloonHowTo = "Leeren Ballon aufstecken, Messung starten und „Voll“ tippen, sobald der Ballon voll ist. Weitere Messungen kannst du jederzeit ergänzen, sie werden gemittelt."
    override fun balloonSummary(avg: String, n: Int) = "⌀ $avg aus " + if (n == 1) "1 Messung" else "$n Messungen"
    override val balloonStopPoint = "Stopp-Punkt (Sicherheitspuffer)"
    override fun balloonStopsAfter(time: String) = "Die Pumpe stoppt nach $time (Anteil der mittleren Füllzeit)"
    override val balloonName = "Name des Ballons"
    override fun balloonDefaultName(n: Int) = "Ballon $n"
    override fun balloonDeleteQuestion(name: String) = "„$name“ löschen? Abläufe damit behalten ihre letzte Zeit."
    override val balloonNeedsConnection = "Zum Messen mit dem Volcano verbinden."
    override val balloonMissing = "Ballon hier nicht vorhanden – der Schritt nutzt die gespeicherte Zeit."
    override val balloonMeasurements = "Messungen"
    override val balloonLimitHint = "Mit gewähltem Ballon stoppt die Pumpe von selbst, wenn er voll ist."
    override val importFile = "Aus Datei importieren"
    override val importClipboard = "Aus Zwischenablage einfügen"
    override val importQr = "QR-Code scannen"
    override val exportAllFile = "Alle als Datei speichern"
    override val shareAll = "Alle teilen"
    override val importTitle = "Abläufe importieren"
    override fun importButton(n: Int) = if (n == 1) "1 importieren" else "$n importieren"
    override val shareWorkflow = "Teilen"
    override val copyAsText = "Als Text kopieren"
    override val showQr = "QR-Code zeigen"
    override val saveAsFile = "Als Datei speichern"
    override val qrTooBig = "Dieser Ablauf ist zu lang für einen QR-Code. Teile ihn stattdessen als Datei."
    override val qrHint = "In Vapo Control auf einem anderen Handy scannen: Abläufe → Menü ⋮ → QR-Code scannen."
    override fun repeatStep(steps: Int, times: Int) = (if (steps == 1) "Den Schritt davor" else "Die $steps Schritte davor") + " noch $times× wiederholen"
    override val unknownStep = "Unbekannter Schritt (neuere App-Version)"
    override val unknownStepHint = "Diese App-Version kennt diesen Schritt nicht. Der Ablauf startet erst, wenn du die App aktualisierst oder den Schritt löschst."
    override fun waitTapStep(text: String) = "Warten auf „Weiter“" + if (text.isBlank()) "" else ": $text"
    override val chipRepeat = "Wiederholen"
    override val chipWaitTap = "Warten auf Tippen"
    override val repeatStepsLabel = "Schritte davor"
    override val repeatTimesLabel = "Noch so oft"
    override val waitTapTextLabel = "Hinweis (optional)"
    override val defaultWaitTapText = "Ballon wechseln"
    override val pause = "Pause"
    override val resume = "Fortsetzen"
    override val continueLabel = "Weiter"
    override val pausedLabel = "Pausiert (Pumpe aus)"
    override val waitingForTap = "Wartet auf „Weiter“"
    override val startKeepHeater = "Start · Heizung bleibt an"
    override val startHeaterOff = "Start · Heizung danach aus"
    override val defaultSuffix = " (Standard)"
    override val startHeaterLater = "Start · Heizung später aus…"
    override fun startWithBalloons(n: Int) = "Start mit $n Ballons"
    override val changeBalloonHint = "Ballon wechseln, dann „Weiter“ tippen"
    override fun balloonOf(number: Int, total: Int) = "Ballon $number von $total"
    override val heaterOffDelayTitle = "Heizung später ausschalten"
    override fun heaterOffDelayText(minutes: Int) = "Nach dem Ablauf noch $minutes min heizen, dann die Heizung ausschalten."
    override val waitUntilReached = "Warten, bis erreicht"
    override val addStep = "Schritt hinzufügen"
    override val chipTemperature = "Temperatur"
    override val chipPump = "Pumpen"
    override val chipWait = "Warten"
    override val chipHeater = "Heizung"
    override val chipBoost = "Boost"
    override val chipNotify = "Hinweis"
    override val defaultNotifyText = "Hinweis"
    override val text = "Text"

    override fun heatTo(t: String) = "Auf $t aufheizen"
    override fun setTo(t: String) = "Auf $t stellen"
    override val heaterOnStep = "Heizung an"
    override val heaterOffStep = "Heizung aus"
    override fun waitSeconds(n: Int) = "$n s warten"
    override fun pumpSeconds(n: Int) = "$n s pumpen"
    override fun pumpDuring(atSec: Int, temp: String) = "nach $atSec s → $temp"
    override val addDuringTarget = "Temperatur beim Pumpen"
    override val duringTitle = "Während des Pumpens"
    override val duringHint = "Stellt die Zieltemperatur um, während die Pumpe noch läuft – so heizt das Gerät schon für den nächsten Ballon."
    override val duringAt = "Nach"
    override val duringTemp = "Neues Ziel"
    override val recordStopOnHeaterOff = "Aufnahme beenden, wenn die Heizung ausgeht"
    override val recordStopOnHeaterOffHint = "Öffnet den aufgenommenen Ablauf sofort"
    override val normalModeStep = "Normal-Modus"
    override fun notifyStep(text: String) = "Hinweis: $text"

    override val exampleBalloonStairs = "Ballon-Treppe"
    override val exampleThreeBalloons = "Fertig – drei Ballons"
    override val exampleVentyBoost = "Venty mit Boost"
    override val exampleReady = "Bereit"

    override val design = "Design"
    override val appearance = "Darstellung"
    override val modeSystem = "System"
    override val modeLight = "Hell"
    override val modeDark = "Dunkel"
    override val pureBlack = "Reines Schwarz (AMOLED)"
    override val pureBlackHint = "Nur im Dunkelmodus"
    override val highContrast = "Hoher Kontrast"
    override val highContrastFixed = "Nur mit den Farben der App: Bei Material You bestimmt das System den Kontrast."
    override val materialYouHint = "Farben aus dem Hintergrundbild, ersetzt die eigenen Farben"
    override val notAvailable = "Auf diesem Gerät nicht verfügbar"
    override val palettes = "Farbpaletten"
    override fun presetName(id: String) = when (id) {
        "ember" -> "Glut"
        "volcano" -> "Vulkan"
        "ocean" -> "Ozean"
        "forest" -> "Wald"
        "lavender" -> "Lavendel"
        "graphite" -> "Graphit"
        "sunset" -> "Abendrot"
        "mint" -> "Minze"
        "rose" -> "Rose"
        "amber" -> "Bernstein"
        "midnight" -> "Mitternacht"
        "sand" -> "Sand"
        else -> id
    }
    override val ownColors = "Eigene Farben"
    override val roleAccent = "Akzent"
    override val roleSelection = "Auswahl"
    override val roleExtra = "Zusatzfarbe"
    override val hue = "Farbton"
    override val saturation = "Sättigung"
    override val shapeAndFont = "Form & Schrift"
    override fun corners(dp: Int) = "Ecken: $dp dp"
    override fun fontSize(percent: Int) = "Schriftgröße: $percent %"
    override val operation = "Bedienung"
    override val quickTemps = "Schnellwahl-Temperaturen"
    override val keepScreenOn = "Bildschirm anlassen"
    override val language = "Sprache"
    override val tempUnit = "Temperatureinheit"
    override val unitLikeDevice = "Wie Gerät"
    override val languageSystem = "System"
    override val preview = "Vorschau"
    override val previewHeat = "Heizung"
    override val previewTonal = "Tonal"
    override val previewOutlined = "Rahmen"
    override val previewReady = "bereit"
    override val previewPump = "Pumpe läuft"
    override val resetDesign = "Design zurücksetzen"

    override val copyLog = "Kopieren"
    override val clearLog = "Leeren"
    override val hidePolls = "Polls ausblenden"
    override val onlyChanges = "Nur Änderungen"
    override fun logSummary(visible: Int, total: Int) = "$visible von ${counted(total, "Eintrag", "Einträgen")} · → senden · ← lesen · ⇠ Notification"

    override val usageTitle = "Nutzung"
    override val usageOpen = "Nutzungsstatistik"
    override val usageSetting = "App-Nutzung zählen"
    override val usageSettingHint = "Zählt, welche Seiten, Knöpfe und Einstellungen du nutzt, um die App später zu verbessern. Nur Zähler, keine Uhrzeiten, keine Geräte- oder Ablaufnamen. Sie verlassen die App nur, wenn du sie kopierst, oder mit einem Backup; darin steht auch, was vor dem Ausschalten gezählt wurde."
    override val usageHint = "Die Namen sind technische Schlüssel: screen.* = Seiten, target.dial / target.bar = per Drehrad bzw. Balken gesetzt, *.widget / *.notification = von außerhalb der App. Ein schneller Abbruch ist ein Besuch unter 2 s."
    override fun usageSince(date: String, version: String) = "Gezählt seit $date" + if (version.isNotEmpty()) " (Version $version)" else ""
    override val usageEmpty = "Noch nichts gezählt."
    override val usageOff = "Die Zählung ist ausgeschaltet, deshalb gibt es noch nichts zu sehen. Oben kannst du sie einschalten."
    override val usageScreens = "Seiten"
    override val usageActions = "Aktionen"
    override val usageSettings = "Einstellungen"
    override val usageQuickExits = "Abbrüche"
    override val usageSortCount = "Anzahl"
    override val usageSortTime = "Zeit"
    override val usageSortName = "Name"
    override fun usageScreenLine(opens: Int, time: String, quick: Int) = "${opens}× · $time" + if (quick > 0) " · $quick× sofort verlassen" else ""
    override fun usageCount(count: Int) = "${count}×"
    override fun usageSettingLine(changes: Int, value: String) = "${changes}× geändert · jetzt: $value"
    override fun usageQuickLine(quick: Int, opens: Int) = "$quick von $opens Besuchen"
    override val usageCopy = "Als JSON kopieren"
    override val usageReset = "Zurücksetzen"
    override val usageResetText = "Alle Zählungen vergessen und neu beginnen?"

    override fun sentencePreset(target: String) = "Ziel $target wird beim Verbinden gesetzt"
    override val sentencePump = "Pumpe läuft"
    override fun sentenceLeft(time: String) = "noch $time"
    override fun sentencePumpHeater(target: String, ready: Boolean) = if (ready) "hält $target" else "heizt auf $target"
    override fun sentencePumpCooling(target: String) = "kühlt ab auf $target"
    override val sentenceHeaterOff = "Heizung aus"
    override fun sentenceNow(temp: String) = "jetzt $temp"
    override fun sentenceReady(target: String) = "Bereit · $target"
    override fun sentenceCooling(target: String) = "Kühlt ab auf $target"
    override fun sentenceHeating(target: String) = "Heizt auf $target"
    override fun sentenceEta(time: String) = "noch ca. $time"
    override val dialPreset = "wird beim Verbinden gesetzt"
    override val dialPump = "Pumpe"
    override val dialHeatingUp = "heizt auf"
    override fun dialEta(time: String) = "ca. $time bis bereit"
    override val toggleReady = "an · bereit"
    override fun toggleLeft(time: String) = "an · noch $time"
    override val targetTemperature = "Zieltemperatur"
    override val heatMode = "Heizmodus"
    override val boostOffsets = "Boost-Aufschläge"
    override val steamOnControl = "Dampf auf der Steuerseite"
    override val steamOnControlHint = "Steigt, solange die Heizung an ist, beim Pumpen dichter"
    override val steamStrength = "Dampf-Stärke"
    override fun steamStrengthValue(percent: Int) = "$steamStrength ${withUnit(percent, "%")}"
    override val steamStrengthHint = "Wie deutlich der Dampf zu sehen ist, hell und dunkel"

    override val settingsTitle = "Einstellungen"
    override val settingsSearch = "Einstellungen durchsuchen"
    override val settingsNoResults = "Keine Einstellung gefunden"
    override val sectionMore = "Mehr"
    override fun cornersShort(dp: Int) = "Ecken $dp"
    override val pageWorkflowsRecording = "Abläufe und Aufnahme"
    override val pageWorkflowsRecordingSummary = "Liste, Fernbedienung, Aufnahme"
    override val pageReminders = "Erinnerungen und Wartung"
    override val pageRemindersSummary = "Weiter-Erinnerung, Wasserfilter, Siebe"
    override val pageSafety = "Sicherheit"
    override val pageSafetySummary = "Temperaturgrenze, lange Heizdauer"
    override val safetyIntro = "Optionale Grenzen, z. B. wenn Freunde die App ohne Einweisung nutzen. Alles bleibt aus, bis du es einschaltest."
    override val safetyMaxTarget = "Zieltemperatur begrenzen"
    override val safetyMaxTargetHint = "Gilt für Regler, Abläufe, Schlauchmodus und am Gerät selbst gestellte Ziele. Beim Venty zählt der Boost mit."
    override fun safetyLimitFor(device: String, temp: String) = "$device: höchstens $temp"
    override fun safetyDefaults(volcano: String, venty: String) = "Noch kein Gerät bekannt. Bis dahin gilt: Volcano $volcano, Venty $venty."
    override val safetyHeatWarn = "Warnen bei langem Heizen ohne Bedienung"
    override val safetyHeatWarnHint = "Eine Benachrichtigung, wenn die Heizung so lange läuft und niemand etwas ändert (Ziel, Heizung, Pumpe, Ablaufschritt)."
    override fun safetyWarnAfter(minutes: Int) = "Warnen nach ${withUnit(minutes, "min")}"
    override val safetyHeatOff = "Danach die Heizung ausschalten"
    override val safetyHeatOffHint = "Wenn niemand auf die Warnung reagiert. Ein laufender Ablauf endet dann."
    override fun safetyOffAfter(minutes: Int) = "Ausschalten ${withUnit(minutes, "min")} nach der Warnung"
    override fun safetyWarnTitle(minutes: Int) = "Heizt seit ${withUnit(minutes, "min")} ohne Bedienung"
    override val safetyWarnText = "Noch in Benutzung? Sonst die Heizung ausschalten."
    override fun safetyWarnTextOff(minutes: Int) = "Ohne Reaktion geht die Heizung in ${withUnit(minutes, "min")} aus."
    override val safetyHeaterOffTitle = "Heizung ausgeschaltet"
    override val safetyHeaterOffText = "Sie lief lange ohne Bedienung (Sicherheitsgrenze)."
    override val safetyHeaterOffAction = "Heizung aus"
    override val safetyKeepHeating = "Weiter heizen"
    override fun switchOffOpenTitle(part: SwitchPart) = when (part) {
        SwitchPart.Pump -> "Die Pumpe läuft vielleicht noch"
        SwitchPart.Heater -> "Die Heizung ist vielleicht noch an"
    }
    override val switchOffOpenText = "Das Gerät hat das Ausschalten nicht bestätigt. Bitte am Gerät prüfen; die App versucht es weiter, solange es verbunden ist."
    override fun switchedOffLate(part: SwitchPart) = when (part) {
        SwitchPart.Pump -> "Die Pumpe ist jetzt aus"
        SwitchPart.Heater -> "Die Heizung ist jetzt aus"
    }
    override val switchedOffLateText = "Das Ausschalten kam erst verspätet an."
    override val closeHeaterTitle = "Die Heizung ist noch an"
    override val closeHeaterText = "Nach dem Beenden kann die App die Heizung nicht mehr ausschalten. Sie bleibt dann an, bis sich das Gerät selbst abschaltet."
    override val closeHeaterOff = "Ausschalten und beenden"
    override val closeHeaterKeep = "An lassen und beenden"
    override val closeSwitchingOff = "Wird ausgeschaltet und getrennt …"
    override val closeSaving = "Wird gespeichert …"
    override val closeOpenText = "Das Gerät hat das Ausschalten nicht bestätigt. Bitte am Gerät prüfen. Mit „Neu verbinden“ bleibt die App offen und versucht es weiter."
    override val closeReconnect = "Neu verbinden"
    override val closeAnyway = "Trotzdem beenden"
    override val alreadyRunning = "Die App läuft schon. Bitte das offene Fenster benutzen."
    override val bluetoothUnavailable = "Die App kann auf diesem Computer gerade kein Bluetooth benutzen: Ihr Hilfsprogramm fehlt oder läuft nicht mehr. Unter Windows hilft meist ein Neustart der App."
    override val pageNotifications = "Benachrichtigung und Widgets"
    override val pageNotificationsSummary = "Bereit, Ablaufende, Widgets, Kachel, Sprache"
    override val pageNotificationsSummaryPc = "Bereit, Ablaufende, Verbindung verloren"
    override val notificationsHintPc = "Kurze Meldungen des Systems, auch wenn das Fenster im Hintergrund ist"
    override val notifyWorkflowHintsPc = "Solange du das Fenster benutzt, steht der Text stattdessen dort"
    override val waitReminderHintPc = "Ein kurzer Piepton, wiederholt bis „Weiter“ geklickt wird – z. B. wenn der Ballon vergessen wurde."
    override val aboutPrivacyPc = "Funktioniert ohne Internetzugriff. Deine Daten verlassen diesen PC nur, wenn du sie weitergibst: mit einem Backup, dem Abgleich oder einem exportierten Ablauf."
    override val waitReminderEditorHintPc = "Gilt für alle Abläufe. Intervall: Einstellungen → Erinnerungen und Wartung."
    override fun workflowEndedToo(name: String) = "Der Ablauf „$name“ ist beendet."
    override val pageBackup = "Sichern und Wiederherstellen"
    override val pageBackupSummary = "Abläufe, Verlauf, Einstellungen"
    override val pageUsageSummary = "Nur Zähler, helfen die App zu verbessern"
    override val pageAbout = "Über $APP_NAME"
    override val pageAboutSummary = "Version, Lizenzen, Hinweise"
    override val helpManual = "Hilfe / Handbuch"
    override val helpManualSummary = "Schritt-für-Schritt-Anleitung im Browser"
    override val manualFolder = "de"
    override val deviceSettingsWhere = "Geräte-Einstellungen (werden im Gerät gespeichert) öffnest du auf der Steuerseite über das Regler-Symbol."
    override val deviceStoredHint = "Diese Einstellungen werden im Gerät gespeichert."
    override val storedInApp = "In der App gespeichert"
    override val deviceDisplayUnit = "Anzeige am Gerät"
    override val quickTempAdd = "Hinzufügen"
    override fun quickTempRemove(temp: String) = "$temp entfernen"
    override val quickTempAddTitle = "Schnellwahl-Temperatur hinzufügen"
    override fun quickTempRange(min: Int, max: Int, unit: String) = "$min bis $max $unit"
    override val noKnownDevices = "Noch kein Gerät bekannt. Verbinde zuerst eins."
}

/**
 * The one clock rule for every time of day the app shows (inbox/vapo-app#50): 24 h ("21:12") or
 * 12 h ("9:12 PM"), in both languages alike. Android sets it from the phone's system setting when
 * the app starts and whenever it comes to the front; other platforms keep 24 h.
 */
object TimeFormat {
    /** true = "21:12", false = "9:12 PM". */
    var use24Hour: Boolean = true
}

/**
 * Date and time of [epochMs] in the local time zone: the short date of [language] and the time by
 * [TimeFormat] (e.g. "06.11.26, 19:05" or "11/6/26, 7:05 PM").
 */
expect fun formatDateTime(epochMs: Long, language: String): String

/** The local date alone, short and in the form of [language], e.g. "05.12.26". */
expect fun formatDate(epochMs: Long, language: String): String

/** The local time of day by [TimeFormat]: "21:12" / "9:12 PM", with [seconds] "21:12:04" / "9:12:04 PM". */
expect fun formatTimeOfDay(epochMs: Long, seconds: Boolean = false): String



/** Local weekday (1 = Monday … 7 = Sunday) and hour (0–23) of [epochMs]. */
expect fun weekdayAndHour(epochMs: Long): Pair<Int, Int>

/** Full weekday name (1 = Monday) in [language], e.g. "Freitag" / "Friday". */
expect fun weekdayLong(day: Int, language: String): String

/** Short weekday name (1 = Monday) in [language], e.g. "Mo" / "Mon". */
expect fun weekdayShort(day: Int, language: String): String

/** Compares names by the rules of [language] (e.g. "ä" next to "a" in German), case-insensitive. */
expect fun nameComparator(language: String): Comparator<String>

/** Name of the app (a brand name, the same in every language). */
const val APP_NAME = "Vapo Control"

/** [n] with the word for one ("1 entry") or for several ("0 entries", "2 entries"). */
private fun counted(n: Int, one: String, many: String): String = if (n == 1) "1 $one" else "$n $many"

/** The full [hour] (0–24) by the clock rule of the app: "21:00" / "9:00 PM". */
fun formatHour(hour: Int): String = formatTimeOfDay(NO_CLOCK_CHANGE_DAY + (hour % HOURS_PER_DAY) * HOUR_MS)

/** The full [hour] as short as possible, for an axis: "18" / "6 PM". */
fun formatHourShort(hour: Int): String =
    if (TimeFormat.use24Hour) "$hour"
    else "${(hour % NOON).takeIf { it != 0 } ?: NOON} ${if (hour % HOURS_PER_DAY < NOON) "AM" else "PM"}"

private const val HOUR_MS = 3_600_000L
private const val HOURS_PER_DAY = 24
private const val NOON = 12

/** Local midnight of a day on which no time zone changes its clocks. */
private val NO_CLOCK_CHANGE_DAY: Long get() = epochOfDate(2026, 1, 15)

/** "Sessions: 2 new, 1 deleted. Workflows: 1 changed." with the words of one language; [nothing] for an empty [result]. */
private fun syncSummary(
    result: SyncResult,
    sessions: String,
    workflows: String,
    balloons: String,
    added: String,
    changed: String,
    deleted: String,
    nothing: String,
): String {
    fun part(title: String, count: SyncCount): String? =
        listOf(count.added to added, count.changed to changed, count.deleted to deleted)
            .filter { it.first > 0 }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = "$title: ", postfix = ".") { (n, word) -> "$n $word" }
    return listOfNotNull(
        part(sessions, result.sessions), part(workflows, result.workflows), part(balloons, SyncCount(added = result.balloonsAdded)),
    ).ifEmpty { listOf(nothing) }.joinToString(" ")
}
