package sunny.app.sb.vapo.desktop.ble

import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.BleNotification
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.util.runCatchingCancellable

/**
 * Bluetooth LE on Windows through the .NET helper ([BleHelper], inbox/vapo-app#114).
 *
 * The helper does the WinRT work; this class only translates the protocol
 * (desktopApp/ble-helper/PROTOCOL.md) into the app's [BlePlatform] interfaces. Reconnecting stays the
 * controller's job, as on Android. While no helper runs, Bluetooth counts as switched off: the controller then
 * waits and connects again as soon as a new helper reports the adapter.
 */
class WindowsBlePlatform(
    private val helper: BleHelper,
    private val scope: CoroutineScope,
) : BlePlatform {

    private val _bluetoothOn = MutableStateFlow(true)
    override val bluetoothOn: StateFlow<Boolean> = _bluetoothOn.asStateFlow()

    /** How many scan flows are collected right now: the helper scans while at least one is. */
    private var scanUsers = 0
    private val scanLock = Mutex()

    /** Devices seen in a scan by the running helper since Bluetooth was switched on, see [knows]. */
    private val seen: MutableSet<String> = ConcurrentHashMap.newKeySet()

    init {
        // Undispatched: subscribed before anything can happen, the flow keeps no old events
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            helper.events.collect { event ->
                when (event.text("event")) {
                    "adv" -> event.text("address")?.let { seen += it }
                    "adapter" -> {
                        _bluetoothOn.value = event["on"].bool()
                        if (!_bluetoothOn.value)
                            seen.clear()
                    }
                    HELPER_ENDED -> {
                        _bluetoothOn.value = false
                        seen.clear()
                    }
                    HELPER_STARTED -> scope.launch { onNewHelper() }
                }
            }
        }
        scope.launch { askAdapter() }
    }

    private suspend fun askAdapter() {
        _bluetoothOn.value = try {
            helper.request("adapter")["on"].bool()
        } catch (_: BleException) {
            false
        }
    }

    /** A new helper process knows nothing of a scan that is going on. */
    private suspend fun onNewHelper() {
        askAdapter()
        scanLock.withLock {
            if (scanUsers > 0)
                runCatchingCancellable { helper.request("scanStart") }
        }
    }

    override val scanner: BleScanner = object : BleScanner {
        override fun scan(): Flow<BleAdvertisement> = flow {
            scanLock.withLock { if (++scanUsers == 1) helper.request("scanStart") }
            try {
                helper.events
                    .filter { it.text("event") == "adv" }
                    .mapNotNull { event ->
                        val address = event.text("address") ?: return@mapNotNull null
                        BleAdvertisement(address, event.text("name"), (event["rssi"] as? JsonPrimitive)?.intOrNull ?: 0)
                    }
                    .collect { emit(it) }
            } finally {
                // Also on cancellation: stop the radio's scan once nobody needs it any more
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    scanLock.withLock {
                        if (--scanUsers == 0)
                            runCatching { helper.request("scanStop") }
                    }
                }
            }
        }
    }

    /**
     * Windows refuses a device it has not seen lately ("device not found"): the Venty connected only at the third
     * attempt after the app started, 10 s later (inbox/vapo-app#165). Hence a short scan before the first one.
     */
    override fun knows(address: String): Boolean = address in seen

    override fun connectionTo(address: String): BleConnection = WindowsBleConnection(address, helper, scope)
}

/** Longest wait for the reply to "disconnect"; the helper gives itself about 5 s for it. */
private const val DISCONNECT_REPLY_MS = 10_000L

/** One device link through the helper; all requests name [address]. */
internal class WindowsBleConnection(
    private val address: String,
    private val helper: BleHelper,
    scope: CoroutineScope,
) : BleConnection {

    private val _state = MutableStateFlow(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _notifications = MutableSharedFlow<BleNotification>(extraBufferCapacity = 64)
    override val notifications: Flow<BleNotification> = _notifications.asSharedFlow()

    /** Characteristic UUIDs of the last successful connect. */
    @Volatile
    private var characteristics: Set<String> = emptySet()

    /** How often the link went away, to notice a loss that is handled before [connect] returns. */
    @Volatile
    private var losses = 0

    init {
        // Undispatched: subscribed before the first request, the flow keeps no old events
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            helper.events.collect { event ->
                when {
                    event.text("event") == HELPER_ENDED -> onLost()
                    event.text("address") != address -> Unit
                    event.text("event") == "notification" -> {
                        val uuid = event.text("uuid") ?: return@collect
                        _notifications.emit(BleNotification(uuid, decode(event.text("value"))))
                    }
                    // The link went away by itself (device off, out of reach): the controller reconnects
                    event.text("event") == "connection" ->
                        if (event.text("state") == "Disconnected")
                            onLost()
                }
            }
        }
    }

    private fun onLost() {
        losses++
        _state.value = ConnectionState.Disconnected
    }

    override suspend fun connect() {
        _state.value = ConnectionState.Connecting
        val lossesBefore = losses
        var connected = false
        try {
            val reply = helper.request("connect", mapOf("address" to JsonPrimitive(address)))
            // The reply and the event come on different ways: lost right after connecting, the event can be here first
            if (losses != lossesBefore)
                throw BleException("connection lost right after connecting")
            characteristics = reply["characteristics"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.lowercase() }
                ?.toSet()
                .orEmpty()
            connected = true
        } finally {
            _state.value = if (connected) ConnectionState.Connected else ConnectionState.Disconnected
        }
    }

    /**
     * Closes the link. If the helper does not confirm it, nobody knows whether the device is still connected, and
     * after "disconnected" in the app the user could not end that link any more (inbox/vapo-app#114). So the
     * helper process is ended then: Windows closes the links of a process that is gone.
     */
    override suspend fun disconnect() {
        _state.value = ConnectionState.Disconnecting
        try {
            helper.request("disconnect", mapOf("address" to JsonPrimitive(address)), DISCONNECT_REPLY_MS)
        } catch (e: BleException) {
            // An IOException: the helper has ended already, and the link with it
            if (e.cause !is IOException)
                helper.kill("disconnecting $address failed: ${e.message}")
        } finally {
            _state.value = ConnectionState.Disconnected
        }
    }

    override fun hasCharacteristic(uuid: String): Boolean = uuid.lowercase() in characteristics

    override suspend fun read(uuid: String): ByteArray =
        decode(helper.request("read", fields(uuid)).text("value"))

    override suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) {
        helper.request(
            "write",
            fields(uuid) + mapOf(
                "value" to JsonPrimitive(Base64.getEncoder().encodeToString(data)),
                "withResponse" to JsonPrimitive(withResponse),
            ),
        )
    }

    override suspend fun enableNotifications(uuid: String) {
        helper.request("notify", fields(uuid))
    }

    private fun fields(uuid: String): Map<String, JsonElement> =
        mapOf("address" to JsonPrimitive(address), "uuid" to JsonPrimitive(uuid.lowercase()))

    private fun decode(base64: String?): ByteArray =
        if (base64.isNullOrEmpty()) ByteArray(0) else Base64.getDecoder().decode(base64)
}

/** A string field of an event or reply, null when missing or JSON null. */
private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** A boolean field, false when missing. */
private fun JsonElement?.bool(): Boolean = (this as? JsonPrimitive)?.booleanOrNull == true
