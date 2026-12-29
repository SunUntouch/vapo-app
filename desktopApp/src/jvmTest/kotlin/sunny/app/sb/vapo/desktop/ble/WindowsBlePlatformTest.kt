package sunny.app.sb.vapo.desktop.ble

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.ConnectionState

/** Address of the fake device in these tests. */
private const val ADDRESS = "C1:23:45:67:89:AB"
private const val OTHER_ADDRESS = "D1:23:45:67:89:AB"
private const val UUID = "10110001-5354-4f52-5a26-4249434b454c"

/**
 * The Kotlin side of the BLE helper protocol (inbox/vapo-app#114) against [FakeHelper]: request/reply
 * matching, errors, a helper that dies, scanning, connecting, notifications and the adapter state.
 * Real time on purpose (the pipes block real threads), every wait has a short timeout.
 */
class WindowsBlePlatformTest {

    /**
     * Gives freshly started collectors time to subscribe: events come from the reader thread into a
     * SharedFlow without replay, so an event sent before the subscription would be lost.
     */
    private suspend fun settle() = delay(100)

    /** Runs [block] with a fresh fake helper; the scope ends with the test. */
    private fun withHelper(block: suspend CoroutineScope.(FakeHelper) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            withTimeout(10_000) { block(FakeHelper(scope)) }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun repliesFindTheirRequestEvenOutOfOrder() = withHelper { fake ->
        val first = async { fake.process.request("read") }
        val firstRequest = fake.expect("read")
        val second = async { fake.process.request("adapter") }
        val secondRequest = fake.expect("adapter")

        fake.reply(secondRequest, mapOf("on" to true))
        fake.reply(firstRequest, mapOf("value" to "AQI="))

        assertEquals("AQI=", first.await().text("value"))
        assertEquals("true", second.await()["on"].toString())
    }

    @Test
    fun errorReplyBecomesBleExceptionWithTheHelpersText() = withHelper { fake ->
        val call = async { runCatching { fake.process.request("connect") } }
        fake.fail(fake.expect("connect"), "timeout")
        val error = call.await().exceptionOrNull()
        assertTrue(error is BleException)
        assertEquals("timeout", error.message)
    }

    @Test
    fun aDeadHelperFailsTheOpenRequest() = withHelper { fake ->
        val call = async { runCatching { fake.process.request("read") } }
        fake.expect("read")
        fake.die()
        assertTrue(call.await().exceptionOrNull() is BleException)
    }

    @Test
    fun aRequestToADeadHelperFailsAtOnce() = withHelper { fake ->
        fake.die()
        fake.process.awaitEnd()
        // Far below the 30 s a request waits for its reply
        assertFailsWith<BleException> { withTimeout(2_000) { fake.process.request("read") } }
    }

    /** inbox/vapo-app#137, B7: before, the app stayed "connected" until it was closed. */
    @Test
    fun aDeadHelperEndsTheConnectionAndTurnsBluetoothOff() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        val connection = connected(platform, fake)
        fake.die()
        withTimeout(2_000) {
            connection.state.first { it == ConnectionState.Disconnected }
            platform.bluetoothOn.first { !it }
        }
    }

    private suspend fun CoroutineScope.connected(platform: WindowsBlePlatform, fake: FakeHelper): BleConnection {
        val connection = platform.connectionTo(ADDRESS)
        val connecting = async { connection.connect() }
        fake.reply(fake.expect("connect"))
        connecting.await()
        assertEquals(ConnectionState.Connected, connection.state.value)
        return connection
    }

    @Test
    fun disconnectTellsTheHelperAndLeavesItRunning() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        val connection = connected(platform, fake)
        val disconnecting = async { connection.disconnect() }
        val request = fake.expect("disconnect")
        assertEquals(ADDRESS, request.text("address"))
        assertEquals(ConnectionState.Disconnecting, connection.state.value)
        fake.reply(request)
        disconnecting.await()
        assertEquals(ConnectionState.Disconnected, connection.state.value)
        assertFalse(fake.killed)
    }

    /** inbox/vapo-app#114: "disconnected" was shown although nobody knew, and the link could not be ended any more. */
    @Test
    fun aDisconnectTheHelperDoesNotManageEndsTheHelper() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        val connection = connected(platform, fake)
        val disconnecting = async { connection.disconnect() }
        fake.fail(fake.expect("disconnect"), "object closed")
        disconnecting.await()
        assertTrue(fake.killed)
        assertEquals(ConnectionState.Disconnected, connection.state.value)
    }

    /** The loss is reported before the app has seen the reply: it must not end up "connected" to nothing. */
    /** A crash must stay a crash: ended "on purpose" it would not count, and a helper that always crashes never be given up. */
    @Test
    fun disconnectingAfterACrashDoesNotEndTheHelperAgain() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        val connection = connected(platform, fake)
        fake.die()
        withTimeout(2_000) { fake.process.awaitEnd() }
        connection.disconnect()
        assertEquals(ConnectionState.Disconnected, connection.state.value)
        assertFalse(fake.killed)
    }

    @Test
    fun aLinkLostRightAfterConnectingIsNoticed() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        val connection = platform.connectionTo(ADDRESS)
        val connecting = async { runCatching { connection.connect() } }
        val request = fake.expect("connect")
        fake.event("connection", mapOf("address" to ADDRESS, "state" to "Disconnected"))
        withTimeout(2_000) { connection.state.first { it == ConnectionState.Disconnected } }
        fake.reply(request)
        assertTrue(connecting.await().exceptionOrNull() is BleException)
        assertEquals(ConnectionState.Disconnected, connection.state.value)
    }

    @Test
    fun scanStartsOnceForTwoCollectorsAndStopsAfterTheLast() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))

        val firstScan = async { platform.scanner.scan().take(1).toList() }
        fake.reply(fake.expect("scanStart"))
        val secondScan = launch { platform.scanner.scan().collect {} }
        settle()

        fake.event("adv", mapOf("address" to ADDRESS, "name" to "S&B VY 1", "rssi" to -60))
        val seen = firstScan.await().single()
        assertEquals(ADDRESS, seen.address)
        assertEquals("S&B VY 1", seen.name)
        assertEquals(-60, seen.rssi)

        // The first collector is done, the second still scans: only now must scanStop come
        secondScan.cancel()
        fake.reply(fake.expect("scanStop"))
    }

    /** inbox/vapo-app#165: Windows refuses a device it has not seen, so the app must look for it before connecting. */
    @Test
    fun onlyADeviceSeenInAScanIsKnown() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        assertFalse(platform.knows(ADDRESS))

        fake.event("adv", mapOf("address" to ADDRESS, "name" to null, "rssi" to -60))
        awaitTrue { platform.knows(ADDRESS) }
        assertFalse(platform.knows(OTHER_ADDRESS))

        // Switched off and on again: Windows may have forgotten it
        fake.event("adapter", mapOf("on" to false))
        awaitTrue { !platform.knows(ADDRESS) }
    }

    /** A new helper has not seen anything yet. */
    @Test
    fun aDeadHelperForgetsTheSeenDevices() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        fake.event("adv", mapOf("address" to ADDRESS, "name" to null, "rssi" to -60))
        awaitTrue { platform.knows(ADDRESS) }
        fake.die()
        awaitTrue { !platform.knows(ADDRESS) }
    }

    /** Events arrive on another thread: waits until [condition] holds, at most 2 s. */
    private suspend fun awaitTrue(condition: () -> Boolean) = withTimeout(2_000) {
        while (!condition())
            delay(10)
    }

    @Test
    fun connectReadsTheCharacteristicsAndRoutesNotificationsByAddress() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        val connection = platform.connectionTo(ADDRESS)

        val connecting = async { connection.connect() }
        val request = fake.expect("connect")
        assertEquals(ADDRESS, request.text("address"))
        assertEquals(ConnectionState.Connecting, connection.state.value)
        fake.reply(request, mapOf("characteristics" to listOf(UUID.uppercase())))
        connecting.await()

        assertEquals(ConnectionState.Connected, connection.state.value)
        assertTrue(connection.hasCharacteristic(UUID))
        assertFalse(connection.hasCharacteristic("00000000-0000-0000-0000-000000000000"))

        // A notification of another device must not arrive here
        val received = async { connection.notifications.first() }
        settle()
        fake.event("notification", mapOf("address" to OTHER_ADDRESS, "uuid" to UUID, "value" to "/w=="))
        fake.event("notification", mapOf("address" to ADDRESS, "uuid" to UUID, "value" to "AQID"))
        assertContentEquals(byteArrayOf(1, 2, 3), received.await().value)

        // The device went away by itself
        fake.event("connection", mapOf("address" to ADDRESS, "state" to "Disconnected"))
        withTimeout(2_000) { connection.state.first { it == ConnectionState.Disconnected } }
    }

    @Test
    fun failedConnectLeavesTheConnectionDisconnected() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        val connection = platform.connectionTo(ADDRESS)

        val connecting = async { runCatching { connection.connect() } }
        fake.fail(fake.expect("connect"), "timeout")
        assertTrue(connecting.await().exceptionOrNull() is BleException)
        assertEquals(ConnectionState.Disconnected, connection.state.value)
    }

    @Test
    fun writeSendsBase64AndTheResponseMode() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        val connection = platform.connectionTo(ADDRESS)

        val writing = async { connection.write(UUID.uppercase(), byteArrayOf(-1, 0, 16), withResponse = false) }
        val request = fake.expect("write")
        assertEquals(UUID, request.text("uuid"))
        assertEquals("/wAQ", request.text("value"))
        assertEquals("false", request["withResponse"].toString())
        fake.reply(request)
        writing.await()
    }

    @Test
    fun readDecodesTheValue() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to true))
        val reading = async { platform.connectionTo(ADDRESS).read(UUID) }
        fake.reply(fake.expect("read"), mapOf("value" to "AQID"))
        assertContentEquals(byteArrayOf(1, 2, 3), reading.await())
    }

    @Test
    fun adapterStateFollowsTheHelper() = withHelper { fake ->
        val platform = WindowsBlePlatform(fake.process, fake.scope)
        fake.reply(fake.expect("adapter"), mapOf("on" to false))
        withTimeout(2_000) { platform.bluetoothOn.first { !it } }
        fake.event("adapter", mapOf("on" to true))
        withTimeout(2_000) { platform.bluetoothOn.first { it } }
    }

    @Test
    fun missingRequestFailsTheFakeNotTheTestRun() {
        // Guard for the fake itself: expect() must time out instead of hanging forever
        assertFailsWith<Exception> {
            withHelper { fake -> fake.expect("connect") }
        }
    }
}
