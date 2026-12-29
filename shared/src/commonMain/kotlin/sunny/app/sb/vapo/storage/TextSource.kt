package sunny.app.sb.vapo.storage

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json

/**
 * Where a text is read from: an opened file, a file of the backup folder or a text in memory. A full backup with
 * the temperature curves of years has a hundred megabytes and more, and the phone gives an app about 256 MB.
 * Therefore a file is never loaded as one text: [decode] reads it piece by piece and only the result stays in memory
 * (inbox/vapo-app#140). Every call reads from the start again.
 *
 * The calls block, so use them off the UI thread. Errors of the file system reach the caller.
 */
interface TextSource {
    /** The first [chars] characters (fewer when the text is shorter). */
    fun start(chars: Int): String

    /**
     * Reads the whole text as JSON.
     *
     * @throws IllegalArgumentException (or its subclass `SerializationException`) when the text is not what [serializer] expects
     * @throws TooLargeException when there is not enough memory for the result
     */
    fun <T> decode(json: Json, serializer: DeserializationStrategy<T>): T
}

/** A file does not fit into the memory of this device. */
class TooLargeException : Exception("not enough memory for this file")

/**
 * The result of [block], which makes or loads one large text. Not enough memory for it is a failure like a full disk and
 * must not end the app: the OutOfMemoryError (the only [Error] to expect here) becomes a [TooLargeException].
 */
inline fun <T> withLargeText(block: () -> T): T = try {
    block()
} catch (_: Error) {
    throw TooLargeException()
}

/** A text that is in memory already (clipboard, QR code, tests). */
class TextInMemory(private val text: String) : TextSource {
    override fun start(chars: Int): String = text.take(chars)

    override fun <T> decode(json: Json, serializer: DeserializationStrategy<T>): T = json.decodeFromString(serializer, text)
}

/** Like [TextSource.decode], but null when the text is not what [serializer] expects. */
@Suppress("SwallowedException") // the caller finds out why, see readOwn
fun <T : Any> TextSource.decodeOrNull(json: Json, serializer: DeserializationStrategy<T>): T? = try {
    decode(json, serializer)
} catch (e: IllegalArgumentException) {
    null
}
