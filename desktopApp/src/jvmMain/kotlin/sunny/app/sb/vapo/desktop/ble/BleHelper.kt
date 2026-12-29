package sunny.app.sb.vapo.desktop.ble

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Longest wait for any reply; the helper's own connect timeout (15 s) stays below it. */
internal const val REPLY_TIMEOUT_MS = 30_000L

/**
 * What [WindowsBlePlatform] needs from the .NET BLE helper: [BleHelperProcess] is one running helper,
 * [BleHelperSupervisor] the one the app uses, which starts a new process when the old one ended.
 */
interface BleHelper {
    /**
     * Everything the helper sends on its own (`adv`, `notification`, `connection`, `adapter`), in order, plus the
     * two events of this side: [HELPER_ENDED] and [HELPER_STARTED].
     */
    val events: SharedFlow<JsonObject>

    /**
     * Sends request [op] with [fields] and returns the reply object.
     *
     * @param timeoutMs longest wait for the reply
     * @throws sunny.app.sb.vapo.ble.BleException when the helper answers `ok:false`, does not answer in time or is gone.
     */
    suspend fun request(
        op: String,
        fields: Map<String, JsonElement> = emptyMap(),
        timeoutMs: Long = REPLY_TIMEOUT_MS,
    ): JsonObject

    /**
     * Ends the running process at once because of [reason]; the supervisor then starts a new one. The last resort
     * when the helper does not do what it is told: Windows closes the connections of a process that is gone.
     */
    fun kill(reason: String)
}

/** The helper process ended: its connections are gone and nothing it was asked for will be answered. */
internal const val HELPER_ENDED = "helperEnded"

/** A new helper process runs in place of the one that ended. It knows nothing of the old one's connections and scan. */
internal const val HELPER_STARTED = "helperStarted"

/** An event of this side in the form of the helper's own events, so both stay in one order. */
internal fun localEvent(name: String): JsonObject = buildJsonObject { put("event", JsonPrimitive(name)) }
