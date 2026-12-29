package sunny.app.sb.vapo.settings

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import sunny.app.sb.vapo.app.AutoBackupSettings
import sunny.app.sb.vapo.app.SafetySerializer
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.TempUnitSetting
import sunny.app.sb.vapo.storage.FieldByField
import sunny.app.sb.vapo.storage.TolerantList
import sunny.app.sb.vapo.storage.TolerantSet
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.storage.marked

/** Allowed seconds between two "workflow is waiting" reminders. */
val WAIT_REMINDER_RANGE_SEC = 10..300

/** Display mode. */
@Serializable
enum class ThemeMode { System, Light, Dark }

/**
 * Everything that defines the look of the app. Stored as JSON; new fields always need a default
 * value so old settings files stay valid.
 *
 * Colors are stored as "#RRGGBB" (readable in the file). From each of the three seed colors
 * [sunny.app.sb.vapo.ui.theme.buildColorScheme] derives matching light and dark tones, so every
 * choice stays readable in both modes.
 */
@Serializable
data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.System,
    /** True black background in dark mode (saves battery on OLED). */
    val pureBlack: Boolean = false,
    /** Material You: colors from the wallpaper (Android 12+ only). Overrides the own colors. */
    val dynamicColor: Boolean = false,
    /** Stronger contrasts for better readability. */
    val highContrast: Boolean = false,
    /** Primary color: main actions. */
    val primary: String = "#E0632B",
    /** Secondary color: what is selected. */
    val secondary: String = "#8C7361",
    /** Tertiary color: second accent. Device states have fixed colors of their own. */
    val tertiary: String = "#3A7BD5",
    /** Corner radius of cards/buttons in dp (0 = square). */
    val cornerRadius: Int = 16,
    /** Additional font factor inside the app (on top of the system font size). */
    val fontScale: Float = 1f,
)

/** Predefined color palette for quick switching; [id] is translated via Strings.presetName. */
data class ColorPreset(val id: String, val primary: String, val secondary: String, val tertiary: String)

val COLOR_PRESETS: List<ColorPreset> = listOf(
    ColorPreset("ember", "#E0632B", "#8C7361", "#3A7BD5"),
    ColorPreset("volcano", "#C62828", "#F9A825", "#6D4C41"),
    ColorPreset("ocean", "#1E88E5", "#00897B", "#7E57C2"),
    ColorPreset("forest", "#2E7D32", "#9E9D24", "#5D4037"),
    ColorPreset("lavender", "#7E57C2", "#EC407A", "#26A69A"),
    ColorPreset("graphite", "#546E7A", "#78909C", "#8D6E63"),
    ColorPreset("sunset", "#FF7043", "#FFCA28", "#AB47BC"),
    ColorPreset("mint", "#26A69A", "#9CCC65", "#42A5F5"),
    ColorPreset("rose", "#D81B60", "#F48FB1", "#8E24AA"),
    ColorPreset("amber", "#FFB300", "#8D6E63", "#43A047"),
    ColorPreset("midnight", "#3949AB", "#00ACC1", "#5E35B1"),
    ColorPreset("sand", "#A1887F", "#D4A373", "#6D9886"),
)

/** Version of the design defaults, see [migrateDesign]. */
const val DESIGN_VERSION = 2

/**
 * Applies changed design defaults to settings saved by an older version, once per step:
 * - Version 1 turned the second color of the "Ember" palette from green into a brownish gray, so
 *   that green only means "ready". Own palettes, and a green chosen after the change, stay as they are.
 * - Version 2 (#58) dropped the "workflows" part of the control card: a saved choice of it becomes
 *   the balloon, which was its neighbour and is the default.
 */
fun AppSettings.migrateDesign(): AppSettings {
    if (designVersion >= DESIGN_VERSION)
        return this
    var result = this
    if (designVersion < 1)
    {
        val oldEmber = theme.primary.equals("#E0632B", ignoreCase = true) &&
            theme.secondary.equals("#4E8A5A", ignoreCase = true) &&
            theme.tertiary.equals("#3A7BD5", ignoreCase = true)
        if (oldEmber)
            result = result.copy(theme = theme.copy(secondary = ThemeSettings().secondary))
    }
    if (designVersion < 2 && controlTab == ControlTab.Workflows)
        result = result.copy(controlTab = ControlTab.Balloon)
    return result.copy(designVersion = DESIGN_VERSION)
}

/** Sort keys of the workflow list. */
@Serializable
enum class WorkflowSort { Custom, Name, Device, Duration, Recent, Usage }

/** Key figures that can be shown under a session chart. */
@Serializable
enum class HistoryStat { Duration, Heating, Pump, Average, Max, MaxTarget, Workflows }

/** What the history shows (⚙ on the history page); everything on by default. */
@Serializable
data class HistorySettings(
    val showCurrent: Boolean = true,
    val showTarget: Boolean = true,
    val showPump: Boolean = true,
    val showHeater: Boolean = true,
    val showMarkers: Boolean = true,
    /** Moving average + rounded corners for the current temperature. */
    val smoothCurrent: Boolean = true,
    /** Soft S-curves instead of hard steps for the target. */
    val smoothTarget: Boolean = true,
    @Serializable(with = TolerantSet::class) val stats: Set<HistoryStat> = HistoryStat.entries.toSet(),
    /** History card on the control page, and its time window in minutes. */
    val showCard: Boolean = true,
    val cardMinutes: Int = 15,
    /** Time window chosen when the history opens, in minutes; 0 = the whole session. */
    val defaultMinutes: Int = 15,
    /** How many of the newest sessions keep their temperature curve; the key figures always stay. */
    val keepCurves: Int = 200,
    /**
     * [keepCurves] is not the user's choice: the settings file or the restored backup was damaged or could be read only
     * in part. All curves stay until the user sets the limit again (inbox/vapo-app#147). Stored, because the next save makes the file whole.
     */
    val curveLimitLost: Boolean = false,
    /**
     * Record a run log with each session (workflow steps and writes, device reports, errors).
     * Off by default since 1.0 (inbox/vapo-app#127; on during the test phase, user decision
     * 20.11.2026). A saved `true` stays as it is.
     */
    val runLog: Boolean = false,
    /** Coloring of the session comparison, its single color ("#RRGGBB") and group size. */
    val compareColors: sunny.app.sb.vapo.history.CompareColors = sunny.app.sb.vapo.history.CompareColors.Distinct,
    val compareColor: String = "#F0A07A",
    val compareGroup: sunny.app.sb.vapo.history.CompareGroup = sunny.app.sb.vapo.history.CompareGroup.Week,
) {
    /** How many sessions keep their curve; unlimited while the user's choice is lost ([curveLimitLost]). */
    val curveLimit: Int get() = if (curveLimitLost) Int.MAX_VALUE else keepCurves

    /** The user chose to keep the curves of [sessions] sessions. */
    fun withCurveLimit(sessions: Int): HistorySettings = copy(keepCurves = sessions, curveLimitLost = false)
}

/** Colors of the home screen widgets. */
@Serializable
enum class WidgetStyle { App, MaterialYou, Custom }

/** How the widgets show many favorites: one column, two columns, or one column of small rows. */
@Serializable
enum class WidgetListMode { List, Grid, Compact }

/** Room between and around the widget buttons. */
@Serializable
enum class WidgetSpacing { Compact, Normal, Airy }

/** What the interval of a [MaintenanceTask] counts. */
@Serializable
enum class MaintenanceUnit {
    /** Heating hours of the device (e.g. clean the screens). */
    HeatingHours,
    /** Calendar days (e.g. change the filter water every 2 days). */
    Days,
    /** Sessions of the device (e.g. change the filter water after every 3rd session). */
    Sessions,
}

/**
 * A maintenance task of one device, e.g. "clean the screens" every 10 heating hours or "change the
 * filter water" every 3 sessions. It is due when [every] [unit]s have passed since [doneAt] (counted
 * from the history).
 */
@Serializable
data class MaintenanceTask(
    val id: String,
    val name: String,
    /** The interval in [unit]s; stored as "everyHours" because the first version only knew hours. */
    @SerialName("everyHours") val every: Int,
    /** Last time it was done (epoch ms); 0 = counted from the very first session. */
    val doneAt: Long = 0,
    /** When the "due" notification was shown; it is shown once per cycle (after [doneAt]). */
    val notifiedAt: Long = 0,
    /** What [every] counts; old tasks without it count heating hours. */
    val unit: MaintenanceUnit = MaintenanceUnit.HeatingHours,
)

/**
 * Colors of the widget buttons by what they do, "#RRGGBB" (used when
 * [AppSettings.widgetColorByFunction] is on). The defaults: heater warm, pump cool, temperature
 * neutral, connect green, favorites violet; all with at least 4.5:1 contrast to the light text.
 */
@Serializable
data class WidgetFunctionColors(
    val temperature: String = "#5E5049",
    val heater: String = "#B24E28",
    val pump: String = "#2A6EA8",
    val connect: String = "#387048",
    val favorites: String = "#7B5EA7",
)

/** Look of the list in the workflows tab. */
@Serializable
enum class WorkflowListView { Cards, Compact, Grouped }

/** Symbol of a device badge; [Auto] = the symbol of the device type (desktop / portable). */
@Serializable
enum class BadgeIcon { Auto, Desktop, Portable, Letters, Hemp, Peace, Flame, Leaf, Cloud, Balloon, Drop, Star, Moon, Sun, Heart, Bolt, Mountain, Snowflake, Music, Diamond, Clover }

/** A device that was connected before; shown on the start screen and connected by address. */
@Serializable
data class KnownDevice(
    val address: String,
    /** Advertising name of the device (e.g. "S&B VOLCANO H"). */
    val name: String,
    val model: DeviceModel,
    /** Own name given by the user (e.g. "Volcano kitchen"); null/blank = the model name. */
    val customName: String? = null,
    /** Badge on the start screen: symbol and background ("#RRGGBB", null = theme color). */
    val badgeIcon: BadgeIcon = BadgeIcon.Auto,
    val badgeColor: String? = null,
    /** When the app last had it connected (epoch ms, set on connect and on disconnect); for "zuletzt …". */
    val lastConnectedAt: Long? = null,
    /** Last battery level the device reported (Venty), shown in the device list while it is away. */
    val lastBatteryPercent: Int? = null,
) {
    /** Name shown everywhere in the app: the own name, otherwise the model name. */
    fun displayName(s: sunny.app.sb.vapo.i18n.Strings): String = customName?.takeIf { it.isNotBlank() } ?: s.modelName(model)
}

/** Display name of the device [address]: its own name if it was renamed, otherwise the model name. */
fun AppSettings.deviceLabel(address: String, model: DeviceModel, s: sunny.app.sb.vapo.i18n.Strings): String =
    knownDevices.firstOrNull { it.address == address }?.customName?.takeIf { it.isNotBlank() } ?: s.modelName(model)

/** All app settings. */
@Serializable
data class AppSettings(
    val theme: ThemeSettings = ThemeSettings(),
    /** App language; System follows the device language. */
    val language: AppLanguage = AppLanguage.System,
    /** Temperature unit of the app (display and input); internally everything is °C. */
    val tempUnit: TempUnitSetting = TempUnitSetting.Celsius,
    /**
     * Quick-select temperatures on the control page, in °C. Doubles so that values entered in °F
     * survive the conversion (350 °F stays 350 °F); old files with integers still load.
     */
    @Suppress("MagicNumber") // default quick temperatures
    val quickTemps: List<Double> = listOf(170.0, 180.0, 185.0, 190.0, 200.0, 210.0),
    /** Keep the display on while a device is connected (older setting; see [screenOnMode]). */
    val keepScreenOn: Boolean = true,
    /** When the display stays on; null = taken from [keepScreenOn] (files from before the three modes). */
    val screenOn: ScreenOnMode? = null,
    /** Extra notification with vibration when the target temperature is reached (optional, off by default). */
    val readyNotification: Boolean = false,
    /**
     * Quiet time before "temperature reached" is reported, in seconds: raising the target step by
     * step while heating then gives one notification for the last target instead of one per step.
     * (Stored under a new key since the default changed from 10 to 3 s; the old key is ignored.)
     */
    val readyQuietSec: Int = 3,
    val history: HistorySettings = HistorySettings(),
    /** End a running recording automatically when the heater is switched off (optional, off by default). */
    val recordStopOnHeaterOff: Boolean = false,
    /** Push the device's automatic shutdown back while the app is connected (experimental). */
    val keepAlive: Boolean = false,
    /** Devices connected before, most recently used first (demo devices are not remembered). */
    @Serializable(with = TolerantList::class) val knownDevices: List<KnownDevice> = emptyList(),
    /** Show simulated demo devices in the device search (testing without hardware, e.g. in the emulator). */
    val demoDevices: Boolean = false,
    /** 🎤 button on the control page (platform speech recognition; optional, off by default). */
    val voiceControl: Boolean = false,
    /** Dynamic shortcuts on the app icon (optional, off by default). */
    val launcherShortcuts: Boolean = false,
    /** Short notification when a workflow ends, is cancelled or fails (optional, off by default). */
    val notifyWorkflowEnd: Boolean = false,
    /** Short notification for the "notice" steps of a workflow (optional, off by default). */
    val notifyWorkflowHints: Boolean = false,
    /** Short notification when the connection drops while heating (optional, off by default). */
    val notifyConnectionLost: Boolean = false,
    /**
     * Heating as a progress bar in the control notification (Android 16+ ProgressStyle, optional,
     * off by default): from switching on to "ready", with a point at the target (inbox/vapo-app#40).
     */
    val heatProgressNotification: Boolean = false,
    /** Optional safety limits: target limit per device and heat watch, all off by default (inbox/vapo-app#11). */
    @Serializable(with = SafetySerializer::class) val safety: SafetySettings = SafetySettings(),
    /** Daily backup into a chosen folder, off by default; belongs to this phone (inbox/vapo-app#4). */
    val autoBackup: AutoBackupSettings = AutoBackupSettings(),
    /** Sort key of the workflow list; Custom = the stored order, changed with the arrows. */
    val workflowSort: WorkflowSort = WorkflowSort.Custom,
    /** Reverse the workflow sort order. */
    val workflowSortDescending: Boolean = false,
    /**
     * Fold workflows that do not fit the connected device into their own section below the list.
     * Replaces "workflowOnlyMatching" (default off, but saved with every settings file), so the new
     * default reaches existing installations once.
     */
    val workflowFoldOthers: Boolean = true,
    val workflowListView: WorkflowListView = WorkflowListView.Cards,
    val widgetStyle: WidgetStyle = WidgetStyle.App,
    /** Opacity of the widget background in percent (0 = fully transparent, buttons stay visible). */
    val widgetOpacity: Int = 100,
    /** Background of the widgets for [WidgetStyle.Custom], "#RRGGBB". */
    val widgetColor: String = "#1E1916",
    val widgetListMode: WidgetListMode = WidgetListMode.List,
    /**
     * Favorites left out of single widgets: widget id → workflow ids (they stay favorites in the
     * app). Set in the ⚙ sheet of the widget's device.
     */
    val widgetHidden: Map<String, Set<String>> = emptyMap(),
    /** The control widget shows the favorites below its controls (off: the controls fill the widget). */
    val widgetShowFavorites: Boolean = true,
    /** Room between and around the widget buttons. */
    val widgetSpacing: WidgetSpacing = WidgetSpacing.Normal,
    /** Widget buttons colored by what they do (optional, off by default). */
    val widgetColorByFunction: Boolean = false,
    /** The colors of [widgetColorByFunction]. */
    val widgetFunctionColors: WidgetFunctionColors = WidgetFunctionColors(),
    /** Widgets bound to one device: widget id → device address (missing: control widget shows "choose device", favorites widget follows the active device). */
    val widgetDevices: Map<String, String> = emptyMap(),
    /**
     * Reminder sound (and short vibration) while a workflow waits for "continue", repeated every
     * [waitReminderIntervalSec] until it is tapped (optional, off by default).
     */
    val waitReminder: Boolean = false,
    val waitReminderIntervalSec: Int = 30,
    /**
     * Each reminder also as a short notification, so a fitness watch (Mi Fitness) vibrates too
     * (optional, off by default; only with [waitReminder]).
     */
    val waitReminderWatch: Boolean = false,
    /**
     * Recording: pauses of at least [recordLongPauseSec] (no pump, unchanged target) become a
     * "wait for tap" step instead of a wait with the real time (optional, off by default).
     */
    val recordLongPauseAsTap: Boolean = false,
    val recordLongPauseSec: Int = 60,
    /**
     * Tab of the pump controls on the control page (Volcano). Each mode only acts while its tab is
     * chosen: the balloon limit in [ControlTab.Balloon], hits, stairs and idle-off in [ControlTab.Hose].
     */
    val controlTab: ControlTab = ControlTab.Balloon,
    /** Maintenance reminders after heating hours (optional, off by default). */
    val maintenanceReminders: Boolean = false,
    /** Maintenance tasks per device address. */
    val maintenance: Map<String, List<MaintenanceTask>> = emptyMap(),
    /** Animated steam on the start screen and above the remote control sheet (a gag; optional, off by default). */
    val steamAnimation: Boolean = false,
    /** Steam behind the control page while the heater is on, denser while pumping (optional, off by default). */
    val steamOnControl: Boolean = false,
    /**
     * How clearly the steam shows, in percent of the normal look (50..200 in steps of 25, see
     * STEAM_STRENGTH_* in ui/Steam.kt). Added in v0.55.0 after the phone test: in light mode the
     * steam was almost invisible.
     */
    val steamStrength: Int = 100,
    /** The workflow editor shows the steps as lanes (sequencer) instead of the list. */
    val editorLanes: Boolean = true,
    /** Open the "remote control" sheet when a workflow starts (optional, off by default). */
    val remoteOnStart: Boolean = false,
    /**
     * Workflow start in the gap of the dial on the control page, and "continue" / pause there while
     * it runs (inbox/vapo-app#52). On by default on purpose (decided 06.12.2026): it moves the main
     * way of using the app to the top, not an extra. A new key, so installed apps get the default too.
     */
    val ringStart: Boolean = true,
    /**
     * Heater and pump as round symbol buttons next to the gap of the dial (inbox/vapo-app#56); the big
     * switches further down then fall away. On by default (decided 06.12.2026): a layout, not a new
     * feature, like [ringStart].
     */
    val dialToggles: Boolean = true,
    /** Length of the "pump burst" button (Volcano; also in the hose card), seconds. */
    val pumpBurstSec: Int = 3,
    /** Hose mode of the Volcano (see sunny.app.sb.vapo.app.HoseSettings). */
    val hose: sunny.app.sb.vapo.app.HoseSettings = sunny.app.sb.vapo.app.HoseSettings(),
    /** Measured balloons (see [BalloonProfile]). */
    @Serializable(with = TolerantList::class) val balloons: List<BalloonProfile> = emptyList(),
    /** Balloon that limits the manual pump on the control page; null = no limit (default). */
    val manualBalloonId: String? = null,
    /**
     * Markers of the balloons the user deleted (id + time only, inbox/vapo-app#128): the history sync does not
     * bring them back from the other device. Deleting a balloon does not travel to the other device.
     */
    val deletedBalloons: List<Tombstone> = emptyList(),
    /**
     * Count app usage (screens, actions, changed settings) for later UI work, inbox/vapo-app#3.
     * Off by default since 1.0 like [HistorySettings.runLog] (inbox/vapo-app#127; on during the
     * test phase, user decision 03.12.2026). A saved `true` stays as it is.
     */
    val usageLog: Boolean = false,
    /** Which design defaults these settings already know, see [migrateDesign]. 0 = saved before 0.45. */
    val designVersion: Int = 0,
    /** The guided tour: offer on first start, a running tour's step (inbox/vapo-app#18). */
    val tutorial: sunny.app.sb.vapo.app.TutorialSettings = sunny.app.sb.vapo.app.TutorialSettings(),
)

/**
 * Reads the settings also when they come from a newer app: a field that cannot be read takes its default. Every file
 * since design version 2 holds the safety limits; when they are missing, the reading counts as incomplete, so the user
 * is asked to check them.
 */
object SettingsSerializer : FieldByField<AppSettings>(AppSettings.serializer()) {
    override fun check(fields: JsonObject) {
        val designVersion = (fields["designVersion"] as? JsonPrimitive)?.intOrNull ?: 0
        if (designVersion >= 2 && "safety" !in fields)
            throw SerializationException("the safety limits are missing")
    }
}

/** These settings as read from a file that was damaged or only partly readable, see [HistorySettings.curveLimitLost]. */
fun AppSettings.withLostCurveLimit(): AppSettings = copy(history = history.copy(curveLimitLost = true))

/**
 * These settings without balloon [id], deleted by the user at [at]: the manual limit falls back to "none" and a
 * deletion marker keeps the history sync from bringing the balloon back (inbox/vapo-app#128).
 */
fun AppSettings.withoutBalloon(id: String, at: Long): AppSettings = copy(
    balloons = balloons.filter { it.id != id },
    manualBalloonId = manualBalloonId.takeIf { it != id },
    deletedBalloons = deletedBalloons.marked(id, at),
)

/** Stop time of the balloon chosen for the manual pump, null = no limit. */
val AppSettings.manualPumpLimitMs: Long?
    get() = if (controlTab != ControlTab.Balloon) null
    else balloons.firstOrNull { it.id == manualBalloonId }?.stopMs?.takeIf { it > 0 }

/** When the app keeps the phone display on. */
@Serializable
enum class ScreenOnMode {
    /** Never (the phone's own timeout). */
    Off,

    /** While a device is connected. */
    Connected,

    /** Only while the heater or the pump is on, or a workflow runs. */
    Active,
}

/** The display mode in force (from [AppSettings.screenOn], or the older on/off switch). */
val AppSettings.screenOnMode: ScreenOnMode
    get() = screenOn ?: if (keepScreenOn) ScreenOnMode.Connected else ScreenOnMode.Off

/**
 * Whether the display stays on in this mode. [ScreenOnMode.Active] also counts a running pump: filling a balloon
 * with the heater already off (after a workflow with "heater off at the end", or after the device's
 * own auto-off) used to let the display go dark mid-balloon. Clearing the keep-on flag turns the
 * display off at once when the last touch is older than the phone's timeout.
 */
fun ScreenOnMode.keepsOn(connected: Boolean, heaterOn: Boolean, pumpOn: Boolean, workflowRunning: Boolean): Boolean =
    when (this) {
        ScreenOnMode.Off -> false
        ScreenOnMode.Connected -> connected
        ScreenOnMode.Active -> connected && (heaterOn || pumpOn || workflowRunning)
    }

/** The settings with display mode [mode] (the older switch follows, so older versions read it too). */
fun AppSettings.withScreenOn(mode: ScreenOnMode) = copy(screenOn = mode, keepScreenOn = mode != ScreenOnMode.Off)

/**
 * Tabs of the pump card on the control page (Volcano): balloon and hose. [Workflows] is no longer
 * offered (#58) but stays, so settings files that saved it are read completely; [migrateDesign] turns it
 * into [Balloon].
 */
@Serializable
enum class ControlTab { Balloon, Hose, Workflows }
