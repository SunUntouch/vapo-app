package sunny.app.sb.vapo.ble

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Platform-neutral BLE abstraction. Android and (later) Windows each provide an implementation;
 * the entire device and protocol logic only works against these interfaces.
 *
 * Characteristics are addressed by their UUID only (lowercase, 128 bit) – on the
 * Storz & Bickel devices they are unique across all services.
 */
interface BlePlatform {
    val scanner: BleScanner
    fun connectionTo(address: String): BleConnection

    /**
     * Whether the Bluetooth adapter is switched on. While it is off, connection attempts are
     * pointless, so the controller waits for it instead (issue #10). Platforms that do not know an
     * adapter state (tests, PC simulation) report "always on".
     */
    val bluetoothOn: StateFlow<Boolean> get() = AlwaysOn

    /**
     * Whether the connection to [address] goes through the Bluetooth adapter. False for simulated
     * devices, which keep working while Bluetooth is off.
     */
    fun usesAdapter(address: String): Boolean = true

    /**
     * Whether the platform can reach [address] without looking for it first. On Android a device
     * that was not seen in a scan since Bluetooth was switched on is reached by its bare address,
     * which the stack takes for a public one; the S&B devices use random static addresses, so such
     * an attempt can run into the timeout (the Venty did twice on 2026-12-06). The controller then
     * looks for the device in a short scan before the attempt. Platforms without that problem say true.
     */
    fun knows(address: String): Boolean = true
}

/** Adapter state of platforms without a real adapter. */
private val AlwaysOn: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()

interface BleScanner {
    /** Emits advertisements as long as the flow is collected. */
    fun scan(): Flow<BleAdvertisement>
}

data class BleAdvertisement(
    val address: String,
    val name: String?,
    val rssi: Int,
)

enum class ConnectionState { Disconnected, Connecting, Connected, Disconnecting }

class BleNotification(val characteristic: String, val value: ByteArray)

interface BleConnection {
    val state: StateFlow<ConnectionState>

    /**
     * All incoming notifications/indications of this connection. A "hot" flow: values arriving
     * while nobody collects are lost. Therefore start collecting before enabling
     * notifications.
     */
    val notifications: Flow<BleNotification>

    /** Connects and performs the service discovery. */
    suspend fun connect()

    suspend fun disconnect()

    fun hasCharacteristic(uuid: String): Boolean

    suspend fun read(uuid: String): ByteArray

    suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean = true)

    suspend fun enableNotifications(uuid: String)
}

open class BleException(message: String, cause: Throwable? = null) : Exception(message, cause)
