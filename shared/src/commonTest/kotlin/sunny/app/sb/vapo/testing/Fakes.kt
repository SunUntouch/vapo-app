package sunny.app.sb.vapo.testing

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.BleNotification
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceInfo
import sunny.app.sb.vapo.device.DeviceSettings
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState

fun hex(s: String): ByteArray = s.split(" ").filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()

/** Simulated BLE connection: fixed read values, recorded writes, manually triggered notifications. */
class FakeBleConnection(
    readValues: Map<String, ByteArray> = emptyMap(),
) : BleConnection {
    /** Current read values; tests may change them to simulate the device. */
    val values = readValues.toMutableMap()
    val stateFlow = MutableStateFlow(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = stateFlow

    private val notifyFlow = MutableSharedFlow<BleNotification>(extraBufferCapacity = 64)
    override val notifications = notifyFlow

    val writes = mutableListOf<Pair<String, ByteArray>>()
    val notifyEnabled = mutableListOf<String>()

    override suspend fun connect() {
        stateFlow.value = ConnectionState.Connected
    }

    override suspend fun disconnect() {
        stateFlow.value = ConnectionState.Disconnected
    }

    override fun hasCharacteristic(uuid: String) = uuid in values || uuid in notifyEnabled

    /** Runs while a read is under way: the value is fixed already, the answer has not arrived yet. */
    var duringRead: suspend (uuid: String) -> Unit = {}

    override suspend fun read(uuid: String): ByteArray {
        val value = values[uuid] ?: throw BleException("unknown $uuid")
        duringRead(uuid)
        return value
    }

    override suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) {
        writes += uuid to data
    }

    override suspend fun enableNotifications(uuid: String) {
        notifyEnabled += uuid
    }

    suspend fun notify(uuid: String, data: ByteArray) = notifyFlow.emit(BleNotification(uuid, data))
}

/** Simulated device for the workflow tests; records all commands as readable strings. */
class FakeVaporizer(
    override val capabilities: Set<Capability> = setOf(Capability.Pump),
    override val model: DeviceModel = DeviceModel.VolcanoHybrid,
) : Vaporizer {
    override val name = "Fake"
    override val address = "00:00"
    override val tempRange = 40.0..230.0

    val conn = MutableStateFlow(ConnectionState.Connected)
    override val connectionState: StateFlow<ConnectionState> = conn

    /** Connections made so far; a reconnect in [dropConnection] adds one, like [BleVaporizer][sunny.app.sb.vapo.device.BleVaporizer]. */
    val connections = MutableStateFlow(1)
    override val connectionCount: StateFlow<Int> = connections

    /**
     * A short connection loss in one burst, without suspending in between: Connected → Disconnected →
     * Connecting and, with [reconnected], → Connected again (the reconnect loop of the controller
     * connecting at once). A StateFlow collector that is not scheduled in between sees only the last
     * value (inbox/vapo-app#92).
     */
    fun dropConnection(reconnected: Boolean) {
        conn.value = ConnectionState.Disconnected
        conn.value = ConnectionState.Connecting
        if (reconnected) {
            conn.value = ConnectionState.Connected
            connections.value++
        }
    }

    val mutableState = MutableStateFlow(VaporizerState(currentTemp = 25.0, targetTemp = 170.0))
    override val state: StateFlow<VaporizerState> = mutableState
    override val info: StateFlow<DeviceInfo> = MutableStateFlow(DeviceInfo())
    override val settings: StateFlow<DeviceSettings> = MutableStateFlow(DeviceSettings())

    val commands = mutableListOf<String>()

    /** How long a target write takes (a slow BLE write with read-back); 0 = instant. */
    var targetWriteDelayMs = 0L

    /**
     * How many of the next target writes the device silently ignores (the write "succeeds", but the
     * target stays): the lost change of 19.11.2026.
     */
    var ignoreTargetWrites = 0

    /**
     * How many of the next target writes the device reports as taken but then drops: the state shows the
     * new value, the device keeps the old one, and only [refreshTargetTemp] reveals it.
     */
    var dropTargetWritesLater = 0

    /** Like [Vaporizer.targetConfirmMs]; the Volcano uses 300 ms. */
    override var targetConfirmMs = 2_500L

    /** Count of [refreshTargetTemp] calls (kept out of [commands], whose order other tests check). */
    var targetRefreshes = 0

    /** The old target the device kept after a dropped write, revealed by the next [refreshTargetTemp]. */
    private var keptTarget: Double? = null

    fun setCurrent(c: Double) = mutableState.update { it.copy(currentTemp = c) }

    override suspend fun connect() {}
    override suspend fun disconnect() {}

    override suspend fun setTargetTemp(celsius: Double) {
        commands += "target $celsius"
        if (targetWriteDelayMs > 0)
            delay(targetWriteDelayMs)
        if (ignoreTargetWrites > 0) {
            ignoreTargetWrites--
            return
        }
        if (dropTargetWritesLater > 0) {
            dropTargetWritesLater--
            keptTarget = mutableState.value.targetTemp
        } else keptTarget = null
        mutableState.update { it.copy(targetTemp = celsius) }
    }

    override suspend fun refreshTargetTemp(): Boolean {
        targetRefreshes++
        keptTarget?.let { t -> mutableState.update { it.copy(targetTemp = t) } }
        keptTarget = null
        return true
    }

    /** Makes every heater write fail, like a write sent while the connection goes down. */
    var failHeaterWrites = false

    /** Makes every "off" of heater and pump fail with this error, null = they work. */
    var failOff: Throwable? = null

    /** How many of the next "off" writes seem to work but never reach the device. */
    var loseOffWrites = 0

    /** false = the state no longer follows by itself (a lost notification); [refreshSwitches] shows the truth. */
    var notifies = true

    /** false = the device does not answer [refreshSwitches]. */
    var answers = true

    /** What the device really does (the state only shows what it reported). */
    var heating = false
    var pumping = false

    override suspend fun setHeater(on: Boolean) {
        if (failHeaterWrites)
            throw BleException("heater write lost")
        if (!on)
            failOff?.let { throw it }
        commands += "heater $on"
        if (!on && loseOffWrites-- > 0)
            return
        heating = on
        reportSwitches()
    }

    private fun reportSwitches() {
        if (notifies)
            showSwitches()
    }

    /** Puts what the device really does into the state. */
    fun showSwitches() = mutableState.update {
        it.copy(heatMode = if (heating) HeatMode.Normal else HeatMode.Off, pumpOn = pumping)
    }

    override suspend fun refreshSwitches(): Boolean {
        if (answers)
            showSwitches()
        return answers
    }

    override suspend fun setHeatMode(mode: HeatMode) {
        commands += "mode $mode"
        heating = mode != HeatMode.Off
        mutableState.update { it.copy(heatMode = mode) }
    }

    override suspend fun setPump(on: Boolean) {
        if (!on)
            failOff?.let { throw it }
        commands += "pump $on"
        if (!on && loseOffWrites-- > 0)
            return
        pumping = on
        reportSwitches()
    }
}
