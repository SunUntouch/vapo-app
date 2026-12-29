package sunny.app.sb.vapo.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Vaporizer

/**
 * Keeps the active device connected: connects, and after a failure or a dropped connection tries
 * again in the background with growing pauses ([RETRY_DELAYS_SEC]) until it works or the user
 * disconnects. Failures of the automatic attempts are not reported as a message (the connection
 * indicator on the control page shows them); only an attempt started with "connect now"
 * ([start] with `reportFirstFailure`) reports its failure.
 *
 * While Bluetooth is off ([BlePlatform.bluetoothOn]) the loop waits instead of counting failures,
 * and when it comes back it connects right away (issue #10: before, the pauses had grown to 15 s
 * and the app kept waiting after Bluetooth was switched on again).
 *
 * @param active the loop ends once its device is not the active one any more
 * @param onConnected runs right after every successful connect, before anything else of the loop
 */
internal class ConnectionLoop(
    private val platform: BlePlatform,
    private val scope: CoroutineScope,
    private val active: StateFlow<Vaporizer?>,
    private val bleLog: BleLog,
    private val report: (AppMessage) -> Unit,
    private val onConnected: suspend (Vaporizer) -> Unit,
) {
    private val _retryInSec = MutableStateFlow<Int?>(null)

    /** Seconds until the next automatic connection attempt; null while connected or connecting. */
    val retryInSec: StateFlow<Int?> = _retryInSec.asStateFlow()

    private val _waitingForBluetooth = MutableStateFlow(false)

    /** True while the loop makes no attempts because Bluetooth is off. */
    val waitingForBluetooth: StateFlow<Boolean> = _waitingForBluetooth.asStateFlow()

    private var job: Job? = null

    /** Connects [device] and keeps it connected; replaces a loop that is running. */
    fun start(device: Vaporizer, reportFirstFailure: Boolean = false) {
        job?.cancel()
        _retryInSec.value = null
        _waitingForBluetooth.value = false
        val run = Run(device, reportFirstFailure)
        job = scope.launch { run.keepConnected() }
    }

    /** No further attempts; the connection itself stays as it is. */
    fun stop() {
        job?.cancel()
        job = null
        _retryInSec.value = null
        _waitingForBluetooth.value = false
    }

    /** One [start]: its device and what it has been through so far. */
    private inner class Run(private val device: Vaporizer, private var reportFailure: Boolean) {
        private val usesAdapter = platform.usesAdapter(device.address)
        private var failures = 0

        private val isBluetoothOff: Boolean get() = usesAdapter && !platform.bluetoothOn.value

        suspend fun keepConnected() {
            while (active.value === device) {
                when {
                    isBluetoothOff -> {
                        waitForBluetooth()
                        failures = 0
                        reportFailure = false
                    }
                    device.connectionState.value == ConnectionState.Connected -> {
                        // Connected: wait until it drops, then reconnect right away
                        failures = 0
                        device.connectionState.first { it == ConnectionState.Disconnected }
                    }
                    !attempt() -> pause()
                }
            }
        }

        /** One attempt to connect; false = it failed. */
        private suspend fun attempt(): Boolean {
            // Not seen in a scan yet (e.g. right after the app started, connected from the list), or
            // unreached twice in a row: the stack may not know the device's address type, look once
            if (usesAdapter && (failures == LOOK_AFTER_FAILURES || failures == 0 && !platform.knows(device.address)))
                lookFor(device.address)
            try {
                device.connect()
                onConnected(device)
                failures = 0
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (reportFailure)
                    report(AppMessage.ConnectFailed(e.detail()))
                reportFailure = false
                return false
            }
        }

        /** Counts the failure and waits before the next attempt, longer each time. */
        private suspend fun pause() {
            val pause = RETRY_DELAYS_SEC[minOf(failures, RETRY_DELAYS_SEC.lastIndex)]
            failures++
            for (left in pause downTo 1) {
                // Bluetooth went off during the pause: stop counting, the loop waits for it instead
                if (isBluetoothOff)
                    break
                _retryInSec.value = left
                delay(1_000)
            }
            _retryInSec.value = null
        }
    }

    /**
     * Waits until Bluetooth is on again and gives the stack a moment to start. After a Bluetooth
     * restart Android has forgotten the address type of devices that are not paired (the S&B devices
     * never are), so the platform no longer [knows][BlePlatform.knows] the device and the loop looks
     * for it in a short scan before the next attempt (issue #10; on 2026-12-06 the Venty connected
     * only after such a scan).
     */
    private suspend fun waitForBluetooth() {
        _waitingForBluetooth.value = true
        bleLog.info("Bluetooth off: waiting before connecting again")
        try {
            platform.bluetoothOn.first { it }
        } finally {
            _waitingForBluetooth.value = false
        }
        bleLog.info("Bluetooth on again: looking for the device, then connecting")
        delay(BLUETOOTH_SETTLE_MS)
    }

    /**
     * Short scan until [address] shows up (at most [LOOK_FOR_DEVICE_MS]), so the platform knows the
     * device's address type for the next attempt. Failures only end up in the BLE log.
     */
    private suspend fun lookFor(address: String) {
        val seen = try {
            withTimeoutOrNull(LOOK_FOR_DEVICE_MS) {
                platform.scanner.scan().first { it.address == address }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            bleLog.info("short scan for the device failed: ${e.message}")
            null
        }
        bleLog.info(if (seen != null) "device seen in the short scan" else "device not seen in the short scan, connecting anyway")
    }

    private companion object {
        /** Pauses between automatic connection attempts, the last one repeats. */
        val RETRY_DELAYS_SEC = listOf(3, 5, 10, 15)

        /** Time the Bluetooth stack gets after switching on before the first connection attempt. */
        const val BLUETOOTH_SETTLE_MS = 1_500L

        /** Longest short scan for the active device (not seen yet, after Bluetooth came back, or repeated failures). */
        const val LOOK_FOR_DEVICE_MS = 5_000L

        /** After this many failed attempts in a row the next one is preceded by a short scan. */
        const val LOOK_AFTER_FAILURES = 2
    }
}
