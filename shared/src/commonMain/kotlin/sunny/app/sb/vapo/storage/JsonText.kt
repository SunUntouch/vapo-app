package sunny.app.sb.vapo.storage

import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json

/**
 * A JSON text that is made only while it is written, piece by piece: the counterpart of [TextSource]. A full backup with the
 * temperature curves of years has tens of megabytes. As one text in memory it needed several times that, next to the data
 * itself, and a phone gives an app about 256 MB (inbox/vapo-app#151).
 *
 * The platforms write it into a stream with their function `writeTo`.
 */
class JsonText<T>(val json: Json, val serializer: SerializationStrategy<T>, val value: T) {
    /** The whole text in memory. For small texts and tests. */
    fun asString(): String = json.encodeToString(serializer, value)
}

/** A hash of the text, made without holding the text in memory: equal texts have the same one, on every start of the app. */
expect fun JsonText<*>.contentHash(): Int
