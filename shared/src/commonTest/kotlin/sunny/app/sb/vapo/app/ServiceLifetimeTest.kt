package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import sunny.app.sb.vapo.ble.ConnectionState

/** How long the background service stays up without a connection (inbox/vapo-app#86). */
class ServiceLifetimeTest {
    private val grace = ServiceLifetime.RECONNECT_GRACE_MS
    private val minute = 60_000L

    @Test
    fun noActiveDeviceStopsAtOnce() {
        val rule = ServiceLifetime()
        assertEquals(ServiceDecision.Stop, rule.update(false, ConnectionState.Connected, 0))
        assertEquals(ServiceDecision.Stop, rule.update(false, ConnectionState.Disconnected, 0))
    }

    @Test
    fun connectedKeepsRunning() {
        assertEquals(ServiceDecision.Keep, ServiceLifetime().update(true, ConnectionState.Connected, 5))
    }

    @Test
    fun lostConnectionKeepsRunningForTenMinutes() {
        val rule = ServiceLifetime()
        rule.update(true, ConnectionState.Connected, 0)
        assertEquals(ServiceDecision.Reconnecting(1_000 + grace), rule.update(true, ConnectionState.Disconnected, 1_000))
        assertEquals(ServiceDecision.Reconnecting(1_000 + grace), rule.update(true, ConnectionState.Disconnected, 1_000 + 9 * minute))
        assertEquals(ServiceDecision.Stop, rule.update(true, ConnectionState.Disconnected, 1_000 + grace))
    }

    @Test
    fun startWithoutConnectionCountsFromTheStart() {
        val rule = ServiceLifetime()
        assertEquals(ServiceDecision.Reconnecting(500 + grace), rule.update(true, ConnectionState.Connecting, 500))
        assertEquals(ServiceDecision.Stop, rule.update(true, ConnectionState.Disconnected, 500 + grace))
    }

    @Test
    fun shortConnectingBetweenAttemptsDoesNotResetTheDeadline() {
        val rule = ServiceLifetime()
        rule.update(true, ConnectionState.Connected, 0)
        rule.update(true, ConnectionState.Disconnected, 0)
        // Every attempt of the loop: connecting for a moment, then disconnected again
        for (t in 1..9) {
            assertEquals(ServiceDecision.Reconnecting(grace), rule.update(true, ConnectionState.Connecting, t * minute))
            assertEquals(ServiceDecision.Reconnecting(grace), rule.update(true, ConnectionState.Disconnected, t * minute + 3_000))
        }
        assertEquals(ServiceDecision.Stop, rule.update(true, ConnectionState.Connecting, grace))
    }

    @Test
    fun reconnectingStartsTheDeadlineAnew() {
        val rule = ServiceLifetime()
        rule.update(true, ConnectionState.Disconnected, 0)
        assertEquals(ServiceDecision.Keep, rule.update(true, ConnectionState.Connected, 8 * minute))
        assertEquals(ServiceDecision.Reconnecting(9 * minute + grace), rule.update(true, ConnectionState.Disconnected, 9 * minute))
        assertEquals(ServiceDecision.Reconnecting(9 * minute + grace), rule.update(true, ConnectionState.Disconnected, 18 * minute))
    }

    @Test
    fun disconnectingCountsAsNotConnected() {
        val rule = ServiceLifetime(graceMs = 1_000)
        assertEquals(ServiceDecision.Reconnecting(1_000), rule.update(true, ConnectionState.Disconnecting, 0))
        assertEquals(ServiceDecision.Stop, rule.update(true, ConnectionState.Disconnected, 1_000))
    }
}
