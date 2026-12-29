package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.ble.ConnectionState

/** What the background service should do with the current connection (see [ServiceLifetime]). */
sealed interface ServiceDecision {
    /** No active device (the user disconnected) or the reconnect grace time is over. */
    data object Stop : ServiceDecision

    /** Connected: keep running, no deadline. */
    data object Keep : ServiceDecision

    /**
     * Not connected, but the controller still tries to reconnect: keep running until [stopAtMs]
     * (same clock as the `nowMs` passed to [ServiceLifetime.update]).
     */
    data class Reconnecting(val stopAtMs: Long) : ServiceDecision
}

/**
 * Decides how long the foreground service stays up while the active device is not connected
 * (inbox/vapo-app#86).
 *
 * The connection loop of the controller keeps retrying as long as a device is active, with pauses
 * in which the connection is [ConnectionState.Disconnected]. Stopping the service in such a pause
 * let Android end the process and with it the loop and the safety watch. On the other hand a device
 * that was simply switched off would keep the service (notification, wake lock) up forever, so it
 * stays at most [graceMs] without a connection:
 *
 * - no active device: stop at once;
 * - not connected (disconnected, connecting, disconnecting, waiting for Bluetooth): keep running
 *   until [graceMs] after the connection was lost, or after the start without a connection;
 * - connected again: the grace time starts anew with the next loss.
 *
 * A short [ConnectionState.Connecting] between two attempts does not reset the grace time; only
 * [ConnectionState.Connected] does. Pure logic without a clock of its own, so it is testable;
 * create one per device.
 */
class ServiceLifetime(private val graceMs: Long = RECONNECT_GRACE_MS) {
    /** When the connection was lost (or the service started without one); null while connected. */
    private var lostAtMs: Long? = null

    /** The decision for [connection] at [nowMs]; [hasDevice] false means the user disconnected. */
    fun update(hasDevice: Boolean, connection: ConnectionState, nowMs: Long): ServiceDecision {
        if (!hasDevice) {
            lostAtMs = null
            return ServiceDecision.Stop
        }
        if (connection == ConnectionState.Connected) {
            lostAtMs = null
            return ServiceDecision.Keep
        }
        val since = lostAtMs ?: nowMs.also { lostAtMs = it }
        val stopAt = since + graceMs
        return if (nowMs >= stopAt) ServiceDecision.Stop else ServiceDecision.Reconnecting(stopAt)
    }

    companion object {
        /** How long the service keeps trying without a connection (decided 2026-12-17: 10 min). */
        const val RECONNECT_GRACE_MS = 10 * 60 * 1_000L
    }
}
