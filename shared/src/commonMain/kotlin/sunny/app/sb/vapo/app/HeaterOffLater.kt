package sunny.app.sb.vapo.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.device.Vaporizer

/**
 * "Heater off N minutes after the workflow" (third start mode). Bound to one run and one device: another run
 * that switches the heater itself ([takenBy]), or switching the heater off, drops it. The switch-off itself is owed ([OwedOff]), so a
 * connection that is gone when the time is up does not lose it (inbox/vapo-app#134).
 *
 * @param clock sleep-proof clock (ms)
 */
internal class HeaterOffLater(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val owedOff: OwedOff,
) {
    private val _inSec = MutableStateFlow<Int?>(null)

    /** Countdown to the switch-off, null = none pending or the workflow still runs. */
    val inSec: StateFlow<Int?> = _inSec.asStateFlow()

    private var job: Job? = null

    /** A switch-off is planned, also while its workflow still runs. */
    val isPending: Boolean get() = job?.isActive == true

    /** The run whose end starts the countdown. */
    private var ownRun: Job? = null

    /** Switches the heater of [device] off [minutes] after [run] (the job of that very run) has ended. */
    fun start(device: Vaporizer, run: Job, minutes: Int) {
        cancel()
        ownRun = run
        job = scope.launch {
            run.join()
            // Fixed end time on the sleep-proof clock (a 1-s loop drifts and stands still in deep sleep)
            val end = clock() + minutes * MINUTE_MS
            // Switched on by the last step, the device may not have reported it yet
            withTimeoutOrNull(HEATER_REPORT_MS) { device.state.first { it.heaterOn } }
            while (device.state.value.heaterOn) {
                val left = end - clock()
                if (left <= 0) {
                    owedOff.switchOff(device, SwitchPart.Heater)
                    break
                }
                _inSec.value = ((left + 999) / 1_000).toInt()
                delay(minOf(left, TICK_MS))
            }
            _inSec.value = null
        }
    }

    /**
     * [run] decides about the heater from now on: drops a switch-off planned after another run. Not already when
     * it starts: stopped before it heats, it would leave the heater on for good.
     */
    fun takenBy(run: Job) {
        if (run !== ownRun)
            cancel()
    }

    private fun cancel() {
        job?.cancel()
        job = null
        _inSec.value = null
    }

    /**
     * The connection to [device] is about to be closed on purpose: the heater goes off now instead of
     * later, because nobody could switch it off then. Also if it is not reported on (yet): the run may just
     * have switched it on. Only notes it; [OwedOff.settle] sends it.
     */
    fun end(device: Vaporizer) {
        val pending = isPending
        cancel()
        if (pending)
            owedOff.owe(device, SwitchPart.Heater)
    }

    private companion object {
        const val TICK_MS = 1_000L

        /** A heater not reported on this long after the run is off: nothing to switch off later. */
        const val HEATER_REPORT_MS = 5_000L
        const val MINUTE_MS = 60_000L
    }
}
