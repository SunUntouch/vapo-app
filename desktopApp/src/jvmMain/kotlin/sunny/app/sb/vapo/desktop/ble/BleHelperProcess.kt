package sunny.app.sb.vapo.desktop.ble

import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import sunny.app.sb.vapo.ble.BleException

/**
 * The .NET BLE helper (`VapoBleHelper.exe`, desktopApp/ble-helper) as a child process, spoken to with
 * one JSON object per line over stdin/stdout (desktopApp/ble-helper/PROTOCOL.md, inbox/vapo-app#114).
 *
 * [request] sends a request and suspends until the reply with the same id arrives; [events] carries
 * everything the helper sends on its own (advertisements, notifications, link and adapter changes).
 * stderr of the helper is passed to [log].
 *
 * When the process ends, whatever the reason, every open and every later request fails at once and [HELPER_ENDED]
 * is the last event (inbox/vapo-app#137, B7: before, the app stayed "connected" to nothing).
 *
 * Construct it with [start] for the real helper; the plain constructor takes any streams, so tests
 * can play the helper's side over in-memory pipes.
 *
 * @param toHelper the helper's stdin.
 * @param fromHelper the helper's stdout (replies and events).
 * @param helperLog the helper's stderr, or null.
 * @param scope lives as long as the app; reading the helper's output runs in it.
 * @param log receives the helper's stderr lines and protocol problems.
 * @param _events where the events go; the supervisor passes its own flow, so none of a new process is missed.
 * @param onClose ends the helper after its stdin was closed (the real process: wait, then kill).
 * @param onKill ends the helper at once.
 */
class BleHelperProcess(
    toHelper: OutputStream,
    private val fromHelper: InputStream,
    helperLog: InputStream?,
    scope: CoroutineScope,
    private val log: (String) -> Unit = {},
    private val _events: MutableSharedFlow<JsonObject> = MutableSharedFlow(extraBufferCapacity = EVENT_BUFFER),
    private val onClose: () -> Unit = {},
    private val onKill: () -> Unit = {},
) : BleHelper {
    private val stdin: BufferedWriter = toHelper.bufferedWriter(Charsets.UTF_8)
    private val writeLock = Mutex()
    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()

    override val events: SharedFlow<JsonObject> = _events.asSharedFlow()

    private val end = CompletableDeferred<Unit>()

    init {
        scope.launch(Dispatchers.IO) { readReplies() }
        if (helperLog != null) {
            scope.launch(Dispatchers.IO) {
                helperLog.bufferedReader(Charsets.UTF_8).forEachLine { log("helper: $it") }
            }
        }
    }

    override suspend fun request(op: String, fields: Map<String, JsonElement>, timeoutMs: Long): JsonObject {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<JsonObject>()
        pending[id] = reply
        val line = buildJsonObject {
            put("id", id)
            put("op", op)
            fields.forEach { (key, value) -> put(key, value) }
        }.toString()
        try {
            // After the entry in [pending]: either this sees the end, or the end sees the entry
            if (end.isCompleted)
                throw IOException("helper ended")
            writeLock.withLock {
                withContext(Dispatchers.IO) {
                    stdin.write(line)
                    stdin.newLine()
                    stdin.flush()
                }
            }
            val answer = withTimeoutOrNull(timeoutMs) { reply.await() } ?: throw BleException("BLE helper: no reply to $op")
            if (answer["ok"]?.jsonPrimitive?.booleanOrNull != true)
                throw BleException(answer["error"]?.jsonPrimitive?.contentOrNull ?: "$op failed")
            return answer
        } catch (e: IOException) {
            throw BleException("BLE helper is gone", e)
        } finally {
            pending.remove(id)
        }
    }

    /** Whether the process has not ended yet. */
    val isRunning: Boolean get() = !end.isCompleted

    /** Suspends until the process has ended (its stdout is closed). */
    suspend fun awaitEnd() = end.await()

    /** Reads stdout until it is closed, i.e. until the process ended, then fails what still waits for it. */
    private suspend fun readReplies() {
        try {
            fromHelper.bufferedReader(Charsets.UTF_8).useLines { lines -> lines.forEach { handle(it) } }
        } catch (e: IOException) {
            log("reading from the helper failed: ${e.message}")
        }
        log("helper ended")
        end.complete(Unit)
        pending.values.forEach { it.completeExceptionally(IOException("helper ended")) }
        _events.emit(localEvent(HELPER_ENDED))
    }

    /** One line of the helper: a reply completes its request, everything else is an event. */
    private suspend fun handle(line: String) {
        val message = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull()
        if (message == null) {
            log("helper sent no JSON: $line")
            return
        }
        val id = (message["id"] as? JsonPrimitive)?.longOrNull
        if (id != null)
            pending[id]?.complete(message)
        else
            _events.emit(message)
    }

    /** Asks the helper to disconnect everything and end (closing its stdin), then [onClose]. Blocks until it ended. */
    fun close() {
        runCatching { stdin.close() }
        onClose()
    }

    override fun kill(reason: String) {
        log("ending the helper: $reason")
        onKill()
    }

    companion object {
        /** How long the helper may take to disconnect everything after its stdin closed. */
        private const val EXIT_WAIT_SECONDS = 2L

        /** Events that may wait for a slow collector before reading from the helper pauses. */
        const val EVENT_BUFFER = 256

        /**
         * Starts [executable] as a child process and speaks to it; its events go to [events].
         *
         * @throws IOException when Windows cannot start it
         */
        fun start(
            executable: File,
            scope: CoroutineScope,
            events: MutableSharedFlow<JsonObject>,
            log: (String) -> Unit = {},
        ): BleHelperProcess {
            val process = ProcessBuilder(executable.absolutePath).start()
            return BleHelperProcess(
                process.outputStream, process.inputStream, process.errorStream, scope, log, events,
                onClose = {
                    if (!process.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS))
                        process.destroyForcibly()
                },
                onKill = { process.destroyForcibly() },
            )
        }
    }
}
