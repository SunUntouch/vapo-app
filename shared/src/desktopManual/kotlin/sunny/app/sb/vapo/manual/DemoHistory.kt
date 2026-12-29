package sunny.app.sb.vapo.manual

import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionEvent
import sunny.app.sb.vapo.history.SessionMarker
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.workflow.Workflow

/*
 * Fixed example sessions for the history pictures: computed, not recorded, so every run gets the
 * same curves, times and key figures. All times lie before the fixed "now" of the render task.
 */

/**
 * One example session.
 *
 * @property daysAgo day relative to "now" (0 = today), [hour]:[minute] local start time
 * @property targets target changes: second since the start → °C (the first one at second 0)
 * @property pumps pump phases: start second → length in seconds
 */
internal data class DemoSessionSpec(
    val daysAgo: Int,
    val hour: Int,
    val minute: Int,
    val model: DeviceModel,
    val minutes: Int,
    val targets: List<Pair<Int, Double>>,
    val pumps: List<Pair<Int, Int>> = emptyList(),
    val workflow: Workflow? = null,
    val rating: Int = 0,
    val note: String = "",
)

/** Heating and cooling of the example curves in °C per second (close to a real Volcano). */
private const val HEAT_RATE = 1.2
private const val COOL_RATE = 0.25
private const val ROOM = 22.0
private const val SAMPLE_SEC = 5

/** Start of the local day [daysAgo] days before [now], plus [hour]:[minute]. */
internal fun localTime(now: Long, daysAgo: Int, hour: Int, minute: Int): Long {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(daysAgo.toLong())
    return day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
}

/** Builds the [Session] of [spec]: samples every few seconds, workflow markers and a run log. */
internal fun DemoSessionSpec.toSession(now: Long, s: Strings, index: Int): Session {
    val start = localTime(now, daysAgo, hour, minute)
    val totalSec = minutes * 60
    // The heater goes off one minute before the end
    val heaterOffSec = totalSec - 60
    val samples = mutableListOf<Sample>()
    var current = ROOM
    var t = 0
    while (t <= totalSec)
    {
        val target = targets.last { it.first <= t }.second
        val heater = t < heaterOffSec
        val pump = pumps.any { (from, length) -> t >= from && t < from + length }
        samples += Sample(t, (current * 10).roundToInt() / 10.0, target, heater, pump)
        current = if (heater) min(target, current + HEAT_RATE * SAMPLE_SEC).let { if (current > target) max(target, current - COOL_RATE * SAMPLE_SEC) else it }
        else max(ROOM, current - COOL_RATE * SAMPLE_SEC)
        t += SAMPLE_SEC
    }
    val address = if (model == DeviceModel.Venty) DemoBlePlatform.VENTY_ADDRESS else DemoBlePlatform.VOLCANO_ADDRESS
    val markers = workflow?.let { w ->
        // One marker per step, at the target changes and pump phases of the spec
        val stepTimes = (targets.map { it.first } + pumps.map { it.first }).sorted()
        w.steps.take(stepTimes.size).mapIndexed { i, step -> SessionMarker(stepTimes[i], w.name, i, step) }
    }.orEmpty()
    return Session(
        id = "manual-$index",
        address = address,
        label = s.modelName(model),
        model = model,
        startedAt = start,
        endedAt = start + totalSec * 1000L,
        samples = samples,
        markers = markers,
        events = events(heaterOffSec, totalSec),
    )
}

/** The run log of a session: connection, heater, targets (sent by the workflow or set by hand) and pump. */
private fun DemoSessionSpec.events(heaterOffSec: Int, totalSec: Int): List<SessionEvent> {
    val list = mutableListOf(SessionEvent(0, EventKind.Connected))
    fun at(sec: Int, ms: Int = 0) = sec * 1000L + ms
    list += SessionEvent(at(2), EventKind.ManualHeater, number = 1)
    list += SessionEvent(at(2, 400), EventKind.DeviceHeater, number = 1)
    if (workflow != null)
        list += SessionEvent(at(3), EventKind.RunStart, text = workflow.name, number = workflow.steps.size.toLong())
    targets.forEachIndexed { i, (sec, celsius) ->
        val second = max(sec, 3) + 1
        if (workflow != null)
        {
            list += SessionEvent(at(second), EventKind.TargetSent, celsius = celsius)
            list += SessionEvent(at(second, 600), EventKind.TargetConfirmed, celsius = celsius, number = 1, ms = 600)
        }
        else
            list += SessionEvent(at(second), EventKind.ManualTarget, celsius = celsius)
        list += SessionEvent(at(second, 700 + i), EventKind.DeviceTarget, celsius = celsius)
    }
    pumps.forEach { (from, length) ->
        val kind = if (workflow != null) EventKind.DevicePump else EventKind.ManualPump
        list += SessionEvent(at(from), kind, number = 1)
        list += SessionEvent(at(from + length), kind, number = 0)
    }
    if (workflow != null)
        list += SessionEvent(at(pumps.lastOrNull()?.let { it.first + it.second + 1 } ?: heaterOffSec), EventKind.RunFinished, text = workflow.name)
    list += SessionEvent(at(heaterOffSec), EventKind.ManualHeater, number = 0)
    list += SessionEvent(at(heaterOffSec, 400), EventKind.DeviceHeater, number = 0)
    list += SessionEvent(at(totalSec), EventKind.Disconnected)
    return list.sortedBy { it.t }
}

/**
 * The example history: a few sessions today and yesterday (stars, one note, one with a workflow)
 * and regular evening sessions earlier in the month for the statistics.
 */
internal fun demoSessionSpecs(stairs: Workflow?, note: String): List<DemoSessionSpec> {
    val volcano = DeviceModel.VolcanoHybrid
    val recent = listOf(
        DemoSessionSpec(
            0, 17, 5, volcano, 14,
            targets = listOf(0 to 175.0, 200 to 185.0, 330 to 195.0),
            pumps = listOf(150 to 30, 280 to 30, 420 to 30),
            workflow = stairs, rating = 4, note = note,
        ),
        DemoSessionSpec(0, 14, 20, volcano, 22, targets = listOf(0 to 185.0, 600 to 190.0), pumps = listOf(240 to 12, 420 to 10, 700 to 14, 900 to 10), rating = 3),
        DemoSessionSpec(1, 21, 10, DeviceModel.Venty, 9, targets = listOf(0 to 180.0, 240 to 190.0), rating = 5),
        DemoSessionSpec(1, 19, 0, volcano, 18, targets = listOf(0 to 190.0), pumps = listOf(200 to 15, 400 to 12, 650 to 15)),
    )
    // Earlier this month: evenings on most days, lengths and targets in a fixed pattern
    val earlier = (2..12).filter { it % 4 != 1 }.map { daysAgo ->
        val target = listOf(180.0, 185.0, 190.0, 195.0)[daysAgo % 4]
        DemoSessionSpec(
            daysAgo, 18 + daysAgo % 4, (daysAgo * 7) % 60,
            if (daysAgo % 5 == 0) DeviceModel.Venty else volcano,
            12 + (daysAgo * 5) % 20,
            targets = listOf(0 to target),
            pumps = listOf(200 to 12, 380 to 12),
            rating = daysAgo % 6,
        )
    }
    return recent + earlier
}

/** Stores the example sessions in [repo] with their stars and notes. */
internal fun SessionRepository.addDemoSessions(now: Long, s: Strings, stairs: Workflow?, note: String) {
    demoSessionSpecs(stairs, note).forEachIndexed { i, spec ->
        val session = spec.toSession(now, s, i)
        save(session)
        if (spec.rating > 0 || spec.note.isNotEmpty())
            annotate(session.id, spec.note, spec.rating)
    }
}
