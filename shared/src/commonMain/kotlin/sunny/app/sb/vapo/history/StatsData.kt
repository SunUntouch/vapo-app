package sunny.app.sb.vapo.history

import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.dateParts
import sunny.app.sb.vapo.i18n.epochOfDate
import kotlin.math.roundToInt

private const val DAYS_PER_WEEK = 7

/** The time span the statistics show. */
enum class StatsPeriod { Week, Month, Year, All }

/** A span of local time, [from] inclusive, [to] exclusive (epoch milliseconds). */
data class StatsRange(val period: StatsPeriod, val from: Long, val to: Long)

/** A local calendar day. */
data class DayKey(val year: Int, val month: Int, val day: Int) : Comparable<DayKey> {
    override fun compareTo(other: DayKey): Int = compareValuesBy(this, other, { it.year }, { it.month }, { it.day })

    /** Local midnight of the day. */
    fun epoch(): Long = epochOfDate(year, month, day)

    /** The day after (calendar arithmetic, so DST and month ends are right). */
    fun next(): DayKey = of(epochOfDate(year, month, day + 1))

    companion object {
        fun of(epochMs: Long): DayKey = dateParts(epochMs).let { DayKey(it.year, it.month, it.day) }
    }
}

/**
 * The period [offset] steps back from [now] (0 = the current week / month / year). [StatsPeriod.All]
 * runs from the day of [earliest] (or [now]) to the end of today.
 */
fun statsRange(period: StatsPeriod, offset: Int, now: Long, earliest: Long?): StatsRange {
    val p = dateParts(now)
    return when (period) {
        StatsPeriod.Week -> {
            // Weeks start on Monday
            val monday = p.day - (p.weekday - 1) + 7 * offset
            StatsRange(period, epochOfDate(p.year, p.month, monday), epochOfDate(p.year, p.month, monday + DAYS_PER_WEEK))
        }
        StatsPeriod.Month -> StatsRange(period, epochOfDate(p.year, p.month + offset, 1), epochOfDate(p.year, p.month + offset + 1, 1))
        StatsPeriod.Year -> StatsRange(period, epochOfDate(p.year + offset, 1, 1), epochOfDate(p.year + offset + 1, 1, 1))
        StatsPeriod.All -> {
            val first = DayKey.of(earliest ?: now)
            StatsRange(period, first.epoch(), epochOfDate(p.year, p.month, p.day + 1))
        }
    }
}

private const val WEEK_MS = 7 * 86_400_000L

/**
 * Steps back (0 or negative, as for [statsRange]) to the newest period of this kind that holds a
 * session or heating time, so the statistics do not open on an empty week or month. 0 without any
 * data and for [StatsPeriod.All].
 *
 * @param heat the [heatIndex] of [sessions]; a session over midnight also fills the next day
 */
fun latestPeriodWithData(sessions: List<SessionSummary>, heat: HeatIndex, period: StatsPeriod, now: Long): Int {
    val newest = listOfNotNull(sessions.maxOfOrNull { it.startedAt }, heat.days.maxOrNull()?.epoch()).maxOrNull() ?: return 0
    val then = dateParts(newest)
    val today = dateParts(now)
    val offset = when (period) {
        StatsPeriod.Week -> {
            // Between the two Mondays; rounded, as a week with a clock change is not exactly 7 days long
            val between = statsRange(period, 0, newest, null).from - statsRange(period, 0, now, null).from
            (between / WEEK_MS.toDouble()).roundToInt()
        }
        StatsPeriod.Month -> (then.year - today.year) * 12 + (then.month - today.month)
        StatsPeriod.Year -> then.year - today.year
        StatsPeriod.All -> 0
    }
    // Never into the future (a clock that was set back)
    return offset.coerceAtMost(0)
}

/** The days of `range`, in order. */
fun StatsRange.days(): List<DayKey> {
    val days = mutableListOf<DayKey>()
    var d = DayKey.of(from)
    while (d.epoch() < to) {
        days += d
        d = d.next()
    }
    return days
}

/**
 * Heating seconds per local day and hour of the day, over all sessions: the base of the heat maps
 * and the "heating time over time" bars. Older sessions without the per-hour detail count with all
 * their heating time at the hour they started.
 */
class HeatIndex(private val byDay: Map<DayKey, IntArray>) {
    /** Heating seconds of [day] in [hour] (0–23). */
    fun at(day: DayKey, hour: Int): Int = byDay[day]?.get(hour) ?: 0

    /** Heating seconds of the whole [day]. */
    fun day(day: DayKey): Int = byDay[day]?.sum() ?: 0

    /** Heating seconds in [range]. */
    fun sum(range: StatsRange): Int = byDay.entries.sumOf { (d, hours) -> if (d.epoch() in range.from until range.to) hours.sum() else 0 }

    /** Days with heating, for the year × month map. */
    val days: Set<DayKey> get() = byDay.keys
}

private const val HOUR_MS = 3_600_000L

/**
 * Heating seconds of the period before the one [offset] steps back from [now], to compare the two. While the period still
 * runs, only as much of the one before as has passed of it: on the 3rd of a month a whole month before always read
 * "−90 %" (inbox/vapo-app#150). The hour that runs counts with its share.
 */
fun HeatIndex.sumBefore(period: StatsPeriod, offset: Int, now: Long): Int {
    val before = statsRange(period, offset - 1, now, null)
    if (now >= statsRange(period, offset, now, null).to)
        return sum(before)
    val today = DayKey.of(now)
    val passed = statsRange(period, offset, now, null).days().count { it < today }
    // A shorter month before is counted to its end
    val days = before.days()
    val same = days.getOrNull(passed) ?: return sum(before)
    val hour = dateParts(now).hour
    val share = (now - today.epoch()) % HOUR_MS / HOUR_MS.toDouble()
    return days.take(passed).sumOf(::day) + (0 until hour).sumOf { at(same, it) } + (at(same, hour) * share).roundToInt()
}

/** Builds the [HeatIndex] of these sessions. */
fun List<SessionSummary>.heatIndex(): HeatIndex {
    val byDay = mutableMapOf<DayKey, IntArray>()
    forEach { sum ->
        val detail = sum.stats.dayHourSeconds
        if (detail.isEmpty()) {
            if (sum.stats.heatingSec > 0) {
                val p = dateParts(sum.startedAt)
                byDay.getOrPut(DayKey(p.year, p.month, p.day)) { IntArray(24) }[p.hour] += sum.stats.heatingSec
            }
        } else {
            detail.forEach { (key, sec) ->
                parseDayHour(key)?.let { (day, hour) -> byDay.getOrPut(day) { IntArray(24) }[hour] += sec }
            }
        }
    }
    return HeatIndex(byDay)
}

/** Key of [SessionStats.dayHourSeconds]: "year-month-day-hour", e.g. "2026-11-9-20". */
fun dayHourKey(day: DayKey, hour: Int): String = "${day.year}-${day.month}-${day.day}-$hour"

@Suppress("MagicNumber") // the four parts of the key "year-month-day-hour"
private fun parseDayHour(key: String): Pair<DayKey, Int>? {
    val parts = key.split('-').mapNotNull { it.toIntOrNull() }
    if (parts.size != 4 || parts[3] !in 0..23)
        return null
    return DayKey(parts[0], parts[1], parts[2]) to parts[3]
}

/** Group of the session list (newest first). */
sealed interface SessionGroup {
    data object Today : SessionGroup
    data object Yesterday : SessionGroup
    data object ThisWeek : SessionGroup
    data object ThisMonth : SessionGroup
    data class Month(val year: Int, val month: Int) : SessionGroup

    /** Stable text of the group, for saved page state. */
    val key: String
        get() = when (this) {
            Today -> "today"
            Yesterday -> "yesterday"
            ThisWeek -> "week"
            ThisMonth -> "month"
            is Month -> "$year-$month"
        }
}

/** The list group of a session that started at [startedAt], seen from [now]. */
fun sessionGroup(startedAt: Long, now: Long): SessionGroup {
    val today = DayKey.of(now)
    val day = DayKey.of(startedAt)
    val p = dateParts(now)
    val monday = DayKey.of(epochOfDate(p.year, p.month, p.day - (p.weekday - 1)))
    return when {
        day >= today -> SessionGroup.Today
        day == DayKey.of(epochOfDate(p.year, p.month, p.day - 1)) -> SessionGroup.Yesterday
        day >= monday -> SessionGroup.ThisWeek
        day.year == today.year && day.month == today.month -> SessionGroup.ThisMonth
        else -> SessionGroup.Month(day.year, day.month)
    }
}

/** Sort keys of the session list. */
enum class SessionSort { Newest, Duration, Heating, Temperature, Rating }

/** [list] sorted by [sort]; [descending] = biggest / newest first. */
fun sortSessions(list: List<SessionSummary>, sort: SessionSort, descending: Boolean): List<SessionSummary> {
    val sorted = when (sort) {
        SessionSort.Newest -> list.sortedBy { it.startedAt }
        SessionSort.Duration -> list.sortedBy { it.stats.durationSec }
        SessionSort.Heating -> list.sortedBy { it.stats.heatingSec }
        // The Venty has no current temperature: its highest target counts
        SessionSort.Temperature -> list.sortedBy { it.stats.maxTemp ?: it.stats.maxTarget ?: 0.0 }
        // Equal ratings: the newer one counts as "more"
        SessionSort.Rating -> list.sortedWith(compareBy({ it.rating }, { it.startedAt }))
    }
    return if (descending) sorted.reversed() else sorted
}

/** Heating seconds per target (°C), as exact as they are stored. */
fun SessionStats.secondsPerTarget(): Map<Double, Int> =
    exactTargetSeconds.ifEmpty { targetSeconds }.mapNotNull { (key, seconds) -> key.toDoubleOrNull()?.let { it to seconds } }.toMap()

/** Heating seconds of all [sessions] per target as set by the user, in whole degrees of [unit]; the longest first. */
fun secondsPerShownTarget(sessions: List<SessionSummary>, unit: TempUnit): List<Pair<Int, Int>> =
    sessions.flatMap { it.stats.secondsPerTarget().entries }
        .groupBy({ unit.whole(it.key) }, { it.value })
        .map { (target, seconds) -> target to seconds.sum() }
        .sortedByDescending { it.second }

/**
 * Lowest and highest target (°C) the heater worked towards in the session; without that detail the
 * highest target, null if there is none.
 */
fun SessionStats.targetRange(): Pair<Double, Double>? {
    val targets = secondsPerTarget().keys
    if (targets.isEmpty())
        return maxTarget?.let { it to it }
    return targets.min() to targets.max()
}
