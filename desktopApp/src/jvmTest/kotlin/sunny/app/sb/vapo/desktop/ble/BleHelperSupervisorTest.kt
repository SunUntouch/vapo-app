package sunny.app.sb.vapo.desktop.ble

import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel

/**
 * A BLE helper that dies (inbox/vapo-app#137): the app notices, gets a new one, and stops trying when that does not
 * help. Fake helpers over in-memory pipes, real time except for the pauses before a restart.
 */
class BleHelperSupervisorTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Every helper that was started, in order. */
    private val started = Channel<FakeHelper>(Channel.UNLIMITED)

    @AfterTest
    fun cleanUp() = scope.cancel()

    /** The pauses before a restart that were asked for; none is waited for. */
    private val pauses = mutableListOf<Long>()

    private fun supervisor() = BleHelperSupervisor(
        scope,
        startProcess = { events -> FakeHelper(scope, events).also { started.trySend(it) }.process },
        pause = { pauses += it; mayRestart.await() },
    )

    /** Open unless a test holds back the new helper, to look at the time without one. */
    @Volatile
    private var mayRestart = CompletableDeferred(Unit)

    private suspend fun nextHelper(): FakeHelper = withTimeout(WAIT_MS) { started.receive() }

    @Test
    fun aNewHelperContinuesWhereTheOldOneDied() = runBlocking {
        val platform = WindowsBlePlatform(supervisor(), scope)
        val first = nextHelper()
        first.reply(first.expect("adapter"), mapOf("on" to true))
        val scan = scope.launch { platform.scanner.scan().collect { } }
        first.reply(first.expect("scanStart"))
        val connection = platform.connectionTo("C1:23:45:67:89:AB")
        val connecting = async { connection.connect() }
        first.reply(first.expect("connect"))
        connecting.await()
        assertEquals(ConnectionState.Connected, connection.state.value)

        mayRestart = CompletableDeferred()
        first.die()
        withTimeout(WAIT_MS) {
            connection.state.first { it == ConnectionState.Disconnected }
            platform.bluetoothOn.first { !it }
        }
        assertFailsWith<BleException> { connection.connect() }
        mayRestart.complete(Unit)

        // The new one is asked for the adapter and goes on with the scan
        val second = nextHelper()
        second.reply(second.expect("adapter"), mapOf("on" to true))
        withTimeout(WAIT_MS) { platform.bluetoothOn.first { it } }
        second.reply(second.expect("scanStart"))
        val again = async { connection.connect() }
        second.reply(second.expect("connect"))
        again.await()
        assertEquals(ConnectionState.Connected, connection.state.value)
        scan.cancel()
    }

    @Test
    fun aHelperThatKeepsDyingIsGivenUp() = runBlocking {
        val supervisor = supervisor()
        nextHelper().die()
        assertTrue(supervisor.usable.value)
        repeat(BleHelperSupervisor.MAX_RESTARTS) { nextHelper().die() }
        withTimeout(WAIT_MS) { supervisor.usable.first { !it } }
        assertEquals(listOf(1_000L, 5_000L, 15_000L), pauses)
        assertTrue(started.tryReceive().isFailure, "no further start")
        assertFailsWith<BleException> { supervisor.request("adapter") }
        Unit
    }

    /** The app ends the helper itself when a disconnect fails; after three of them there was no Bluetooth any more. */
    @Test
    fun endingItOnPurposeDoesNotCount() = runBlocking {
        val supervisor = supervisor()
        repeat(2 * BleHelperSupervisor.MAX_RESTARTS) {
            val helper = nextHelper()
            // It reports itself a moment before the supervisor has it
            withTimeout(WAIT_MS) {
                while (!helper.killed) {
                    supervisor.kill("test")
                    delay(10)
                }
            }
        }
        // Crashes still count, from the start
        repeat(1 + BleHelperSupervisor.MAX_RESTARTS) {
            val helper = nextHelper()
            assertTrue(supervisor.usable.value)
            helper.die()
        }
        withTimeout(WAIT_MS) { supervisor.usable.first { !it } }
        Unit
    }

    /** With the real controller: the device comes back by itself after the helper was replaced. */
    @Test
    fun theControllerConnectsAgainThroughTheNewHelper() = runBlocking {
        val app = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        try {
            val supervisor = supervisor()
            val controller = VapoController(WindowsBlePlatform(supervisor, scope), app)
            val first = nextHelper()
            val connects = Channel<String>(Channel.UNLIMITED)
            scope.launch { answerAll(first, connects) }
            withContext(app.coroutineContext) { controller.connect(FoundDevice(ADDRESS, "S&B VOLCANO", -50, DeviceModel.VolcanoHybrid)) }
            assertEquals(ADDRESS, withTimeout(WAIT_MS) { connects.receive() })
            withTimeout(WAIT_MS) { controller.activeDevice.filterNotNull().first().connectionState.first { it == ConnectionState.Connected } }

            supervisor.kill("disconnecting another device failed")
            val second = nextHelper()
            val again = Channel<String>(Channel.UNLIMITED)
            scope.launch { answerAll(second, again) }
            assertEquals(ADDRESS, withTimeout(RECONNECT_MS) { again.receive() })
        } finally {
            app.cancel()
        }
    }

    /** Plays a helper with everything working; the addresses of the connects go to [connects]. */
    private suspend fun answerAll(helper: FakeHelper, connects: Channel<String>) {
        while (true) {
            val request = helper.receive()
            when (request.op) {
                "adapter" -> helper.reply(request, mapOf("on" to true))
                // A device not seen yet is looked for before the first attempt (inbox/vapo-app#165)
                "scanStart" -> {
                    helper.reply(request)
                    // Again and again like a real device: the first one can come before the app listens
                    repeat(5) {
                        helper.event("adv", mapOf("address" to ADDRESS, "name" to "S&B VOLCANO", "rssi" to -50))
                        delay(50)
                    }
                }
                "connect" -> {
                    helper.reply(request)
                    connects.trySend(request.text("address").orEmpty())
                }
                "read" -> helper.reply(request, mapOf("value" to "AAAAAA=="))
                else -> helper.reply(request)
            }
        }
    }

    @Test
    fun aHelperThatCannotBeStartedAgainIsGivenUpToo() = runBlocking {
        var starts = 0
        val supervisor = BleHelperSupervisor(scope, startProcess = { events ->
            if (starts++ > 0)
                throw IOException("access denied")
            FakeHelper(scope, events).also { started.trySend(it) }.process
        }, pause = { pauses += it })
        nextHelper().die()
        withTimeout(WAIT_MS) { supervisor.usable.first { !it } }
        assertEquals(1 + BleHelperSupervisor.MAX_RESTARTS, starts)
    }

    @Test
    fun closingStartsNoNewHelper() = runBlocking {
        val supervisor = supervisor()
        val helper = nextHelper()
        supervisor.close()
        helper.die()
        assertEquals(null, withTimeoutOrNull(500) { started.receive() })
        assertFalse(helper.killed)
    }

    private companion object {
        const val WAIT_MS = 5_000L
        const val RECONNECT_MS = 20_000L
        const val ADDRESS = "C1:23:45:67:89:AB"
    }
}
