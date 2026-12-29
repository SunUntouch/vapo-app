package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.settings.MaintenanceTask
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.util.formatDurationReadable
import kotlin.random.Random

/** One day in milliseconds, for tasks counted in days. */
const val DAY_MS = 86_400_000L

/**
 * Where a maintenance task stands. [used] is what has passed since it was last done, in the base
 * amount of the task's unit: heating seconds, elapsed milliseconds or a number of sessions.
 */
data class MaintenanceStatus(val task: MaintenanceTask, val used: Long) {

    /** The interval in the same base amount as [used]. */
    val dueAmount: Long get() = when (task.unit) {
        MaintenanceUnit.HeatingHours -> task.every * 3_600L
        MaintenanceUnit.Days -> task.every * DAY_MS
        MaintenanceUnit.Sessions -> task.every.toLong()
    }

    val due: Boolean get() = used >= dueAmount

    /** 0..1 of the interval (more than 1 when overdue). */
    val progress: Float get() = if (dueAmount <= 0) 1f else used / dueAmount.toFloat()

    /** [used] for people: "2 h 30 min" heated, "3" days or "2" sessions (the unit word comes from the strings). */
    val usedText: String get() = when (task.unit) {
        MaintenanceUnit.HeatingHours -> formatDurationReadable(used.toInt())
        MaintenanceUnit.Days -> (used / DAY_MS).toString()
        MaintenanceUnit.Sessions -> used.toString()
    }
}

/** The sessions of the device at [address] that started after [since]. */
private fun sessionsOf(sessions: List<SessionSummary>, address: String, since: Long) =
    sessions.filter { it.address == address && it.startedAt >= since }

/**
 * Heating seconds of the device at [address] in the sessions that started after [since] (a session
 * that was running while the task was done does not count). The running session is in the history
 * too, so the count is up to date.
 */
fun heatingSince(sessions: List<SessionSummary>, address: String, since: Long): Int =
    sessionsOf(sessions, address, since).sumOf { it.stats.heatingSec }

/** Number of sessions of the device at [address] that started after [since] (the running one included). */
fun sessionsSince(sessions: List<SessionSummary>, address: String, since: Long): Int =
    sessionsOf(sessions, address, since).size

/**
 * Milliseconds from [since] to [now]. [since] = 0 ("count the whole history") starts at the first
 * session of the device; without any session nothing has passed yet.
 */
fun timeSince(sessions: List<SessionSummary>, address: String, since: Long, now: Long): Long {
    val start = if (since > 0) since else sessionsOf(sessions, address, 0).minOfOrNull { it.startedAt } ?: now
    return (now - start).coerceAtLeast(0)
}

/** The status of every task of [address] at [now]. */
fun maintenanceOf(tasks: List<MaintenanceTask>, sessions: List<SessionSummary>, address: String, now: Long): List<MaintenanceStatus> =
    tasks.map { task ->
        val used = when (task.unit) {
            MaintenanceUnit.HeatingHours -> heatingSince(sessions, address, task.doneAt).toLong()
            MaintenanceUnit.Days -> timeSince(sessions, address, task.doneAt, now)
            MaintenanceUnit.Sessions -> sessionsSince(sessions, address, task.doneAt).toLong()
        }
        MaintenanceStatus(task, used)
    }

/** Suggested tasks for a [model], counted from [now] on. The Volcano also gets the water of a water filter. */
@Suppress("MagicNumber") // default intervals of the maintenance tasks
fun suggestedMaintenance(model: DeviceModel, s: Strings, now: Long): List<MaintenanceTask> {
    fun task(name: String, every: Int, unit: MaintenanceUnit = MaintenanceUnit.HeatingHours) =
        MaintenanceTask(newMaintenanceId(), name, every, doneAt = now, unit = unit)
    return when (model) {
        DeviceModel.Venty -> listOf(task(s.taskCleanScreens, 10), task(s.taskCleanCooling, 20))
        else -> listOf(task(s.taskCleanChamber, 10), task(s.taskCleanScreens, 20), task(s.taskChangeFilterWater, 3, MaintenanceUnit.Sessions))
    }
}

/** What the suggestion [Strings.taskChangeFilterWater] was called before 1.0. */
private val oldFilterWaterNames = setOf("change the bong water", "bongwasser wechseln")

/**
 * The suggestions for [model] that [existing] does not have yet (compared by name, ignoring case),
 * so "add suggestions" can bring new ones (e.g. the water of the water filter) without doubling the old ones. A task keeps the name it
 * was made with, so the names of all languages count (inbox/vapo-app#150), also those from before 1.0.
 */
fun missingSuggestions(existing: List<MaintenanceTask>, model: DeviceModel, s: Strings, now: Long): List<MaintenanceTask> {
    val names = existing.map { it.name.trim().lowercase() }.map { if (it in oldFilterWaterNames) En.taskChangeFilterWater.lowercase() else it }.toSet()
    val inAllLanguages = listOf(En, De).map { suggestedMaintenance(model, it, now) }
    return suggestedMaintenance(model, s, now).filterIndexed { i, _ -> inAllLanguages.none { it[i].name.lowercase() in names } }
}

@Suppress("MagicNumber") // default intervals of the maintenance tasks
fun newMaintenanceId(): String = Random.nextLong().toULong().toString(36)
