package sunny.app.sb.vapo.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Vaporizer

/**
 * The one action that waits for its connection: "connect and heat" or "connect and start".
 *
 * @param clock monotonic milliseconds that go on while the phone sleeps
 * @param connect makes a found device the active one
 */
internal class AfterConnecting(
    private val scope: CoroutineScope,
    private val active: StateFlow<Vaporizer?>,
    private val clock: () -> Long,
    private val connect: (FoundDevice) -> Unit,
) {
    private var waiting: Job? = null

    /**
     * Connects [found] and runs [action] right when its connection stands. Gives up after
     * [TIMEOUT_MS], and ends for good when the user disconnects, picks another device, switches the heater off or says "stop":
     * before inbox/vapo-app#136 it was still waiting after "disconnect", and connecting again by hand switched the heater on.
     * A newer action replaces it.
     *
     * Bound to the device object, because every [connect][VapoController.connect] after a
     * [disconnect][VapoController.disconnect] makes a new one. [VapoController.connectionChoices]
     * would be too strict: opening the page of the connecting device or "connect now" count there too, and both go
     * well with the wish to heat.
     */
    fun run(found: FoundDevice, action: suspend (Vaporizer) -> Unit) {
        waiting?.cancel()
        connect(found)
        // Null if the connection was refused: there is nothing to wait for
        val device = active.value?.takeIf { it.address == found.address } ?: return
        val askedAt = clock()
        waiting = scope.launch {
            val isConnected = withTimeoutOrNull(TIMEOUT_MS) {
                combine(active, device.connectionState) { current, state ->
                    if (current === device) state else null
                }.first { it == null || it == ConnectionState.Connected } != null
            }
            // The timeout stands still while the phone sleeps: nobody expects the heater after minutes in the pocket
            if (isConnected == true && clock() - askedAt <= TIMEOUT_MS)
                action(device)
        }
    }

    /** The user does not want it any more. */
    fun cancel() {
        waiting?.cancel()
    }

    /**
     * Lets the first status reads of a new connection finish before commands are sent. False if [device] is not
     * the active one any more after that: the command was not meant for another device.
     */
    suspend fun staysActive(device: Vaporizer): Boolean {
        delay(FIRST_STATUS_SETTLE_MS)
        return active.value === device
    }

    private companion object {
        const val TIMEOUT_MS = 90_000L

        /** Time for the first status reads after connecting, before commands are sent. */
        const val FIRST_STATUS_SETTLE_MS = 1_500L
    }
}
