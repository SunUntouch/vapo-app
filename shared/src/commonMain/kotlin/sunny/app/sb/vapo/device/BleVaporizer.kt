package sunny.app.sb.vapo.device

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.ConnectionState

/**
 * Base class for all BLE devices.
 *
 * It manages the connection "session": a coroutine job of its own per connection, in which the
 * notification collector and device-specific background work (e.g. the Venty polling) run.
 * If the connection drops or [disconnect] is called, the session ends automatically together
 * with all child coroutines. A new [connect] starts a fresh one.
 *
 * Subclasses only implement [onConnected] (initialization) and [onNotification]
 * (apply incoming data to [mutableState]/[mutableInfo]).
 */
abstract class BleVaporizer(
    final override val address: String,
    final override val name: String,
    protected val connection: BleConnection,
    private val parentScope: CoroutineScope,
) : Vaporizer {

    protected val mutableState = MutableStateFlow(VaporizerState())
    final override val state: StateFlow<VaporizerState> = mutableState.asStateFlow()

    protected val mutableInfo = MutableStateFlow(DeviceInfo())
    final override val info: StateFlow<DeviceInfo> = mutableInfo.asStateFlow()

    protected val mutableSettings = MutableStateFlow(DeviceSettings())
    final override val settings: StateFlow<DeviceSettings> = mutableSettings.asStateFlow()

    final override val connectionState: StateFlow<ConnectionState> get() = connection.state

    private val connections = MutableStateFlow(0)
    final override val connectionCount: StateFlow<Int> = connections.asStateFlow()

    private var session: Job? = null

    @Suppress("SuspendFunSwallowedCancellation") // false positive: CancellationException is rethrown or the block is NonCancellable
    override suspend fun connect() {
        session?.cancel()
        val wasConnected = connection.state.value == ConnectionState.Connected
        connection.connect()
        // A connection that stood already is no new one (a running workflow keeps going)
        if (!wasConnected)
            connections.update { it + 1 }

        val job = SupervisorJob(parentScope.coroutineContext[Job])
        session = job
        val scope = CoroutineScope(parentScope.coroutineContext + job)

        // UNDISPATCHED: the collector is guaranteed to be active before the first answers arrive.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            connection.notifications.collect { onNotification(it.characteristic.lowercase(), it.value) }
        }
        // Connection dropped → end the session (stops e.g. the polling)
        scope.launch {
            connection.state.first { it == ConnectionState.Disconnected }
            job.cancel()
        }

        try {
            onConnected(scope)
        } catch (e: Exception) {
            disconnect()
            throw e
        }
    }

    override suspend fun disconnect() {
        session?.cancel()
        session = null
        connection.disconnect()
    }

    /** Initial read, enable notifications, start polling in [session] if needed. */
    protected abstract suspend fun onConnected(session: CoroutineScope)

    /**
     * Called for every incoming notification; [characteristic] is lowercase.
     * Runs on the collector thread, so it must be fast and must not block.
     */
    protected abstract fun onNotification(characteristic: String, value: ByteArray)

    /** Atomic state update (thread-safe thanks to MutableStateFlow.update). */
    protected inline fun updateState(block: (VaporizerState) -> VaporizerState) = mutableState.update(block)
}
