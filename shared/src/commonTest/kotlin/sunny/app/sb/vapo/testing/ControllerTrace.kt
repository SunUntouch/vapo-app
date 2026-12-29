package sunny.app.sb.vapo.testing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.protocol.CharacteristicNames
import sunny.app.sb.vapo.protocol.VentyProtocol
import sunny.app.sb.vapo.protocol.toHex
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.workflow.RunState

/**
 * The controller with simulated devices and ONE list of everything it does, in order and with the virtual time:
 * what goes to a device (connect, writes, disconnect), scans, and every value of the flows the app shows.
 *
 * The other tests ask for a result ("the heater is off"); this shows the way there. A change that only swaps two
 * steps, e.g. closes the connection before the pump is off, is visible here (inbox/vapo-app#83).
 *
 * @param scope where the controller runs; the one of the test queues every step, like the main thread of the apps
 */
class ControllerTrace(private val test: TestScope, pumpLimitMs: Long? = null, scope: CoroutineScope = test.backgroundScope) {
    private val lines = mutableListOf<String>()

    /** Values of the flows are taken over within the assignment itself, so none is skipped. */
    private val watching: CoroutineScope = test.backgroundScope + UnconfinedTestDispatcher(test.testScheduler)

    val bluetooth = MutableStateFlow(true)

    /** Whether the platform reaches a device without a scan. */
    var knowsDevices = true

    /** Thrown by the next scans, null = they work. */
    var scanError: Exception? = null

    /** The connections by address; each keeps its simulated device. */
    val volcano = TracedConnection("volcano", SimulatedVolcano(test.backgroundScope))
    val venty = TracedConnection("venty", SimulatedVenty(test.backgroundScope))
    private val demo = TracedConnection("demo", SimulatedVolcano(test.backgroundScope))

    private val platform = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan(): Flow<BleAdvertisement> = flow {
                note("scan")
                scanError?.let { throw it }
                delay(200)
                emit(BleAdvertisement("OTHER", "Headphones", -30))
                emit(BleAdvertisement(FOUND_VOLCANO.address, FOUND_VOLCANO.name, -60))
                emit(BleAdvertisement(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40))
                emit(BleAdvertisement(FOUND_VOLCANO.address, FOUND_VOLCANO.name, -50))
                awaitCancellation()
            }
        }
        override fun connectionTo(address: String): BleConnection = when (address) {
            FOUND_VOLCANO.address -> volcano
            FOUND_VENTY.address -> venty
            else -> demo
        }
        override val bluetoothOn = bluetooth
        override fun usesAdapter(address: String) = !DemoBlePlatform.isDemo(address)
        override fun knows(address: String) = knowsDevices
    }

    val controller = VapoController(
        platform, scope, clock = { test.currentTime }, manualPumpLimitMs = { pumpLimitMs },
        recordStopOnHeaterOff = { true }, keepAliveEnabled = { true },
    )

    init {
        watch("active", controller.activeDevice) { it?.address }
        watch("closing", controller.closingDevice) { it?.address }
        watch("choices", controller.connectionChoices) { it }
        watch("retry in", controller.retryInSec) { it }
        watch("waiting for Bluetooth", controller.waitingForBluetooth) { it }
        watch("preset", controller.presetTarget) { it }
        watch("message", controller.message) { it }
        watch("scanning", controller.scanning) { it }
        watch("found", controller.foundDevices) { list -> list.map { "${it.address} ${it.rssi}" } }
        watch("tour", controller.tutorialActive) { it }
        watch("run", controller.workflowRunner.state) { (it as? RunState.Running)?.let { run -> "step ${run.stepIndex}" } ?: it::class.simpleName }
        watch("owed", controller.owedOff.open) { list -> list.map { "${it.part} of ${it.address}" } }
        watch("pump limit", controller.pumpAutoStopInSec) { it != null }
        watch("heater off later", controller.heaterOffInSec) { it != null }
        watch("measuring", controller.balloonMeasureMs) { it != null }
        watch("recorded", controller.autoRecorded) { it?.steps }
        lines.clear() // the first values are no change
    }

    private fun <T> watch(name: String, flow: Flow<T>, show: (T) -> Any?) {
        watching.launch {
            var last: Any? = this@ControllerTrace // equals nothing
            flow.collect {
                val now = show(it)
                if (now != last)
                    note("$name: $now")
                last = now
            }
        }
    }

    fun note(what: String) {
        lines += "${test.currentTime} $what"
    }

    /** Notes [what] and does it, then lets [ms] pass. */
    fun act(what: String, ms: Long, action: VapoController.() -> Unit) {
        note("> $what")
        controller.action()
        test.advanceTimeBy(ms)
    }

    /** All lines so far; "> " marks what the test did. */
    fun text(): String = lines.joinToString("\n")

    /** The run log without its times, which come from the wall clock. */
    fun runLog(): String = controller.runLog.drain().joinToString("\n") { 
        listOfNotNull(it.kind, it.celsius, it.number, it.text.ifEmpty { null }).joinToString(" ")
     }

    /** Notes what goes to a device before the device gets it. The Venty's regular status questions are left out. */
    inner class TracedConnection(private val name: String, private val inner: BleConnection) : BleConnection by inner {
        /** How many of the next connection attempts fail. */
        var failConnects = 0

        /** How many of the next "off" writes of the Volcano fail. */
        var failOffWrites = 0

        override suspend fun connect() {
            note("$name connect")
            if (failConnects > 0) {
                failConnects--
                throw BleException("out of reach")
            }
            inner.connect()
            note("$name connected")
        }

        override suspend fun disconnect() {
            note("$name disconnect")
            inner.disconnect()
        }

        override suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) {
            val isPoll = uuid == VentyProtocol.CONTROL && data.size >= 2 && data[0].toInt() == VentyProtocol.CMD_STATUS && data[1].toInt() == 0
            val label = CharacteristicNames.label(uuid)
            if (!isPoll)
                note("$name write $label ${data.toHex()}")
            if (label.endsWith("OFF") && failOffWrites > 0) {
                failOffWrites--
                throw BleException("busy")
            }
            inner.write(uuid, data, withResponse)
        }

        /** The device goes out of reach. */
        suspend fun drop() {
            note("> $name drops")
            inner.disconnect()
        }
    }

    companion object {
        val FOUND_VOLCANO = FoundDevice("VOLCANO", "S&B VOLCANO H", -60, DeviceModel.VolcanoHybrid)
        val FOUND_VENTY = FoundDevice("VENTY", "S&B VY", -60, DeviceModel.Venty)
    }
}
