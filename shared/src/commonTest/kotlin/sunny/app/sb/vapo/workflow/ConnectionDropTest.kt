package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.RunLog
import sunny.app.sb.vapo.history.followConnection
import sunny.app.sb.vapo.testing.FakeVaporizer

/**
 * A dropped connection during a workflow (inbox/vapo-app#105): the session's run log must hold
 * "connection lost" and then "workflow failed". On the phone (18.12.2026, Volcano switched off while a
 * workflow was paused) both were missing: the connection loop's next attempt replaced "disconnected"
 * with "connecting" before the runner's watcher and the run log observer looked.
 */
class ConnectionDropTest {

    private class Setup(val device: FakeVaporizer, val runner: WorkflowRunner, val log: RunLog)

    /** Device, runner and the controller's connection observer, all writing into one run log. */
    private fun TestScope.setup(): Setup {
        val device = FakeVaporizer()
        val log = RunLog(clock = { testScheduler.currentTime })
        backgroundScope.launch { log.followConnection(device.connectionState, device.connectionCount) }
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime }, log = log)
        runCurrent()
        return Setup(device, runner, log)
    }

    private fun TestScope.startPump(s: Setup) {
        s.runner.start(Workflow(name = "Bong", steps = listOf(WorkflowStep.Pump(30)), heaterOffAtEnd = false), s.device)
        advanceTimeBy(5_000)
        assertTrue(s.runner.isRunning)
    }

    /** What the session takes from the run log about the drop, in order. */
    private fun Setup.dropEvents() =
        log.drain().map { it.kind }.filter { it == EventKind.Disconnected || it == EventKind.RunFailed }

    private fun Setup.assertFailedOnDrop() {
        assertEquals(RunFailure.Disconnected, (runner.state.value as RunState.Failed).reason)
        assertEquals(listOf(EventKind.Disconnected, EventKind.RunFailed), dropEvents())
    }

    @Test
    fun runningWorkflowLogsDropThenFailure() = runTest {
        val s = setup()
        startPump(s)
        s.device.conn.value = ConnectionState.Disconnected
        runCurrent()
        s.assertFailedOnDrop()
    }

    @Test
    fun pausedWorkflowLogsDropThenFailure() = runTest {
        val s = setup()
        startPump(s)
        s.runner.pause()
        advanceTimeBy(1_000)
        s.device.conn.value = ConnectionState.Disconnected
        runCurrent()
        s.assertFailedOnDrop()
    }

    @Test
    fun dropHiddenByTheNextAttemptIsStillNoticed() = runTest {
        val s = setup()
        startPump(s)
        s.runner.pause()
        advanceTimeBy(1_000)
        // The reconnect starts before any collector runs: "disconnected" is never seen
        s.device.conn.value = ConnectionState.Disconnected
        s.device.conn.value = ConnectionState.Connecting
        runCurrent()
        s.assertFailedOnDrop()
        // The reconnect itself does not end anything else, and "connected" is logged again
        s.device.conn.value = ConnectionState.Connected
        runCurrent()
        assertEquals(listOf(EventKind.Connected), s.log.drain().map { it.kind })
    }

    @Test
    fun failedAttemptsAfterADropAreLoggedOnceEach() = runTest {
        val s = setup()
        // Hidden drop, then its "disconnected": one entry only
        s.device.conn.value = ConnectionState.Connecting
        runCurrent()
        s.device.conn.value = ConnectionState.Disconnected
        runCurrent()
        // A failed attempt (connecting → disconnected) counts as before
        s.device.conn.value = ConnectionState.Connecting
        runCurrent()
        s.device.conn.value = ConnectionState.Disconnected
        runCurrent()
        assertEquals(listOf(EventKind.Disconnected, EventKind.Disconnected), s.dropEvents())
    }

    @Test
    fun dropAndReconnectNeverSeenAreStillLogged() = runTest {
        val s = setup()
        startPump(s)
        // Drop and reconnect in one burst: the observers only see "connected" again, with a new
        // connection count (inbox/vapo-app#92)
        s.device.dropConnection(reconnected = true)
        runCurrent()
        assertEquals(RunFailure.Disconnected, (s.runner.state.value as RunState.Failed).reason)
        val kinds = s.log.drain().map { it.kind }
        assertEquals(listOf(EventKind.Disconnected, EventKind.Connected), kinds.filter { it == EventKind.Disconnected || it == EventKind.Connected })
        assertTrue(EventKind.RunFailed in kinds)
    }

    @Test
    fun aReconnectSeenStepByStepIsLoggedOnce() = runTest {
        val s = setup()
        s.device.conn.value = ConnectionState.Disconnected
        runCurrent()
        s.device.conn.value = ConnectionState.Connecting
        runCurrent()
        // Like BleVaporizer: "connected" first, the count right after it
        s.device.conn.value = ConnectionState.Connected
        runCurrent()
        s.device.connections.value++
        runCurrent()
        assertEquals(listOf(EventKind.Disconnected, EventKind.Connected), s.log.drain().map { it.kind })
    }
}
