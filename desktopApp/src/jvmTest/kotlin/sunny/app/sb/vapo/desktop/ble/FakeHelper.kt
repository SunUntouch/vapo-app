package sunny.app.sb.vapo.desktop.ble

import java.nio.channels.Channels
import java.nio.channels.Pipe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.long

/** How long a test waits for the app's next request. */
private const val WAIT_MS = 5_000L

/**
 * Plays the .NET helper's side of the protocol (desktopApp/ble-helper/PROTOCOL.md) over in-memory pipes.
 * [process] is the app's end; the test reads the app's requests with [nextRequest] and answers with
 * [reply], [fail] and [event].
 *
 * `java.nio.channels.Pipe` instead of `PipedInputStream`: the latter fails with "write end dead" as
 * soon as the thread that last wrote ends, which coroutines on a thread pool do all the time.
 */
class FakeHelper(
    /** Scope of the app side; long-running collectors of the code under test belong here. */
    val scope: CoroutineScope,
    events: MutableSharedFlow<JsonObject> = MutableSharedFlow(extraBufferCapacity = 256),
) {
    private val toApp = Pipe.open()
    private val fromApp = Pipe.open()
    private val writer = Channels.newOutputStream(toApp.sink()).bufferedWriter(Charsets.UTF_8)
    private val requests = Channel<JsonObject>(Channel.UNLIMITED)

    /** The app ended the process by force. */
    @Volatile
    var killed = false
        private set

    /** The app's side, wired to this fake. */
    val process = BleHelperProcess(
        toHelper = Channels.newOutputStream(fromApp.sink()),
        fromHelper = Channels.newInputStream(toApp.source()),
        helperLog = null,
        scope = scope,
        _events = events,
        onKill = {
            killed = true
            die()
        },
    )

    init {
        scope.launch(Dispatchers.IO) {
            Channels.newInputStream(fromApp.source()).bufferedReader(Charsets.UTF_8).forEachLine { line ->
                requests.trySend(Json.parseToJsonElement(line).jsonObject)
            }
        }
    }

    /** The app's next request; fails the test when none comes. */
    suspend fun nextRequest(): JsonObject = withTimeout(WAIT_MS) { requests.receive() }

    /** The next request, however long it takes. */
    suspend fun receive(): JsonObject = requests.receive()

    /** The next request, which must be [op]. */
    suspend fun expect(op: String): JsonObject {
        val request = nextRequest()
        check(request.op == op) { "expected $op, got $request" }
        return request
    }

    /** Answers [request] with `ok:true` plus [fields]. */
    suspend fun reply(request: JsonObject, fields: Map<String, Any?> = emptyMap()) = send(buildJsonObject {
        put("id", JsonPrimitive(request.id))
        put("ok", JsonPrimitive(true))
        fields.forEach { (key, value) -> put(key, value.toJson()) }
    })

    /** Answers [request] with `ok:false` and [error]. */
    suspend fun fail(request: JsonObject, error: String) = send(buildJsonObject {
        put("id", JsonPrimitive(request.id))
        put("ok", JsonPrimitive(false))
        put("error", JsonPrimitive(error))
    })

    /** Sends event [name] with [fields]. */
    suspend fun event(name: String, fields: Map<String, Any?>) = send(buildJsonObject {
        put("event", JsonPrimitive(name))
        fields.forEach { (key, value) -> put(key, value.toJson()) }
    })

    /** Closes the helper's stdout, as if the process had ended. */
    fun die() = writer.close()

    private suspend fun send(message: JsonObject) = withContext(Dispatchers.IO) {
        writer.write(message.toString())
        writer.newLine()
        writer.flush()
    }
}

val JsonObject.op: String? get() = (this["op"] as? JsonPrimitive)?.contentOrNull
val JsonObject.id: Long get() = (this["id"] as JsonPrimitive).long

/** A string field of a request, null when missing. */
fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun Any?.toJson() = when (this) {
    null -> kotlinx.serialization.json.JsonNull
    is String -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is List<*> -> kotlinx.serialization.json.JsonArray(map { JsonPrimitive(it as String) })
    else -> error("unsupported $this")
}
