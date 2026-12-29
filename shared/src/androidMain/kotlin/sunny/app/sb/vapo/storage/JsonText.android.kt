package sunny.app.sb.vapo.storage

import java.io.OutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.encodeToStream

/** So much of a text is put together before it goes to the disk: with the library's own small pieces a backup of 39 MB took 11 s instead of 1. */
private const val PIECE_BYTES = 64 * 1024

/** Writes the text into [stream] as UTF-8, in pieces of [PIECE_BYTES]; the stream stays open. The desktop has the same functions. */
@OptIn(ExperimentalSerializationApi::class)
fun <T> JsonText<T>.writeTo(stream: OutputStream) {
    val pieces = stream.buffered(PIECE_BYTES)
    json.encodeToStream(serializer, value, pieces)
    pieces.flush()
}

actual fun JsonText<*>.contentHash(): Int = HashStream().also { writeTo(it) }.hash

/** Keeps nothing of what is written but its hash. */
private class HashStream : OutputStream() {
    var hash = 0
        private set

    override fun write(b: Int) {
        hash = HASH_FACTOR * hash + b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        for (i in off until off + len)
            hash = HASH_FACTOR * hash + b[i]
    }

    private companion object {
        /** The usual factor of `String.hashCode`. */
        const val HASH_FACTOR = 31
    }
}
