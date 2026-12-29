package sunny.app.sb.vapo.sim

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.BleNotification
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.protocol.u16le
import sunny.app.sb.vapo.protocol.u32leBytes
import sunny.app.sb.vapo.protocol.u8
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.protocol.VentyProtocol as V
import sunny.app.sb.vapo.protocol.VolcanoProtocol as P

/*
 * Demo devices: a simulated Volcano and Venty that behave like the real devices on BLE level
 * (same characteristics, same byte formats, same notify/poll behavior).
 *
 * What for?
 * - Testing without hardware, e.g. in the Android emulator or later on the PC.
 * - Trying workflows and the recording mode safely (nothing gets hot).
 * - Integration tests: real VolcanoDevice/VentyDevice code against the simulation.
 *
 * The temperature follows a simple model: heating with [HEAT_RATE], cooling with [COOL_RATE]
 * down to room temperature. Deliberately faster than real, so tests run quickly.
 *
 * Thread safety: all accesses run in the given scope (Android: main thread) or in the test
 * dispatcher. Parallel dispatchers would need a mutex.
 */

/** °C per second while heating or cooling. */
private const val HEAT_RATE = 5.0
private const val COOL_RATE = 1.0
private const val AMBIENT = 22.0
private const val TICK_MS = 500L

/**
 * [BlePlatform] that offers two demo devices in addition to the real devices as long as
 * [demoEnabled] returns true. Real connections are passed through to [real] unchanged.
 */
class DemoBlePlatform(
    private val real: BlePlatform,
    scope: CoroutineScope,
    demoEnabled: () -> Boolean,
) : BlePlatform {

    private val simulators: Map<String, SimulatedConnection> = mapOf(
        VOLCANO_ADDRESS to SimulatedVolcano(scope),
        VENTY_ADDRESS to SimulatedVenty(scope),
    )

    override val scanner: BleScanner = object : BleScanner {
        override fun scan(): Flow<BleAdvertisement> {
            if (!demoEnabled()) return real.scanner.scan()
            val demo = flow {
                delay(300)
                emit(BleAdvertisement(VOLCANO_ADDRESS, VOLCANO_NAME, -40))
                emit(BleAdvertisement(VENTY_ADDRESS, VENTY_NAME, -45))
                awaitCancellation()
            }
            // Show the demo devices even without usable Bluetooth (emulator, PC without adapter)
            return merge(demo, real.scanner.scan().catch { })
        }
    }

    override fun connectionTo(address: String): BleConnection = simulators[address] ?: real.connectionTo(address)

    override val bluetoothOn: StateFlow<Boolean> get() = real.bluetoothOn

    // The simulation needs no adapter: demo devices stay usable while Bluetooth is off
    override fun usesAdapter(address: String): Boolean = address !in simulators && real.usesAdapter(address)

    // Simulated devices are always reachable; real ones as the real platform says
    override fun knows(address: String): Boolean = address in simulators || real.knows(address)

    companion object {
        const val VOLCANO_ADDRESS = "DEMO:VOLCANO"
        const val VENTY_ADDRESS = "DEMO:VENTY"
        // Same prefixes as the real devices, so DeviceModel.fromAdvertisedName recognizes them
        const val VOLCANO_NAME = "S&B VOLCANO DEMO"
        const val VENTY_NAME = "S&B VY DEMO"

        fun isDemo(address: String) = address.startsWith("DEMO:")

        /**
         * The demo devices as remembered devices. They never land in [AppSettings.knownDevices]
         * (that list is for real devices); places outside the app, such as the widget pickers, use
         * these instead.
         */
        val asKnownDevices: List<KnownDevice> = listOf(
            KnownDevice(VOLCANO_ADDRESS, VOLCANO_NAME, DeviceModel.VolcanoHybrid),
            KnownDevice(VENTY_ADDRESS, VENTY_NAME, DeviceModel.Venty),
        )
    }
}

/**
 * The remembered device at [address], or the demo device with that address. Demo devices are
 * resolved even while they are switched off, so a widget bound to one keeps its name.
 */
fun AppSettings.knownOrDemo(address: String?): KnownDevice? =
    knownDevices.firstOrNull { it.address == address }
        ?: DemoBlePlatform.asKnownDevices.firstOrNull { it.address == address }

/**
 * The device the heater tile shows and heats: the [active] one, also while it was never connected, else the one used last.
 * Never another one than the tile shows.
 */
fun AppSettings.tileDevice(active: Vaporizer?): KnownDevice? =
    if (active == null) knownDevices.firstOrNull()
    else knownOrDemo(active.address) ?: KnownDevice(active.address, active.name, active.model)

/** Devices a widget can be bound to: the remembered ones, plus the demo devices while they are switched on. */
fun AppSettings.widgetDeviceChoices(): List<KnownDevice> =
    if (!demoDevices) knownDevices
    else knownDevices + DemoBlePlatform.asKnownDevices.filter { demo -> knownDevices.none { it.address == demo.address } }

/** Simple temperature model of a heater. */
internal class HeaterModel {
    var current = AMBIENT
        private set

    /** Approaches [target] (heater on) or room temperature by at most rate × [dtSec]. */
    fun step(dtSec: Double, heating: Boolean, target: Double) {
        current = if (heating) {
            current + (target - current).coerceIn(-COOL_RATE * dtSec, HEAT_RATE * dtSec)
        } else {
            max(AMBIENT, current - COOL_RATE * dtSec)
        }
    }

    val cold: Boolean get() = current <= AMBIENT + 0.05

    /** In 1/10 °C, as the devices transmit it. */
    val tenths: Long get() = (current * 10).roundToLong()
}

/**
 * Common base: connection state, notifications (only for subscribed characteristics, like
 * real GATT) and the "physics" loop, which only runs while there is something to do.
 * The device state is kept across connections, like on a real device.
 */
abstract class SimulatedConnection(private val scope: CoroutineScope) : BleConnection {
    private val _state = MutableStateFlow(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _notifications = MutableSharedFlow<BleNotification>(extraBufferCapacity = 64)
    override val notifications: Flow<BleNotification> = _notifications.asSharedFlow()

    private val subscribed = mutableSetOf<String>()
    private var physics: Job? = null

    protected val connected: Boolean get() = _state.value == ConnectionState.Connected

    override suspend fun connect() {
        _state.value = ConnectionState.Connecting
        delay(300)
        subscribed.clear()
        _state.value = ConnectionState.Connected
        wake()
    }

    override suspend fun disconnect() {
        subscribed.clear()
        _state.value = ConnectionState.Disconnected
    }

    override suspend fun enableNotifications(uuid: String) {
        checkConnected()
        if (!hasCharacteristic(uuid)) throw BleException("Characteristic $uuid fehlt")
        subscribed += uuid
    }

    protected fun checkConnected() {
        if (!connected) throw BleException("Demo device not connected")
    }

    /** Sends a notification if connected and subscribed. */
    protected fun notify(uuid: String, value: ByteArray) {
        if (connected && uuid in subscribed) _notifications.tryEmit(BleNotification(uuid, value))
    }

    /** Starts the physics loop if it is not running yet. */
    protected fun wake() {
        if (physics?.isActive == true) return
        physics = scope.launch {
            while (true) {
                delay(TICK_MS)
                tick(TICK_MS / 1000.0)
                if (!connected && idle()) break
            }
        }
    }

    /** One time step of the simulation. */
    protected abstract fun tick(dtSec: Double)

    /** true = nothing left to simulate (cold, off), the loop may end. */
    protected abstract fun idle(): Boolean
}

/** Simulated Volcano Hybrid: one characteristic per function, values as u32 LE. */
class SimulatedVolcano(scope: CoroutineScope) : SimulatedConnection(scope) {
    private val heater = HeaterModel()
    private var target = 185.0

    /** What the device really does, whether or not anyone was told. Public for tests. */
    var heaterOn = false
        private set
    var pumpOn = false
        private set
    private var register2 = 0x0000
    private var register3 = 0x0000
    private var autoOffSec = 1800
    private var brightness = 70
    private var lastTenths = -1L

    private val characteristics = setOf(
        P.CURRENT_TEMP, P.TARGET_TEMP, P.REGISTER1, P.REGISTER2, P.REGISTER3, P.BRIGHTNESS,
        P.SERIAL, P.FIRMWARE, P.FIRMWARE_BLE, P.AUTO_OFF_TIME, P.HEATING_HOURS, P.HEATING_MINUTES,
        P.HEATER_ON, P.HEATER_OFF, P.PUMP_ON, P.PUMP_OFF,
    )

    override fun hasCharacteristic(uuid: String) = uuid in characteristics

    override suspend fun read(uuid: String): ByteArray {
        checkConnected()
        return when (uuid) {
            P.CURRENT_TEMP -> u32leBytes(heater.tenths)
            P.TARGET_TEMP -> P.encodeTemp(target)
            P.REGISTER1 -> register1()
            P.REGISTER2 -> u32leBytes(register2.toLong())
            P.REGISTER3 -> u32leBytes(register3.toLong())
            P.BRIGHTNESS -> P.encodeU16(brightness)
            P.SERIAL -> "DEMO0001VH".encodeToByteArray()
            P.FIRMWARE -> "V01.03.00.00".encodeToByteArray()
            P.FIRMWARE_BLE -> "DEMO".encodeToByteArray()
            P.AUTO_OFF_TIME -> P.encodeU16(autoOffSec)
            P.HEATING_HOURS -> u32leBytes(42)
            P.HEATING_MINUTES -> u32leBytes(7)
            else -> throw BleException("Not readable: $uuid")
        }
    }

    override suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) {
        checkConnected()
        delay(20) // transmission time
        when (uuid) {
            P.TARGET_TEMP -> {
                // Like the real device: the written target is NOT notified back (see docs/protocol.md)
                target = (P.decodeTemp(data) ?: throw BleException("Invalid temperature")).coerceIn(P.MIN_TEMP, P.MAX_TEMP)
            }
            P.HEATER_ON -> setFlags(heater = true)
            P.HEATER_OFF -> setFlags(heater = false)
            P.PUMP_ON -> setFlags(pump = true)
            P.PUMP_OFF -> setFlags(pump = false)
            // Settings, with the real register write rule (lower 16 bits = bit, +0x10000 = set)
            P.AUTO_OFF_TIME -> autoOffSec = data.u16le(0)
            P.BRIGHTNESS -> brightness = data.u16le(0).coerceIn(0, 100)
            P.REGISTER2 -> { register2 = applyRegisterWrite(register2, data); notify(P.REGISTER2, u32leBytes(register2.toLong())) }
            P.REGISTER3 -> register3 = applyRegisterWrite(register3, data) // register 3 is not notified
            else -> throw BleException("Not writable: $uuid")
        }
    }

    private fun setFlags(heater: Boolean = heaterOn, pump: Boolean = pumpOn) {
        heaterOn = heater
        pumpOn = pump
        notify(P.REGISTER1, register1())
        wake()
    }

    private fun applyRegisterWrite(current: Int, data: ByteArray): Int {
        val v = P.decodeRegister(data)
        val bit = v and 0xFFFF
        return if (v and 0x10000 != 0) current or bit else current and bit.inv()
    }

    private fun register1(): ByteArray =
        u32leBytes(((if (heaterOn) P.Reg1.HEATER else 0) or (if (pumpOn) P.Reg1.PUMP or P.Reg1.PUMP_RUNNING else 0)).toLong())

    override fun tick(dtSec: Double) {
        heater.step(dtSec, heaterOn, target)
        val t = heater.tenths
        if (t != lastTenths) {
            lastTenths = t
            notify(P.CURRENT_TEMP, u32leBytes(t))
        }
    }

    override fun idle() = !heaterOn && !pumpOn && heater.cold
}

/**
 * Simulated Venty: one control characteristic with 20-byte frames. Answers every request via
 * notification and reports nothing by itself (the app has to poll, like with the real device).
 *
 * Target model as measured on the real Venty (inbox/vapo-app#97, 19.12.2026): a target write sets
 * the *base* target, but STATUS bytes 4-5 report the *effective* target, i.e. base + boost offset in
 * boost and base + boost + superboost offset in superboost. The answer to a mode or offset write
 * still carries the effective target from before the write; the next answer has the new one.
 */
class SimulatedVenty(scope: CoroutineScope) : SimulatedConnection(scope) {
    private val heater = HeaterModel()
    private var target = 180.0
    private var boost = 10
    private var superBoost = 20
    private var mode = V.HEAT_OFF

    /** Whether the device really heats. Public for tests. */
    val heaterOn: Boolean get() = mode != V.HEAT_OFF
    private val battery = 80
    private var brightness = 7
    private var vibration = true
    private var settingsByte = 0

    /** The temperature the device heats to: base target plus the offsets of the current mode. Public for tests. */
    val effectiveTarget: Double
        get() = target + when (mode) {
            V.HEAT_BOOST -> boost
            V.HEAT_SUPERBOOST -> boost + superBoost
            else -> 0
        }

    /** Effective target the next STATUS answer reports instead of the current one (see the class doc). */
    private var staleReport: Double? = null

    /**
     * The mode button on the device itself: normal -> boost -> superboost -> normal while heating.
     * The next answer reports the new mode and the new effective target together, as observed.
     */
    fun pressModeButton() {
        mode = when (mode) {
            V.HEAT_NORMAL -> V.HEAT_BOOST
            V.HEAT_BOOST -> V.HEAT_SUPERBOOST
            V.HEAT_SUPERBOOST -> V.HEAT_NORMAL
            else -> mode
        }
        wake()
    }

    override fun hasCharacteristic(uuid: String) = uuid == V.CONTROL

    override suspend fun read(uuid: String): ByteArray = throw BleException("Venty: answers only via notification")

    override suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) {
        checkConnected()
        if (uuid != V.CONTROL) throw BleException("Not writable: $uuid")
        if (data.isEmpty()) return
        delay(20)
        when (data.u8(0)) {
            V.CMD_STATUS -> {
                applyStatusWrite(data)
                notify(V.CONTROL, statusFrame())
            }
            V.CMD_FIRMWARE -> notify(V.CONTROL, frame(17, V.CMD_FIRMWARE) { ascii(it, 2, "1.0.0D"); ascii(it, 11, "BL1.00") })
            V.CMD_DEVICE_DATA -> notify(V.CONTROL, frame(17, V.CMD_DEVICE_DATA) { ascii(it, 9, "DEMO01"); ascii(it, 15, "VY") })
            V.CMD_EXTENDED -> notify(V.CONTROL, frame(7, V.CMD_EXTENDED) { u24(it, 1, 754); u24(it, 4, 321) })
            V.CMD_BRIGHTNESS_VIBRATION -> {
                applyBrightnessVibrationWrite(data)
                notify(V.CONTROL, frame(7, V.CMD_BRIGHTNESS_VIBRATION) {
                    it[2] = brightness.toByte(); it[5] = (if (vibration) 1 else 0).toByte(); it[6] = 90
                })
            }
            else -> Unit // e.g. ADVERTISING_INFO: ignore
        }
    }

    /** The values of a STATUS frame whose bit is set in the mask (byte 1); a status request has none. */
    private fun applyStatusWrite(data: ByteArray) {
        val mask = maskOf(data)
        val before = effectiveTarget
        if (mask and V.Mask.TARGET != 0) target = (data.u16le(4) / 10.0).coerceIn(V.MIN_TEMP, V.MAX_TEMP)
        if (mask and V.Mask.BOOST != 0) boost = data.u8(6)
        if (mask and V.Mask.SUPERBOOST != 0) superBoost = data.u8(7)
        if (mask and V.Mask.HEATER != 0) mode = ventyModeTransition(mode, data.u8(11).coerceIn(V.HEAT_OFF, V.HEAT_SUPERBOOST))
        if (mask and V.Mask.SETTINGS != 0) {
            val m = data.u8(15)
            settingsByte = (settingsByte and m.inv()) or (data.u8(14) and m)
        }
        if (mask and (V.Mask.HEATER or V.Mask.BOOST or V.Mask.SUPERBOOST) != 0 && effectiveTarget != before)
            staleReport = before
        if (mask != 0) wake()
    }

    /** Brightness (mask bit 0x01) and vibration (0x08); a request without mask changes nothing. */
    private fun applyBrightnessVibrationWrite(data: ByteArray) {
        val mask = maskOf(data)
        if (mask and 0x01 != 0) brightness = data.u8(2).coerceIn(V.BRIGHTNESS_RANGE)
        if (mask and 0x08 != 0) vibration = data.u8(5) != 0
    }

    private fun maskOf(data: ByteArray) = if (data.size > 1) data.u8(1) else 0

    /** STATUS answer, 16 bytes like the real device. Current temperature 0x8000 while the heater is off. */
    private fun statusFrame(): ByteArray = frame(16, V.CMD_STATUS) {
        val heating = mode != V.HEAT_OFF
        val cur = if (heating) heater.tenths.toInt() else 0x8000
        it[2] = cur.toByte(); it[3] = (cur shr 8).toByte()
        val tgt = ((staleReport ?: effectiveTarget) * 10).roundToInt()
        staleReport = null
        it[4] = tgt.toByte(); it[5] = (tgt shr 8).toByte()
        it[6] = boost.toByte()
        it[7] = superBoost.toByte()
        it[8] = battery.toByte()
        val autoOff = if (heating) 120 else 0
        it[9] = autoOff.toByte(); it[10] = (autoOff shr 8).toByte()
        it[11] = mode.toByte()
        val reached = heating && abs(heater.current - effectiveTarget) < 1.0
        it[14] = ((if (reached) V.Settings.SETPOINT_REACHED else 0) or (settingsByte and V.Settings.FAHRENHEIT)).toByte()
    }

    override fun tick(dtSec: Double) {
        heater.step(dtSec, mode != V.HEAT_OFF, effectiveTarget)
    }

    override fun idle() = mode == V.HEAT_OFF && heater.cold

    /**
     * Mode change as observed on the real Venty: a lower boost level is not applied directly
     * (boost → normal is ignored, superboost → boost gives normal), and writing the boost mode the
     * device is already in acts like the mode button (boost → superboost, superboost → normal).
     */
    private fun ventyModeTransition(current: Int, requested: Int): Int = when {
        current == V.HEAT_BOOST && requested == V.HEAT_BOOST -> V.HEAT_SUPERBOOST
        current == V.HEAT_SUPERBOOST && requested == V.HEAT_SUPERBOOST -> V.HEAT_NORMAL
        current == V.HEAT_BOOST && requested == V.HEAT_NORMAL -> V.HEAT_BOOST
        current == V.HEAT_SUPERBOOST && requested == V.HEAT_BOOST -> V.HEAT_NORMAL
        current == V.HEAT_SUPERBOOST && requested == V.HEAT_NORMAL -> V.HEAT_SUPERBOOST
        else -> requested
    }

    private companion object {
        inline fun frame(size: Int, cmd: Int, fill: (ByteArray) -> Unit) = ByteArray(size).also { it[0] = cmd.toByte(); fill(it) }

        fun ascii(b: ByteArray, offset: Int, s: String) = s.encodeToByteArray().copyInto(b, offset)

        fun u24(b: ByteArray, offset: Int, v: Int) {
            b[offset] = v.toByte(); b[offset + 1] = (v shr 8).toByte(); b[offset + 2] = (v shr 16).toByte()
        }
    }
}
