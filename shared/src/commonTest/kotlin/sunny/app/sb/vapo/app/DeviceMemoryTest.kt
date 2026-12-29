package sunny.app.sb.vapo.app

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.testing.RecordingConnection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Which devices the app remembers and when they were last connected, without any page (inbox/vapo-app#145). */
class DeviceMemoryTest {
    private val volcano = FoundDevice("V", "S&B VOLCANO H", -40, DeviceModel.VolcanoHybrid)
    private val venty = FoundDevice("Y", "S&B VY123", -40, DeviceModel.Venty)

    /** Like a real Bluetooth stack: it says "connecting" for a while before it gives up. */
    private class OutOfReach(inner: BleConnection) : BleConnection by inner {
        override val state = MutableStateFlow(ConnectionState.Disconnected)
        override suspend fun connect() {
            state.value = ConnectionState.Connecting
            delay(10_000)
            state.value = ConnectionState.Disconnected
            throw BleException("out of reach")
        }
    }

    /** The app without a page: one Volcano and one Venty, and the clock of the test as the time of day. */
    private inner class Rig(val scope: TestScope) {
        val connections = mapOf(
            volcano.address to RecordingConnection(SimulatedVolcano(scope.backgroundScope), DeviceModel.VolcanoHybrid),
            venty.address to RecordingConnection(SimulatedVenty(scope.backgroundScope), DeviceModel.Venty),
        )
        /** Addresses of devices that are switched off. */
        val outOfReach = mutableSetOf<String>()
        private val platform = object : BlePlatform {
            override val scanner = object : BleScanner {
                override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
            }
            override fun connectionTo(address: String): BleConnection =
                connections.getValue(address).let { if (address in outOfReach) OutOfReach(it) else it }
            override fun usesAdapter(address: String) = false
        }
        val controller = VapoController(DemoBlePlatform(platform, scope.backgroundScope) { true }, scope.backgroundScope, clock = { now })
        val settings = SettingsRepository(InMemoryTextStore(), scope.backgroundScope)
        val now get() = scope.testScheduler.currentTime
        val known get() = settings.settings.value.knownDevices

        suspend fun start() = apply {
            settings.load()
            scope.backgroundScope.launch { controller.rememberDevices(settings) { now } }
        }

        fun connect(device: FoundDevice) {
            controller.connect(device)
            pass(CONNECT_MS)
        }

        fun lastConnected(device: FoundDevice) = known.first { it.address == device.address }.lastConnectedAt

        fun pass(ms: Long) {
            scope.advanceTimeBy(ms)
            scope.runCurrent()
        }
    }

    @Test
    fun aDeviceThatWasNeverReachedIsNotRemembered() = runTest {
        val rig = Rig(this).start()
        rig.connect(volcano)
        rig.pass(60_000)
        rig.outOfReach += venty.address
        val switchedAt = rig.now
        rig.connect(venty)
        rig.pass(60_000)
        assertEquals(listOf("V"), rig.known.map { it.address })
        assertEquals(switchedAt, rig.lastConnected(volcano), "that is when its connection ended")
    }

    /** Known from before: neither its place nor its time change by an attempt that fails. */
    @Test
    fun aFailedAttemptLeavesARememberedDeviceAsItWas() = runTest {
        val rig = Rig(this).start()
        rig.connect(venty)
        rig.connect(volcano)
        val before = rig.lastConnected(venty)
        rig.outOfReach += venty.address
        rig.connect(venty)
        rig.pass(60_000)
        assertEquals(listOf("V", "Y"), rig.known.map { it.address })
        assertEquals(before, rig.lastConnected(venty))
    }

    @Test
    fun theTimeIsTheEndOfTheConnectionHoweverItEnds() = runTest {
        val rig = Rig(this).start()
        rig.connect(volcano)
        rig.settings.update { st -> st.copy(knownDevices = st.knownDevices.map { it.copy(customName = "Kitchen") }) }
        rig.pass(600_000)
        // Out of reach
        val connection = rig.connections.getValue(volcano.address)
        connection.failConnects = 3
        val lostAt = rig.now
        connection.disconnect()
        rig.pass(1_000)
        assertEquals(lostAt, rig.lastConnected(volcano))
        // Back by itself, then disconnected by the user
        rig.pass(60_000)
        assertEquals(ConnectionState.Connected, connection.state.value)
        val disconnectedAt = rig.now
        rig.controller.disconnect()
        rig.pass(60_000)
        assertEquals(disconnectedAt, rig.lastConnected(volcano))
        assertEquals("Kitchen", rig.known.single().customName)
    }

    @Test
    fun theBatteryLevelStaysWithItsDevice() = runTest {
        val rig = Rig(this).start()
        rig.connect(venty)
        val level = assertNotNull(rig.known.single().lastBatteryPercent)
        rig.connect(volcano)
        assertEquals(listOf("V", "Y"), rig.known.map { it.address })
        assertNull(rig.known.first().lastBatteryPercent)
        assertEquals(level, rig.known.last().lastBatteryPercent)
    }

    @Test
    fun demoDevicesAreNotRemembered() = runTest {
        val rig = Rig(this).start()
        rig.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        rig.controller.disconnect()
        rig.pass(10_000)
        assertEquals(emptyList(), rig.known)
    }

    /** The active device keeps its connection when another one turns out to be of an unknown model. */
    @Test
    fun aDeviceOfAnUnknownModelGivesAMessage() = runTest {
        val rig = Rig(this).start()
        rig.connect(volcano)
        val newer = FoundDevice("N", "S&B NEW", 0, DeviceModel.Unknown)
        rig.connect(newer)
        assertEquals(AppMessage.UnknownModel("S&B NEW"), rig.controller.message.value)
        assertEquals("V", rig.controller.activeDevice.value?.address)
        rig.controller.clearMessage()
        rig.controller.connectAndHeat(newer)
        rig.pass(CONNECT_MS)
        assertEquals(AppMessage.UnknownModel("S&B NEW"), rig.controller.message.value)
        assertEquals(false, rig.controller.activeDevice.value?.state?.value?.heaterOn)
        assertEquals(listOf("V"), rig.known.map { it.address })
    }

    private companion object {
        const val CONNECT_MS = 3_000L
    }
}
