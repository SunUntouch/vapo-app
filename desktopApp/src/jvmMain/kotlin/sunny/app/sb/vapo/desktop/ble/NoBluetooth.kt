package sunny.app.sb.vapo.desktop.ble

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.BleNotification
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.ble.ConnectionState

/**
 * [BlePlatform] of a computer without the BLE helper (Linux, or the helper is missing): Bluetooth counts as
 * switched off. A scan finds nothing, and a remembered device can be opened but never connects; its connection
 * was an exception in the click handler before (inbox/vapo-app#137, C7).
 */
object NoBluetooth : BlePlatform {
    override val bluetoothOn: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    override val scanner = object : BleScanner {
        override fun scan(): Flow<BleAdvertisement> = flow { awaitCancellation() }
    }

    override fun connectionTo(address: String): BleConnection = Unreachable()

    private class Unreachable : BleConnection {
        override val state: StateFlow<ConnectionState> = MutableStateFlow(ConnectionState.Disconnected).asStateFlow()
        override val notifications: Flow<BleNotification> = emptyFlow()

        override suspend fun connect() = fail()
        override suspend fun disconnect() = Unit
        override fun hasCharacteristic(uuid: String) = false
        override suspend fun read(uuid: String): ByteArray = fail()
        override suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) = fail()
        override suspend fun enableNotifications(uuid: String) = fail()

        private fun fail(): Nothing = throw BleException("no Bluetooth helper on this computer")
    }
}
