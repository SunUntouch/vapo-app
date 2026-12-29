package sunny.app.sb.vapo.history

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.ble.BleLogEntry
import sunny.app.sb.vapo.ble.LogDirection
import sunny.app.sb.vapo.ble.format
import sunny.app.sb.vapo.ble.isVentyPoll
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.protocol.VolcanoProtocol

/**
 * Writes into this run log what the [active] device reports (target, heater, pump) and its connection changes,
 * each when it changes. Together with the workflow's own entries this shows whether a written
 * target arrived, and whether something else changed it. Runs until cancelled.
 *
 * The connection of a device is followed on after the device is no longer active: it only closes then (its switch-offs
 * come first), and its end still has to be seen.
 */
suspend fun RunLog.followDevice(active: Flow<Vaporizer?>): Unit = coroutineScope {
    active.collectLatest { device ->
        if (device == null)
            return@collectLatest
        // In the scope around collectLatest, see above
        launch { followConnection(device.connectionState, device.connectionCount) }
        var lastTarget: Double? = null
        var lastHeater: Boolean? = null
        var lastPump: Boolean? = null
        device.state.collect { s ->
            val target = s.targetTemp
            if (target != null && target != lastTarget)
                add(EventKind.DeviceTarget, target)
            lastTarget = target
            // Heater and pump: only changes (the first value is the state before the connection)
            if (lastHeater != null && s.heaterOn != lastHeater)
                add(EventKind.DeviceHeater, number = if (s.heaterOn) 1 else 0)
            lastHeater = s.heaterOn
            if (lastPump != null && s.pumpOn != lastPump)
                add(EventKind.DevicePump, number = if (s.pumpOn) 1 else 0)
            lastPump = s.pumpOn
        }
    }
}

/**
 * Takes over from the BLE log every write that goes over the air (from any source, so an unexpected writer shows up)
 * and BLE errors. Reads, notifications and the Venty's status polls stay in the BLE log only.
 */
fun RunLog.addBleEntry(entry: BleLogEntry) {
    when {
        entry.direction == LogDirection.Write && !entry.isVentyPoll -> {
            // The Volcano target in plain degrees, the rest as the debug view shows it
            val data = entry.data
            val decoded = if (entry.characteristic == VolcanoProtocol.TARGET_TEMP && data != null)
                VolcanoProtocol.decodeTemp(data)?.let { "  = $it °C" }.orEmpty()
            else ""
            // "12.345s  →  Target temp  d0 07 00 00": drop the time (the run log has its own) and the arrow
            val write = entry.format().substringAfter("  ").removePrefix("→").trim()
            add(EventKind.BleWrite, text = write + decoded)
        }
        entry.direction == LogDirection.Info && entry.text.startsWith("✗") ->
            add(EventKind.Error, text = entry.text.removePrefix("✗").trim())
    }
}
