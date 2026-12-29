package sunny.app.sb.vapo.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.i18n.APP_NAME
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.TempUnitSetting
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.HistorySyncSettings
import sunny.app.sb.vapo.app.withSync
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.COLOR_PRESETS
import sunny.app.sb.vapo.settings.ScreenOnMode
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.settings.WorkflowListView
import sunny.app.sb.vapo.settings.screenOnMode
import sunny.app.sb.vapo.settings.withScreenOn
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.ui.tour.tourTarget
import sunny.app.sb.vapo.util.formatDurationReadable
import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.settings.WAIT_REMINDER_RANGE_SEC

/**
 * The pages of the app settings (inbox/vapo-app#38). [Main] is the page behind ⚙; the others open
 * from it. [screenKey] is the stable name of the page in the usage statistics (the older pages keep
 * their keys from before the redesign).
 */
enum class SettingsPage(val screenKey: String) {
    Main("screen.settings"),
    Design("screen.design"),
    Widgets("screen.widgets"),
    Usage("screen.usage"),
    Gallery("screen.gallery"),
    WorkflowsRecording("screen.settings.workflows"),
    Reminders("screen.settings.reminders"),
    Safety("screen.settings.safety"),
    Notifications("screen.settings.notifications"),
    Backup("screen.settings.backup"),
}

/**
 * Where the user is inside the settings: a stack of pages, empty = settings closed. Back pops one
 * page, so a sub page goes back to the settings page and not straight to the app.
 */
@Stable
class SettingsNav(initial: List<SettingsPage> = emptyList()) {
    /** The open pages, the shown one last. */
    var stack by mutableStateOf(initial)
        private set

    /** Any settings page is shown. */
    val isOpen: Boolean get() = stack.isNotEmpty()

    /** The shown page, null = settings closed. */
    val current: SettingsPage? get() = stack.lastOrNull()

    /** Shows [page] on top of the current one. */
    fun open(page: SettingsPage) {
        stack = stack + page
    }

    /** Goes back one page (from the settings page itself: closes the settings). */
    fun back() {
        stack = stack.dropLast(1)
    }

    /** Leaves the settings entirely (tab switch, a recording that opens the editor). */
    fun close() {
        stack = emptyList()
    }

    companion object {
        /** Keeps the open pages across rotation and process death. */
        val Saver = listSaver<SettingsNav, String>(
            save = { nav -> nav.stack.map { it.name } },
            restore = { names -> SettingsNav(names.mapNotNull { n -> SettingsPage.entries.firstOrNull { it.name == n } }) },
        )
    }
}

/**
 * What the settings pages can do outside themselves; null entries are not available on this
 * platform (or build) and their rows are left out.
 */
class SettingsActions(
    /** App version for the about dialog ("" = unknown). */
    val appVersion: String = "",
    /** Who installed the app, for the updates line of the about dialog; null = left out (#108). */
    val installSource: InstallSource? = null,
    /** Asks the system to add the quick settings tile (Android 13+). */
    val addTile: (() -> Unit)? = null,
    /** The notification can show the heating as a progress bar (Android 16+). */
    val heatProgress: Boolean = false,
    /** Plays the "waiting for continue" reminder once. */
    val tryReminder: (() -> Unit)? = null,
    /** Shows the warning notification of the safety limits once (#11). */
    val trySafetyWarning: (() -> Unit)? = null,
    /** Saves a full backup as a file. */
    val backup: (() -> Unit)? = null,
    /** Opens a backup file to restore it. */
    val restore: (() -> Unit)? = null,
    /** Automatic backup (#4): opens the folder picker; null = not available on this platform. */
    val chooseBackupFolder: (() -> Unit)? = null,
    /** Automatic backup (#4): writes it right away. */
    val backupNow: (() -> Unit)? = null,
    /** History sync with the other device (inbox/vapo-app#123); null = not available. */
    val historySync: HistorySyncActions? = null,
    /** Usage statistics are counted on this platform. */
    val usage: Boolean = false,
    /** Debug builds: the component gallery. */
    val gallery: Boolean = false,
    /** Starts the guided tour (#18); null = no tour on this platform. */
    val startTutorial: (() -> Unit)? = null,
)

/**
 * The settings page behind ⚙ (concept #14): a search field, then "Appearance", "Control page" and
 * "More" with the sub pages. Device settings (stored in the device) are not here: they open with
 * the slider icon on the control page, which the note at the end says.
 */
@Composable
fun AppSettingsScreen(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    nav: SettingsNav,
    actions: SettingsActions,
    dynamicAvailable: Boolean,
) {
    val s = strings
    val onPc = LocalOnPc.current
    var query by rememberSaveable { mutableStateOf("") }
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    SettingsColumn(s.settingsTitle, onBack = nav::back) {
        SearchField(query, { query = it }, Modifier.tourTarget(TutorialTargets.SETTINGS_SEARCH))
        if (query.isNotBlank()) {
            SearchResults(query, searchIndex(s, actions, onPc), onOpen = { page ->
                // A hit on this page: back to the page itself, where the entry is in view
                if (page != SettingsPage.Main)
                    nav.open(page)
                query = ""
            })
            return@SettingsColumn
        }

        SectionLabel(s.sectionAppearance, Modifier.padding(top = Spacing.xs))
        ListGroup {
            navRow(VapoIcons.Palette, s.design, designSummary(settings, s, dynamicAvailable)) { nav.open(SettingsPage.Design) }
            entry {
                // Language names in their own language, so they are always recognizable
                LabeledChoice(
                    s.language,
                    listOf(AppLanguage.System to s.languageSystem, AppLanguage.German to "Deutsch", AppLanguage.English to "English"),
                    settings.language,
                ) { l -> onUpdate { it.copy(language = l) } }
            }
            entry {
                LabeledChoice(
                    s.tempUnit,
                    listOf(TempUnitSetting.Celsius to "°C", TempUnitSetting.Fahrenheit to "°F", TempUnitSetting.Device to s.unitLikeDevice),
                    settings.tempUnit,
                ) { v -> onUpdate { it.copy(tempUnit = v) } }
            }
        }

        SectionLabel(s.sectionControl, Modifier.padding(top = Spacing.xs))
        ListGroup(Modifier.tourTarget(TutorialTargets.SETTINGS_CONTROL)) {
            entry {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(s.quickTemps)
                    QuickTempChips(settings, onUpdate)
                }
            }
            entry {
                Column(Modifier.weight(1f)) {
                    LabeledStepper(s.pumpBurstLength, settings.pumpBurstSec, { v -> onUpdate { it.copy(pumpBurstSec = v) } }, 1..15, "s")
                }
            }
            // A PC follows its own energy settings; it only stays awake while something runs
            if (!onPc) entry {
                LabeledChoice(
                    s.keepScreenOn,
                    ScreenOnMode.entries.map { it to s.screenOnLabel(it) },
                    settings.screenOnMode,
                    hint = s.screenOnActiveHint,
                ) { mode ->
                    onUpdate { it.withScreenOn(mode) }
                }
            }
            entry {
                Column(Modifier.weight(1f)) {
                    SwitchRow(s.ringStart, settings.ringStart, { v -> onUpdate { it.copy(ringStart = v) } }, s.ringStartHint)
                }
            }
            entry {
                Column(Modifier.weight(1f)) {
                    SwitchRow(s.dialToggles, settings.dialToggles, { v -> onUpdate { it.copy(dialToggles = v) } }, s.dialTogglesHint)
                }
            }
        }

        // No "Advanced": the AOSP rule asks for at least three entries, here there would be one or two
        SectionLabel(s.sectionMore, Modifier.padding(top = Spacing.xs))
        ListGroup {
            navRow(VapoIcons.Timer, s.pageWorkflowsRecording, s.pageWorkflowsRecordingSummary) { nav.open(SettingsPage.WorkflowsRecording) }
            navRow(VapoIcons.HourglassEmpty, s.pageReminders, s.pageRemindersSummary, tour = TutorialTargets.SETTINGS_REMINDERS) { nav.open(SettingsPage.Reminders) }
            navRow(VapoIcons.Shield, s.pageSafety, s.pageSafetySummary, tour = TutorialTargets.SETTINGS_SAFETY) { nav.open(SettingsPage.Safety) }
            navRow(
                VapoIcons.Notifications, s.notificationsPage(onPc), if (onPc) s.pageNotificationsSummaryPc else s.pageNotificationsSummary,
                tour = TutorialTargets.SETTINGS_NOTIFICATIONS,
            ) { nav.open(SettingsPage.Notifications) }
            if (actions.backup != null && actions.restore != null)
                navRow(VapoIcons.Save, s.pageBackup, s.pageBackupSummary, tour = TutorialTargets.SETTINGS_BACKUP) { nav.open(SettingsPage.Backup) }
            if (actions.usage)
                navRow(VapoIcons.BarChart, s.usageOpen, s.pageUsageSummary) { nav.open(SettingsPage.Usage) }
            if (actions.gallery)
                navRow(VapoIcons.Widgets, s.galleryOpen, summary = null) { nav.open(SettingsPage.Gallery) }
            actions.startTutorial?.let { start ->
                navRow(VapoIcons.School, s.tutorialOpen, s.tutorialOpenSummary, chevron = false) { start() }
            }
            // The manual in the app language (inbox/vapo-app#69); like the privacy link it works for others once the repo is public
            navRow(VapoIcons.MenuBook, s.helpManual, s.helpManualSummary, chevron = false) {
                runCatching { uriHandler.openUri(manualUrl(s)) }
            }
            navRow(VapoIcons.Info, s.pageAbout, s.pageAboutSummary, chevron = false) { aboutOpen = true }
        }

        // Where the other half of the settings lives
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            VIcon(VapoIcons.Tune, size = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(s.deviceSettingsWhere, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (aboutOpen)
        AboutDialog(actions.appVersion, actions.installSource, onDismiss = { aboutOpen = false })
}

/** Name of the page [NotificationSettingsScreen]; without widgets in the desktop app. */
private fun Strings.notificationsPage(onPc: Boolean): String = if (onPc) notifications else pageNotifications

/** Workflow list look, the remote control on start and the recording rules. */
@Composable
fun WorkflowsRecordingSettingsScreen(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit, onBack: () -> Unit) {
    val s = strings
    SettingsColumn(s.pageWorkflowsRecording, onBack) {
        VapoCard(title = s.workflows) {
            Text(s.workflowListView)
            ChoiceGroup(
                listOf(WorkflowListView.Cards to s.viewCards, WorkflowListView.Compact to s.viewCompact, WorkflowListView.Grouped to s.viewGrouped),
                settings.workflowListView,
                { v -> onUpdate { it.copy(workflowListView = v) } },
            )
            SwitchRow(s.remoteOnStart, settings.remoteOnStart, { v -> onUpdate { it.copy(remoteOnStart = v) } }, s.remoteOnStartHint)
        }
        VapoCard(title = s.sectionRecording) {
            SwitchRow(s.recordStopOnHeaterOff, settings.recordStopOnHeaterOff, { v -> onUpdate { it.copy(recordStopOnHeaterOff = v) } }, s.recordStopOnHeaterOffHint)
            SwitchRow(s.recordLongPauseAsTap, settings.recordLongPauseAsTap, { v -> onUpdate { it.copy(recordLongPauseAsTap = v) } }, s.recordLongPauseAsTapHint)
            if (settings.recordLongPauseAsTap)
                LabeledStepper(s.recordLongPauseFrom, settings.recordLongPauseSec, { v -> onUpdate { it.copy(recordLongPauseSec = v) } }, 10..600, "s", step = 5, bigStep = 30)
        }
    }
}

/**
 * The "continue" reminder of workflows and the maintenance tasks, one card per known device (they
 * count heating time per device, so they stay apart).
 */
@Composable
fun RemindersSettingsScreen(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onTryReminder: (() -> Unit)?,
    onBack: () -> Unit,
) {
    val s = strings
    val onPc = LocalOnPc.current
    SettingsColumn(s.pageReminders, onBack) {
        // The tour marks the first card: the continue reminder, or maintenance where it is missing
        if (onTryReminder != null)
            VapoCard(Modifier.tourTarget(TutorialTargets.REMINDERS_CARD)) {
                SwitchRow(s.waitReminder, settings.waitReminder, { on -> onUpdate { it.copy(waitReminder = on) } }, if (onPc) s.waitReminderHintPc else s.waitReminderHint)
                if (settings.waitReminder) {
                    Text(s.waitReminderInterval(formatDurationReadable(settings.waitReminderIntervalSec)), style = MaterialTheme.typography.bodyMedium)
                    // 10 s to 5 min in steps of 10 s
                    StepSlider(
                        value = settings.waitReminderIntervalSec.toFloat(),
                        onValueChange = { v -> onUpdate { it.copy(waitReminderIntervalSec = ((v / 10).roundToInt() * 10).coerceIn(WAIT_REMINDER_RANGE_SEC)) } },
                        valueRange = 10f..300f,
                        step = 10f,
                        modifier = Modifier.sliderText(s.waitReminderInterval(formatDurationReadable(settings.waitReminderIntervalSec))),
                    )
                    if (!onPc)
                        SwitchRow(s.waitReminderWatch, settings.waitReminderWatch, { on -> onUpdate { it.copy(waitReminderWatch = on) } }, s.waitReminderWatchHint)
                    TextButton(onClick = onTryReminder) { IconLabel(VapoIcons.PlayArrow, s.tryIt) }
                }
            }
        VapoCard(if (onTryReminder == null) Modifier.tourTarget(TutorialTargets.REMINDERS_CARD) else Modifier, title = s.maintenanceTitle) {
            MaintenanceSwitch(settings.knownDevices, settings, onUpdate)
        }
        if (settings.knownDevices.isEmpty())
            Text(s.noKnownDevices, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        settings.knownDevices.forEach { known ->
            MaintenanceCard(known.address, known.model, settings, onUpdate, title = s.maintenanceTitle + " · " + known.displayName(s))
        }
    }
}

/**
 * Notifications, home screen widgets and the ways into the app from outside (tile, voice, launcher). The desktop app
 * has only the notifications.
 */
@Composable
fun NotificationSettingsScreen(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onOpenWidgets: () -> Unit,
    onAddTile: (() -> Unit)?,
    onBack: () -> Unit,
    /** Offer the heating progress bar (only where the platform can show it). */
    heatProgressSupported: Boolean = false,
) {
    val s = strings
    val onPc = LocalOnPc.current
    SettingsColumn(s.notificationsPage(onPc), onBack) {
        VapoCard(Modifier.tourTarget(TutorialTargets.NOTIFICATIONS_CARD), title = s.notifications) {
            Text(if (onPc) s.notificationsHintPc else s.notificationsHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SwitchRow(s.readyNotification, settings.readyNotification, { on -> onUpdate { it.copy(readyNotification = on) } }, s.readyNotificationHint.takeIf { !onPc })
            if (settings.readyNotification) {
                Text(s.readyCooldown(settings.readyQuietSec), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = settings.readyQuietSec.toFloat(),
                    onValueChange = { v -> onUpdate { it.copy(readyQuietSec = v.roundToInt()) } },
                    valueRange = 0f..30f,
                    steps = 29,
                    modifier = Modifier.sliderText(s.readyCooldown(settings.readyQuietSec)),
                )
                Text(s.readyCooldownHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SwitchRow(s.notifyWorkflowEnd, settings.notifyWorkflowEnd, { on -> onUpdate { it.copy(notifyWorkflowEnd = on) } })
            SwitchRow(s.notifyWorkflowHints, settings.notifyWorkflowHints, { on -> onUpdate { it.copy(notifyWorkflowHints = on) } }, s.notifyWorkflowHintsPc.takeIf { onPc })
            SwitchRow(s.notifyConnectionLost, settings.notifyConnectionLost, { on -> onUpdate { it.copy(notifyConnectionLost = on) } })
            if (heatProgressSupported)
                SwitchRow(s.heatProgress, settings.heatProgressNotification, { on -> onUpdate { it.copy(heatProgressNotification = on) } }, s.heatProgressHint)
        }
        if (onPc)
            return@SettingsColumn
        VapoCard(title = s.widgets) {
            FilledTonalButton(onClick = onOpenWidgets, modifier = Modifier.fillMaxWidth()) { IconLabel(VapoIcons.Widgets, s.customizeWidgets) }
        }
        // Which favorites the widgets of each device show (only devices that have such widgets)
        settings.knownDevices.forEach { known ->
            DeviceWidgetsCard(known.address, known.model, settings, onUpdate, title = s.deviceWidgetsTitle + " · " + known.displayName(s))
        }
        VapoCard(title = s.sectionShortcuts) {
            if (onAddTile != null)
                FilledTonalButton(onClick = onAddTile, modifier = Modifier.fillMaxWidth()) { IconLabel(VapoIcons.AddBox, s.addQuickTile) }
            SwitchRow(s.voiceControl, settings.voiceControl, { on -> onUpdate { it.copy(voiceControl = on) } }, s.voiceControlHint)
            SwitchRow(s.launcherShortcuts, settings.launcherShortcuts, { on -> onUpdate { it.copy(launcherShortcuts = on) } }, s.launcherShortcutsHint)
        }
    }
}

/**
 * The full backup: everything in one file, e.g. before changing the phone; and the automatic daily
 * backup into a chosen folder (inbox/vapo-app#4), when the platform offers [onChooseFolder].
 */
@Composable
fun BackupSettingsScreen(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onBack: () -> Unit,
    /** Opens the system's folder picker for the automatic backup; null = not available. */
    onChooseFolder: (() -> Unit)? = null,
    /** Writes the automatic backup right away ("try it"). */
    onBackupNow: (() -> Unit)? = null,
    /** History sync through the folder of the automatic backup; null = not available. */
    historySync: HistorySyncActions? = null,
) {
    val s = strings
    // The tour marks the automatic backup, or the backup card where the platform has none
    val auto = onChooseFolder != null && onBackupNow != null
    SettingsColumn(s.pageBackup, onBack) {
        VapoCard(if (auto) Modifier else Modifier.tourTarget(TutorialTargets.BACKUP_CARD)) {
            Text(s.backupHint, style = MaterialTheme.typography.bodyMedium)
            ActionGroup(listOf(GroupAction(VapoIcons.Save, s.backupCreate, onClick = onBackup), GroupAction(VapoIcons.FolderOpen, s.backupRestore, onClick = onRestore)))
        }
        if (onChooseFolder != null && onBackupNow != null)
            AutoBackupCard(
                settings.autoBackup, { block -> onUpdate { it.copy(autoBackup = block(it.autoBackup)) } }, onChooseFolder, onBackupNow,
                Modifier.tourTarget(TutorialTargets.BACKUP_CARD),
            )
        if (historySync != null)
            HistorySyncCard(settings.autoBackup, historySync, onUpdate)
    }
}

/** What the page needs for the history sync: the kind of the [other] device and "sync now". */
class HistorySyncActions(val other: BackupSource, val syncNow: () -> Unit)

/** Switch, rules, "sync now", and how the last sync went; without a backup folder only the hint what is missing. */
@Composable
private fun HistorySyncCard(auto: sunny.app.sb.vapo.app.AutoBackupSettings, actions: HistorySyncActions, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    val s = strings
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val sync = auto.sync
    VapoCard(title = s.syncTitle(actions.other)) {
        SwitchRow(
            s.syncSwitch, sync.enabled,
            { on -> onUpdate { it.withSync { old -> old.switched(on, sunny.app.sb.vapo.util.currentTimeMillis()) } } },
            if (auto.ready) s.syncHint(actions.other) else s.syncNeedsFolder,
            // Switching off always works
            enabled = auto.ready || sync.enabled,
        )
        if (!auto.syncReady)
            return@VapoCard
        Text(s.syncRules, style = MaterialTheme.typography.bodyMedium)
        ActionGroup(listOf(GroupAction(VapoIcons.CompareArrows, s.syncNow, onClick = actions.syncNow)))
        val status = historySyncStatus(sync, actions.other, sunny.app.sb.vapo.util.currentTimeMillis(), s)
        Text(status, style = MaterialTheme.typography.bodyMedium, color = if (sync.lastError != null || sync.skipped != null) MaterialTheme.colorScheme.error else muted)
    }
}

/** The backup that could not be read, the error of the last attempt or when the other device was read last, then what the last change was. */
internal fun historySyncStatus(sync: HistorySyncSettings, other: BackupSource, now: Long, s: Strings): String {
    val language = if (s === sunny.app.sb.vapo.i18n.De) "de" else "en"
    fun at(time: Long) =
        s.dayAndTime(calendarDaysBetween(time, now), sunny.app.sb.vapo.i18n.formatTimeOfDay(time), sunny.app.sb.vapo.i18n.formatDate(time, language))
    val error = sync.lastError
    val last = when {
        error != null -> s.autoBackupError(error)
        sync.lastAt <= 0 -> s.syncNever(other)
        else -> s.syncLast(at(sync.lastAt), other, at(sync.lastFileAt))
    }
    val read = sync.skipped?.let { s.syncSkipped(it.reason, other, it.name) + "\n" + last } ?: last
    return if (sync.lastChangeAt > 0) read + "\n" + s.syncLastChange(at(sync.lastChangeAt), s.syncResult(sync.lastChange)) else read
}

/** Switch, folder, "back up now", how many files stay, and how the last run went. */
@Composable
internal fun AutoBackupCard(
    auto: sunny.app.sb.vapo.app.AutoBackupSettings,
    change: ((sunny.app.sb.vapo.app.AutoBackupSettings) -> sunny.app.sb.vapo.app.AutoBackupSettings) -> Unit,
    onChooseFolder: () -> Unit,
    onBackupNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = strings
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    VapoCard(modifier, title = s.autoBackupTitle) {
        SwitchRow(s.autoBackupSwitch, auto.enabled, { on -> change { it.copy(enabled = on) } }, s.autoBackupHint)
        if (!auto.enabled)
            return@VapoCard
        Text(auto.folderName?.let { s.autoBackupFolder(it) } ?: s.autoBackupNoFolder, style = MaterialTheme.typography.bodyMedium)
        // One connected group: choose the folder, then try it
        ActionGroup(
            listOf(
                GroupAction(VapoIcons.FolderOpen, s.autoBackupChooseFolder, onClick = onChooseFolder),
                GroupAction(VapoIcons.Save, s.autoBackupNow, enabled = auto.folderUri != null, onClick = onBackupNow),
            ),
        )
        val range = sunny.app.sb.vapo.app.AutoBackupSettings.KEEP_RANGE
        Text(s.autoBackupKeep(auto.keep), style = MaterialTheme.typography.bodyMedium)
        StepSlider(
            value = auto.keep.toFloat(),
            onValueChange = { v -> change { it.copy(keep = v.roundToInt().coerceIn(range)) } },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            step = 1f,
            modifier = Modifier.sliderText(s.autoBackupKeep(auto.keep)),
        )
        val status = autoBackupStatus(auto, sunny.app.sb.vapo.util.currentTimeMillis(), s)
        Text(status, style = MaterialTheme.typography.bodyMedium, color = if (auto.lastError != null) MaterialTheme.colorScheme.error else muted)
        Text(s.autoBackupFolderHint, style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

/** "Last backup today 20:41", the error of the last attempt, or "none yet". */
internal fun autoBackupStatus(auto: sunny.app.sb.vapo.app.AutoBackupSettings, now: Long, s: Strings): String {
    val error = auto.lastError
    if (error != null)
        return s.autoBackupError(error)
    if (auto.lastAt <= 0)
        return s.autoBackupNever
    val language = if (s === sunny.app.sb.vapo.i18n.De) "de" else "en"
    return s.autoBackupLast(calendarDaysBetween(auto.lastAt, now), sunny.app.sb.vapo.i18n.formatTimeOfDay(auto.lastAt), sunny.app.sb.vapo.i18n.formatDate(auto.lastAt, language))
}

/**
 * The quick temperatures of the control page as chips (concept #14, finding M7): × removes one,
 * "+ Add" asks for a new one in the display unit. Stored in °C, sorted, at most [MAX_QUICK_TEMPS].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickTempChips(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    val s = strings
    val u = LocalTempUnit.current
    var adding by rememberSaveable { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        // Whole degrees, as on the control page's quick buttons; two that show the same (180 °C and 356 °F) are one chip
        settings.quickTemps.map(u::whole).distinct().forEach { shown ->
            val label = withUnit(shown, u.symbol)
            InputChip(
                selected = false,
                onClick = { onUpdate { it.copy(quickTemps = it.quickTemps.filter { c -> u.whole(c) != shown }) } },
                label = { Text(label) },
                trailingIcon = { VIcon(VapoIcons.Close, size = 18.dp) },
                modifier = Modifier.semantics { contentDescription = s.quickTempRemove(label) },
            )
        }
        if (settings.quickTemps.size < MAX_QUICK_TEMPS)
            AssistChip(
                onClick = { adding = true },
                label = { Text(s.quickTempAdd) },
                leadingIcon = { VIcon(VapoIcons.Add, size = 18.dp) },
            )
    }
    if (adding)
        QuickTempDialog(settings.quickTemps, onAdd = { shown ->
            onUpdate { it.copy(quickTemps = it.quickTemps.withQuickTemp(shown, u)) }
            adding = false
        }, onDismiss = { adding = false })
}

/** Most quick temperatures the control page shows. */
private const val MAX_QUICK_TEMPS = 10

/**
 * These quick temperatures (°C) with [shown], a whole degree in [unit], in order. Kept in tenths of a °C like a target on
 * its way to the device: whole °C cannot tell 359 °F from 360 °F (inbox/vapo-app#150).
 */
internal fun List<Double>.withQuickTemp(shown: Int, unit: TempUnit): List<Double> =
    if (any { unit.whole(it) == shown }) this
    else (this + (unit.toC(shown.toDouble()) * 10).roundToInt() / 10.0).sorted().take(MAX_QUICK_TEMPS)

/** Range a quick temperature may have, in °C (the range of both devices). */
private val QUICK_TEMP_RANGE_C = 40.0..230.0

/** Picks a new quick temperature with the usual stepper, starting 10 ° above the highest one; [onAdd] gets it in the display unit. */
@Composable
private fun QuickTempDialog(existing: List<Double>, onAdd: (Int) -> Unit, onDismiss: () -> Unit) {
    val s = strings
    val u = LocalTempUnit.current
    val range = u.wholeRange(QUICK_TEMP_RANGE_C)
    val start = existing.maxOrNull()?.let { u.whole(it) + 10 } ?: u.whole(180.0)
    var value by rememberSaveable { mutableStateOf(start.coerceIn(range)) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.quickTempAddTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                StepperGroup(value, { value = it }, range, u.symbol, bigStep = 10)
                Text(s.quickTempRange(range.first, range.last, u.symbol), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(value) }) { Text(s.quickTempAdd) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
        // One step below the default, so the stepper's buttons stand out from the dialog
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    )
}

/** Head, scrolling column and side margins shared by every settings page. */
@Composable
internal fun SettingsColumn(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = Spacing.screenEdge, end = Spacing.screenEdge, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        VapoTopBar(title, Modifier.bleed(Spacing.screenEdge), onBack = onBack)
        content()
        Spacer(Modifier.height(Spacing.s))
    }
}

/**
 * A setting with its name above a connected button group, filling the row.
 *
 * @param hint optional line under the group, e.g. what a short option label stands for (#17, N3:
 *   the long label was cut off in a third of the row).
 */
@Composable
private fun <T> androidx.compose.foundation.layout.RowScope.LabeledChoice(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    hint: String? = null,
    onSelect: (T) -> Unit,
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label)
        ChoiceGroup(options, selected, onSelect)
        if (hint != null)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A row that opens a sub page: icon, title, a summary of what is inside, chevron; [tour] = its tour mark. */
private fun ListGroupScope.navRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    summary: String?,
    chevron: Boolean = true,
    tour: String? = null,
    onClick: () -> Unit,
) = entry(onClick = onClick, modifier = tour?.let { Modifier.tourTarget(it) } ?: Modifier) {
    VIcon(icon, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f)) {
        Text(title)
        summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (chevron)
        VIcon(VapoIcons.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** "Ember · Dark · Corners 16": palette, light/dark and corners at a glance. */
private fun designSummary(settings: AppSettings, s: Strings, dynamicAvailable: Boolean): String {
    val t = settings.theme
    val palette = when {
        t.dynamicColor && dynamicAvailable -> "Material You"
        else -> COLOR_PRESETS.firstOrNull { it.primary == t.primary && it.secondary == t.secondary && it.tertiary == t.tertiary }
            ?.let { s.presetName(it.id) } ?: s.ownColors
    }
    val mode = when (t.mode) {
        ThemeMode.System -> s.modeSystem
        ThemeMode.Light -> s.modeLight
        ThemeMode.Dark -> s.modeDark
    }
    return "$palette · $mode · ${s.cornersShort(t.cornerRadius)}"
}

/** The search field at the top of the settings page; the cross empties it. */
@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val s = strings
    // A filled pill without an underline, as in the concept (surfaceContainerHigh)
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value = query,
        onValueChange = onChange,
        placeholder = { Text(s.settingsSearch) },
        leadingIcon = { VIcon(VapoIcons.Search) },
        trailingIcon = if (query.isEmpty()) null else ({ IconAction(VapoIcons.Close, s.close, { onChange("") }) }),
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = fill,
            unfocusedContainerColor = fill,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.behindTour().then(modifier).fillMaxWidth(),
    )
}

/**
 * One findable setting: its [title], the page it is on ([where]) and the page to open; [page] null
 * = a device setting, which only says where it is.
 */
internal class SearchEntry(val title: String, val where: String, val page: SettingsPage?)

/** Every setting the search knows, in the order of the pages. */
internal fun searchIndex(s: Strings, actions: SettingsActions, onPc: Boolean): List<SearchEntry> {
    val main = s.settingsTitle
    fun on(page: SettingsPage, where: String, vararg titles: String) = titles.map { SearchEntry(it, where, page) }
    return buildList {
        addAll(on(SettingsPage.Main, main, s.language, s.tempUnit, s.quickTemps, s.pumpBurstLength, s.ringStart, s.dialToggles))
        addAll(on(SettingsPage.Design, s.design, s.design, s.modeDark, s.modeLight, s.pureBlack, s.highContrast,
            s.palettes, s.ownColors, s.shapeAndFont, s.steamOnControl, s.steamAnimation, s.steamStrength))
        addAll(on(SettingsPage.WorkflowsRecording, s.pageWorkflowsRecording, s.workflowListView, s.remoteOnStart, s.recordStopOnHeaterOff, s.recordLongPauseAsTap))
        addAll(on(SettingsPage.Reminders, s.pageReminders, s.waitReminder, s.maintenanceTitle, s.maintenanceSwitch))
        addAll(on(SettingsPage.Safety, s.pageSafety, s.pageSafety, s.safetyMaxTarget, s.safetyHeatWarn, s.safetyHeatOff))
        val notifications = s.notificationsPage(onPc)
        addAll(on(SettingsPage.Notifications, notifications, s.readyNotification, s.notifyWorkflowEnd, s.notifyWorkflowHints, s.notifyConnectionLost))
        if (actions.heatProgress)
            addAll(on(SettingsPage.Notifications, notifications, s.heatProgress))
        // Only where they do something, like their rows
        if (!onPc) {
            addAll(on(SettingsPage.Main, main, s.keepScreenOn))
            addAll(on(SettingsPage.Design, s.design, "Material You"))
            addAll(on(SettingsPage.Notifications, notifications, s.widgets, s.voiceControl, s.launcherShortcuts))
            if (actions.addTile != null)
                addAll(on(SettingsPage.Notifications, notifications, s.addQuickTile))
        }
        // A hit leads to the main page, where the entry is (it starts the tour, no page of its own)
        if (actions.startTutorial != null)
            addAll(on(SettingsPage.Main, main, s.tutorialOpen))
        addAll(on(SettingsPage.Main, main, s.helpManual))
        if (actions.backup != null)
            addAll(on(SettingsPage.Backup, s.pageBackup, s.backupTitle, s.backupCreate, s.backupRestore))
        if (actions.chooseBackupFolder != null)
            addAll(on(SettingsPage.Backup, s.pageBackup, s.autoBackupTitle, s.autoBackupSwitch))
        actions.historySync?.let { addAll(on(SettingsPage.Backup, s.pageBackup, s.syncTitle(it.other), s.syncSwitch)) }
        if (actions.usage)
            addAll(on(SettingsPage.Usage, s.usageOpen, s.usageOpen, s.usageSetting))
        // Device settings live in the device sheet: found, but only with a note where they are
        listOf(s.brightness, s.vibration, s.autoOff, s.keepAlive, s.displayOnCooling, s.deviceDisplayUnit, s.boostOffsets)
            .forEach { add(SearchEntry(it, s.deviceSettingsWhere, null)) }
    }
}

/** Hits of [query] in titles and page names; a tap opens the page of the hit. */
@Composable
private fun SearchResults(query: String, index: List<SearchEntry>, onOpen: (SettingsPage) -> Unit) {
    val s = strings
    val q = query.trim()
    val hits = index.filter { it.title.contains(q, ignoreCase = true) || (it.page != null && it.where.contains(q, ignoreCase = true)) }
        .distinctBy { it.title to it.where }
    if (hits.isEmpty()) {
        Text(s.settingsNoResults, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Spacing.s))
        return
    }
    ListGroup {
        hits.forEach { hit ->
            val page = hit.page
            entry(onClick = page?.let { p -> { onOpen(p) } }) {
                if (page == null)
                    VIcon(VapoIcons.Tune, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(hit.title)
                    Text(hit.where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (page != null)
                    VIcon(VapoIcons.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The app's repository (the links below work for everyone once it is public). */
private const val GITHUB_URL = "https://github.com/SunUntouch/vapo-app"

/** The newest release, for an installation by hand (#108): opens in the browser, the app does not ask by itself. */
private const val RELEASES_URL = "$GITHUB_URL/releases/latest"

/** Liberapay profile for voluntary donations; opens in the browser (the app has no internet permission). */
private const val DONATE_URL = "https://liberapay.com/SunUntouch"

/** User manual in the repository, in the language of [s] (inbox/vapo-app#69). */
internal fun manualUrl(s: Strings): String = "$GITHUB_URL/blob/main/docs/manual/${s.manualFolder}/README.md"

/** Privacy policy in the repository (inbox/vapo-app#23). */
private const val PRIVACY_URL = "$GITHUB_URL/blob/main/docs/privacy.md"

/** The app's own licence (inbox/vapo-app#21): the official text, reachable without the repository. */
private const val GPL_URL = "https://www.gnu.org/licenses/gpl-3.0.html"

/** Licence of ZXing (core) and ZXing Android Embedded. */
private const val APACHE_LICENSE_URL = "https://www.apache.org/licenses/LICENSE-2.0"

/**
 * Who made the app, which version it is, its licence, what it builds on, the privacy policy, the
 * safety note and that it is unofficial.
 */
@Composable
internal fun AboutDialog(version: String, installSource: InstallSource?, onDismiss: () -> Unit) {
    val s = strings
    val uriHandler = LocalUriHandler.current
    AppDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VIcon(VapoIcons.LocalFireDepartmentFilled, size = 48.dp, tint = MaterialTheme.colorScheme.primary)
                Text(APP_NAME, style = MaterialTheme.typography.headlineSmall)
                if (version.isNotEmpty())
                    Text(s.aboutVersion(version), style = MaterialTheme.typography.bodyMedium)
                Text(s.aboutDescription, textAlign = TextAlign.Center)
                Text(if (LocalOnPc.current) s.aboutPrivacyPc else s.aboutPrivacy, textAlign = TextAlign.Center)
                if (installSource != null)
                    UpdateHint(installSource) { runCatching { uriHandler.openUri(RELEASES_URL) } }
                // A phone without any browser must not take the app down: every link in runCatching
                TextButton(onClick = { runCatching { uriHandler.openUri(PRIVACY_URL) } }) { Text(s.aboutPrivacyPolicy) }
                TextButton(onClick = { runCatching { uriHandler.openUri(GITHUB_URL) } }) { Text(s.aboutGithub) }
                TextButton(onClick = { runCatching { uriHandler.openUri(GPL_URL) } }) { Text(s.aboutLicense) }
                TextButton(onClick = { runCatching { uriHandler.openUri(DONATE_URL) } }) { Text(s.aboutDonate) }
                Text(s.aboutBuiltWith, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                // Licence notice of the bundled QR code library; the link opens the licence text
                TextButton(onClick = { runCatching { uriHandler.openUri(APACHE_LICENSE_URL) } }) {
                    Text(s.aboutThirdParty, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
                HorizontalDivider()
                Text(s.aboutSafety, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                Text(s.aboutDisclaimer, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(s.close) } },
    )
}

/**
 * Where new versions come from (#108). The app has no internet access and cannot look for them
 * itself: an installation by hand gets a link to the releases in the browser and an Obtainium tip,
 * a store or Obtainium only its name, so F-Droid users are not sent elsewhere.
 */
@Composable
private fun UpdateHint(source: InstallSource, onOpenReleases: () -> Unit) {
    val s = strings
    when (source) {
        InstallSource.F_DROID -> Text(s.aboutUpdatesFdroid, textAlign = TextAlign.Center)
        InstallSource.PLAY -> Text(s.aboutUpdatesPlay, textAlign = TextAlign.Center)
        InstallSource.OBTAINIUM -> Text(s.aboutUpdatesObtainium, textAlign = TextAlign.Center)
        InstallSource.BY_HAND -> {
            TextButton(onClick = onOpenReleases) { Text(s.aboutUpdatesLook) }
            Text(
                s.aboutUpdatesTip,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Shows the settings [page] that is on top of [nav]. The pages of this file are built here; pages
 * that need more of the app (design, widgets, usage, gallery) come from [other], which gets the
 * page and its back action.
 */
@Composable
fun SettingsPages(
    page: SettingsPage,
    nav: SettingsNav,
    settings: AppSettings,
    repo: sunny.app.sb.vapo.settings.SettingsRepository,
    actions: SettingsActions,
    dynamicAvailable: Boolean,
    other: @Composable (SettingsPage, () -> Unit) -> Unit,
) {
    val update: ((AppSettings) -> AppSettings) -> Unit = repo::update
    val back: () -> Unit = nav::back
    // Each page keeps its saveable state (scroll position, search text) while a sub page lies on
    // top, so "back" returns to the same spot instead of the top of the page
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    holder.SaveableStateProvider(page.name) {
        SettingsPageContent(page, nav, settings, update, back, actions, dynamicAvailable, other)
    }
}

/** The content of one settings [page], see [SettingsPages]. */
@Composable
private fun SettingsPageContent(
    page: SettingsPage,
    nav: SettingsNav,
    settings: AppSettings,
    update: ((AppSettings) -> AppSettings) -> Unit,
    back: () -> Unit,
    actions: SettingsActions,
    dynamicAvailable: Boolean,
    other: @Composable (SettingsPage, () -> Unit) -> Unit,
) {
    when (page) {
        SettingsPage.Main -> AppSettingsScreen(settings, update, nav, actions, dynamicAvailable)
        SettingsPage.WorkflowsRecording -> WorkflowsRecordingSettingsScreen(settings, update, back)
        SettingsPage.Reminders -> RemindersSettingsScreen(settings, update, actions.tryReminder, back)
        SettingsPage.Safety -> SafetySettingsScreen(settings, update, actions.trySafetyWarning, back)
        SettingsPage.Notifications -> NotificationSettingsScreen(settings, update,
            onOpenWidgets = { nav.open(SettingsPage.Widgets) }, onAddTile = actions.addTile, onBack = back, heatProgressSupported = actions.heatProgress)
        SettingsPage.Backup -> {
            val backup = actions.backup
            val restore = actions.restore
            if (backup != null && restore != null)
                BackupSettingsScreen(settings, update, backup, restore, back, actions.chooseBackupFolder, actions.backupNow, actions.historySync)
        }
        else -> other(page, back)
    }
}
