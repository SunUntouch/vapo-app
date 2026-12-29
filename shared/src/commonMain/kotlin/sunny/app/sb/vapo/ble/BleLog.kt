package sunny.app.sb.vapo.ble

import kotlin.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import sunny.app.sb.vapo.protocol.CharacteristicNames
import sunny.app.sb.vapo.protocol.VentyProtocol
import sunny.app.sb.vapo.protocol.toHex

/** Direction of a log entry. */
enum class LogDirection(val symbol: String) {
    /** App → device (write) */
    Write("→"),
    /** Device → app on request (read) */
    Read("←"),
    /** Device → app by itself (notification) */
    Notify("⇠"),
    /** Connection events, errors */
    Info("•"),
}

class BleLogEntry(
    /** Milliseconds since app start. */
    val timeMs: Long,
    val direction: LogDirection,
    val characteristic: String?,
    val data: ByteArray?,
    val text: String,
    /** Repetition: same data as the last entry of this characteristic/direction (e.g. polls). */
    val isRepeat: Boolean,
)

/**
 * Ring buffer with the entire BLE traffic (max. [capacity] entries) for the debug view.
 * Indispensable for answering protocol questions right on the phone, without a PC.
 */
class BleLog(private val capacity: Int = 1_000) {
    private val start = TimeSource.Monotonic.markNow()
    private val _entries = MutableStateFlow<List<BleLogEntry>>(emptyList())
    val entries: StateFlow<List<BleLogEntry>> = _entries.asStateFlow()

    /** Last data per (direction, characteristic), for detecting repetitions. */
    private val lastData = mutableMapOf<Pair<LogDirection, String?>, String>()

    /**
     * Optional mirror of every entry. A debug build of the Android app writes them into logcat, so the traffic
     * can also be followed from the PC via `adb logcat -s VapoBle`; the version users install has none.
     */
    var mirror: ((BleLogEntry) -> Unit)? = null

    /** Further observers of every entry (e.g. the run log, which keeps the writes with the session). */
    private val listeners = mutableListOf<(BleLogEntry) -> Unit>()

    fun addListener(listener: (BleLogEntry) -> Unit) {
        listeners += listener
    }

    /**
     * Never throws, whatever a mirror or listener does: writes are logged before they are sent, so a
     * failing logger would otherwise keep a "pump off" from the device (inbox/vapo-app#134).
     */
    fun add(direction: LogDirection, characteristic: String?, data: ByteArray?, text: String = "") {
        runCatching { record(direction, characteristic, data, text) }
    }

    private fun record(direction: LogDirection, characteristic: String?, data: ByteArray?, text: String) {
        val hex = data?.toHex()
        val key = direction to characteristic
        val repeat = hex != null && lastData[key] == hex
        if (hex != null) lastData[key] = hex
        val entry = BleLogEntry(start.elapsedNow().inWholeMilliseconds, direction, characteristic, data, text, repeat)
        _entries.update { (it + entry).takeLast(capacity) }
        // Each on its own, so one that fails does not silence the others
        runCatching { mirror?.invoke(entry) }
        listeners.forEach { listener -> runCatching { listener(entry) } }
    }

    fun info(text: String) = add(LogDirection.Info, null, null, text)

    fun clear() {
        _entries.value = emptyList()
        lastData.clear()
    }

    /** The whole log as text (for copying/sharing). */
    fun export(): String = entries.value.joinToString("\n") { it.format() }
}

/** A line like "  12.345s → Target temp  3a 07 00 00". */
fun BleLogEntry.format(): String {
    val t = "${timeMs / 1000}.${(timeMs % 1000).toString().padStart(3, '0')}s"
    val name = characteristic?.let { CharacteristicNames.label(it) }.orEmpty()
    return listOf(t, direction.symbol, name, data?.toHex().orEmpty(), text).filter { it.isNotBlank() }.joinToString("  ")
}

/** Is the entry a routine Venty STATUS poll (for the "hide polls" filter)? */
val BleLogEntry.isVentyPoll: Boolean
    get() = direction == LogDirection.Write && characteristic == VentyProtocol.CONTROL &&
        data != null && data.size >= 2 && data[0].toInt() == VentyProtocol.CMD_STATUS && data[1].toInt() == 0

/**
 * Decorator that writes every operation of a [BleConnection] into the [BleLog].
 * Errors are logged as well and rethrown unchanged.
 */
class LoggingBleConnection(
    private val delegate: BleConnection,
    private val log: BleLog,
    private val label: String,
) : BleConnection by delegate {

    override val notifications: Flow<BleNotification> =
        delegate.notifications.onEach { log.add(LogDirection.Notify, it.characteristic.lowercase(), it.value) }

    override suspend fun connect() {
        log.info("Connecting to $label …")
        logged("Connect") { delegate.connect() }
        log.info("Connected to $label")
    }

    override suspend fun disconnect() {
        log.info("Disconnecting $label")
        logged("Disconnect") { delegate.disconnect() }
        log.info("Disconnected $label")
    }

    override suspend fun read(uuid: String): ByteArray =
        logged("Read ${CharacteristicNames.label(uuid)}") { delegate.read(uuid) }
            .also { log.add(LogDirection.Read, uuid, it) }

    override suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) {
        log.add(LogDirection.Write, uuid, data)
        logged("Write ${CharacteristicNames.label(uuid)}") { delegate.write(uuid, data, withResponse) }
    }

    override suspend fun enableNotifications(uuid: String) {
        logged("Notify ${CharacteristicNames.label(uuid)}") { delegate.enableNotifications(uuid) }
        log.add(LogDirection.Info, uuid, null, "notify enabled")
    }

    private inline fun <T> logged(what: String, block: () -> T): T =
        try {
            block()
        } catch (e: Exception) {
            log.info("✗ $what: ${e.message}")
            throw e
        }
}
