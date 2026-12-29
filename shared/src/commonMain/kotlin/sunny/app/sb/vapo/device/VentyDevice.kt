package sunny.app.sb.vapo.device

import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.app.limitedTarget
import sunny.app.sb.vapo.app.offsetOf
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.protocol.VentyProtocol as P
import sunny.app.sb.vapo.util.runCatchingCancellable

/** The device needs a moment to apply a setting before it can be read back. */
private const val SETTINGS_REFRESH_DELAY_MS = 150L

/**
 * Venty.
 *
 * Sequence after connecting:
 * 1. Enable notifications on the single control characteristic.
 * 2. Init sequence like the original web app: request firmware, advertising info, status, run
 *    times, device data and brightness/vibration. The answers arrive asynchronously as
 *    notifications and are dispatched by command byte in [onNotification].
 * 3. Poll STATUS every 500 ms, because the Venty does not push state changes by itself.
 *    The run times are refreshed about every 30 s.
 *
 * Target model (measured on the real Venty, inbox/vapo-app#97): the app writes the *base* target,
 * the device reports the *effective* one (base + boost offset in boost, base + boost + superboost
 * offset in superboost). [VaporizerState.targetTemp] is the base target, like on the dial; the
 * effective one is `sunny.app.sb.vapo.app.effectiveTarget`.
 *
 * @param oweHeaterOff called when a mode switch has to take back a switch-on (see [setHeatMode]); it has to call
 *   [setHeater] with false until the device reports off ([OwedOff]). Null = one plain "off" write instead.
 * @param maxTargetC optional safety limit in °C (inbox/vapo-app#11), read on every use; null = none.
 *   It lowers the top of [tempRange]; in a boost mode the target is clamped so that the effective
 *   target stays at the limit, and a boost mode or offset that cannot stay below it is refused
 *   ([refusalOf]).
 */
class VentyDevice(
    address: String,
    name: String,
    connection: BleConnection,
    scope: CoroutineScope,
    private val oweHeaterOff: ((Vaporizer) -> Unit)? = null,
    private val maxTargetC: () -> Double? = { null },
) : BleVaporizer(address, name, connection, scope) {

    override val model = DeviceModel.Venty
    override val capabilities = DeviceModel.Venty.capabilities
    override val tempRange: ClosedFloatingPointRange<Double>
        get() = P.MIN_TEMP..(maxTargetC()?.coerceIn(P.MIN_TEMP, P.MAX_TEMP) ?: P.MAX_TEMP)

    /** The previous STATUS answer of this connection, null right after connecting. */
    private var lastStatus: P.Status? = null

    /** STATUS answers so far: tells whether a value is newer than a write. */
    private val statusAnswers = MutableStateFlow(0)

    /** The mode of the newest answer; [state] hides the short "off" of [passingOff]. */
    private val reportedMode: HeatMode get() = lastStatus?.let { heatModeOf(it.heatMode) } ?: state.value.heatMode

    /**
     * One command at a time: a target or an offset is limited for the mode the device is in, so it has to
     * wait for the end of a mode switch, which takes several writes.
     */
    private val commands = Mutex()

    /** Mode switches run here and not in the coroutine of their caller, see [setHeatMode]. */
    private val switches = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))

    /** Rises with every wish for a heat mode or "off"; a mode switch under way ends when it is not the latest any more. */
    private val modeWish = MutableStateFlow(0)

    /** [statusAnswers] at the last mode write, as long as no answer has confirmed it; null = the reported mode is certain. */
    private var modeWrittenAt: Int? = null

    /** A mode switch goes through "off" on purpose, see [setHeatMode]. */
    private var passingOff = false

    /** [state] shows "off" only from this number of [statusAnswers] on: an earlier one can be older than the last "off" write. */
    private var offCountsFrom = 0

    /** The last target written, and [statusAnswers] at that time. */
    private var targetWritten: Pair<Double, Int>? = null

    override suspend fun onConnected(session: CoroutineScope) {
        // A mode switch of the connection before must not go on: the device may have changed meanwhile
        modeWish.update { it + 1 }
        lastStatus = null
        loweredForBoost = null
        modeWrittenAt = null
        passingOff = false
        offCountsFrom = 0
        targetWritten = null
        connection.enableNotifications(P.CONTROL)

        for (cmd in listOf(
            P.CMD_FIRMWARE, P.CMD_ADVERTISING_INFO, P.CMD_STATUS,
            P.CMD_EXTENDED, P.CMD_DEVICE_DATA, P.CMD_BRIGHTNESS_VIBRATION,
        )) {
            send(P.request(cmd))
            delay(100) // short pause so the device does not drop answers
        }

        // The Venty only sends STATUS on request → poll like the original app.
        session.launch {
            var n = 0
            while (isActive) {
                delay(POLL_INTERVAL_MS)
                runCatchingCancellable { send(P.request(P.CMD_STATUS)) }
                if (++n % 60 == 0) runCatchingCancellable { send(P.request(P.CMD_EXTENDED)) }
            }
        }
    }

    /** Dispatches answers by their command byte (byte 0). */
    override fun onNotification(characteristic: String, value: ByteArray) {
        if (characteristic != P.CONTROL || value.isEmpty()) return
        when (value[0].toUByte().toInt()) {
            P.CMD_STATUS -> P.parseStatus(value)?.let { s ->
                val previous = lastStatus
                lastStatus = s
                val mode = heatModeOf(s.heatMode)
                val hidden = mode == HeatMode.Off && (passingOff || statusAnswers.value + 1 < offCountsFrom)
                updateState {
                    it.copy(
                        currentTemp = s.currentTemp,
                        targetTemp = baseTarget(s, previous, it.targetTemp),
                        heatMode = if (hidden) it.heatMode else mode,
                        boostOffset = s.boostOffset,
                        superBoostOffset = s.superBoostOffset,
                        batteryPercent = s.batteryPercent,
                        charging = s.charging,
                        // Timer and "reached" flag are meaningless while the heater is off
                        // (the device reported e.g. 0xfa including "reached" in mode 0)
                        autoOffRemainingSec = s.autoOffSeconds.takeIf { s.heatMode != P.HEAT_OFF },
                        setpointReached = s.heatMode != P.HEAT_OFF && s.setpointReached,
                        fahrenheit = s.fahrenheit,
                    )
                }
                mutableSettings.update { it.copy(fahrenheit = s.fahrenheit) }
                statusAnswers.update { it + 1 }
            }
            P.CMD_FIRMWARE -> P.parseFirmware(value)?.let { fw ->
                mutableInfo.update { it.copy(firmware = fw.firmware).withDetail(InfoKey.Bootloader, InfoValue.Text(fw.bootloader)) }
            }
            P.CMD_DEVICE_DATA -> P.parseSerial(value)?.let { serial ->
                mutableInfo.update { it.copy(serial = serial) }
            }
            P.CMD_EXTENDED -> P.parseExtended(value)?.let { ext ->
                mutableInfo.update {
                    it.withDetail(InfoKey.HeaterTime, InfoValue.Minutes(ext.heaterMinutes.toLong()))
                        .withDetail(InfoKey.ChargingTime, InfoValue.Minutes(ext.chargingMinutes.toLong()))
                }
            }
            P.CMD_BRIGHTNESS_VIBRATION -> P.parseBrightnessVibration(value)?.let { bv ->
                mutableSettings.update {
                    it.copy(brightness = bv.brightness, brightnessRange = P.BRIGHTNESS_RANGE, vibration = bv.vibration)
                }
            }
        }
    }

    /**
     * The base target behind the effective target [s] reports: the reported value minus the offsets
     * of its mode. The answer right after a mode or offset change can still carry the effective
     * target of before (seen on the real Venty after mode writes), so on such an answer the base
     * target stays [known] until the next one; the base does not change with the mode anyway.
     */
    private fun baseTarget(s: P.Status, previous: P.Status?, known: Double?): Double {
        val changed = previous != null && (previous.heatMode != s.heatMode ||
            previous.boostOffset != s.boostOffset || previous.superBoostOffset != s.superBoostOffset)
        if (changed && known != null)
            return known
        val offsets = VaporizerState(
            heatMode = heatModeOf(s.heatMode), boostOffset = s.boostOffset, superBoostOffset = s.superBoostOffset,
        ).offsetOf(heatModeOf(s.heatMode))
        return s.targetTemp - offsets
    }

    private fun heatModeOf(code: Int) = when (code) {
        P.HEAT_NORMAL -> HeatMode.Normal
        P.HEAT_BOOST -> HeatMode.Boost
        P.HEAT_SUPERBOOST -> HeatMode.SuperBoost
        else -> HeatMode.Off
    }

    /**
     * The poll keeps the state current. Waits for the second answer from now on: the first one can have
     * been on its way before the last write.
     */
    override suspend fun refreshSwitches(): Boolean {
        val seen = statusAnswers.value
        return withTimeoutOrNull(STATUS_ANSWER_TIMEOUT_MS) { statusAnswers.first { it >= seen + 2 } } != null
    }

    /** Sends a frame. Without response like the original app; answers arrive as notifications anyway. */
    private suspend fun send(frame: ByteArray) = connection.write(P.CONTROL, frame, withResponse = false)

    override suspend fun setTargetTemp(celsius: Double) = commands.withLock { writeTarget(allowedTarget(celsius)) }

    private suspend fun writeTarget(celsius: Double) {
        targetWritten = celsius to statusAnswers.value
        send(P.setTargetTemp(celsius))
    }

    /** The base target on the device: one that was just written counts before the answers show it. */
    private fun currentTarget(): Double? =
        targetWritten?.takeIf { (_, at) -> statusAnswers.value < at + TARGET_SHOWN_AFTER_ANSWERS }?.first ?: state.value.targetTemp

    override fun allowedTarget(celsius: Double): Double = limitTarget(celsius, state.value.heatMode)

    /** [celsius] within [tempRange] and, in a boost mode of [mode], so that target + offset stays at the limit. */
    private fun limitTarget(celsius: Double, mode: HeatMode): Double {
        val inRange = celsius.coerceIn(tempRange)
        val limit = maxTargetC() ?: return inRange
        return minOf(inRange, limitedTarget(state.value.copy(heatMode = mode), limit, P.MIN_TEMP))
    }

    override fun refusalOf(mode: HeatMode): LimitRefusal? = refusalOf(mode, state.value)

    /** Whether [mode] would pass the safety limit even with the lowest target, given the offsets of [state]. */
    private fun refusalOf(mode: HeatMode, state: VaporizerState): LimitRefusal? {
        val limit = maxTargetC() ?: return null
        val offset = state.offsetOf(mode)
        val coolest = P.MIN_TEMP + offset
        return if (offset == 0 || coolest <= limit) null else LimitRefusal(mode, coolest, limit)
    }

    private fun refuseAboveLimit(mode: HeatMode) {
        refusalOf(mode)?.let { throw LimitRefusedException(it) }
    }

    override suspend fun setHeater(on: Boolean) = setHeatMode(if (on) HeatMode.Normal else HeatMode.Off)

    /**
     * Switches the heat mode using only transitions verified on the real Venty (FW V01.11):
     * normal → boost/superboost and boost → superboost work directly, but writing a *lower* boost
     * level does not: boost → normal is ignored, superboost → boost ends up in normal.
     * So: boost → normal = superboost, then boost; superboost → normal = boost;
     * superboost → boost = boost (→ normal), then boost. The mode the device
     * is already in is not written again: in a boost mode the real Venty takes that as the mode
     * button and moves on (boost → superboost, superboost → normal; measured 19.12.2026).
     *
     * **The latest wish wins** (inbox/vapo-app#135). After each write the answer of the device (STATUS
     * poll) is awaited, and the next step follows only if
     * - nobody asked for another mode or "off" meanwhile (that ends the wait at once), and
     * - the device is in the mode the step should lead to. In any other one, e.g. off, someone operated
     *   the device itself, and a further step could switch the heater on again.
     *
     * "Off" at the device itself just before a write arrives there is not known yet, and the write switches the heater on
     * again. Usually an answer shows it right after, then the app switches it off, as often as
     * needed ([oweHeaterOff]). What stays open: it fell exactly between two answers, and the mode after the write looks right.
     *
     * A step the device ignored is written again. Only the start from "off" is not: "off" may as well be
     * the answer to its own button. The wait after the last step also has the effect that a target
     * set right afterwards is limited for the new mode (inbox/vapo-app#97, B1).
     *
     * With a safety limit the target is lowered before a step if needed, so that it stays at the limit in the
     * mode that step leads to (boost → normal passes superboost, #97, B2). Afterwards
     * the target the user had before any such lowering is restored as far as the final mode allows:
     * one lowered only for an intermediate step, and one lowered for an earlier boost, as long as
     * the target was not changed since (180 → boost lowers to 175 → normal brings back 180).
     * A mode that cannot stay below the limit is refused ([LimitRefusedException]). When superboost is such a
     * mode, boost → normal goes through "off" instead; [state] does not show that short "off", because
     * everything that waits for the heater to go off would take it for real. If the last step gets lost there, the heater
     * stays off.
     *
     * **On the way through superboost** (boost → normal) the device is hotter than before and after. If the write that leads out of
     * it fails, it is repeated, whoever asked for the switch: a stopped workflow does not hear of the failure any more. If the
     * device cannot be led out of superboost, its heater goes off ([oweHeaterOff] keeps at it, also after a reconnect;
     * inbox/vapo-app#136).
     *
     * **Cancelled** (a stopped workflow), a switch that has begun goes on in the background: halfway, boost →
     * normal is superboost. It never delays a newer wish like the "off" at the end of the workflow. One that has not changed
     * anything yet ends.
     */
    override suspend fun setHeatMode(mode: HeatMode) {
        refuseAboveLimit(mode)
        val wish = modeWish.updateAndGet { it + 1 }
        if (mode == HeatMode.Off)
            return commands.withLock { switchMode(mode, wish) }
        // Of this switch only: a correction for the safety limit ([leaveMode]) carries the number of the latest wish as well
        val abandoned = MutableStateFlow(false)
        val switch = switches.async(start = CoroutineStart.UNDISPATCHED) { commands.withLock { switchMode(mode, wish, abandoned) } }
        try {
            switch.await()
        } finally {
            if (!switch.isCompleted)
                abandoned.value = true
        }
    }

    override suspend fun leaveMode(mode: HeatMode) {
        // Not a wish of the user: it must not end a switch under way, and any wish from now on ends it
        val wish = modeWish.value
        commands.withLock {
            awaitCertainMode(wish)
            if (reportedMode == mode)
                switchMode(HeatMode.Normal, wish)
        }
    }

    /** @param abandoned true once the caller is cancelled: then a switch that has not changed anything yet ends */
    private suspend fun switchMode(mode: HeatMode, wish: Int, abandoned: StateFlow<Boolean> = MutableStateFlow(false)) {
        val arrived = if (mode == HeatMode.Off) {
            // From here on it is the real "off". But after a mode write without an answer, an "off" on its way can
            // still be the one from before that write, and would confirm this one although it got lost
            passingOff = false
            if (modeWrittenAt != null)
                offCountsFrom = statusAnswers.value + 2
            // Always sent, whatever the state says; [OwedOff] repeats it if it gets lost
            writeMode(HeatMode.Off, reportedMode, wish) == HeatMode.Off
        } else
            try {
                stepTo(mode, wish, abandoned)
            } finally {
                // A newer wish takes over halfway: if it heats, "off" is still only on the way
                if (modeWish.value == wish)
                    passingOff = false
            }
        if (arrived && modeWish.value == wish)
            restoreTarget(mode)
    }

    /** The step to superboost of a switch to another mode may have arrived, and no answer shows that it has left superboost again. */
    private var passingSuperBoost = false

    /** [takeSteps], and the heater goes off if that leaves the device in superboost halfway. */
    private suspend fun stepTo(mode: HeatMode, wish: Int, abandoned: StateFlow<Boolean>): Boolean {
        awaitCertainMode(wish)
        passingSuperBoost = false
        try {
            return takeSteps(mode, wish, abandoned)
        } finally {
            // With a newer wish that one leads on from here
            if (passingSuperBoost && modeWish.value == wish)
                oweHeaterOff?.invoke(this)
            passingSuperBoost = false
        }
    }

    /** Leads the device to [mode] step by step; false if it did not get there or [wish] is not the latest any more. */
    @Suppress("ReturnCount") // every return is one reason to stop, see [setHeatMode]
    private suspend fun takeSteps(mode: HeatMode, wish: Int, abandoned: StateFlow<Boolean>): Boolean {
        val from = reportedMode
        var current = from
        repeat(MAX_MODE_WRITES) {
            // Again before every write: right after connecting the offsets were not known yet
            refuseAboveLimit(mode)
            val viaSuperBoost = refusalOf(HeatMode.SuperBoost) == null
            val write = heatModePlan(current, mode, viaSuperBoost).firstOrNull() ?: return true
            val next = modeAfter(current, write)
            lowerTargetFor(next)
            if (modeWish.value != wish || abandoned.value && current == from)
                return false
            if (write == HeatMode.Off)
                passingOff = true
            val now = writeStep(write, current, from, mode, wish)
            if (now != next && (now != current || current == HeatMode.Off)) {
                if (current != HeatMode.Off && wasSwitchedOff(now, next))
                    oweHeaterOff?.invoke(this) ?: writeMode(HeatMode.Off, reportedMode, wish)
                return now == mode
            }
            // Ignored: until the next attempt works, the limit has to hold here
            if (now == current)
                lowerTargetFor(current)
            current = now
        }
        return current == mode
    }

    /** [writeMode] for one step of a switch [from] → [mode]; keeps [passingSuperBoost]. */
    private suspend fun writeStep(write: HeatMode, current: HeatMode, from: HeatMode, mode: HeatMode, wish: Int): HeatMode? {
        // Before the write: one that fails may have reached the device all the same
        if (write == HeatMode.SuperBoost && mode != write && connectionState.value == ConnectionState.Connected)
            passingSuperBoost = true
        val now = if (passingSuperBoost) writePassing(write, current, from, wish) else writeMode(write, current, wish)
        if (now != null)
            passingSuperBoost = now == HeatMode.SuperBoost && mode != now && from != now
        return now
    }

    /**
     * [writeMode] for a step into or out of superboost on the way to another mode. If the write fails, the device is asked,
     * because it may have arrived all the same:
     * - Still in the mode [from] the whole switch began in: nothing has happened, so it throws.
     * - Otherwise a failed write counts like an ignored one, so the step is repeated.
     * - No connection or no answer: superboost is possible, and [stepTo] has the heater switched off.
     */
    @Suppress("SuspendFunSwallowedCancellation") // ensureActive() rethrows it; a Bluetooth timeout is a CancellationException too, but a failed write
    private suspend fun writePassing(write: HeatMode, current: HeatMode, from: HeatMode, wish: Int): HeatMode? =
        try {
            writeMode(write, current, wish)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (connectionState.value != ConnectionState.Connected)
                throw e
            awaitCertainMode(wish)
            when {
                modeWish.value != wish -> null
                current != from -> reportedMode
                // With an unanswered write the mode shown is the one from before it
                modeWrittenAt != null -> null
                reportedMode == from -> {
                    passingSuperBoost = false
                    throw e
                }
                else -> reportedMode
            }
        }

    /**
     * Whether a step that should lead to [next] and ended in [now] shows that the heater was off meanwhile: switched off at
     * the device, and the write may have switched it on again after that. The same if it is in boost, although
     * superboost + boost gives normal: then it had left superboost.
     */
    private fun wasSwitchedOff(now: HeatMode?, next: HeatMode) =
        now == HeatMode.Off || now == HeatMode.Boost && next == HeatMode.Normal

    /**
     * Writes [write] to a device in mode [from] and waits for what it reports then: another mode, or still
     * [from] if it ignored the write. Null if there was no answer, or if a newer wish than [wish] came up.
     */
    private suspend fun writeMode(write: HeatMode, from: HeatMode, wish: Int): HeatMode? {
        val expected = modeAfter(from, write)
        val before = statusAnswers.value
        modeWrittenAt = before
        send(P.setHeatMode(write.code()))
        awaitAnswer(wish) { it >= before + IGNORED_AFTER_ANSWERS || reportedMode == expected || reportedMode != from }
        val now = reportedMode
        // "Off" on a device shown as off proves nothing: that may be the state before a switch-on on its way
        if (now == expected && from != expected)
            modeWrittenAt = null
        return now.takeIf { modeWish.value == wish && (now == expected || now != from || statusAnswers.value >= before + IGNORED_AFTER_ANSWERS) }
    }

    /**
     * Waits for the real mode if [state] may still show an old one: after a mode write nobody saw confirmed
     * (its switch was ended by a newer wish), and before the first answer of a connection.
     */
    private suspend fun awaitCertainMode(wish: Int) {
        val written = modeWrittenAt
        val certainAt = when {
            // The first answer can have been on its way before the write
            written != null -> written + 2
            lastStatus == null -> statusAnswers.value + 1
            else -> return
        }
        awaitAnswer(wish) { it >= certainAt }
        if (statusAnswers.value >= certainAt)
            modeWrittenAt = null
    }

    /**
     * Waits until [isEnough] is true for the number of answers so far. Ends early for a wish newer than [wish], when
     * the connection is lost and when the device does not answer.
     */
    private suspend fun awaitAnswer(wish: Int, isEnough: (Int) -> Boolean) {
        withTimeoutOrNull(STATUS_ANSWER_TIMEOUT_MS) {
            combine(statusAnswers, modeWish, connectionState) { answers, latest, connection ->
                latest != wish || connection != ConnectionState.Connected || isEnough(answers)
            }.first { it }
        }
    }

    /** Before a step to [mode]: lowers a target that would pass the safety limit there and remembers the old one. */
    private suspend fun lowerTargetFor(mode: HeatMode) {
        val current = currentTarget() ?: return
        val limited = limitTarget(current, mode)
        if (limited >= current)
            return
        // The target from before an earlier lowering, if nobody changed it since
        val original = loweredForBoost?.takeIf { (_, to) -> isSameTarget(current, to) }?.first ?: current
        loweredForBoost = original to limited
        writeTarget(limited)
    }

    /** Undoes a lowering as far as [mode] allows; what is still lowered then stays remembered. */
    private suspend fun restoreTarget(mode: HeatMode) {
        val (original, lowered) = loweredForBoost ?: return
        val current = currentTarget() ?: return
        if (!isSameTarget(current, lowered)) {
            loweredForBoost = null
            return
        }
        val restored = limitTarget(original, mode)
        if (restored <= current)
            return
        loweredForBoost = (original to restored).takeIf { original > restored }
        writeTarget(restored)
    }

    private fun isSameTarget(a: Double, b: Double) = abs(a - b) < SAME_TARGET_C

    /** (target the user had, target it was lowered to) by the last boost switch; null = nothing lowered. */
    private var loweredForBoost: Pair<Double, Double>? = null

    private fun HeatMode.code() = when (this) {
        HeatMode.Off -> P.HEAT_OFF
        HeatMode.Normal -> P.HEAT_NORMAL
        HeatMode.Boost -> P.HEAT_BOOST
        HeatMode.SuperBoost -> P.HEAT_SUPERBOOST
    }

    override suspend fun setBoostOffset(celsius: Int) = setOffset(HeatMode.Boost, celsius)

    override suspend fun setSuperBoostOffset(celsius: Int) = setOffset(HeatMode.SuperBoost, celsius)

    /**
     * Changes the offset of [mode]. If it would lift the effective target
     * of the current heat mode above the safety limit, lowers the target first (inbox/vapo-app#97,
     * B3). That is the case in [mode] itself, and for the boost offset also in superboost, which
     * adds both offsets. In another mode the offset is taken into account on the mode switch.
     *
     * An offset with which a boost mode could not stay below the limit any more is refused, whatever mode the
     * device is in: its own button would lead there (inbox/vapo-app#135). Making an offset smaller always works.
     */
    private suspend fun setOffset(mode: HeatMode, offset: Int) = commands.withLock {
        val current = state.value
        val isBoost = mode == HeatMode.Boost
        val next = if (isBoost) current.copy(boostOffset = offset) else current.copy(superBoostOffset = offset)
        val before = if (isBoost) current.boostOffset else current.superBoostOffset
        if (before == null || offset > before) {
            val refusal = refusalOf(mode, next) ?: refusalOf(HeatMode.SuperBoost, next)
            if (refusal != null)
                throw LimitRefusedException(refusal.copy(byOffset = true))
        }
        lowerTargetForOffsets(next)
        send(if (isBoost) P.setBoostOffset(offset) else P.setSuperBoostOffset(offset))
    }

    /** Lowers the target if the offsets of [next] would lift it above the safety limit in the current mode. */
    private suspend fun lowerTargetForOffsets(next: VaporizerState) {
        val limit = maxTargetC() ?: return
        val target = currentTarget() ?: return
        val limited = minOf(target.coerceIn(tempRange), limitedTarget(next, limit, P.MIN_TEMP))
        if (limited < target)
            writeTarget(limited)
    }

    // Settings: the STATUS poll reports °F; brightness/vibration are requested again after the write.
    // Auto-off time and boost timeout are not supported yet (write format not documented).

    override suspend fun setBrightness(value: Int) {
        send(P.setBrightness(value))
        refreshBrightnessVibration()
    }

    override suspend fun setVibration(on: Boolean) {
        send(P.setVibration(on))
        refreshBrightnessVibration()
    }

    override suspend fun setFahrenheit(on: Boolean) = send(P.setFahrenheit(on))

    /** EXPERIMENTAL keep-alive: sets the countdown back to the device's own start value (119 s). */
    override suspend fun extendAutoOff(): Boolean {
        send(P.setAutoOffTimer(AUTO_OFF_RESET_SEC))
        return true
    }

    private suspend fun refreshBrightnessVibration() {
        delay(SETTINGS_REFRESH_DELAY_MS)
        send(P.request(P.CMD_BRIGHTNESS_VIBRATION))
    }

    companion object {
        /**
         * Sequence of mode writes that leads from [from] to [to] on the real Venty
         * (see [setHeatMode]). [viaSuperBoost] = superboost may be passed on the way. Public for tests.
         */
        fun heatModePlan(from: HeatMode, to: HeatMode, viaSuperBoost: Boolean = true): List<HeatMode> = when {
            // Off is always sent: it is safe in every mode and must work even on a stale state
            to == HeatMode.Off -> listOf(HeatMode.Off)
            // Same mode: nothing to do. Writing it again is NOT harmless: in a boost mode the device
            // moves on to the next mode like on its button (inbox/vapo-app#97, measured 19.12.2026)
            to == from -> emptyList()
            to == HeatMode.Normal && from == HeatMode.Boost ->
                if (viaSuperBoost) listOf(HeatMode.SuperBoost, HeatMode.Boost) else listOf(HeatMode.Off, HeatMode.Normal)
            to == HeatMode.Normal && from == HeatMode.SuperBoost -> listOf(HeatMode.Boost)
            to == HeatMode.Boost && from == HeatMode.SuperBoost -> listOf(HeatMode.Boost, HeatMode.Boost)
            else -> listOf(to)
        }

        /** The mode the real Venty is in after [write] was written to it in mode [from]; only for the writes of [heatModePlan]. */
        private fun modeAfter(from: HeatMode, write: HeatMode): HeatMode =
            if (from == HeatMode.SuperBoost && write == HeatMode.Boost) HeatMode.Normal else write

        /** Two steps at most, and each may get lost once. */
        private const val MAX_MODE_WRITES = 4
        /** With the old mode in this many answers after a write (about 2 s) the device has ignored it. */
        private const val IGNORED_AFTER_ANSWERS = 4
        /** An answer can be older than a target write, and the one after a mode change still carries the old target. */
        private const val TARGET_SHOWN_AFTER_ANSWERS = 3
        /** Several polls: longer than that without an answer means the link hangs. */
        private const val STATUS_ANSWER_TIMEOUT_MS = 3_000L
        /** Two targets this close are the same (the device reports 1/10 °C). */
        private const val SAME_TARGET_C = 0.05
        private const val POLL_INTERVAL_MS = 500L
        /** Start value of the Venty countdown as observed on the real device. */
        private const val AUTO_OFF_RESET_SEC = 119
    }
}
