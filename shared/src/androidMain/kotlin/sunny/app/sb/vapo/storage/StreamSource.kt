package sunny.app.sb.vapo.storage

import java.io.InputStream
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream

/**
 * A file or document read from its stream, see [TextSource]. The desktop has the same class.
 *
 * The memory is checked before reading, not only by the OutOfMemoryError: while the memory is full, any other thread
 * can fail as well, also the one that talks to a heating device.
 *
 * @param size asks for the size in bytes, null = not known
 * @param freeMemory how much more memory the app may use
 * @param open opens the text from its start
 */
class StreamSource(
    private val size: () -> Long?,
    private val freeMemory: () -> Long = ::freeHeap,
    private val open: () -> InputStream,
) : TextSource {
    override fun start(chars: Int): String = open().use { stream ->
        val reader = stream.reader()
        buildString {
            while (length < chars) {
                val c = reader.read()
                if (c < 0)
                    break
                append(c.toChar())
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    override fun <T> decode(json: Json, serializer: DeserializationStrategy<T>): T {
        if (!fits(size()))
            throw TooLargeException()
        return try {
            open().use { json.decodeFromStream(serializer, it) }
        } catch (_: OutOfMemoryError) {
            throw TooLargeException()
        }
    }

    @Suppress("ExplicitGarbageCollectionCall") // only then the number is right, and it is needed for very large files only
    private fun fits(bytes: Long?): Boolean {
        val needed = (bytes ?: 0) * MEMORY_PER_BYTE
        if (needed <= freeMemory())
            return true
        // What nobody uses any more counts as used until it is collected
        // (System.gc() may do nothing on Android)
        Runtime.getRuntime().gc()
        return needed <= freeMemory()
    }

    private companion object {
        /** Memory needed for the read data per byte of the file, with reserve: measured 1.2, see docs/architecture.md. */
        const val MEMORY_PER_BYTE = 2
    }
}

/** What is left of the memory the system gives this app. */
private fun freeHeap(): Long = Runtime.getRuntime().run { maxMemory() - (totalMemory() - freeMemory()) }
