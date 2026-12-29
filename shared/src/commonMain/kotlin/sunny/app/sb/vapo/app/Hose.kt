package sunny.app.sb.vapo.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.OffResult
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.switchOffIn
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState

/**
 * Hose mode of the Volcano (drawing through the hose instead of filling balloons). All optional
 * parts start switched off. (An automatic hit detection from the temperature was tried and removed:
 * the Volcano reports whole degrees and its temperature does not dip measurably while drawing.)
 */
@Serializable
data class HoseSettings(
    /** The hose mode acts (set from the chosen control tab, see AppSettings.controlTab). */
    val enabled: Boolean = false,
    /** Length of one hit (the countdown of the "hit" button), seconds. */
    val hitSeconds: Int = 8,
    /** Temperature stairs: after every [stairEvery]-th hit the target rises by [stairStepC], up to [stairMaxC]. */
    val stairs: Boolean = false,
    val stairStepC: Int = 5,
    val stairEvery: Int = 1,
    val stairMaxC: Double = 210.0,
    /** Switch the heater off after [idleMinutes] without a hit. */
    val idleOff: Boolean = false,
    val idleMinutes: Int = 10,
)

/** Something the hose card shows once (vibration). */
enum class HoseEvent { HitTimeUp }

/**
 * The hose mode at runtime: hit countdown, hit counter of the current connection, temperature
 * stairs and idle switch-off. (The pump burst is a general control, see VapoController.pumpFor.)
 *
 * @param clock sleep-proof clock for the countdowns (ms)
 * @param wallClock wall clock for the hit times (they go into the session history)
 */
class HoseMode internal constructor(
    private val controller: VapoController,
    private val scope: CoroutineScope,
    private val settings: () -> HoseSettings,
    private val clock: () -> Long,
    private val wallClock: () -> Long,
) {
    private val _hits = MutableStateFlow<List<Long>>(emptyList())

    /** Wall-clock times of the hits of the current connection. */
    val hits: StateFlow<List<Long>> = _hits.asStateFlow()

    private val _hitLeftMs = MutableStateFlow<Long?>(null)

    /** Milliseconds left of the running hit countdown, null = none. */
    val hitLeftMs: StateFlow<Long?> = _hitLeftMs.asStateFlow()

    private val _idleOffInSec = MutableStateFlow<Int?>(null)

    /** Seconds until the idle switch-off, null = not armed. */
    val idleOffInSec: StateFlow<Int?> = _idleOffInSec.asStateFlow()

    private val _events = MutableSharedFlow<HoseEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<HoseEvent> = _events.asSharedFlow()

    private var hitJob: Job? = null

    /** Last hit, heater switch-on or moment with [isHeatingPlanned] (sleep-proof clock), the start of the idle time. */
    private var lastActivity = 0L

    init {
        // Per connection: a new device starts a new count; the heater switch-on starts the idle time
        scope.launch {
            controller.activeDevice.collectLatest { device ->
                _hits.value = emptyList()
                _idleOffInSec.value = null
                if (device == null)
                    return@collectLatest
                var heaterWasOn = false
                device.state.collect { st ->
                    val now = clock()
                    if (st.heaterOn && !heaterWasOn)
                        lastActivity = now
                    heaterWasOn = st.heaterOn
                }
            }
        }
        scope.launch { watchIdle() }
    }

    /** "Hit": counts it and starts the countdown of [HoseSettings.hitSeconds]. */
    fun startHit() {
        countHit()
        hitJob?.cancel()
        val end = clock() + settings().hitSeconds.coerceIn(1, 60) * 1_000L
        hitJob = scope.launch {
            while (true) {
                val left = end - clock()
                if (left <= 0)
                    break
                _hitLeftMs.value = left
                delay(minOf(left, 100L))
            }
            _hitLeftMs.value = null
            _events.tryEmit(HoseEvent.HitTimeUp)
        }
    }

    /** Stops a running hit countdown (without un-counting the hit). */
    fun stopHit() {
        hitJob?.cancel()
        hitJob = null
        _hitLeftMs.value = null
    }

    /** Starts the count of this connection anew. */
    fun resetHits() {
        _hits.value = emptyList()
    }

    /** Counts a hit: history, idle timer and the temperature stairs. */
    private fun countHit() {
        _hits.value = _hits.value + wallClock()
        lastActivity = clock()
        val s = settings()
        val device = controller.activeDevice.value ?: return
        val target = device.state.value.targetTemp ?: return
        if (s.stairs && _hits.value.size % s.stairEvery.coerceAtLeast(1) == 0) {
            val next = nextStair(target, s)
            if (next != null) {
                controller.runLog.add(sunny.app.sb.vapo.history.EventKind.ManualTarget, next, text = "hose")
                controller.command { setTargetTemp(next) }
            }
        }
    }

    /**
     * Something else decides when the heater goes off: a running workflow, or "heater off in N minutes" after one. The idle
     * switch-off used to cut into both (inbox/vapo-app#136). A workflow that leaves the heater on hands
     * over to it: the idle time then starts with the end of the workflow.
     *
     * Not while the workflow is paused or waits for "continue": that has no end of its own, and with
     * "keep on while connected" ([AppSettings.keepAlive][sunny.app.sb.vapo.settings.AppSettings.keepAlive]) the heater
     * would stay on for as long as nobody comes back.
     */
    private val isHeatingPlanned: Boolean
        get() {
            val run = controller.workflowRunner.state.value as? RunState.Running
            return run != null && !run.waitsForUser || controller.heaterOffInSec.value != null
        }

    /** Switches the heater off after [HoseSettings.idleMinutes] without a hit (only in hose mode). */
    private suspend fun watchIdle() {
        while (true) {
            delay(1_000)
            if (isHeatingPlanned)
                lastActivity = clock()
            val device = controller.activeDevice.value?.takeIf(::isIdleOffArmed)
            val left = lastActivity + settings().idleMinutes.coerceIn(1, 120) * 60_000L - clock()
            _idleOffInSec.value = if (device != null && left > 0) ((left + 999) / 1_000).toInt() else null
            if (device != null && left <= 0) {
                // Noted first: a "heater on" the workflow is just sending is older then and loses
                val owed = controller.owedOff.switchOffIn(scope, device, SwitchPart.Heater)
                // A paused one would go on with a cold heater, or heat again
                controller.workflowRunner.end(RunFailure.HoseIdle)
                // Told only once the device reports it; otherwise OwedOff keeps trying and tells that
                if (owed.await(OwedOff.REPORT_MS) == OffResult.Off)
                    controller.report(AppMessage.HoseIdleOff)
            }
        }
    }

    private fun isIdleOffArmed(device: Vaporizer): Boolean {
        val s = settings()
        return !isHeatingPlanned && s.enabled && s.idleOff &&
            Capability.Pump in device.capabilities &&
            device.connectionState.value == ConnectionState.Connected &&
            device.state.value.heaterOn
    }

    companion object {
        /** The target after a stair step, or null when the upper limit is reached already. */
        fun nextStair(target: Double, s: HoseSettings): Double? {
            if (target >= s.stairMaxC)
                return null
            return minOf(target + s.stairStepC, s.stairMaxC)
        }
    }
}
