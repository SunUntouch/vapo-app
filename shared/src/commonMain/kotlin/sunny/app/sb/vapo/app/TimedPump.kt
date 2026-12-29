package sunny.app.sb.vapo.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.device.OffResult
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.switchOffIn
import sunny.app.sb.vapo.settings.BalloonProfile

/**
 * The pump outside a workflow with an end: the balloon limit of the manual pump, the pump burst and
 * the balloon measurement. Its switch-off is owed ([OwedOff]) to the device it was started on, never
 * to whatever device is active when the time is up (inbox/vapo-app#134).
 *
 * Switching the pump on is the caller's job; this class only makes sure that it ends.
 *
 * @param clock sleep-proof clock (ms)
 */
internal class TimedPump(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val owedOff: OwedOff,
    private val report: (AppMessage) -> Unit,
) {
    private val _stopInSec = MutableStateFlow<Int?>(null)

    /** Seconds until the pump stops by itself, null = no limit running. */
    val stopInSec: StateFlow<Int?> = _stopInSec.asStateFlow()

    private val _stopTotalSec = MutableStateFlow<Int?>(null)

    /** Full length of the running limit in seconds. */
    val stopTotalSec: StateFlow<Int?> = _stopTotalSec.asStateFlow()

    private val _measureMs = MutableStateFlow<Long?>(null)

    /** Running balloon measurement: milliseconds so far, null = none. */
    val measureMs: StateFlow<Long?> = _measureMs.asStateFlow()

    private val _measureStands = MutableStateFlow(false)

    /** The clock of the measurement stands, because the pump was switched off meanwhile. */
    val measureStands: StateFlow<Boolean> = _measureStands.asStateFlow()

    /** The running pump ends by itself or with [end]. */
    val isRunning: Boolean get() = _stopInSec.value != null || _measureMs.value != null

    /** Like [isRunning], and the pump is on or was just switched on. */
    val isPumping: Boolean get() = _stopInSec.value != null || (_measureMs.value != null && !_measureStands.value)

    private var limitJob: Job? = null

    /**
     * A running balloon measurement. Its clock stands while the pump is off, whoever switched it off (the notification,
     * a widget, the button on the device): [ms] is the time the balloon was filled, not the time until "full" was tapped.
     */
    private inner class Measurement(val device: Vaporizer, val balloonId: String?) {
        /** Runs until the longest measuring time; set right after the start. */
        var timer: Job? = null

        var ms = 0L
            private set
        private var countedAt = clock()
        private var ran = false
        private var counting = true

        /** Every [MEASURE_TICK_MS]: adds the time since the last call if the pump ran, and looks whether it runs now. */
        fun count() {
            val now = clock()
            if (counting)
                ms += now - countedAt
            countedAt = now
            val on = device.state.value.pumpOn
            ran = ran || on
            // Until the device reports the pump for the first time, it counts as running: it was just switched on
            counting = on || !ran
            _measureStands.value = !counting
        }
    }

    private var measurement: Measurement? = null

    /** The stored balloon the running measurement is for, null = a new one, or none is running. */
    val measuredBalloonId: String? get() = measurement?.balloonId

    /**
     * Stops the pump of [device] in [limitMs]; [message] = tell "balloon full" once it is off.
     *
     * The limit ends early only when the pump was seen running and then stays off, i.e. someone else
     * stopped it. A pump that has not been reported on yet may still start: a slow connection can hold
     * the switch-on back for seconds.
     */
    fun startLimit(device: Vaporizer, limitMs: Long, message: Boolean) {
        cancelLimit()
        val end = clock() + limitMs
        _stopTotalSec.value = wholeSeconds(limitMs)
        limitJob = scope.launch {
            var ran = false
            var offSince: Long? = null
            while (true) {
                val now = clock()
                if (device.state.value.pumpOn) {
                    ran = true
                    offSince = null
                } else if (ran) {
                    val since = offSince ?: now.also { offSince = it }
                    if (now - since >= STAYS_OFF_MS) {
                        _stopInSec.value = null
                        return@launch
                    }
                }
                val left = end - now
                if (left <= 0)
                    break
                _stopInSec.value = wholeSeconds(left).takeIf { offSince == null }
                // Short steps, so the stop is on time
                delay(minOf(left, COUNTDOWN_TICK_MS))
            }
            val owed = owedOff.switchOff(device, SwitchPart.Pump)
            _stopInSec.value = null
            // Only what the device reported; if it does not, OwedOff keeps trying and tells the user
            if (owed.await(OwedOff.REPORT_MS) == OffResult.Off && message && ran)
                report(AppMessage.PumpAutoStopped)
        }
    }

    /** Ends the limit without switching the pump off: someone else decides about the pump now. */
    fun cancelLimit() {
        limitJob?.cancel()
        limitJob = null
        _stopInSec.value = null
    }

    /**
     * Measures a balloon on [device] from now on, until [finishMeasure] or the longest measuring time.
     * [balloonId] = the stored balloon it is for, null = a new one.
     */
    fun startMeasure(device: Vaporizer, balloonId: String?) {
        cancelLimit()
        dropMeasure()
        val started = Measurement(device, balloonId)
        measurement = started
        _measureMs.value = 0
        started.timer = scope.launch {
            while (true) {
                started.count()
                if (started.ms >= BalloonProfile.MAX_MEASURE_MS)
                    break
                _measureMs.value = started.ms
                delay(MEASURE_TICK_MS)
            }
            measurement = null
            _measureStands.value = false
            val owed = owedOff.switchOff(device, SwitchPart.Pump)
            _measureMs.value = null
            if (owed.await(OwedOff.REPORT_MS) == OffResult.Off)
                report(AppMessage.BalloonMeasureTooLong)
        }
    }

    /** Ends the measurement and switches the pump off. Returns the measured time (ms), null = none was running. */
    fun finishMeasure(): Long? {
        val running = measurement ?: return null
        running.count()
        dropMeasure()
        owedOff.switchOffIn(scope, running.device, SwitchPart.Pump)
        return running.ms
    }

    private fun dropMeasure() {
        measurement?.timer?.cancel()
        measurement = null
        _measureMs.value = null
        _measureStands.value = false
    }

    /**
     * The connection to [device] is about to be closed on purpose: a timed pump ends now, because nobody
     * could stop it later. Only notes the switch-off; [OwedOff.settle] sends it. A pump switched on by
     * hand without a limit stays as it is.
     */
    fun end(device: Vaporizer) {
        val timed = limitJob?.isActive == true || measurement != null
        cancelLimit()
        dropMeasure()
        if (timed)
            owedOff.owe(device, SwitchPart.Pump)
    }

    private fun wholeSeconds(ms: Long): Int = ((ms + 999) / 1_000).toInt()

    private companion object {
        /** Update rate of the countdown. */
        const val COUNTDOWN_TICK_MS = 250L

        const val MEASURE_TICK_MS = 100L

        /**
         * How long a pump that ran has to be off before the limit counts as ended by someone else.
         * Longer than one Bluetooth operation may take (5 s): off and on again in quick succession shows
         * a short "off" of the old run while the new switch-on is still waiting.
         */
        const val STAYS_OFF_MS = 6_000L
    }
}
