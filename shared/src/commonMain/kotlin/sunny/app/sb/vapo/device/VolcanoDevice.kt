package sunny.app.sb.vapo.device

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.protocol.VolcanoProtocol as P
import sunny.app.sb.vapo.protocol.ascii
import sunny.app.sb.vapo.util.runCatchingCancellable

/** How far below the target the Volcano still counts as having reached it, in °C. */
private const val REACHED_BELOW = 1.0

/** How far above the target a **new** target counts as reached (cooling down towards it), in °C. */
private const val REACHED_ABOVE = 2.0

/**
 * Volcano Hybrid.
 *
 * Sequence after connecting:
 * 1. Read the current values once, so the UI shows something right away.
 * 2. Enable notifications for temperatures and status registers. From then on the Volcano reports
 *    every change by itself, no polling needed.
 * 3. Read device info (serial number, firmware, operating time).
 *
 * Optional characteristics are read fault-tolerantly, so older firmware versions that lack single
 * values do not make the connection fail.
 *
 * @param maxTargetC optional safety limit in °C (inbox/vapo-app#11), read on every use; null = none.
 *   It lowers the top of [tempRange], and every target is clamped to it.
 */
class VolcanoDevice(
    address: String,
    name: String,
    connection: BleConnection,
    scope: CoroutineScope,
    private val maxTargetC: () -> Double? = { null },
) : BleVaporizer(address, name, connection, scope) {

    override val model = DeviceModel.VolcanoHybrid
    override val capabilities = DeviceModel.VolcanoHybrid.capabilities
    override val tempRange: ClosedFloatingPointRange<Double>
        get() = P.MIN_TEMP..(maxTargetC()?.coerceIn(P.MIN_TEMP, P.MAX_TEMP) ?: P.MAX_TEMP)

    /** Reports of heater and pump so far: tells [refreshSwitches] whether one came in while it was reading. */
    private val switchReports = MutableStateFlow(0)

    override suspend fun onConnected(session: CoroutineScope) {
        // State first, so the UI shows something quickly
        readOptional(P.CURRENT_TEMP)?.let { onNotification(P.CURRENT_TEMP, it) }
        readOptional(P.TARGET_TEMP)?.let { onNotification(P.TARGET_TEMP, it) }
        readOptional(P.REGISTER1)?.let { onNotification(P.REGISTER1, it) }
        readOptional(P.REGISTER2)?.let { onNotification(P.REGISTER2, it) }
        readOptional(P.AUTO_OFF_REMAINING)?.let { onNotification(P.AUTO_OFF_REMAINING, it) }
        // Settings: register 3 has no notifications, auto-off time and brightness are read once
        readOptional(P.REGISTER3)?.let { onNotification(P.REGISTER3, it) }
        readOptional(P.AUTO_OFF_TIME)?.let { onNotification(P.AUTO_OFF_TIME, it) }
        readOptional(P.BRIGHTNESS)?.let { onNotification(P.BRIGHTNESS, it) }

        // Mandatory notifications: without them there is no live display → propagate errors
        connection.enableNotifications(P.REGISTER1)
        connection.enableNotifications(P.CURRENT_TEMP)
        connection.enableNotifications(P.TARGET_TEMP)
        runCatchingCancellable { connection.enableNotifications(P.REGISTER2) }
        runCatchingCancellable { connection.enableNotifications(P.AUTO_OFF_REMAINING) }
        // Protocol research only: ends up in the debug log, not evaluated (yet)
        if (connection.hasCharacteristic(P.UNKNOWN_TEMP2)) runCatchingCancellable { connection.enableNotifications(P.UNKNOWN_TEMP2) }

        val details = buildList {
            readOptional(P.FIRMWARE_BLE)?.ascii()?.let { add(InfoKey.BleFirmware to InfoValue.Text(it)) }
            val h = readOptional(P.HEATING_HOURS)?.let(P::decodeNumber)
            val m = readOptional(P.HEATING_MINUTES)?.let(P::decodeNumber)
            if (h != null) add(InfoKey.OperatingTime to InfoValue.Minutes(h * 60 + (m ?: 0)))
        }
        mutableInfo.value = DeviceInfo(
            serial = readOptional(P.SERIAL)?.ascii(),
            firmware = readOptional(P.FIRMWARE)?.ascii(),
            details = details,
        )
    }

    override fun onNotification(characteristic: String, value: ByteArray) {
        when (characteristic) {
            P.CURRENT_TEMP -> P.decodeTemp(value)?.let { t -> updateState { it.copy(currentTemp = t).withReached(previous = it) } }
            P.TARGET_TEMP -> P.decodeTemp(value)?.let { t -> updateState { it.copy(targetTemp = t).withReached(previous = it) } }
            P.REGISTER1 -> {
                // Counted before the state changes, see [refreshSwitches]
                switchReports.update { it + 1 }
                updateState { it.withSwitches(value) }
            }
            P.REGISTER2 -> {
                val r = P.decodeRegister(value)
                val fahrenheit = r and P.Reg2.FAHRENHEIT != 0
                updateState { it.copy(fahrenheit = fahrenheit) }
                mutableSettings.update {
                    it.copy(fahrenheit = fahrenheit, displayOnCooling = r and P.Reg2.DISPLAY_OFF_COOLING == 0)
                }
            }
            P.REGISTER3 -> {
                val r = P.decodeRegister(value)
                mutableSettings.update { it.copy(vibration = r and P.Reg3.VIBRATION_OFF == 0) }
            }
            P.AUTO_OFF_TIME -> P.decodeU16(value)?.let { s -> mutableSettings.update { it.copy(autoOffMinutes = s / 60) } }
            P.BRIGHTNESS -> P.decodeU16(value)?.let { b -> mutableSettings.update { it.copy(brightness = b, brightnessRange = 0..100) } }
            P.AUTO_OFF_REMAINING -> P.decodeU16(value)?.let { s -> updateState { it.copy(autoOffRemainingSec = s) } }
        }
    }

    /** This state with the heater and the pump as [register1] shows them. */
    private fun VaporizerState.withSwitches(register1: ByteArray): VaporizerState {
        val r = P.decodeRegister(register1)
        return copy(
            heatMode = if (r and P.Reg1.HEATER != 0) HeatMode.Normal else HeatMode.Off,
            pumpOn = r and P.Reg1.PUMP != 0,
        ).withReached(previous = this)
    }

    /**
     * The Volcano does not report "temperature reached" itself (register 1 bit 0x0400 is only an
     * unverified candidate), so it is derived here while the heater is on:
     *
     * - A target is **reached** once the current temperature is close to it: at most
     *   [REACHED_BELOW] under and at most [REACHED_ABOVE] over it. A device that is still hot after
     *   the target was lowered is therefore not ready until it has cooled down.
     * - Once reached, it **stays** reached for this target as long as the temperature does not drop
     *   below the lower limit, so an overshoot after heating up does not flicker the display.
     *
     * A new target or switching the heater off starts over.
     *
     * [previous] is the state before this update; it carries whether the target was already reached.
     */
    private fun VaporizerState.withReached(previous: VaporizerState): VaporizerState {
        val current = currentTemp
        val target = targetTemp
        if (!heaterOn || current == null || target == null)
            return copy(setpointReached = false)

        val alreadyReached = previous.setpointReached && previous.targetTemp == target
        val closeFromAbove = current <= target + REACHED_ABOVE
        return copy(setpointReached = current >= target - REACHED_BELOW && (alreadyReached || closeFromAbove))
    }

    /** Reads a characteristic if present; errors yield null instead of an exception. */
    private suspend fun readOptional(uuid: String): ByteArray? =
        if (connection.hasCharacteristic(uuid)) runCatchingCancellable { connection.read(uuid) }.getOrNull() else null

    // Writes with response: the Volcano characteristics do not offer "write without response".
    //
    // Verified on the real device (docs/protocol.md):
    // - The target temperature is NOT notified back after the client wrote it, so it is read back
    //   (the UI only shows what the device reports; without this a tap looked like "nothing happened").
    // - Register 1 (heater/pump) IS notified a moment after the trigger write. Reading it back is
    //   harmful: the read often returns the old value and arrives after the correct notification,
    //   which made the state flicker (and split recorded pump steps). So no read-back there.

    override suspend fun setTargetTemp(celsius: Double) {
        connection.write(P.TARGET_TEMP, P.encodeTemp(celsius.coerceIn(tempRange)))
        readOptional(P.TARGET_TEMP)?.let { onNotification(P.TARGET_TEMP, it) }
    }

    /**
     * The read-back in [setTargetTemp] puts the device's answer into the state right away, so a target
     * the device ignored shows at once. Run logs 21.11.-02.12.2026: about 7 % of the target changes inside
     * a balloon came back with the old value and only the second write took; waiting 2.5 s for a
     * notification that this device never sends only delayed that second write.
     */
    override val targetConfirmMs: Long get() = TARGET_CONFIRM_MS

    override suspend fun refreshTargetTemp(): Boolean {
        val value = readOptional(P.TARGET_TEMP) ?: return false
        onNotification(P.TARGET_TEMP, value)
        return true
    }

    override suspend fun setHeater(on: Boolean) {
        connection.write(if (on) P.HEATER_ON else P.HEATER_OFF, P.TRIGGER)
    }

    /**
     * Not right after a write: the read can then still return the old value (see above).
     *
     * A report that comes in during the read is newer than the answer and wins. Otherwise "off, then on again"
     * ended with "off" in the state while the pump ran, and it stayed that way: the Volcano reports only
     * changes, so the button sent "on" again and again (inbox/vapo-app#163).
     */
    override suspend fun refreshSwitches(): Boolean {
        val seen = switchReports.value
        val value = readOptional(P.REGISTER1) ?: return false
        updateState { if (switchReports.value == seen) it.withSwitches(value) else it }
        return true
    }

    override suspend fun setPump(on: Boolean) {
        connection.write(if (on) P.PUMP_ON else P.PUMP_OFF, P.TRIGGER)
    }

    // Settings. Not notified back (or, register 2, only with a delay), so each one is read back.
    // Register reads wait a moment: an immediate read can still return the old value.

    override suspend fun setAutoOffMinutes(minutes: Int) {
        connection.write(P.AUTO_OFF_TIME, P.encodeU16(minutes.coerceIn(P.AUTO_OFF_MINUTES) * 60))
        readBack(P.AUTO_OFF_TIME)
    }

    override suspend fun setBrightness(value: Int) {
        connection.write(P.BRIGHTNESS, P.encodeU16(value.coerceIn(0, 100)))
        readBack(P.BRIGHTNESS)
    }

    override suspend fun setFahrenheit(on: Boolean) {
        connection.write(P.REGISTER2, P.registerWrite(P.Reg2.FAHRENHEIT, set = on))
        readBack(P.REGISTER2, settle = true)
    }

    override suspend fun setDisplayOnCooling(on: Boolean) {
        // inverted bit: set = display off
        connection.write(P.REGISTER2, P.registerWrite(P.Reg2.DISPLAY_OFF_COOLING, set = !on))
        readBack(P.REGISTER2, settle = true)
    }

    override suspend fun setVibration(on: Boolean) {
        // inverted bit: set = vibration off
        connection.write(P.REGISTER3, P.registerWrite(P.Reg3.VIBRATION_OFF, set = !on))
        readBack(P.REGISTER3, settle = true)
    }

    /**
     * EXPERIMENTAL keep-alive: writes the configured auto-off time again, hoping the device restarts
     * its countdown (checked in the BLE log via 1011000c).
     */
    override suspend fun extendAutoOff(): Boolean {
        val minutes = settings.value.autoOffMinutes ?: return false
        connection.write(P.AUTO_OFF_TIME, P.encodeU16(minutes * 60))
        return true
    }

    override val keepAliveThresholdSec: Int get() = 120

    private suspend fun readBack(uuid: String, settle: Boolean = false) {
        if (settle) delay(REGISTER_SETTLE_MS)
        readOptional(uuid)?.let { onNotification(uuid, it) }
    }

    private companion object {
        const val REGISTER_SETTLE_MS = 500L

        /** The state already holds the read-back when [setTargetTemp] returns; a little slack for the flow. */
        const val TARGET_CONFIRM_MS = 300L
    }
}
