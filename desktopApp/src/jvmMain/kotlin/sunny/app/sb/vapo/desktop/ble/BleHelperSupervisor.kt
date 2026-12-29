package sunny.app.sb.vapo.desktop.ble

import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.util.realtimeMillis

/**
 * Keeps a BLE helper process running (inbox/vapo-app#137): when it ends by itself (a crash, killed by the user or a
 * virus scanner), a new one is started after a pause, at most [MAX_RESTARTS] times within [RESTART_WINDOW_MS]. After
 * that it gives up ([usable] turns false), so a helper that cannot run does not start over and over for hours. One
 * the app ended on purpose ([kill]) does not count: it is replaced each time.
 *
 * The platform learns of both through [events]; reconnecting the device is the controller's job as always.
 *
 * @param startProcess starts one helper whose events go to the given flow. Throws [IOException] when Windows cannot
 *   start it; the first start is part of the constructor and passes that exception on.
 * @param pause waits before a restart (tests do not wait)
 * @param clock sleep-proof clock (ms) for the restart limit
 */
class BleHelperSupervisor(
    scope: CoroutineScope,
    private val startProcess: (MutableSharedFlow<JsonObject>) -> BleHelperProcess,
    private val log: (String) -> Unit = {},
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val clock: () -> Long = { realtimeMillis() },
) : BleHelper {
    private val _events = MutableSharedFlow<JsonObject>(extraBufferCapacity = BleHelperProcess.EVENT_BUFFER)
    override val events: SharedFlow<JsonObject> = _events.asSharedFlow()

    private val _usable = MutableStateFlow(true)

    /** False once the helper ended too often: no Bluetooth until the app starts again. */
    val usable: StateFlow<Boolean> = _usable.asStateFlow()

    /** The running helper, null between two of them. */
    @Volatile
    private var process: BleHelperProcess? = startProcess(_events)

    @Volatile
    private var closed = false

    /** The process that was ended by [kill]. */
    @Volatile
    private var killed: BleHelperProcess? = null

    /** When helpers were started again, for the limit. */
    private val restarts = ArrayDeque<Long>()

    init {
        scope.launch {
            while (true) {
                val ended = process
                ended?.awaitEnd()
                process = null
                process = startAgain(onPurpose = ended === killed) ?: break
                _events.emit(localEvent(HELPER_STARTED))
            }
        }
    }

    /** Starts a new helper after a pause that grows with every restart; null = the app closes, or too many. */
    private suspend fun startAgain(onPurpose: Boolean): BleHelperProcess? {
        var counts = !onPurpose
        while (!closed) {
            restarts.removeAll { clock() - it > RESTART_WINDOW_MS }
            if (counts && restarts.size >= MAX_RESTARTS) {
                log("helper ended ${restarts.size + 1} times, not started again")
                _usable.value = false
                return null
            }
            pause(if (counts) RESTART_PAUSES_MS[restarts.size] else RESTART_PAUSES_MS.first())
            if (counts)
                restarts.addLast(clock())
            if (closed)
                break
            log("starting the helper again" + if (counts) " (${restarts.size} of $MAX_RESTARTS)" else "")
            try {
                return startProcess(_events)
            } catch (e: IOException) {
                log("helper could not start: ${e.message}")
                counts = true
            }
        }
        return null
    }

    override suspend fun request(op: String, fields: Map<String, JsonElement>, timeoutMs: Long): JsonObject =
        (process ?: throw BleException("BLE helper is not running")).request(op, fields, timeoutMs)

    override fun kill(reason: String) {
        // One that has just crashed still counts, else a helper that crashes on every disconnect would never be given up
        process?.takeIf { it.isRunning }?.let {
            killed = it
            it.kill(reason)
        }
    }

    /** Ends the helper for good (it disconnects every device first). Blocks up to a few seconds. */
    fun close() {
        closed = true
        process?.close()
    }

    companion object {
        /** Pause before each restart within the window. */
        private val RESTART_PAUSES_MS = listOf(1_000L, 5_000L, 15_000L)

        /** So many new helpers within [RESTART_WINDOW_MS], then it is given up. */
        val MAX_RESTARTS = RESTART_PAUSES_MS.size

        const val RESTART_WINDOW_MS = 10 * 60 * 1_000L
    }
}
