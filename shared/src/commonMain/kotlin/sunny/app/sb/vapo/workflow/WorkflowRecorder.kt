package sunny.app.sb.vapo.workflow

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState

/*
 * Recording mode ("concept C" in docs/concepts.md): you operate the device as usual, via the app
 * OR directly on the device, and the app turns that into a workflow.
 *
 * What is recorded are not the button presses in the app but the state changes the device reports.
 * That way operations on the device itself end up in the recording too, and only what the device
 * really accepted is recorded.
 *
 * Two stages, so the logic is testable without a device:
 * 1. [WorkflowRecorder] observes [Vaporizer.state] and collects time-stamped [RecordedEvent]s.
 * 2. [RecordingConverter.toSteps] turns them into a list of steps.
 */

/** An observed event; [atMs] counts from the start of the recording. */
sealed interface RecordedEvent {
    val atMs: Long

    /** The target temperature was changed. */
    data class Target(override val atMs: Long, val celsius: Double) : RecordedEvent

    /** The heat mode was changed (Volcano: only Off/Normal). [target] = target temperature at that moment. */
    data class Mode(override val atMs: Long, val mode: HeatMode, val target: Double?) : RecordedEvent

    data class Pump(override val atMs: Long, val on: Boolean) : RecordedEvent

    /** The device reports "temperature reached" (change from not ready to ready). */
    data class Reached(override val atMs: Long) : RecordedEvent
}

/** Determines the events between two consecutive states. */
internal fun diffStates(prev: VaporizerState, next: VaporizerState, atMs: Long): List<RecordedEvent> = buildList {
    val target = next.targetTemp
    if (target != null && target != prev.targetTemp) add(RecordedEvent.Target(atMs, target))
    if (next.heatMode != prev.heatMode) add(RecordedEvent.Mode(atMs, next.heatMode, next.targetTemp))
    if (next.pumpOn != prev.pumpOn) add(RecordedEvent.Pump(atMs, next.pumpOn))
    if (next.setpointReached && !prev.setpointReached) add(RecordedEvent.Reached(atMs))
}

/**
 * Converts a recording into workflow steps.
 *
 * Rules:
 * - Pauses of at least [MIN_WAIT_MS] between two actions become [WorkflowStep.Wait] (rounded to
 *   seconds). Shorter pauses count as "fiddling" and are dropped.
 * - Heater on becomes [WorkflowStep.SetTarget] with the target temperature of that moment, so the
 *   replay uses the same temperature no matter what is currently set.
 * - If the device reports "reached" after a temperature step before anything else happens, the
 *   step gets "wait until reached". The heat-up time is then **not** stored as a wait, because it
 *   depends on the starting temperature.
 * - Several temperature changes in quick succession (stepper taps, at most [TARGET_SETTLE_MS]
 *   apart) are merged into one.
 * - Pump on … off becomes [WorkflowStep.Pump] with the measured duration. A **target change while
 *   pumping** stays inside the pump step as [WorkflowStep.Pump.during] (the device already heats
 *   towards the next stage while pumping); if the new target is then reached before anything else
 *   happens, a "heat to … (wait until reached)" step follows the pump. Other actions while pumping
 *   (heater, heat mode) split the pump step there. Pump phases less than [MIN_WAIT_MS] apart with
 *   nothing in between are merged into one step (double taps, short state flicker); the last target
 *   set in any of the merged phases still gets the "heat to … (wait until reached)" step.
 * - Target changes while the heater is off are only remembered and used when it is switched on.
 * - The time between the last action and stopping is not stored.
 */
object RecordingConverter {
    const val MIN_WAIT_MS = 3_000L
    const val TARGET_SETTLE_MS = 2_500L

    fun toSteps(initial: VaporizerState, events: List<RecordedEvent>, endMs: Long): List<WorkflowStep> =
        Conversion(initial).run {
            events.forEach { onEvent(it) }
            closePump(endMs)
            steps
        }

    /** One run of [toSteps]: the steps so far and what is still open between the events. */
    private class Conversion(initial: VaporizerState) {
        val steps = mutableListOf<WorkflowStep>()
        /** End of the last action; a pause counts as waiting from here. null = no action yet. */
        private var anchor: Long? = null
        /** Index of a temperature step that may still get "wait until reached". */
        private var pendingTarget: Int? = null
        private var heating = initial.heaterOn
        private var target = initial.targetTemp
        private var pumpSince: Long? = null
        /** Target changes recorded while the current pump phase runs, with ms since its start. */
        private val pumpDuring = mutableListOf<Pair<Long, Double>>()
        /** Target set during the last closed pump phase, waiting for a "reached" to become a wait step. */
        private var targetAfterPump: Double? = null

        init {
            // Initial state: if the device is already heating, the workflow starts with that temperature.
            if (initial.heaterOn) {
                heatOn(0)
                if (initial.setpointReached) {
                    val i = steps.lastIndex
                    steps[i] = (steps[i] as? WorkflowStep.SetTarget)?.copy(waitUntilReached = true) ?: steps[i]
                    pendingTarget = null
                }
                if (initial.heatMode == HeatMode.Boost || initial.heatMode == HeatMode.SuperBoost) {
                    steps += WorkflowStep.SetHeatMode(initial.heatMode)
                }
            }
            if (initial.pumpOn) pumpSince = 0
        }

        fun onEvent(e: RecordedEvent) {
            val since = pumpSince
            // A target change while pumping (and heating) stays inside the pump step
            if (since != null && e is RecordedEvent.Target && heating) {
                targetWhilePumping(since, e)
                return
            }
            // Other actions while pumping split the pump step
            val pumpWasOn = since != null && e !is RecordedEvent.Pump && e !is RecordedEvent.Reached
            if (pumpWasOn) closePump(e.atMs)
            // The target set while pumping was reached right after the pump → wait for it on replay
            if (e is RecordedEvent.Reached && reachedAfterPump(e)) return
            if (e !is RecordedEvent.Reached && e !is RecordedEvent.Pump) targetAfterPump = null

            when (e) {
                is RecordedEvent.Target -> onTarget(e)
                is RecordedEvent.Mode -> onMode(e)
                is RecordedEvent.Pump -> onPump(e)
                is RecordedEvent.Reached -> onReached(e)
            }

            if (pumpWasOn) pumpSince = e.atMs
        }

        private fun add(at: Long, step: WorkflowStep, endAt: Long = at) {
            anchor?.let { a ->
                val gap = at - a
                if (gap >= MIN_WAIT_MS) steps += WorkflowStep.Wait(((gap + 500) / 1000).toInt())
            }
            steps += step
            anchor = endAt
            pendingTarget = null
        }

        private fun seconds(ms: Long) = ((ms + 500) / 1000).toInt()

        /** "During" target changes of the current pump phase, shifted by [offsetMs] (merged phases). */
        private fun during(offsetMs: Long) = pumpDuring.map { (ms, c) -> TimedTarget(seconds(ms + offsetMs), c) }

        fun closePump(at: Long) {
            val since = pumpSince ?: return
            pumpSince = null
            val last = steps.lastOrNull()
            val a = anchor
            if (last is WorkflowStep.Pump && a != null && since - a < MIN_WAIT_MS) {
                // Pump was off only briefly (double tap, state flicker) → one continuous pump step
                val offset = last.seconds * 1000L + (since - a)
                steps[steps.lastIndex] = WorkflowStep.Pump(last.seconds + seconds((since - a) + (at - since)), last.during + during(offset))
                anchor = at
                pendingTarget = null
                // Keep the target set in an earlier merged phase unless this phase set a newer one
                targetAfterPump = pumpDuring.lastOrNull()?.second ?: targetAfterPump
            } else {
                add(since, WorkflowStep.Pump(seconds(at - since).coerceAtLeast(1), during(0)), endAt = at)
                targetAfterPump = pumpDuring.lastOrNull()?.second
            }
            pumpDuring.clear()
        }

        /** Heater on: as a temperature step if the target is known. */
        private fun heatOn(at: Long) {
            val t = target
            if (t != null) {
                add(at, WorkflowStep.SetTarget(t, waitUntilReached = false))
                pendingTarget = steps.lastIndex
            } else {
                add(at, WorkflowStep.Heater(true))
            }
        }

        /** Remembers a target change inside the running pump phase; quick taps in a row keep only the final value. */
        private fun targetWhilePumping(pumpStart: Long, e: RecordedEvent.Target) {
            target = e.celsius
            val t = e.atMs - pumpStart
            val last = pumpDuring.lastOrNull()
            if (last != null && t - last.first <= TARGET_SETTLE_MS) pumpDuring[pumpDuring.lastIndex] = t to e.celsius
            else pumpDuring += t to e.celsius
        }

        /** "Reached" right after a pump phase that changed the target: a "heat to … (wait)" step. */
        private fun reachedAfterPump(e: RecordedEvent.Reached): Boolean {
            val pumpTarget = targetAfterPump
            if (pumpSince != null || pumpTarget == null || steps.lastOrNull() !is WorkflowStep.Pump)
                return false
            steps += WorkflowStep.SetTarget(pumpTarget, waitUntilReached = true)
            anchor = e.atMs
            targetAfterPump = null
            return true
        }

        private fun onTarget(e: RecordedEvent.Target) {
            target = e.celsius
            if (!heating)
                return
            val last = steps.lastOrNull()
            val a = anchor
            if (last is WorkflowStep.SetTarget && pendingTarget == steps.lastIndex && a != null && e.atMs - a <= TARGET_SETTLE_MS) {
                // Still adjusting → update the last temperature step instead of adding a new one
                steps[steps.lastIndex] = last.copy(celsius = e.celsius)
                anchor = e.atMs
            } else {
                add(e.atMs, WorkflowStep.SetTarget(e.celsius, waitUntilReached = false))
                pendingTarget = steps.lastIndex
            }
        }

        private fun onPump(e: RecordedEvent.Pump) {
            if (!e.on)
                closePump(e.atMs)
            else if (pumpSince == null)
                pumpSince = e.atMs
        }

        /** The device reached its target: the pending temperature step waits for it on replay. */
        private fun onReached(e: RecordedEvent.Reached) {
            val i = pendingTarget ?: return
            steps[i] = (steps[i] as WorkflowStep.SetTarget).copy(waitUntilReached = true)
            anchor = e.atMs
            pendingTarget = null
        }

        private fun onMode(e: RecordedEvent.Mode) {
            e.target?.let { target = it }
            when (e.mode) {
                HeatMode.Off -> if (heating) add(e.atMs, WorkflowStep.Heater(false))
                HeatMode.Normal -> if (!heating) heatOn(e.atMs) else add(e.atMs, WorkflowStep.SetHeatMode(HeatMode.Normal))
                HeatMode.Boost, HeatMode.SuperBoost -> {
                    if (!heating) {
                        heatOn(e.atMs)
                        steps += WorkflowStep.SetHeatMode(e.mode)
                        pendingTarget = null // boost temperature ≠ target → do not wait for "reached"
                    } else {
                        add(e.atMs, WorkflowStep.SetHeatMode(e.mode))
                    }
                }
            }
            heating = e.mode != HeatMode.Off
        }
    }
}

/** State of the recording mode for the UI. */
sealed interface RecorderState {
    data object Idle : RecorderState

    data class Recording(
        val model: DeviceModel,
        val elapsedSec: Int,
        /** Steps recognized so far, live for the display. */
        val preview: List<WorkflowStep>,
    ) : RecorderState
}

/**
 * Records the operation of a device as a workflow.
 *
 * If the connection drops during the recording, the recording keeps running (just without new
 * events), so what was recorded so far is not lost.
 *
 * @param clock milliseconds of a monotonic clock; the virtual time in tests.
 */
class WorkflowRecorder(
    private val scope: CoroutineScope,
    private val clock: () -> Long = monotonicClock(),
    /** Pauses at least this long become "wait for tap" (read when the recording ends); null = real time. */
    private val longPauseAsTapSec: () -> Int? = { null },
) {
    private val _state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    val isRecording: Boolean get() = _state.value is RecorderState.Recording

    private var job: Job? = null
    private var startMs = 0L
    private var model = DeviceModel.Unknown
    private var initial = VaporizerState()
    private val events = mutableListOf<RecordedEvent>()

    /** Starts a new recording on [device]; a running one is discarded. */
    fun start(device: Vaporizer) {
        job?.cancel()
        events.clear()
        startMs = clock()
        model = device.model
        initial = device.state.value
        publish()
        job = scope.launch {
            // refresh the seconds display
            launch {
                while (true) {
                    delay(1_000)
                    publish()
                }
            }
            var prev = initial
            device.state.collect { next ->
                events += diffStates(prev, next, clock() - startMs)
                prev = next
                publish()
            }
        }
    }

    /**
     * Ends the recording. Result: the workflow draft, or null if nothing happened.
     * The name is left empty; the UI fills in a name in the active language.
     */
    fun stop(): Workflow? {
        if (!isRecording) return null
        job?.cancel()
        job = null
        val steps = RecordingConverter.toSteps(initial, events.toList(), clock() - startMs)
            .withoutFinalHeaterOff()
            .withLongPausesAsTap(longPauseAsTapSec())
        _state.value = RecorderState.Idle
        if (steps.isEmpty()) return null
        return Workflow(name = "", model = model, steps = steps, heaterOffAtEnd = true)
    }

    fun discard() {
        job?.cancel()
        job = null
        events.clear()
        _state.value = RecorderState.Idle
    }

    private fun publish() {
        val now = clock() - startMs
        _state.value = RecorderState.Recording(
            model = model,
            elapsedSec = (now / 1000).toInt(),
            preview = RecordingConverter.toSteps(initial, events.toList(), now),
        )
    }

    private companion object {
        /**
         * The recorded workflow switches the heater off at the end anyway (heaterOffAtEnd = true),
         * so a final "heater off" (and the wait before it) is redundant.
         */
        fun List<WorkflowStep>.withoutFinalHeaterOff(): List<WorkflowStep> {
            if (lastOrNull() != WorkflowStep.Heater(false)) return this
            val rest = dropLast(1)
            return if (rest.lastOrNull() is WorkflowStep.Wait) rest.dropLast(1) else rest
        }

        fun monotonicClock(): () -> Long {
            // Must keep counting with the screen off, otherwise recorded pump times come out too short
            val start = sunny.app.sb.vapo.util.realtimeMillis()
            return { sunny.app.sb.vapo.util.realtimeMillis() - start }
        }
    }
}

/**
 * Turns waits of at least [minSec] into "wait for tap" steps: a long pause in a recording (e.g. while
 * the balloon was changed) then waits for "continue" on replay instead of the exact recorded time.
 * Waits only arise between actions, so they never contain pumping or a target change.
 * null keeps the real times.
 */
fun List<WorkflowStep>.withLongPausesAsTap(minSec: Int?): List<WorkflowStep> =
    if (minSec == null) this
    else map { if (it is WorkflowStep.Wait && it.seconds >= minSec) WorkflowStep.WaitForTap() else it }
