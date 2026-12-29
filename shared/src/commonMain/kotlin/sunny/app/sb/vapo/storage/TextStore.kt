package sunny.app.sb.vapo.storage

import kotlinx.serialization.json.Json

/**
 * Minimal, platform-neutral file store for small text documents (JSON).
 * Android stores in the app-internal directory, desktop later in the user profile.
 * Deliberately simple: there are only a few small files (workflows, settings).
 */
interface TextStore {
    /**
     * Content of the file [name], null if it does not exist (yet). A file that exists but cannot be read must throw:
     * null means "new installation" and the defaults are written.
     */
    suspend fun read(name: String): String?

    /**
     * Writes [content] atomically: a temporary file first, forced to the disk, then renamed. Renamed before the content is on the
     * disk, the file could be empty after a power failure (inbox/vapo-app#142). A failed write leaves nothing behind.
     */
    suspend fun write(name: String, content: String)

    /** Like the other [write], for a text that may be large. The platforms never hold all of it in memory. */
    suspend fun write(name: String, text: JsonText<*>) = write(name, text.asString())

    /**
     * File [name] to read it piece by piece, null if it does not exist. The platforms never hold all of it in memory. One that
     * cannot be read is only noticed when reading.
     */
    suspend fun open(name: String): TextSource? = read(name)?.let(::TextInMemory)

    /** Deletes the file [name]; nothing happens if it does not exist, but failing to delete one throws. */
    suspend fun delete(name: String)

    /** The names of all files. */
    suspend fun list(): Collection<String>
}

/** Volatile store for tests and previews. */
class InMemoryTextStore(initial: Map<String, String> = emptyMap()) : TextStore {
    val files = initial.toMutableMap()
    override suspend fun read(name: String): String? = files[name]
    override suspend fun write(name: String, content: String) {
        files[name] = content
    }
    override suspend fun delete(name: String) {
        files.remove(name)
    }
    override suspend fun list(): Collection<String> = files.keys.toList()
}

/**
 * Shared JSON configuration. `ignoreUnknownKeys` and default values keep old files readable after
 * app updates when fields are added or removed. An unknown enum value or a wrong type is an error; files that may
 * come from a newer app are then read again with [TolerantJson].
 */
val VapoJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
    classDiscriminator = "type"
}
