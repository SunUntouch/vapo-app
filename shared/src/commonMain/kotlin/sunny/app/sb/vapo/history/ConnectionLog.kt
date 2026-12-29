package sunny.app.sb.vapo.history

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import sunny.app.sb.vapo.ble.ConnectionState

/**
 * Writes the connection changes of a device into this run log until cancelled:
 * [EventKind.Connected] when the connection stands, [EventKind.Disconnected] when it drops.
 *
 * A [StateFlow] collector only sees the newest value when it gets to run, and the controller's
 * connection loop starts the next attempt right after a drop (inbox/vapo-app#105). So a drop is
 * also logged when the collector never sees "disconnected":
 * - the connection left "connected" for another state ("connecting" replaced "disconnected"); the
 *   "disconnected" that may follow such a logged drop is not logged a second time;
 * - the collector saw "connected" both before and after, but [connections] (the device's
 *   [connection count][sunny.app.sb.vapo.device.Vaporizer.connectionCount]) changed: the drop and
 *   the reconnect both happened in between (the case the workflow runner catches since
 *   inbox/vapo-app#92). Then "disconnected" and "connected" are logged together.
 *
 * A failed attempt (connecting → disconnected) is logged as before.
 *
 * @param connection the device's connection state
 * @param connections the device's connection count; a device raises it right after it reports
 *   "connected" for a new connection, so one raise after an observed "connected" belongs to it
 */
suspend fun RunLog.followConnection(connection: StateFlow<ConnectionState>, connections: StateFlow<Int>) {
    var last = connection.value
    var lastCount = connections.value
    // The drop was already logged when the connection left "connected" for another state
    var dropLogged = false
    // "connected" was logged, the raise of the count for that connection may still come
    var countPending = false
    combine(connection, connections) { state, count -> state to count }.collect { (state, count) ->
        val newCount = count != lastCount
        lastCount = count
        when {
            state == last && !newCount -> return@collect
            // Same state, only the count moved: either the raise for the connection logged just
            // before, or a whole drop and reconnect this collector never saw
            state == last -> {
                if (state == ConnectionState.Connected && !countPending) {
                    add(EventKind.Disconnected)
                    add(EventKind.Connected)
                }
                countPending = false
                return@collect
            }
            state == ConnectionState.Connected -> {
                add(EventKind.Connected)
                // The count rose in the same step already, or its raise is still to come
                countPending = !newCount
            }
            state == ConnectionState.Disconnected -> if (!dropLogged) add(EventKind.Disconnected)
            last == ConnectionState.Connected -> add(EventKind.Disconnected)
            else -> Unit
        }
        dropLogged = last == ConnectionState.Connected && state != ConnectionState.Connected && state != ConnectionState.Disconnected
        last = state
    }
}
