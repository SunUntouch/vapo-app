package sunny.app.sb.vapo.usage

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sunny.app.sb.vapo.history.DayKey
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.storage.DamagedFiles
import sunny.app.sb.vapo.storage.StorageProblems
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.StoredDocument
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.storage.VapoJson

private const val MAX_VALUE_LENGTH = 40

/**
 * How often a screen was open and for how long.
 *
 * @property opens how often the screen was entered
 * @property totalMs time spent on it while the app was in the foreground
 * @property quickExits visits shorter than [UsageTracker.QUICK_EXIT_MS]: opened and left again at once,
 *   a hint at a wrong turn or a confusing entry point
 */
@Serializable
data class ScreenUsage(val opens: Int = 0, val totalMs: Long = 0, val quickExits: Int = 0)

/**
 * How often a setting was changed and its value after the last change.
 *
 * @property lastValue the new value as text; lists and maps only say "changed" (they may hold names
 *   or device addresses)
 */
@Serializable
data class SettingUsage(val changes: Int = 0, val lastValue: String = "")

/**
 * Usage statistics for later UI work (inbox/vapo-app#3): which screens, which ways of doing a thing,
 * which settings, where people turn back. Only counters, no timeline, no device addresses, no
 * workflow names. They stay in the app and leave it only when the user copies them or in a backup
 * ([sunny.app.sb.vapo.app.Backup.usage]).
 *
 * Keys are logical and stable ("screen.history.stats", "target.notification"), not code names, so a
 * redesign can be compared with the numbers before it.
 *
 * @property since wall clock time of the first count (or of the last reset)
 * @property firstVersion app version at [since]
 */
@Serializable
data class UsageStats(
    /** Local midnight of the day the counting began, 0 = not yet. Never the time of day: the privacy policy promises that. */
    val since: Long = 0,
    val firstVersion: String = "",
    val screens: Map<String, ScreenUsage> = emptyMap(),
    val actions: Map<String, Int> = emptyMap(),
    val settings: Map<String, SettingUsage> = emptyMap(),
) {
    /** Nothing counted yet. */
    val isEmpty: Boolean get() = screens.isEmpty() && actions.isEmpty() && settings.isEmpty()
}

/**
 * Counts screen visits, actions and setting changes into [UsageStats] and stores them in [FILE].
 *
 * Writes are debounced ([SAVE_DELAY_MS]) and forced when the app goes to the background. Switched off
 * by [enabled]: nothing is counted (what is stored stays until [reset]). What is counted before [load] has
 * finished is added to the loaded counts, see [StoredDocument].
 *
 * Threads: [action] and [settingsChanged] may come from anywhere (BLE callbacks, broadcast receivers);
 * [screen], [background] and [foreground] come from the main thread.
 *
 * @param appVersion stored as [UsageStats.firstVersion] when counting starts
 * @param clock wall clock in milliseconds
 */
class UsageTracker(
    store: TextStore,
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean = { true },
    private val appVersion: String = "",
    private val clock: () -> Long = { sunny.app.sb.vapo.util.currentTimeMillis() },
    /** Keeps a damaged file before the defaults are written over it (inbox/vapo-app#100). */
    damaged: DamagedFiles = DamagedFiles(store),
    /** Told when reading or saving fails (inbox/vapo-app#138). */
    problems: StorageProblems = StorageProblems(),
) {
    private val document = StoredDocument(store, scope, StoredData.Usage, FILE, UsageStats(), UsageStats.serializer(), damaged, problems)

    /** The counts so far. */
    val stats: StateFlow<UsageStats> = document.view { it }

    private var saveJob: Job? = null

    /** Screen shown now, when it was entered (or the app came back), and its time so far in this visit. */
    private var currentScreen: String? = null
    private var enteredAt = 0L
    private var visitMs = 0L
    private var inForeground = true

    /** The last counted action, to fold a drag or a held button into one count. */
    private var lastAction: String? = null
    private var lastActionAt = 0L

    suspend fun load() {
        var hadTime = false
        document.load(fresh = { UsageStats() }, migrate = { stored -> stored.withoutTime().also { hadTime = it != stored } })
        // Versions before 1.0 stored the moment; it goes at once, also while the counting is off
        if (hadTime)
            document.save()
    }

    /**
     * The screen [key] is shown now. The previous screen gets its time; a visit shorter than
     * [QUICK_EXIT_MS] counts as a quick exit. The same key again changes nothing.
     */
    fun screen(key: String) {
        if (key == currentScreen)
            return
        closeVisit()
        currentScreen = key
        enteredAt = clock()
        visitMs = 0
        if (enabled())
            record { it.copy(screens = it.screens.bump(key, ScreenUsage()) { s -> s.copy(opens = s.opens + 1) }) }
    }

    /** The app went to the background: the screen time stops and everything is saved now. */
    fun background() {
        if (!inForeground)
            return
        addVisitTime()
        inForeground = false
        saveNow()
    }

    /** The app is visible again: the screen time of the same visit goes on. */
    fun foreground() {
        if (inForeground)
            return
        inForeground = true
        enteredAt = clock()
    }

    /**
     * The user did [key] (e.g. "target.dial", "workflow.start.widget"). Repeats of the same key
     * within [REPEAT_MS] count once: a drag over the dial or a held ± button is one use.
     */
    fun action(key: String) {
        if (!enabled())
            return
        val now = clock()
        if (key == lastAction && now - lastActionAt < REPEAT_MS) {
            lastActionAt = now
            return
        }
        lastAction = key
        lastActionAt = now
        record { it.copy(actions = it.actions + (key to (it.actions[key] ?: 0) + 1)) }
    }

    /** Counts every setting that differs between [old] and [new] (see [changedSettings]). */
    fun settingsChanged(old: AppSettings, new: AppSettings) {
        if (!enabled() || old == new)
            return
        val changed = changedSettings(old, new)
        if (changed.isEmpty())
            return
        record { st ->
            var settings = st.settings
            changed.forEach { (path, value) -> settings = settings.bump(path, SettingUsage()) { SettingUsage(it.changes + 1, value) } }
            st.copy(settings = settings)
        }
    }

    /** Forgets all counts; counting starts again with the screen shown now. */
    fun reset() {
        val now = clock()
        document.update { UsageStats(since = now, firstVersion = appVersion).withoutTime() }
        currentScreen = null
        saveNow()
    }

    /** Takes over the counts of a backup in place of the own ones; counting goes on from there. */
    fun restore(stats: UsageStats) {
        document.update { stats.withoutTime() }
        document.save()
    }

    /** Waits until every change is on the disk; false = that failed, it is tried again later. */
    suspend fun flush(): Boolean = document.files.flush()

    /** The counts as JSON text, for copying (time of the current visit included). */
    fun export(): String {
        addVisitTime()
        return VapoJson.encodeToString(UsageStats.serializer(), stats.value)
    }

    /** Adds the time of the current visit and judges it as a quick exit or not. */
    private fun closeVisit() {
        val key = currentScreen ?: return
        addVisitTime()
        if (enabled() && visitMs < QUICK_EXIT_MS)
            record { it.copy(screens = it.screens.bump(key, ScreenUsage()) { s -> s.copy(quickExits = s.quickExits + 1) }) }
    }

    /** Books the time since [enteredAt] to the current screen. */
    private fun addVisitTime() {
        val key = currentScreen ?: return
        if (!inForeground)
            return
        val now = clock()
        val elapsed = (now - enteredAt).coerceAtLeast(0)
        enteredAt = now
        visitMs += elapsed
        if (enabled() && elapsed > 0)
            record(save = false) { it.copy(screens = it.screens.bump(key, ScreenUsage()) { s -> s.copy(totalMs = s.totalMs + elapsed) }) }
    }

    /** Applies [change] (starting the statistics on the first count) and schedules a save. */
    private fun record(save: Boolean = true, change: (UsageStats) -> UsageStats) {
        val now = clock()
        document.update { st ->
            // Asked again for the repetition after loading: only then the setting is known
            if (enabled()) change(if (st.since == 0L) st.copy(since = now, firstVersion = appVersion).withoutTime() else st)
            else st
        }
        if (save)
            scheduleSave()
    }

    private fun scheduleSave() {
        if (saveJob?.isActive == true)
            return
        saveJob = scope.launch {
            delay(SAVE_DELAY_MS)
            document.save()
        }
    }

    private fun saveNow() {
        saveJob?.cancel()
        document.save()
    }

    companion object {
        const val FILE = "usage.json"

        /** A visit shorter than this counts as a quick exit. */
        const val QUICK_EXIT_MS = 2_000L

        /** Repeats of the same action within this time count once. */
        const val REPEAT_MS = 1_500L

        /** Counts are written at most this often (and always when the app goes to the background). */
        const val SAVE_DELAY_MS = 10_000L
    }
}

/** With only the day in [UsageStats.since]. */
private fun UsageStats.withoutTime(): UsageStats = if (since == 0L) this else copy(since = DayKey.of(since).epoch())

/** Applies [change] to the entry [key] of a counter map ([empty] when there is none yet). */
private fun <T> Map<String, T>.bump(key: String, empty: T, change: (T) -> T): Map<String, T> =
    this + (key to change(this[key] ?: empty))

/** Settings that are not choices of the user (remembered devices) and are not counted. */
private val IGNORED_SETTINGS = setOf(
    "knownDevices",
    // The folder address may contain an account name; the rest is bookkeeping, not a choice
    "autoBackup.folderUri", "autoBackup.folderName", "autoBackup.lastAt", "autoBackup.lastHash", "autoBackup.lastError",
    "autoBackup.sync.since", "autoBackup.sync.firstDone", "autoBackup.sync.lastAt", "autoBackup.sync.lastFileAt",
    "autoBackup.sync.lastChangeAt", "autoBackup.sync.lastChange", "autoBackup.sync.lastError",
    "autoBackup.sync.skipped",
    // Deletion markers of the history sync: bookkeeping that follows deleting a balloon (inbox/vapo-app#128)
    "deletedBalloons",
    // Goes away together with choosing the limit, which is counted
    "history.curveLimitLost",
)

/**
 * Settings that are counted as a whole: lists and maps keyed by device address or holding names.
 * Only "changed" is stored as their value.
 */
private val WHOLE_SETTINGS = setOf("maintenance", "widgetHidden", "widgetDevices", "balloons", "quickTemps", "manualBalloonId", "safety.maxTargetC")

/**
 * The settings that differ between [old] and [new], as path ("history.runLog", "theme.seedColor")
 * to new value. Works on the JSON tree, so every setting added later is counted without extra code.
 */
fun changedSettings(old: AppSettings, new: AppSettings): Map<String, String> {
    val before = flattenSettings(VapoJson.encodeToJsonElement(AppSettings.serializer(), old))
    val after = flattenSettings(VapoJson.encodeToJsonElement(AppSettings.serializer(), new))
    return (before.keys + after.keys)
        .filter { before[it] != after[it] }
        .associateWith { path -> after[path]?.let { if (it.startsWith(WHOLE_PREFIX)) "changed" else it }.orEmpty() }
}

/** Marks a value compared as a whole; only "changed" is stored for it. */
private const val WHOLE_PREFIX = "\u0000whole:"

/** Leaf values of the settings tree by path; [WHOLE_SETTINGS] and arrays become one value. */
private fun flattenSettings(element: JsonElement, path: String = "", into: MutableMap<String, String> = mutableMapOf()): Map<String, String> {
    when {
        path in IGNORED_SETTINGS -> Unit
        path in WHOLE_SETTINGS || element is JsonArray ->
            into[path] = WHOLE_PREFIX + element.toString()
        element is JsonObject ->
            element.forEach { (name, child) -> flattenSettings(child, if (path.isEmpty()) name else "$path.$name", into) }
        element is JsonNull -> into[path] = "null"
        element is JsonPrimitive -> into[path] = element.content.take(MAX_VALUE_LENGTH)
    }
    return into
}
