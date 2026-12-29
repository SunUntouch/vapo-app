package sunny.app.sb.vapo.protocol

import kotlin.math.roundToLong

/**
 * Protocol of the Volcano Hybrid.
 *
 * The Volcano uses "classic" GATT: every function has its own characteristic.
 * - Reading values: read the characteristic or subscribe to notifications.
 * - Actions (heater/pump on/off): write any byte to the respective "trigger"
 *   characteristic; the content is ignored.
 * - Temperatures: u32 little endian in 1/10 °C (verified on the own device, see docs/protocol.md).
 *
 * This class is deliberately stateless (only constants and pure functions) so it can be
 * tested without Bluetooth.
 */
object VolcanoProtocol {
    // ---- Service 10100000: state / device info ----
    /** Firmware of the device, ASCII e.g. "V01.03.00.00". */
    val FIRMWARE = sbUuid("10100003")
    /** Firmware of the BLE module, ASCII. */
    val FIRMWARE_BLE = sbUuid("10100004")
    /** Serial number, ASCII e.g. "VH1A234V00". */
    val SERIAL = sbUuid("10100008")
    /** Register 1: status bits (heater, pump, auto shutdown), see [Reg1]. Notify. */
    val REGISTER1 = sbUuid("1010000c")
    /** Register 2: display settings (unit, display while cooling), see [Reg2]. Notify. */
    val REGISTER2 = sbUuid("1010000d")
    /** Register 3: vibration (polarity still unclear). */
    val REGISTER3 = sbUuid("1010000e")

    // ---- Service 10110000: control ----
    /** Current temperature, 1/10 °C. Notify. */
    val CURRENT_TEMP = sbUuid("10110001")
    /** Target temperature, 1/10 °C. Read, write, notify. */
    val TARGET_TEMP = sbUuid("10110003")
    /** Display brightness 0..100. */
    val BRIGHTNESS = sbUuid("10110005")
    /** Remaining seconds until the automatic shutdown. Notify. */
    val AUTO_OFF_REMAINING = sbUuid("1011000c")
    /** Configured auto-off time in seconds (factory default 1800). */
    val AUTO_OFF_TIME = sbUuid("1011000d")
    /** Trigger: switch the heater on. */
    val HEATER_ON = sbUuid("1011000f")
    /** Trigger: switch the heater off. */
    val HEATER_OFF = sbUuid("10110010")
    /** Trigger: switch the pump on. */
    val PUMP_ON = sbUuid("10110013")
    /** Trigger: switch the pump off. */
    val PUMP_OFF = sbUuid("10110014")
    /** Operating hours (total heating time). */
    val HEATING_HOURS = sbUuid("10110015")
    /** Operating minutes, in addition to [HEATING_HOURS]. */
    val HEATING_MINUTES = sbUuid("10110016")
    /**
     * Unknown, probably a second temperature (electronics/ambient?): continuously sends values
     * around 325 (= 32.5 °C?) while the current temperature was 73.0 °C. Debug log only.
     */
    val UNKNOWN_TEMP2 = sbUuid("10110017")

    /** Bits in [REGISTER1]. */
    object Reg1 {
        const val HEATER = 0x0020
        const val AUTO_SHUTDOWN = 0x0200
        /** Target temperature reached (observed on FW V01.03: cleared on a new target, set when it arrives). */
        const val TARGET_REACHED = 0x0400
        /**
         * Pump **switched on** (by the user, the device button or BLE). This is what "pump on" means.
         * Observed on the real device: a real pump phase always shows `0x3000` (this bit plus
         * [PUMP_RUNNING]).
         */
        const val PUMP = 0x1000
        /**
         * Pump motor running. Also set alone for ~1 s when the Volcano "vibrates": its haptic feedback
         * (e.g. right after the heater is switched on) is a short pump burst. Must not count as "pump on",
         * otherwise recordings get a spurious 1-s pump step.
         */
        const val PUMP_RUNNING = 0x2000
    }

    /** Bits in [REGISTER2]. */
    object Reg2 {
        const val FAHRENHEIT = 0x0200
        /** Display off while cooling (inverted: set = off). */
        const val DISPLAY_OFF_COOLING = 0x1000
    }

    /** Bits in [REGISTER3] (not notified, read back after writing). */
    object Reg3 {
        /** Vibration off (inverted: set = off). */
        const val VIBRATION_OFF = 0x0400
    }

    /** Range of the auto-off time the app offers, in minutes. */
    val AUTO_OFF_MINUTES = 5..180

    /** Allowed temperature range according to the manufacturer. */
    const val MIN_TEMP = 40.0
    const val MAX_TEMP = 230.0

    /** Dummy payload for the "trigger" characteristics (heater/pump on/off). */
    val TRIGGER: ByteArray get() = byteArrayOf(0)

    /**
     * Decodes a temperature. Accepts 4 and (to be safe) 2 bytes.
     * Implausible values above 300 °C, as they occur during start-up, yield null.
     */
    fun decodeTemp(b: ByteArray): Double? {
        val raw = when {
            b.size >= 4 -> b.u32le(0)
            b.size >= 2 -> b.u16le(0).toLong()
            else -> return null
        }
        if (raw > 3000) return null
        return raw / 10.0
    }

    /** Encodes a target temperature (clamped to [MIN_TEMP]..[MAX_TEMP]) as u32 LE in 1/10 °C. */
    fun encodeTemp(celsius: Double): ByteArray {
        val c = celsius.coerceIn(MIN_TEMP, MAX_TEMP)
        return u32leBytes((c * 10).roundToLong())
    }

    /** Register value as a bit field; the registers are 4 bytes long, the lower 16 bits matter. */
    fun decodeRegister(b: ByteArray): Int = when {
        b.size >= 4 -> b.u32le(0).toInt()
        b.size >= 2 -> b.u16le(0)
        b.size == 1 -> b.u8(0)
        else -> 0
    }

    /**
     * Register write (registers 2 and 3): u32 LE, the lower 16 bits select the bit,
     * `+0x10000` sets it, otherwise it is cleared. E.g. Fahrenheit on → `0x00010200`.
     */
    fun registerWrite(bit: Int, set: Boolean): ByteArray = u32leBytes((bit or if (set) 0x10000 else 0).toLong())

    /** u16 LE, e.g. auto-off time in seconds or brightness 0–100. */
    fun encodeU16(v: Int): ByteArray = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())

    /** 2-byte number (e.g. seconds), null if the answer is too short. */
    fun decodeU16(b: ByteArray): Int? = if (b.size >= 2) b.u16le(0) else null

    /** Number with 2 or 4 bytes, depending on what the device sends. */
    fun decodeNumber(b: ByteArray): Long? = when {
        b.size >= 4 -> b.u32le(0)
        b.size >= 2 -> b.u16le(0).toLong()
        else -> null
    }
}
