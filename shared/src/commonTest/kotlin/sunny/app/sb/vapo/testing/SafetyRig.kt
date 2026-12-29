package sunny.app.sb.vapo.testing

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.HoseSettings
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.BleNotification
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.effectiveTarget
import sunny.app.sb.vapo.protocol.u16le
import sunny.app.sb.vapo.protocol.u8
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.protocol.VentyProtocol as V
import sunny.app.sb.vapo.protocol.VolcanoProtocol as P

/**
 * A BLE connection between the real device class and a simulated device that records every write
 * the app sends, can lose target writes on the way and can inject notifications (a change made on
 * the device itself). The safety path tests (inbox/vapo-app#93) check the limit on these bytes.
 */
class RecordingConnection(val inner: BleConnection, private val model: DeviceModel) : BleConnection {
    /** Every write of the app in order: characteristic and bytes. */
    val writes = mutableListOf<Pair<String, ByteArray>>()

    /** How many of the next target writes "succeed" but never reach the device (a lost write). */
    var dropTargetWrites = 0

    /** How many of the next heater or pump "off" writes fail before they reach the device. */
    var failOffWrites = 0

    /** How many of the next heater or pump "off" writes "succeed" but never reach the device. */
    var loseOffWrites = 0

    /** How many of the next heater or pump "off" writes lose the connection instead of reaching the device. */
    var dropLinkAtOffWrites = 0

    /** How many of the next heat mode writes "succeed" but never reach the Venty. */
    var loseModeWrites = 0

    /** Writes that "succeed" but never reach the device. */
    var loses: (uuid: String, data: ByteArray) -> Boolean = { _, _ -> false }

    /** Writes that fail before they reach the device. */
    var refuses: (uuid: String, data: ByteArray) -> Boolean = { _, _ -> false }

    /** Writes that reach the device but are reported as failed. */
    var failsAfterArrival: (uuid: String, data: ByteArray) -> Boolean = { _, _ -> false }

    /** Like the real Venty, which never reports a current temperature; the simulation does, for the demo. */
    var hidesCurrentTemp = false

    /** Thrown by every write, e.g. an Error; null = none. */
    var failWith: Throwable? = null

    /** How long every pump "on" waits before it reaches the device (Bluetooth busy). */
    var pumpOnDelayMs = 0L

    /** How long every read takes; the simulation answers at once, a real device needs some 10 ms. */
    var readDelayMs = 0L

    /** How long after a change the device reports it; the simulation does so within the write itself. */
    var reportDelayMs = 0L

    /** Every write hangs forever, like a Bluetooth stack that does not answer any more. */
    var hangs = false

    /** How many of the next connection attempts fail (device out of reach). */
    var failConnects = 0

    /** Called after every write that reached the device. */
    var afterWrite: () -> Unit = {}

    private val injected = MutableSharedFlow<BleNotification>(extraBufferCapacity = 64)

    override val state: StateFlow<ConnectionState> get() = inner.state
    override val notifications: Flow<BleNotification> = merge(inner.notifications.onEach { delay(reportDelayMs) }.map(::withoutCurrentTemp), injected)

    private fun withoutCurrentTemp(n: BleNotification): BleNotification {
        if (!hidesCurrentTemp || n.value.u8(0) != V.CMD_STATUS)
            return n
        return BleNotification(n.characteristic, n.value.copyOf().also { it[2] = 0; it[3] = 0x80.toByte() })
    }

    override suspend fun connect() {
        if (failConnects > 0) {
            failConnects--
            throw BleException("out of reach")
        }
        inner.connect()
    }

    override suspend fun disconnect() = inner.disconnect()
    override fun hasCharacteristic(uuid: String) = inner.hasCharacteristic(uuid)
    override suspend fun read(uuid: String): ByteArray {
        delay(readDelayMs)
        return inner.read(uuid)
    }
    override suspend fun enableNotifications(uuid: String) = inner.enableNotifications(uuid)

    override suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) {
        writes += uuid to data
        if (targetOf(uuid, data) != null && dropTargetWrites > 0) {
            dropTargetWrites--
            return
        }
        failWith?.let { throw it }
        if (hangs)
            awaitCancellation()
        if (uuid == P.PUMP_ON)
            delay(pumpOnDelayMs)
        if (isOff(uuid, data)) {
            if (dropLinkAtOffWrites > 0) {
                dropLinkAtOffWrites--
                inner.disconnect()
                throw BleException("connection lost")
            }
            if (failOffWrites > 0) {
                failOffWrites--
                throw BleException("busy")
            }
            if (loseOffWrites > 0) {
                loseOffWrites--
                return
            }
        }
        if (loseModeWrites > 0 && modeOf(uuid, data) != null) {
            loseModeWrites--
            return
        }
        failIf(refuses(uuid, data))
        if (loses(uuid, data))
            return
        inner.write(uuid, data, withResponse)
        afterWrite()
        failIf(failsAfterArrival(uuid, data))
    }

    private fun failIf(fails: Boolean) {
        if (fails)
            throw BleException("busy")
    }

    /** A notification as if the device had sent it. */
    suspend fun inject(uuid: String, data: ByteArray) = injected.emit(BleNotification(uuid, data))

    /** The target in °C of a write, null = the write sets no target. */
    fun targetOf(uuid: String, data: ByteArray): Double? = when (model) {
        DeviceModel.VolcanoHybrid -> if (uuid == P.TARGET_TEMP) P.decodeTemp(data) else null
        DeviceModel.Venty -> if (isVentyStatusWrite(uuid, data, V.Mask.TARGET)) data.u16le(4) / 10.0 else null
        DeviceModel.Unknown -> null
    }

    /** The heat mode of a Venty write, null = the write sets no mode. */
    fun modeOf(uuid: String, data: ByteArray): HeatMode? =
        if (!isVentyStatusWrite(uuid, data, V.Mask.HEATER)) null
        else when (data.u8(11)) {
            V.HEAT_NORMAL -> HeatMode.Normal
            V.HEAT_BOOST -> HeatMode.Boost
            V.HEAT_SUPERBOOST -> HeatMode.SuperBoost
            else -> HeatMode.Off
        }

    private fun isVentyStatusWrite(uuid: String, data: ByteArray, mask: Int) =
        model == DeviceModel.Venty && uuid == V.CONTROL && data.size > 1 && data.u8(0) == V.CMD_STATUS && data.u8(1) and mask != 0

    /** Whether the write switches the heater or the pump off. */
    fun isOff(uuid: String, data: ByteArray): Boolean =
        uuid == P.PUMP_OFF || uuid == P.HEATER_OFF || modeOf(uuid, data) == HeatMode.Off

    /** Whether the write switches the heater on. */
    fun isHeaterOn(uuid: String, data: ByteArray): Boolean =
        uuid == P.HEATER_ON || modeOf(uuid, data).let { it != null && it != HeatMode.Off }

    /** All targets the app wrote, in °C, in order. */
    val targets: List<Double> get() = writes.mapNotNull { (uuid, data) -> targetOf(uuid, data) }

    /** The writes as readable commands ("target 190.0", "mode Boost", "boost 20", "superboost 25"). */
    val commands: List<String>
        get() = writes.flatMap { (uuid, data) ->
            buildList {
                targetOf(uuid, data)?.let { add("target $it") }
                modeOf(uuid, data)?.let { add("mode $it") }
                if (isVentyStatusWrite(uuid, data, V.Mask.BOOST)) add("boost ${data.u8(6)}")
                if (isVentyStatusWrite(uuid, data, V.Mask.SUPERBOOST)) add("superboost ${data.u8(7)}")
            }
        }
}

/**
 * The controller with one simulated device of [model] behind a [RecordingConnection], plus the
 * highest temperature the device was set to heat to while connected.
 */
class SafetyRig(
    val scope: TestScope, val model: DeviceModel, settings: () -> SafetySettings, hose: HoseSettings, pumpLimitMs: Long? = null,
    keepAlive: Boolean = false,
) {
    val sim: BleConnection =
        if (model == DeviceModel.Venty) SimulatedVenty(scope.backgroundScope) else SimulatedVolcano(scope.backgroundScope)
    val conn = RecordingConnection(sim, model)
    val found = FoundDevice(if (model == DeviceModel.Venty) "RIG:VENTY" else "RIG:VOLCANO", model.name, -40, model)

    private val platform = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        // The guided tour connects its demo device
        override fun connectionTo(address: String): BleConnection =
            if (DemoBlePlatform.isDemo(address)) SimulatedVolcano(scope.backgroundScope) else conn
        override fun usesAdapter(address: String) = false
    }

    /** How long the phone was asleep: the clock went on, every delay stood still. */
    var sleptMs = 0L

    val controller = VapoController(
        platform, scope.backgroundScope, clock = { scope.testScheduler.currentTime + sleptMs }, safetySettings = settings, hoseSettings = { hose },
        manualPumpLimitMs = { pumpLimitMs }, keepAliveEnabled = { keepAlive },
    )

    /**
     * Highest temperature the device was set to heat to while connected (null = none yet). For the
     * Venty this is the simulator's own effective target, sampled after every write and state
     * change, NOT the app's idea of it: the app's model was what went wrong in inbox/vapo-app#97.
     */
    var maxEffective: Double? = null
        private set

    private fun sample(d: Vaporizer) {
        if (d.connectionState.value != ConnectionState.Connected)
            return
        val e = (sim as? SimulatedVenty)?.effectiveTarget ?: d.state.value.effectiveTarget() ?: return
        maxEffective = maxOf(maxEffective ?: e, e)
    }

    /** Whether the device really heats, whatever the app thinks. */
    val heats: Boolean get() = (sim as? SimulatedVenty)?.heaterOn ?: (sim as SimulatedVolcano).heaterOn

    val device: Vaporizer get() = checkNotNull(controller.activeDevice.value) { "not connected" }

    /** Connects and waits until the first values are there. */
    fun connect() {
        controller.connect(found)
        scope.advanceTimeBy(CONNECT_MS)
        val d = device
        conn.afterWrite = { sample(d) }
        scope.backgroundScope.launch {
            d.state.collect { sample(d) }
        }
    }

    /** Sets the target on the device itself (knob or buttons), past the app. */
    suspend fun targetOnDevice(celsius: Double) {
        if (model == DeviceModel.Venty)
            sim.write(V.CONTROL, V.setTargetTemp(celsius), false)
        else {
            sim.write(P.TARGET_TEMP, P.encodeTemp(celsius), true)
            // The real Volcano notifies a target changed on the device (the simulation does not)
            conn.inject(P.TARGET_TEMP, P.encodeTemp(celsius))
        }
    }

    /** Presses the Venty's mode button (normal -> boost -> superboost -> normal), past the app. */
    fun modeButtonOnDevice() = (sim as SimulatedVenty).pressModeButton()

    /** Sets a Venty boost offset on the device itself, past the app. */
    suspend fun boostOffsetOnDevice(celsius: Int) = sim.write(V.CONTROL, V.setBoostOffset(celsius), false)

    /** The same for the superboost offset. */
    suspend fun superBoostOffsetOnDevice(celsius: Int) = sim.write(V.CONTROL, V.setSuperBoostOffset(celsius), false)

    /** Switches the Venty off with its own button, past the app. */
    suspend fun heaterOffOnDevice() = sim.write(V.CONTROL, V.setHeatMode(V.HEAT_OFF), false)

    companion object {
        const val CONNECT_MS = 3_000L
    }
}

fun TestScope.safetyRig(model: DeviceModel, hose: HoseSettings = HoseSettings(), settings: () -> SafetySettings) =
    SafetyRig(this, model, settings, hose)

/** Safety settings with only the target limit on: [limit] °C for the rig device of [model]. */
fun limitOf(model: DeviceModel, limit: Double) = SafetySettings(
    maxTargetOn = true,
    maxTargetC = mapOf((if (model == DeviceModel.Venty) "RIG:VENTY" else "RIG:VOLCANO") to limit),
)
