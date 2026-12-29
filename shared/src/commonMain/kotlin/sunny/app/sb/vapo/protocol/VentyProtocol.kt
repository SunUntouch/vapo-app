package sunny.app.sb.vapo.protocol

import kotlin.math.roundToInt

/**
 * Protocol of the Venty (identical to the Veazy according to the community).
 *
 * Unlike the Volcano there is only one single characteristic ([CONTROL]) carrying command
 * frames in both directions:
 *
 * ```
 * Byte 0   command (CMD_…)
 * Byte 1   write mask: which fields of the frame the device should apply (0 = read only)
 * Byte 2…  payload, meaning depends on the command
 * ```
 *
 * - Requests are always 20 bytes long (rest filled with 0).
 * - Answers arrive as notifications with a variable length (STATUS e.g. 16 bytes).
 * - A read request is simply the command with mask 0; it changes nothing on the device.
 * - A write request sets the mask bit and fills only the corresponding bytes.
 *
 * Like for the Volcano, this class is stateless and testable without Bluetooth.
 */
object VentyProtocol {
    val SERVICE = sbUuid("00000000")
    val CONTROL = sbUuid("00000001")

    /** Temperatures, heat mode, battery, settings. Must be polled. */
    const val CMD_STATUS = 0x01
    const val CMD_FIRMWARE = 0x02
    const val CMD_ANALYSIS = 0x03
    const val CMD_EXTENDED = 0x04
    const val CMD_DEVICE_DATA = 0x05
    const val CMD_BRIGHTNESS_VIBRATION = 0x06
    const val CMD_FIND_MY_DEVICE = 0x0D
    const val CMD_ADVERTISING_INFO = 0x1D

    /** Bits for byte 1 of a STATUS write frame. */
    object Mask {
        const val TARGET = 0x02
        const val BOOST = 0x04
        const val SUPERBOOST = 0x08
        const val AUTO_OFF = 0x10
        const val HEATER = 0x20
        const val SETTINGS = 0x80
    }

    /** Bits in byte 14 of the STATUS frame (settings and status flags). */
    object Settings {
        const val FAHRENHEIT = 0x01
        const val SETPOINT_REACHED = 0x02
        const val CHARGE_CURRENT_OPTIMIZATION = 0x08
        const val TARGET_CHANGED_ON_DEVICE = 0x10
        const val CHARGE_VOLTAGE_LIMIT = 0x20
        const val BOOST_VISUALIZATION = 0x40
    }

    // Heat mode in byte 11 of the STATUS frame
    const val HEAT_OFF = 0
    const val HEAT_NORMAL = 1
    const val HEAT_BOOST = 2
    const val HEAT_SUPERBOOST = 3

    /** Allowed range of the target temperature (without boost offset). */
    const val MIN_TEMP = 40.0
    const val MAX_TEMP = 210.0

    // ---------------------------------------------------------------- requests

    /** Read request for [cmd] (mask 0, changes nothing on the device). */
    fun request(cmd: Int): ByteArray = frame(cmd, 0) {}

    /** Set the target temperature: mask TARGET, bytes 4–5 = u16 LE in 1/10 °C. */
    fun setTargetTemp(celsius: Double): ByteArray {
        val raw = (celsius.coerceIn(MIN_TEMP, MAX_TEMP) * 10).roundToInt()
        return frame(CMD_STATUS, Mask.TARGET) {
            it[4] = (raw and 0xFF).toByte()
            it[5] = ((raw shr 8) and 0xFF).toByte()
        }
    }

    /** Set the heat mode ([HEAT_OFF], [HEAT_NORMAL], [HEAT_BOOST], [HEAT_SUPERBOOST]) in byte 11. */
    fun setHeatMode(mode: Int): ByteArray = frame(CMD_STATUS, Mask.HEATER) { it[11] = mode.toByte() }

    /** Boost offset in °C (1..99) on top of the target temperature, byte 6. */
    fun setBoostOffset(celsius: Int): ByteArray =
        frame(CMD_STATUS, Mask.BOOST) { it[6] = celsius.coerceIn(1, 99).toByte() }

    /** Superboost offset in °C (1..99), byte 7. */
    /**
     * EXPERIMENTAL: sets the auto-off countdown (mask AUTO_OFF, bytes 9 + 10, which the device adds up,
     * so max. 510 s). Used to keep the device on while the app is connected; whether the Venty
     * accepts it is checked in the BLE log.
     */
    fun setAutoOffTimer(seconds: Int): ByteArray {
        val s = seconds.coerceIn(1, 510)
        return frame(CMD_STATUS, Mask.AUTO_OFF) {
            it[9] = minOf(s, 255).toByte()
            it[10] = maxOf(0, s - 255).toByte()
        }
    }

    fun setSuperBoostOffset(celsius: Int): ByteArray =
        frame(CMD_STATUS, Mask.SUPERBOOST) { it[7] = celsius.coerceIn(1, 99).toByte() }

    /** Brightness 1–9: cmd 0x06, mask bit 0x01, value in byte 2. */
    fun setBrightness(value: Int): ByteArray =
        frame(CMD_BRIGHTNESS_VIBRATION, 0x01) { it[2] = value.coerceIn(BRIGHTNESS_RANGE).toByte() }

    /** Vibration on/off: cmd 0x06, mask bit 0x08, value in byte 5. */
    fun setVibration(on: Boolean): ByteArray =
        frame(CMD_BRIGHTNESS_VIBRATION, 0x08) { it[5] = if (on) 1 else 0 }

    /** °F on the device display: STATUS with mask SETTINGS, byte 14 = value, byte 15 = which bits apply. */
    fun setFahrenheit(on: Boolean): ByteArray = frame(CMD_STATUS, Mask.SETTINGS) {
        it[14] = (if (on) Settings.FAHRENHEIT else 0).toByte()
        it[15] = Settings.FAHRENHEIT.toByte()
    }

    /** Brightness range of the device display. */
    val BRIGHTNESS_RANGE = 1..9

    /** Makes the device vibrate/blink so you can find it. */
    fun findMyDevice(): ByteArray = frame(CMD_FIND_MY_DEVICE, 0x01) {}

    /** Builds a 20-byte frame with command, mask and the payload set by [fill]. */
    private inline fun frame(cmd: Int, mask: Int, fill: (ByteArray) -> Unit): ByteArray =
        ByteArray(20).also {
            it[0] = cmd.toByte()
            it[1] = mask.toByte()
            fill(it)
        }

    // ---------------------------------------------------------------- answers

    /** Decoded STATUS answer (byte layout see docs/protocol.md). */
    data class Status(
        /** null = no valid reading (0x8000, e.g. while the heater is off). */
        val currentTemp: Double?,
        val targetTemp: Double,
        val boostOffset: Int,
        val superBoostOffset: Int,
        val batteryPercent: Int,
        val autoOffSeconds: Int,
        val heatMode: Int,
        val charging: Boolean,
        val settings: Int,
    ) {
        val fahrenheit: Boolean get() = settings and Settings.FAHRENHEIT != 0
        val setpointReached: Boolean get() = settings and Settings.SETPOINT_REACHED != 0
    }

    /**
     * Decodes a STATUS answer. The real Venty sends 16 bytes (without settings2),
     * therefore only the first 15 bytes are required.
     */
    fun parseStatus(b: ByteArray): Status? {
        if (b.size < 15 || b.u8(0) != CMD_STATUS) return null
        val cur = b.u16le(2)
        return Status(
            currentTemp = if (cur == 0x8000 || cur > 3000) null else cur / 10.0,
            targetTemp = b.u16le(4) / 10.0,
            boostOffset = b.u8(6),
            superBoostOffset = b.u8(7),
            batteryPercent = b.u8(8),
            // The two bytes are added, not combined into a u16 (observed: counts down from 119 s)
            autoOffSeconds = b.u8(9) + b.u8(10),
            heatMode = b.u8(11),
            charging = b.u8(13) > 0,
            settings = b.u8(14),
        )
    }

    data class Firmware(val firmware: String, val bootloader: String)

    /** FIRMWARE answer: firmware as ASCII in bytes 2–7, bootloader in bytes 11–16. */
    fun parseFirmware(b: ByteArray): Firmware? {
        if (b.size < 8 || b.u8(0) != CMD_FIRMWARE) return null
        return Firmware(firmware = b.ascii(2, 8), bootloader = b.ascii(11, 17))
    }

    /** DEVICE_DATA answer: serial number = prefix (bytes 15–16, e.g. "VY") + bytes 9–14. */
    fun parseSerial(b: ByteArray): String? {
        if (b.size < 17 || b.u8(0) != CMD_DEVICE_DATA) return null
        return b.ascii(15, 17) + b.ascii(9, 15)
    }

    data class Extended(val heaterMinutes: Int, val chargingMinutes: Int)

    /** EXTENDED_DATA answer: heating time (bytes 1–3) and charging time (bytes 4–6) in minutes. */
    fun parseExtended(b: ByteArray): Extended? {
        if (b.size < 7 || b.u8(0) != CMD_EXTENDED) return null
        return Extended(heaterMinutes = b.u24le(1), chargingMinutes = b.u24le(4))
    }

    data class BrightnessVibration(val brightness: Int, val vibration: Boolean, val boostTimeout: Int)

    /** BRIGHTNESS_VIBRATION answer: brightness 1–9 (byte 2), vibration (byte 5), boost timeout (byte 6). */
    fun parseBrightnessVibration(b: ByteArray): BrightnessVibration? {
        if (b.size < 7 || b.u8(0) != CMD_BRIGHTNESS_VIBRATION) return null
        return BrightnessVibration(brightness = b.u8(2), vibration = b.u8(5) != 0, boostTimeout = b.u8(6))
    }
}
