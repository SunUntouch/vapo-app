package sunny.app.sb.vapo.history

import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.i18n.dateParts
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.storage.MAX_REPLACED
import sunny.app.sb.vapo.storage.TolerantList
import sunny.app.sb.vapo.util.fmtShort
import sunny.app.sb.vapo.workflow.StepSerializer
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * One measuring point of a session.
 *
 * @property t seconds since the start of the session
 * @property current current temperature in °C (null for the Venty, which never reports it)
 * @property target target temperature in °C
 */
@Serializable
data class Sample(
    val t: Int,
    val current: Double? = null,
    val target: Double? = null,
    val heater: Boolean = false,
    val pump: Boolean = false,
)

/**
 * A workflow step that began at [t] (seconds since the session start).
 *
 * @property runStart true when this step starts a new run (first entry of the execution plan),
 *   false for later steps and for jumps back by a repeat; null in sessions saved before this
 *   field existed, which fall back to `stepIndex == 0`.
 */
@Serializable
data class SessionMarker(
    val t: Int,
    val workflow: String,
    val stepIndex: Int,
    @Serializable(with = StepSerializer::class) val step: WorkflowStep,
    val runStart: Boolean? = null,
) {
    /** Whether this marker counts as the start of a workflow run. */
    val startsRun: Boolean get() = runStart ?: (stepIndex == 0)
}

/**
 * A session: the time one device was connected (short drops included), with its temperature
 * course and the workflow steps that ran. Only sessions in which the heater was on are kept.
 *
 * @property label name of the device at that time (own name or model name)
 */
@Serializable
data class Session(
    val id: String,
    val address: String,
    val label: String,
    val model: DeviceModel,
    val startedAt: Long,
    val endedAt: Long,
    val samples: List<Sample> = emptyList(),
    val markers: List<SessionMarker> = emptyList(),
    /** Hose hits ("hit" button), seconds since the session start. */
    val hits: List<Int> = emptyList(),
    /** Run log: what the app did and what the device reported, in milliseconds (see [RunLog]). */
    @Serializable(with = TolerantList::class) val events: List<SessionEvent> = emptyList(),
) {
    val durationSec: Int get() = ((endedAt - startedAt) / 1000).toInt()
    val heated: Boolean get() = samples.any { it.heater }

    /** Key figures of the session; computed from the samples. */
    fun stats(): SessionStats {
        // Each sample's state holds until the next sample: a pair of the sample and those seconds
        val spans = samples.zipWithNext { a, b -> a to (b.t - a.t) }
        val heating = spans.filter { (a, _) -> a.heater }
        val readings = samples.filter { it.heater }.mapNotNull { it.current }
        // The local date and hour are looked up once per quarter of an hour, not per sample: hours of recording have
        // thousands, and the page of the running session needs this every 2 s
        val perQuarter = heating.secondsPer { a -> timeOf(a) / QUARTER_HOUR_MS }.map { (quarter, seconds) -> dateParts(quarter * QUARTER_HOUR_MS) to seconds }
        return SessionStats(
            durationSec = durationSec,
            heatingSec = heating.sumOf { it.second },
            pumpSec = spans.filter { (a, _) -> a.pump }.sumOf { it.second },
            pumpPhases = samples.indices.count { i -> samples[i].pump && (i == 0 || !samples[i - 1].pump) },
            avgTemp = if (readings.isNotEmpty()) readings.sum() / readings.size else null,
            maxTemp = samples.mapNotNull { it.current }.maxOrNull(),
            maxTarget = samples.filter { it.heater }.mapNotNull { it.target }.maxOrNull(),
            workflows = markers.map { it.workflow }.distinct(),
            // Heating time per (rounded) target, for the favorite temperatures
            targetSeconds = heating.secondsPer { a -> a.target?.roundToInt()?.toString() },
            exactTargetSeconds =
                if (heating.all { (a, _) -> a.target == null || a.target % 1.0 == 0.0 }) emptyMap()
                else heating.secondsPer { a -> a.target?.fmtShort() },
            // Heating time per weekday and hour of the day ("weekday-hour", local time)
            hourSeconds = perQuarter.secondsPer { p -> "${p.weekday}-${p.hour}" },
            // And per calendar day and hour, for the calendar and day × hour heat maps
            dayHourSeconds = perQuarter.secondsPer { p -> dayHourKey(DayKey(p.year, p.month, p.day), p.hour) },
            // A run starts with its first plan entry; a repeat jumping back to step 1 is no new run
            workflowRuns = markers.filter { it.startsRun }.groupingBy { it.workflow }.eachCount(),
            hits = hits.size,
        )
    }

    /** Wall-clock time of [sample]. */
    private fun timeOf(sample: Sample): Long = startedAt + sample.t * 1000L

    /** The session without its samples, for the session list. */
    fun summary() = SessionSummary(id, address, label, model, startedAt, endedAt, stats())
}

/** Within a quarter of an hour the local hour never changes: all time zones are whole quarters away from UTC. */
private const val QUARTER_HOUR_MS = 15 * 60_000L

/** Sums the seconds of [this] (e.g. sample, seconds) spans per [key] of the first part; a null key is not counted. */
private fun <T, K : Any> List<Pair<T, Int>>.secondsPer(key: (T) -> K?): Map<K, Int> =
    mapNotNull { (part, seconds) -> key(part)?.let { it to seconds } }
        .groupingBy { it.first }
        .fold(0) { sum, (_, seconds) -> sum + seconds }

/** Key figures of a session. Temperatures in °C; [avgTemp] only counts while the heater was on. */
@Serializable
data class SessionStats(
    val durationSec: Int,
    val heatingSec: Int,
    val pumpSec: Int,
    val pumpPhases: Int,
    val avgTemp: Double? = null,
    val maxTemp: Double? = null,
    val maxTarget: Double? = null,
    val workflows: List<String> = emptyList(),
    /** Heating seconds per target temperature (°C, rounded, as text key for JSON). */
    val targetSeconds: Map<String, Int> = emptyMap(),
    /**
     * [targetSeconds] with the targets in tenths, only when one is no whole °C (set in °F: 359 and 360 °F are both 182 °C).
     * A value of its own, because older versions of the app read [targetSeconds] as whole numbers. See [secondsPerTarget].
     */
    val exactTargetSeconds: Map<String, Int> = emptyMap(),
    /** How often each workflow was started in the session. */
    val workflowRuns: Map<String, Int> = emptyMap(),
    /** Heating seconds per local weekday (1 = Monday) and hour, key "weekday-hour" (e.g. "5-20"). */
    val hourSeconds: Map<String, Int> = emptyMap(),
    /**
     * Heating seconds per local calendar day and hour, key "year-month-day-hour" (see [dayHourKey]).
     * Missing in sessions stored before v0.25 (they are filled in from the stored curve on load).
     */
    val dayHourSeconds: Map<String, Int> = emptyMap(),
    /** Hose hits in the session. */
    val hits: Int = 0,
)

/** Entry of the session list (the samples stay in their own file). */
@Serializable
data class SessionSummary(
    val id: String,
    val address: String,
    val label: String,
    val model: DeviceModel,
    val startedAt: Long,
    val endedAt: Long,
    val stats: SessionStats,
    /** The temperature curve is still stored (only the newest sessions keep it, see SessionRepository). */
    val hasCurve: Boolean = true,
    /** The user's note (e.g. strain, effect, taste); "" = none. */
    val note: String = "",
    /** The user's rating, 1–5 stars; 0 = not rated. */
    val rating: Int = 0,
    /**
     * Last change of [note] or [rating] by the user, or when the session came back after a deletion (epoch ms);
     * 0 = never (also every summary stored before inbox/vapo-app#128). For the history sync; made by
     * [sunny.app.sb.vapo.storage.ChangeTimes].
     */
    val changedAt: Long = 0,
    /**
     * Last change of [note], null = the same as [changedAt]. Note and rating have times of their own, because a change of one only
     * carries the other along (inbox/vapo-app#141).
     */
    val noteAt: Long? = null,
    /** Last change of [rating], null = the same as [changedAt]. */
    val ratingAt: Long? = null,
    /**
     * The times of the notes and ratings this one replaced, newest first, at most [MAX_REPLACED]. With them the history
     * sync tells a later note from one written on the other device at the same time (inbox/vapo-app#141).
     */
    val replaced: List<Long> = emptyList(),
    /** End of the stored curve when it covers only the first part of the session, null = all of it. The history sync completes it. */
    val curveUntil: Long? = null,
) {
    /** The times of this note and rating and of those they replaced, newest first. */
    val versions: List<Long> get() = (listOf(changedAt, noteVersion, ratingVersion) + replaced).distinct()

    /** Names the version of the note. */
    val noteVersion: Long get() = noteAt ?: changedAt

    /** The time of the last change of the rating. */
    val ratingVersion: Long get() = ratingAt ?: changedAt

    /** How far the curve goes; a summary without one is less than any. */
    val curveEnd: Long get() = if (hasCurve) curveUntil ?: endedAt else Long.MIN_VALUE

    /** This summary as the user's change of [old] at [at]; what is the same as in [old] keeps its time. */
    fun changedFrom(old: SessionSummary, at: Long): SessionSummary = copy(
        changedAt = at,
        noteAt = old.noteVersion.takeIf { note == old.note },
        ratingAt = old.ratingVersion.takeIf { rating == old.rating },
        replaced = old.versions.take(MAX_REPLACED),
    )

    /** These key figures with the note and rating of [other]. */
    fun withNoteOf(other: SessionSummary): SessionSummary =
        copy(
            note = other.note, rating = other.rating,
            changedAt = other.changedAt, noteAt = other.noteAt, ratingAt = other.ratingAt, replaced = other.replaced,
        )

    /** This summary with [curve] as its stored curve, null = none came along. */
    fun withCurve(curve: Session?): SessionSummary {
        val has = hasCurve && curve != null
        return copy(hasCurve = has, curveUntil = curve?.endedAt?.takeIf { has && it < endedAt })
    }

    /**
     * This summary with the curve that [version] of the same session has. One that covers only a first part stays, marked with
     * [curveUntil]: the pages say how far it goes, which is more than no curve at all (inbox/vapo-app#152).
     */
    fun withCurveOf(version: SessionSummary): SessionSummary =
        copy(hasCurve = version.hasCurve, curveUntil = version.curveEnd.takeIf { version.hasCurve && it < endedAt })
}
