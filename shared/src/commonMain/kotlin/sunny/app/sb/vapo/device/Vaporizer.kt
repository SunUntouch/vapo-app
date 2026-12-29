package sunny.app.sb.vapo.device

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.storage.EnumWithFallback

/*
 * Device-independent model: everything the UI and later features (profiles, widgets, …) need to
 * know about a device. The protocol details live in the implementations VolcanoDevice and VentyDevice.
 */

/** How far above the target (in °C) a heating device counts as cooling down. */
private const val COOLING_MARGIN = 2.0

/** Supported device types, recognized by the Bluetooth name the device advertises. */
@Serializable(with = DeviceModelSerializer::class)
enum class DeviceModel {
    VolcanoHybrid,
    Venty,
    Unknown;

    /** Runs on a battery and reports its level (only the Venty; the Volcano is mains powered). */
    val hasBattery: Boolean get() = this == Venty

    /** What a device of this type can do, also known while no device is connected. */
    val capabilities: Set<Capability>
        get() = when (this) {
            VolcanoHybrid -> setOf(Capability.Pump)
            Venty -> setOf(Capability.BoostModes, Capability.Battery)
            Unknown -> emptySet()
        }

    companion object {
        /**
         * Maps the advertising name to a model.
         * Observed: "S&B VOLCANO H" (Volcano Hybrid), "S&B VY___2CD" / "S&B VY1AB2CD" (Venty).
         */
        fun fromAdvertisedName(name: String?): DeviceModel {
            val n = name?.uppercase() ?: return Unknown
            return when {
                n.startsWith("S&B VOLCANO") -> VolcanoHybrid
                n.startsWith("S&B VY") -> Venty
                else -> Unknown
            }
        }
    }
}

/** A device type a newer app supports counts as an unknown device here. */
internal object DeviceModelSerializer : EnumWithFallback<DeviceModel>("DeviceModel", DeviceModel.entries, DeviceModel.Unknown)

/** Heating state. The Volcano only knows [Off] and [Normal]. */
enum class HeatMode { Off, Normal, Boost, SuperBoost }

/** Optional capabilities. The UI shows or hides controls based on them. */
enum class Capability {
    /** Air pump for balloons (Volcano). */
    Pump,
    /** Boost and superboost mode with adjustable offset (Venty). */
    BoostModes,
    /** Has a battery (Venty). */
    Battery,
}

/**
 * Snapshot of the device state. Immutable; every change produces a new instance in the StateFlow.
 * Temperatures are always in °C, even if the device display is set to °F.
 * null means "unknown or not supported".
 */
data class VaporizerState(
    /** Current temperature. The Venty reports no value while the heater is off. */
    val currentTemp: Double? = null,
    val targetTemp: Double? = null,
    val heatMode: HeatMode = HeatMode.Off,
    val pumpOn: Boolean = false,
    /** Boost offset on top of the target temperature in °C. */
    val boostOffset: Int? = null,
    val superBoostOffset: Int? = null,
    val batteryPercent: Int? = null,
    val charging: Boolean = false,
    /** Seconds until the automatic shutdown. */
    val autoOffRemainingSec: Int? = null,
    /** Target temperature reached, "ready". */
    val setpointReached: Boolean = false,
    /** The device display is set to Fahrenheit. */
    val fahrenheit: Boolean = false,
) {
    val heaterOn: Boolean get() = heatMode != HeatMode.Off
}

/**
 * Heater on, not ready, and still clearly above the target: the target was lowered and the device is
 * cooling down to it. Always false on devices without a current temperature (Venty).
 */
val VaporizerState.coolingDown: Boolean
    get()
    {
        val current = currentTemp ?: return false
        val target = targetTemp ?: return false
        return heaterOn && !setpointReached && current > target + COOLING_MARGIN
    }

/**
 * Adjustable device settings as reported by the device. null = not supported by this device
 * (the UI hides the control). Changed via the `set…` methods of [Vaporizer].
 */
data class DeviceSettings(
    /** Automatic shutdown after this many minutes (Volcano). */
    val autoOffMinutes: Int? = null,
    /** Display brightness in [brightnessRange]. */
    val brightness: Int? = null,
    val brightnessRange: IntRange = 0..100,
    val vibration: Boolean? = null,
    /** Device display shows °F (the app itself always uses °C). */
    val fahrenheit: Boolean? = null,
    /** Display stays on while the device cools down (Volcano). */
    val displayOnCooling: Boolean? = null,
)

/** Kind of an additional device detail; the UI translates it into a label. */
enum class InfoKey { BleFirmware, OperatingTime, AutoOffAfter, Bootloader, HeaterTime, ChargingTime, Brightness, Vibration }

/** Value of a device detail, typed so the UI can format it in the active language. */
sealed interface InfoValue {
    data class Text(val text: String) : InfoValue
    data class Minutes(val minutes: Long) : InfoValue
    data class Flag(val on: Boolean) : InfoValue
}

/** Static device information, read once after connecting. */
data class DeviceInfo(
    val serial: String? = null,
    val firmware: String? = null,
    /** Further details (operating time, bootloader, …) in display order. */
    val details: List<Pair<InfoKey, InfoValue>> = emptyList(),
) {
    /** Replaces or adds a detail; the order of existing entries stays stable. */
    fun withDetail(key: InfoKey, value: InfoValue): DeviceInfo {
        val list = details.toMutableList()
        val idx = list.indexOfFirst { it.first == key }
        if (idx >= 0) list[idx] = key to value else list += key to value
        return copy(details = list)
    }
}

/**
 * Common control interface of all devices. The UI only knows this one.
 *
 * All `suspend` commands send the command to the device and return as soon as it was transmitted.
 * The device then reports the new state via [state]; it is not set "optimistically" in advance.
 * Transmission errors throw an exception.
 */
interface Vaporizer {
    val model: DeviceModel
    /** Bluetooth name of the device. */
    val name: String
    /** Bluetooth address (MAC). */
    val address: String
    val capabilities: Set<Capability>
    /** Adjustable range of the target temperature in °C. */
    val tempRange: ClosedFloatingPointRange<Double>

    val connectionState: StateFlow<ConnectionState>

    /**
     * Connections made so far: every [connect] that sets up a new connection adds one. A StateFlow
     * only keeps its latest value, so an observer that is not scheduled during a short drop and an
     * immediate reconnect never sees [connectionState] leave "connected"; a changed count still shows
     * that the connection it knew has ended (inbox/vapo-app#92).
     */
    val connectionCount: StateFlow<Int>

    val state: StateFlow<VaporizerState>
    val info: StateFlow<DeviceInfo>
    val settings: StateFlow<DeviceSettings>

    /** Connects, reads the initial state and starts notifications or polling. */
    suspend fun connect()
    suspend fun disconnect()

    /** Target temperature in °C. Values outside [tempRange] are clamped, and further ones too, see [allowedTarget]. */
    suspend fun setTargetTemp(celsius: Double)

    /**
     * The target the device really gets for [celsius] in its current mode: within [tempRange], and with a safety
     * limit lower by the offset of a boost mode. Whoever waits for a target has to wait for this one.
     */
    fun allowedTarget(celsius: Double): Double = celsius.coerceIn(tempRange)

    /**
     * How long the device may take until [state] shows a target written with [setTargetTemp]. A device
     * that reads the target back inside [setTargetTemp] (Volcano) knows it right after the write; one that
     * polls (Venty, about once a second) needs longer. The workflow writes a target again after this time
     * if the device still reports the old one, so a short value fixes an ignored write sooner.
     */
    val targetConfirmMs: Long get() = 2_500L

    /**
     * Reads the target temperature from the device again into [state], for a later check that a written
     * target stayed. Returns false if the device has no such read; its [state] is then kept current by
     * notifications or polling anyway.
     */
    suspend fun refreshTargetTemp(): Boolean = false

    suspend fun setHeater(on: Boolean)

    /**
     * Asks the device for its heater and pump state now and puts the answer into [state]. Returns true
     * once [state] holds an answer that is newer than everything written before this call, false if the
     * device did not answer. Never throws for a failed read. Needed where an old state would be
     * dangerous: to check whether a switch-off really happened ([OwedOff]).
     */
    suspend fun refreshSwitches(): Boolean

    /** Venty: Normal/Boost/Superboost. The Volcano only knows Off/Normal. */
    suspend fun setHeatMode(mode: HeatMode) = setHeater(mode != HeatMode.Off)

    /**
     * Why [mode] is refused by [setHeatMode] (with a [LimitRefusedException]): with the current offsets it cannot
     * stay below the safety limit. Null = it can be switched on.
     */
    fun refusalOf(mode: HeatMode): LimitRefusal? = null

    /**
     * Goes back to normal if the device is still in the boost mode [mode]. For the app's own correction of a mode
     * chosen on the device: any [setHeatMode] or [setHeater] from now on is newer and wins.
     */
    suspend fun leaveMode(mode: HeatMode): Unit = Unit

    suspend fun setPump(on: Boolean): Unit = throw UnsupportedOperationException("No pump")
    suspend fun setBoostOffset(celsius: Int): Unit = throw UnsupportedOperationException("No boost")
    suspend fun setSuperBoostOffset(celsius: Int): Unit = throw UnsupportedOperationException("No boost")

    /**
     * Pushes the automatic shutdown back (keep-alive while the app is connected).
     * Returns false if the device does not support it. Called by the controller when
     * [VaporizerState.autoOffRemainingSec] runs low.
     */
    suspend fun extendAutoOff(): Boolean = false

    /** Remaining seconds below which [extendAutoOff] is triggered. */
    val keepAliveThresholdSec: Int get() = 30

    // Device settings; only called for values that [settings] reports as supported (non-null).
    suspend fun setAutoOffMinutes(minutes: Int): Unit = throw UnsupportedOperationException("No auto-off setting")
    suspend fun setBrightness(value: Int): Unit = throw UnsupportedOperationException("No brightness setting")
    suspend fun setVibration(on: Boolean): Unit = throw UnsupportedOperationException("No vibration setting")
    suspend fun setFahrenheit(on: Boolean): Unit = throw UnsupportedOperationException("No unit setting")
    suspend fun setDisplayOnCooling(on: Boolean): Unit = throw UnsupportedOperationException("No display setting")
}
