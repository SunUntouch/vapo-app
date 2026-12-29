package sunny.app.sb.vapo.i18n

import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Temperature unit choice in the settings. [Device] follows the unit the connected device's
 * display is set to (°C when no device is connected).
 */
@Serializable
enum class TempUnitSetting { Celsius, Fahrenheit, Device }

/**
 * Unit used for showing and entering temperatures. Internally everything (protocol, workflows,
 * stored values) stays in °C; conversion only happens at the UI boundary.
 */
@Suppress("MagicNumber") // the Celsius/Fahrenheit formula
enum class TempUnit(val symbol: String) {
    Celsius("°C"),
    Fahrenheit("°F");

    /** Absolute temperature °C → this unit. */
    fun fromC(c: Double): Double = if (this == Fahrenheit) c * 9.0 / 5.0 + 32.0 else c

    /** Absolute temperature in this unit → °C. */
    fun toC(v: Double): Double = if (this == Fahrenheit) (v - 32.0) * 5.0 / 9.0 else v

    /**
     * [c] as the whole degree the user sets in this unit. A target set in °F reaches the device in tenths of a °C, so it
     * comes back as 359.1 °F; rounded it is the set value again (inbox/vapo-app#150).
     */
    fun whole(c: Double): Int = fromC(c).roundToInt()

    /** The whole degrees of this unit within [rangeC] (°C): nothing below its start, nothing above its end. */
    fun wholeRange(rangeC: ClosedFloatingPointRange<Double>): IntRange =
        ceil(fromC(rangeC.start) - ROUNDING_ERROR).toInt()..floor(fromC(rangeC.endInclusive) + ROUNDING_ERROR).toInt()

    /**
     * An upper limit of [c] °C in this unit, never rounded up: with a limit of 185.5 °C (365.9 °F) the app must not promise
     * 366 °F. °F in whole degrees, °C in tenths, like the targets.
     */
    fun limitFromC(c: Double): Double =
        if (this == Fahrenheit) floor(fromC(c) + ROUNDING_ERROR) else floorToTenth(c)

    /** Temperature difference (e.g. boost offset) °C → this unit. */
    fun deltaFromC(d: Double): Double = if (this == Fahrenheit) d * 9.0 / 5.0 else d

    companion object {
        /** Far below the tenths the devices know, far above the error of the conversion with floating-point numbers. */
        private const val ROUNDING_ERROR = 1e-6

        /** [c] °C rounded down to the tenths the devices know. For limits, which must never grow by rounding. */
        fun floorToTenth(c: Double): Double = floor(c * 10 + ROUNDING_ERROR) / 10

        fun resolve(setting: TempUnitSetting, deviceFahrenheit: Boolean?): TempUnit = when (setting) {
            TempUnitSetting.Celsius -> Celsius
            TempUnitSetting.Fahrenheit -> Fahrenheit
            TempUnitSetting.Device -> if (deviceFahrenheit == true) Fahrenheit else Celsius
        }
    }
}
