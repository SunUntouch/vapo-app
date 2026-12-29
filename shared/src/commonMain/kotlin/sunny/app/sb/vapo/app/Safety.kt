package sunny.app.sb.vapo.app

import kotlin.math.abs
import kotlin.math.floor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonObject
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.LimitRefusal
import sunny.app.sb.vapo.device.OffResult
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.device.switchOffIn
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.storage.FieldByField
import sunny.app.sb.vapo.util.runCatchingCancellable
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState

/**
 * Optional safety limits (inbox/vapo-app#11), all switched off by default: friends may use the app
 * without an introduction, and a vaporizer is a heater.
 */
@Serializable
data class SafetySettings(
    /** Upper limit for the target temperature, per device. */
    val maxTargetOn: Boolean = false,
    /** Limit per device address in °C; a device without an entry uses [defaultMaxTarget]. */
    val maxTargetC: Map<String, Double> = emptyMap(),
    /** Warn when the heater has run [heatWarnMin] minutes without any operation. */
    val heatWarnOn: Boolean = false,
    val heatWarnMin: Int = DEFAULT_WARN_MIN,
    /** After the warning, switch the heater off when nobody reacts within [heatOffGraceMin] minutes. */
    val heatOffAfterWarn: Boolean = false,
    val heatOffGraceMin: Int = DEFAULT_GRACE_MIN,
) {
    /**
     * The limit for the device at [address] in °C, null = no limit (switched off or unknown model). Never below the
     * lowest target of the device: a file can hold such a limit, but the device cannot keep it (inbox/vapo-app#136).
     * In whole tenths, rounded down: the devices take tenths, and rounding on the way there could end above the limit.
     */
    fun maxTargetFor(address: String, model: DeviceModel): Double? {
        if (!maxTargetOn)
            return null
        val limit = TempUnit.floorToTenth(maxTargetC[address] ?: defaultMaxTarget(model) ?: return null)
        return deviceMin(model)?.let { limit.coerceAtLeast(it) } ?: limit
    }

    companion object {
        /** Bounds of the settings (the sliders use them, values from a file are clamped to them). */
        val WARN_MINUTES = 10..120
        val GRACE_MINUTES = 1..15
        const val LIMIT_LOWEST = 100.0
        const val DEFAULT_WARN_MIN = 30
        const val DEFAULT_GRACE_MIN = 5

        /** Highest target the device itself accepts in °C, null = unknown model. */
        fun deviceMax(model: DeviceModel): Double? = when (model) {
            DeviceModel.VolcanoHybrid -> sunny.app.sb.vapo.protocol.VolcanoProtocol.MAX_TEMP
            DeviceModel.Venty -> sunny.app.sb.vapo.protocol.VentyProtocol.MAX_TEMP
            DeviceModel.Unknown -> null
        }

        /** Lowest target the device itself accepts in °C, null = unknown model. */
        fun deviceMin(model: DeviceModel): Double? = when (model) {
            DeviceModel.VolcanoHybrid -> sunny.app.sb.vapo.protocol.VolcanoProtocol.MIN_TEMP
            DeviceModel.Venty -> sunny.app.sb.vapo.protocol.VentyProtocol.MIN_TEMP
            DeviceModel.Unknown -> null
        }

        /** Suggested limit when it is switched on: a little below the device maximum. */
        @Suppress("MagicNumber") // the function names the limit
        fun defaultMaxTarget(model: DeviceModel): Double? = when (model) {
            DeviceModel.VolcanoHybrid -> 210.0
            DeviceModel.Venty -> 200.0
            DeviceModel.Unknown -> null
        }
    }
}

/**
 * Reads the safety limits. They are on a heater, so nothing about them may get lost unnoticed: when a newer app stored a
 * limit this version does not know, or one of the limits is missing, the reading counts as incomplete and the user is
 * asked to check the limits, although the known ones can be read. A field added later must not go into [ALWAYS_STORED],
 * older files lack it.
 */
object SafetySerializer : FieldByField<SafetySettings>(SafetySettings.serializer()) {
    private val ALWAYS_STORED = setOf("maxTargetOn", "maxTargetC", "heatWarnOn", "heatWarnMin", "heatOffAfterWarn", "heatOffGraceMin")

    override fun check(fields: JsonObject) {
        if (!fields.keys.containsAll(ALWAYS_STORED) || !descriptor.elementNames.toSet().containsAll(fields.keys))
            throw SerializationException("the safety limits are from another app version")
    }
}

/** What the heat watch reports to the platform (notification) and the UI. */
sealed interface SafetyEvent {
    /** The heater has run [minutes] without operation; [offInMin] = automatic switch-off follows, null = none. */
    data class Warn(val minutes: Int, val offInMin: Int?) : SafetyEvent

    /** The heater was switched off after the warning; [workflow] = name of the workflow that was ended for it, null = none. */
    data class HeaterOff(val workflow: String? = null) : SafetyEvent

    /** Someone operated the device (or chose "keep heating"): an open warning is void. */
    data object Cleared : SafetyEvent
}

/**
 * The temperature the device actually heats to: the (base) target, plus the offsets of the Venty's
 * boost modes (see [offsetOf]). This is what the real Venty shows and reports as its target.
 */
fun VaporizerState.effectiveTarget(): Double? {
    val target = targetTemp ?: return null
    return target + offsetOf(heatMode)
}

/**
 * How far the Venty heats above the target in [mode], in °C (0 outside the boost modes). Superboost
 * adds both offsets: measured on the real device with boost +12 and superboost +5, target 180 °C
 * gave 197 °C (inbox/vapo-app#97, 19.12.2026). An unknown offset counts as 0.
 */
fun VaporizerState.offsetOf(mode: HeatMode): Int = when (mode) {
    HeatMode.Boost -> boostOffset ?: 0
    HeatMode.SuperBoost -> (boostOffset ?: 0) + (superBoostOffset ?: 0)
    else -> 0
}

/**
 * The highest target that keeps the device at or below [limit] in [state]'s heat mode (whole
 * degrees, never below the device minimum [lowest]).
 */
fun limitedTarget(state: VaporizerState, limit: Double, lowest: Double): Double =
    floor(limit - state.offsetOf(state.heatMode)).coerceAtLeast(lowest)

/**
 * Runtime part of the safety limits:
 *
 * - **Target limit**: the devices themselves clamp every target to the limit (their tempRange). A
 *   target set on the device itself (or a boost mode that lifts it above the limit) is written back
 *   here, with [AppMessage.TargetLimited]. A boost mode that would stay above the limit even with the
 *   lowest target goes back to normal, with [AppMessage.BoostEnded].
 * - **Restore after a boost lowering** (inbox/vapo-app#110): when that write-back only lowered the
 *   target because of a Venty boost mode chosen on the device's own button, the old target comes
 *   back (as far as the new mode allows under the limit) once the device switches to another mode,
 *   e.g. superboost → normal on the button. Mode switches of the app itself are left to
 *   `VentyDevice.setHeatMode`, which restores its own lowerings. See [BoostLowering].
 * - **Heat watch**: after [SafetySettings.heatWarnMin] minutes of heating without any operation a
 *   [SafetyEvent.Warn]; optionally the heater goes off [SafetySettings.heatOffGraceMin] minutes later.
 *   Operation = any command of the app, a change made on the device (target, heat mode, pump),
 *   switching the heater on, and the start, steps, pause and "continue" of a workflow. The switch-off also ends a
 *   running workflow (inbox/vapo-app#136): its next step could heat again although nobody is there. There is always
 *   time between warning and switch-off, see [Announced].
 *
 * @param clock sleep-proof clock (ms), so the watch is on time with the screen off
 */
class SafetyWatch internal constructor(
    private val controller: VapoController,
    private val scope: CoroutineScope,
    private val settings: () -> SafetySettings,
    private val clock: () -> Long,
) {
    private val _events = MutableSharedFlow<SafetyEvent>(extraBufferCapacity = 8)

    /** Warnings, the switch-off and "cleared" for the notification. */
    val events: SharedFlow<SafetyEvent> = _events.asSharedFlow()

    private val _warning = MutableStateFlow<SafetyEvent.Warn?>(null)

    /** The open warning, null = none. */
    val warning: StateFlow<SafetyEvent.Warn?> = _warning.asStateFlow()

    private val _armed = MutableStateFlow(false)

    /** The heat watch is counting (switched on, connected, heater on): the service keeps the CPU awake. */
    val armed: StateFlow<Boolean> = _armed.asStateFlow()

    /** Last operation on the sleep-proof clock: the start of the time without operation. */
    private var lastOperation = clock()

    init {
        scope.launch { observeDevice() }
        scope.launch { observeWorkflows() }
        scope.launch { watchHeating() }
    }

    /** An operation: starts the time without operation anew and voids an open warning. */
    fun noteOperation() {
        lastOperation = clock()
        announced = null
        if (_warning.value != null) {
            _warning.value = null
            _events.tryEmit(SafetyEvent.Cleared)
        }
    }

    /**
     * A command the app sends on the user's behalf (target, heat mode, offsets, workflow steps): an
     * operation, and it voids a remembered boost lowering ([BoostLowering]), because then the app's
     * own mode handling (`VentyDevice.setHeatMode`) restores the target, or the user chose a new
     * one; restoring here as well would write twice.
     */
    fun noteAppCommand() {
        boostLowering = null
        noteOperation()
    }

    /** "Keep heating" from the warning. */
    fun keepHeating() = noteOperation()

    /** "Heater off" from the warning. Like the automatic switch-off it also ends a running workflow, or that would heat again. */
    fun heaterOffFromWarning() {
        controller.setHeaterOn(false, offReason = RunFailure.SafetyOff)
    }

    /**
     * Device-side changes count as operation; targets above the limit are written back. Choosing a
     * device is an operation too. Right after a (re)connect the values arrive one by one: that is
     * not an operation, or a shaky connection would keep the warning away forever.
     */
    private suspend fun observeDevice() {
        controller.activeDevice.collectLatest { device ->
            if (device == null)
                return@collectLatest
            noteOperation()
            coroutineScope {
                var settledAt = clock() + SETTLE_MS
                launch {
                    device.connectionState.collect {
                        if (it == ConnectionState.Connected)
                            settledAt = clock() + SETTLE_MS
                        else
                            // A lowering from before a disconnect is not restored after the reconnect
                            boostLowering = null
                    }
                }
                var previous: VaporizerState? = null
                device.state.collect { st ->
                    val before = previous
                    previous = st
                    val connected = device.connectionState.value == ConnectionState.Connected
                    if (before != null && connected && clock() >= settledAt && operated(before, st))
                        noteOperation()
                    enforceLimit(device, st)
                    restoreAfterBoost(device, st)
                }
            }
        }
    }

    /** A change someone made: target, heat mode (incl. heater on/off), pump or a boost offset. */
    private fun operated(before: VaporizerState, now: VaporizerState): Boolean =
        before.targetTemp != now.targetTemp || before.heatMode != now.heatMode || before.pumpOn != now.pumpOn ||
            before.boostOffset != now.boostOffset || before.superBoostOffset != now.superBoostOffset

    /**
     * A target the watch lowered only because of a Venty boost mode (inbox/vapo-app#110).
     *
     * @property device the device it was lowered on
     * @property mode the boost mode the lowering was for
     * @property restoreTo the base target to restore: the one before the lowering (or before an
     *   earlier lowering this one continues, e.g. boost → superboost on the button)
     * @property reportedBefore the base target the device reported when the write went out; until
     *   [written] arrives the device may still report it
     * @property written the base target the watch wrote
     * @property confirmed the device has reported [written]
     */
    private data class BoostLowering(
        val device: Vaporizer,
        val mode: HeatMode,
        val restoreTo: Double,
        val reportedBefore: Double,
        val written: Double,
        val confirmed: Boolean = false,
    )

    /**
     * The last write-back that lowered the target for a boost mode, null = none to restore. Voided
     * by any target change (device or app), heater off, a disconnect or device change, any app
     * command ([noteAppCommand]) and after the restore.
     */
    private var boostLowering: BoostLowering? = null

    /** Remembers (or forgets) a write-back of [target] for [st], see [BoostLowering]. */
    private fun rememberLowering(device: Vaporizer, st: VaporizerState, target: Double) {
        val reported = st.targetTemp
        if (reported == null || (st.heatMode != HeatMode.Boost && st.heatMode != HeatMode.SuperBoost)) {
            boostLowering = null
            return
        }
        val earlier = boostLowering?.takeIf {
            it.device === device && (same(reported, it.written) || (!it.confirmed && same(reported, it.reportedBefore)))
        }
        boostLowering = BoostLowering(device, st.heatMode, earlier?.restoreTo ?: reported, reported, target)
    }

    /**
     * Restores a target lowered for a boost mode once the device is in another mode (see
     * [BoostLowering]): the old target, at most what the new mode allows under the limit, and only
     * when that is higher than now. Same kind of write as the limit write-back, without a message.
     */
    private fun restoreAfterBoost(device: Vaporizer, st: VaporizerState) {
        val lowering = boostLowering ?: return
        val reported = st.targetTemp
        when {
            lowering.device !== device || reported == null || st.heatMode == HeatMode.Off ->
                boostLowering = null
            !lowering.confirmed -> when {
                same(reported, lowering.written) -> boostLowering = lowering.copy(confirmed = true).also { restoreIfModeChanged(device, st, it) }
                // The write-back has not arrived yet
                same(reported, lowering.reportedBefore) && st.heatMode == lowering.mode -> Unit
                else -> boostLowering = null
            }
            !same(reported, lowering.written) -> boostLowering = null
            else -> restoreIfModeChanged(device, st, lowering)
        }
    }

    private fun restoreIfModeChanged(device: Vaporizer, st: VaporizerState, lowering: BoostLowering) {
        if (st.heatMode == lowering.mode)
            return
        boostLowering = null
        val limit = settings().maxTargetFor(device.address, device.model) ?: return
        val current = st.targetTemp ?: return
        if (device.connectionState.value != ConnectionState.Connected)
            return
        val target = minOf(lowering.restoreTo, limitedTarget(st, limit, device.tempRange.start))
        if (target <= current + SAME_TARGET_C)
            return
        controller.runLog.add(sunny.app.sb.vapo.history.EventKind.ManualTarget, target, text = "safety restore")
        controller.command(operation = false) { setTargetTemp(target) }
    }

    private fun same(a: Double, b: Double) = abs(a - b) < SAME_TARGET_C

    /** The last state that was written back, so one state is corrected only once. */
    private var corrected: VaporizerState? = null

    /** Checks whether the last write-back arrived, see [confirmLater]. */
    private var confirmJob: Job? = null

    /**
     * Writes a target above the limit back. [attempt] counts the repeats of a write-back the device
     * did not take (0 = first write for this state).
     */
    private fun enforceLimit(device: Vaporizer, st: VaporizerState, attempt: Int = 0) {
        if (leavesTooHotMode(device, st))
            return
        val limit = settings().maxTargetFor(device.address, device.model) ?: return
        val effective = st.effectiveTarget() ?: return
        if (effective <= limit + LIMIT_TOLERANCE_C) {
            // Within the limit again: the same too-high target later is corrected once more
            corrected = null
            return
        }
        if (device.connectionState.value != ConnectionState.Connected)
            return
        // Only what decides the heat counts: temperature, timer and battery change all the time
        val key = st.copy(currentTemp = null, autoOffRemainingSec = null, batteryPercent = null, charging = false, setpointReached = false)
        if (key == corrected)
            return
        val target = limitedTarget(st, limit, device.tempRange.start)
        // Already at the lowest target: writing the same again after every change would not cool anything
        if (target >= (st.targetTemp ?: target) - LIMIT_TOLERANCE_C)
            return
        corrected = key
        rememberLowering(device, st, target)
        if (attempt <= MAX_REPEATS)
            controller.runLog.add(sunny.app.sb.vapo.history.EventKind.ManualTarget, target, text = "safety limit")
        if (attempt == 0) {
            controller.command(operation = false) { setTargetTemp(target) }
            controller.report(AppMessage.TargetLimited(limit))
        } else
            // The user knows already; a failure is in the run log as a Bluetooth error
            scope.launch { runCatchingCancellable { device.setTargetTemp(target) } }
        confirmLater(device, target, attempt)
    }

    /** The boost mode the user was told about, see [leavesTooHotMode]; null = none since the last allowed mode. */
    private var tooHotMode: HeatMode? = null

    private var leaveJob: Job? = null

    /**
     * A boost mode that cannot stay below the limit even with the lowest target (inbox/vapo-app#135): chosen on the
     * device, or already on when the limit was lowered. The app itself refuses it. Goes back to normal and returns
     * true; if the device does not follow, the next tick tries again as soon as the last attempt has ended.
     *
     * Not while the heater still has to go off: a mode write could only be in the way of that. Then false, and
     * the target is lowered as far as possible.
     */
    private fun leavesTooHotMode(device: Vaporizer, st: VaporizerState): Boolean {
        val refusal = device.refusalOf(st.heatMode)
        if (refusal == null) {
            tooHotMode = null
            return false
        }
        if (device.connectionState.value != ConnectionState.Connected || isHeaterOffOwed(device))
            return false
        if (leaveJob?.isActive == true)
            return true
        if (tooHotMode != st.heatMode) {
            tooHotMode = st.heatMode
            controller.runLog.addLimit(LimitRefusal.LOG_LEFT, refusal)
            controller.report(AppMessage.BoostEnded(refusal))
        }
        leaveJob = scope.launch {
            // A failed write is in the run log already (Bluetooth error), and the next tick tries again
            runCatchingCancellable {
                if (!isHeaterOffOwed(device))
                    device.leaveMode(st.heatMode)
            }
        }
        return true
    }

    private fun isHeaterOffOwed(device: Vaporizer) = controller.owedOff.isOwed(device.address, SwitchPart.Heater)

    /**
     * A write-back can get lost on the way (run logs: about 7 % of target writes on the Volcano), and
     * the device then keeps the same too-high state, so [corrected] would never write again
     * (inbox/vapo-app#96). After [Vaporizer.targetConfirmMs] the state is checked once more: when the
     * device still does not report [target] and is still above the limit, the target is written
     * again: [MAX_REPEATS] times at that pace, then every [CALM_REPEAT_MS] for as long as it takes. Before
     * inbox/vapo-app#136 it gave up, on the Volcano after about a second, and the device stayed too hot. A device that
     * reports [target] is done, whatever it heats to: writing the same again would change nothing.
     */
    private fun confirmLater(device: Vaporizer, target: Double, attempt: Int) {
        confirmJob?.cancel()
        confirmJob = scope.launch {
            delay(if (attempt < MAX_REPEATS) device.targetConfirmMs else CALM_REPEAT_MS)
            device.connectionState.first { it == ConnectionState.Connected }
            if (controller.activeDevice.value !== device)
                return@launch
            val now = device.state.value
            val reported = now.targetTemp ?: return@launch
            if (abs(reported - target) <= LIMIT_TOLERANCE_C)
                return@launch
            corrected = null
            enforceLimit(device, now, attempt + 1)
        }
    }

    /** Start, steps, pause and "continue" of a workflow count as operation. */
    private suspend fun observeWorkflows() {
        controller.workflowRunner.state
            .map { st -> (st as? RunState.Running)?.let { listOf(it.workflow.id, it.planIndex, it.paused, it.waitingForTap) } }
            .distinctUntilChanged()
            .collect { if (it != null) noteOperation() }
    }

    /**
     * While a connected device heats: once a second, check the limit, warn after the time without
     * operation, then optionally switch the heater off. No tick at all while nothing heats.
     */
    private suspend fun watchHeating() {
        controller.activeDevice.collectLatest { device ->
            if (device == null) {
                standDown()
                return@collectLatest
            }
            // Null without a connection: then nobody knows
            combine(device.connectionState, device.state) { connection, st -> st.heaterOn.takeIf { connection == ConnectionState.Connected } }
                .distinctUntilChanged()
                .collectLatest { heating ->
                    if (heating != true) {
                        standDown()
                        if (heating == false) {
                            // Off, and not only until the first values of the connection are there: the next
                            // heating gets a warning of its own
                            delay(SETTLE_MS)
                            announced = null
                        }
                        return@collectLatest
                    }
                    while (true) {
                        delay(TICK_MS)
                        tick(device)
                    }
                }
        }
    }

    /** Nothing heats (any more): not armed, and an open warning is void. */
    private fun standDown() {
        _armed.value = false
        clearWarning()
    }

    private fun clearWarning() {
        if (_warning.value != null) {
            _warning.value = null
            _events.tryEmit(SafetyEvent.Cleared)
        }
    }

    /**
     * The warning for one time without operation, kept until the next operation or until the device is seen with its heater
     * off, also while the connection is lost.
     *
     * Warning and switch-off used to come in the same second when the time was over before anybody could be warned: after
     * a long connection loss, or when the watch is switched on (or shortened) while the heater has been on for
     * long (inbox/vapo-app#136). So the switch-off counts from the first warning. A connection loss withdraws the warning
     * from the screen, and the user may have seen it only for a moment; it then gets at least [SHOWN_AGAIN_MS] when it comes
     * back. Only once, or a shaky connection would push the switch-off back forever.
     *
     * @property graceMin the setting it was announced with, null = no switch-off; another value announces anew
     * @property offAt time of the switch-off on [clock]
     * @property extended the time for a warning that came back was given
     */
    private data class Announced(val graceMin: Int?, val offAt: Long?, val extended: Boolean = false)

    private var announced: Announced? = null

    /** What is announced from [now] on, with the switch-off [graceMin] minutes after the first warning. */
    private fun announce(now: Long, graceMin: Int?): Announced {
        val before = announced?.takeIf { it.graceMin == graceMin }
            ?: return Announced(graceMin, graceMin?.let { now + it * MINUTE_MS })
        val isBack = _warning.value == null
        return if (isBack && !before.extended && before.offAt != null && before.offAt < now + SHOWN_AGAIN_MS)
            before.copy(offAt = now + SHOWN_AGAIN_MS, extended = true)
        else
            before
    }

    /**
     * One second of heating: a target above the limit is written back (also one that was there
     * before the limit was switched on), then warn, switch off, or nothing.
     */
    private fun tick(device: Vaporizer) {
        enforceLimit(device, device.state.value)
        val s = settings()
        _armed.value = s.heatWarnOn
        val now = clock()
        val idle = now - lastOperation
        if (!s.heatWarnOn || idle < s.heatWarnMin.coerceIn(SafetySettings.WARN_MINUTES) * MINUTE_MS) {
            announced = null
            clearWarning()
            return
        }
        val before = announced
        val current = announce(now, s.heatOffGraceMin.coerceIn(SafetySettings.GRACE_MINUTES).takeIf { s.heatOffAfterWarn })
        announced = current
        if (current.offAt != null && now >= current.offAt) {
            announced = null
            _warning.value = null
            controller.runLog.add(sunny.app.sb.vapo.history.EventKind.Error, number = idle / MINUTE_MS, text = "safety-off")
            // Starts over once the heater is on again
            lastOperation = now
            switchOff(device)
        } else if (_warning.value == null || current != before) {
            // Rounded up: 30 seconds are "in 1 minute"
            val warn = SafetyEvent.Warn((idle / MINUTE_MS).toInt(), current.offAt?.let { ((it - now + MINUTE_MS - 1) / MINUTE_MS).toInt() })
            _warning.value = warn
            _events.tryEmit(warn)
        }
    }

    /** The switch-off whose end is being waited for, see [switchOff]. */
    private var reporting: OwedOff.Owed? = null

    /**
     * Switches the heater off and reports it only when the device does (inbox/vapo-app#134): before, a
     * lost write left it heating while the notification said "switched off". [OwedOff] repeats the
     * switch-off meanwhile and tells the user if it takes too long. In a job of its own, because the
     * watch ends as soon as nothing heats.
     *
     * A running workflow ends too. The switch-off is noted first, so a "heater on" of the workflow that is just being
     * sent is older and loses.
     */
    private fun switchOff(device: Vaporizer) {
        val owed = controller.owedOff.switchOffIn(scope, device, SwitchPart.Heater)
        val ended = controller.workflowRunner.end(RunFailure.SafetyOff)?.name
        // Still the same one as last time (a device that never confirms): report it only once
        if (owed === reporting)
            return
        reporting = owed
        scope.launch {
            if (owed.await() == OffResult.Off) {
                _events.tryEmit(SafetyEvent.HeaterOff(ended))
                controller.report(AppMessage.SafetyHeaterOff(ended))
            }
        }
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val MINUTE_MS = 60_000L

        /** After a (re)connect, state changes this long are the values arriving, not an operation. */
        const val SETTLE_MS = 5_000L

        /** A device may report a target this much above the limit before it is written back (rounding). */
        const val LIMIT_TOLERANCE_C = 0.5

        /** Two targets closer than this are the same (the device reports tenths). */
        const val SAME_TARGET_C = 0.05

        /** How often a write-back the device did not take is repeated quickly for the same state. */
        const val MAX_REPEATS = 3

        /** Pause between the further repeats: they go on for as long as the target is too high. */
        const val CALM_REPEAT_MS = 15_000L

        /** A warning that comes back after a connection loss is shown at least this long before the switch-off. */
        const val SHOWN_AGAIN_MS = 60_000L
    }
}
