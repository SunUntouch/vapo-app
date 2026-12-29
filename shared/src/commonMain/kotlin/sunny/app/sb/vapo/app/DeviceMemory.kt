package sunny.app.sb.vapo.app

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.util.currentTimeMillis

/**
 * Remembers in [settings] every real device that is connected (moved to the front = most recently used), when it
 * was last connected (set when a connection begins and again when it ends) and the last battery level it reported.
 * Demo devices are not remembered.
 *
 * Belongs to the app, not to its page (inbox/vapo-app#145): connections begin and end while no page is there, too,
 * by the quick tile, a widget or behind the "Bluetooth is off" page. Runs until it is cancelled.
 */
suspend fun VapoController.rememberDevices(settings: SettingsRepository, clock: () -> Long = ::currentTimeMillis) {
    activeDevice.collectLatest { device ->
        if (device != null && !DemoBlePlatform.isDemo(device.address))
            settings.remember(device, clock)
    }
}

/** Follows one [device] until another one is chosen; everything stored comes from its own flows (#17). */
private suspend fun SettingsRepository.remember(device: Vaporizer, clock: () -> Long) {
    fun change(block: (KnownDevice) -> KnownDevice) =
        update { st -> st.copy(knownDevices = st.knownDevices.map { if (it.address == device.address) block(it) else it }) }

    fun begin() = update { st ->
        // Keep the own name the user gave it
        val old = st.knownDevices.firstOrNull { it.address == device.address }
        val known = (old?.copy(name = device.name, model = device.model) ?: KnownDevice(device.address, device.name, device.model))
            .copy(lastConnectedAt = clock())
        st.copy(knownDevices = listOf(known) + st.knownDevices.filterNot { it.address == known.address })
    }

    var connected = false
    fun follow(now: Boolean) {
        if (now && !connected)
            begin()
        else if (!now && connected)
            change { it.copy(lastConnectedAt = clock()) }
        connected = now
    }
    try {
        combine(device.connectionState, device.state) { connection, state ->
            (connection == ConnectionState.Connected) to state.batteryPercent.takeIf { device.model.hasBattery }
        }.distinctUntilChanged().collect { (now, battery) ->
            follow(now)
            if (now && battery != null)
                change { it.copy(lastBatteryPercent = battery) }
        }
    } finally {
        // Another device was chosen, or the user disconnected this one
        follow(false)
    }
}
