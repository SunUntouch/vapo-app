package sunny.app.sb.vapo.storage

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.SyncFailedException
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * [TextStore] for the desktop (Windows and Linux), the data folder of the desktop app.
 *
 * Windows refuses to replace a file while any other handle holds it open (inbox/vapo-app#116: the
 * automatic backup read a session file while the recorder replaced it, `AccessDeniedException`;
 * delete sharing does not help either). Such reads are short (also those of a virus scanner or the
 * search indexer), so a refused replace is tried again a few times.
 */
class FileTextStore(private val dir: File) : TextStore {

    /** Only a file that does not exist gives null; one that cannot be opened throws (inbox/vapo-app#138). */
    override suspend fun read(name: String): String? = withContext(Dispatchers.IO) {
        val path = File(dir, name).toPath()
        try {
            // decodeToString replaces bytes that are no UTF-8, so a damaged file does not count as unreadable
            if (Files.isDirectory(path)) null else Files.readAllBytes(path).decodeToString()
        } catch (_: NoSuchFileException) {
            null
        }
    }

    override suspend fun open(name: String): TextSource? = withContext(Dispatchers.IO) {
        File(dir, name).takeIf { it.isFile }?.let { file -> StreamSource(size = { file.length() }) { file.inputStream() } }
    }

    override suspend fun write(name: String, content: String) = replace(name) { it.write(content.encodeToByteArray()) }

    override suspend fun write(name: String, text: JsonText<*>) = replace(name) { text.writeTo(it) }

    private suspend fun replace(name: String, fill: (OutputStream) -> Unit) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        writeByRename(File(dir, "$name.tmp"), File(dir, name), fill = fill)
        Unit
    }

    /** Also deletes what an interrupted [write] of the same file left behind. */
    override suspend fun delete(name: String) {
        withContext(Dispatchers.IO) {
            Files.deleteIfExists(File(dir, name).toPath())
            Files.deleteIfExists(File(dir, "$name.tmp").toPath())
        }
    }

    override suspend fun list(): Collection<String> = withContext(Dispatchers.IO) { dir.list().orEmpty().toList() }
}

/**
 * Writes [target] with [fill] by way of the file [temporary] beside it. The new content is complete and on the disk before it takes
 * the place of the old one, so whatever goes wrong before that leaves the old file as it was.
 *
 * @param mustReachDisk false = a folder that cannot force files to the disk (some network folders) is no failure
 * @return the size of the file in bytes
 */
suspend fun writeByRename(temporary: File, target: File, mustReachDisk: Boolean = true, fill: (OutputStream) -> Unit): Long {
    try {
        FileOutputStream(temporary).use { stream ->
            fill(stream)
            try {
                stream.fd.sync()
            } catch (e: SyncFailedException) {
                if (mustReachDisk)
                    throw e
            }
        }
        val size = temporary.length()
        replacePatiently(temporary.toPath(), target.toPath())
        return size
    } finally {
        // There only after a failure: a half file left behind would keep a full disk full (inbox/vapo-app#139)
        temporary.delete()
    }
}

/** How often a refused replace is tried in all (waits 20, 40, ... ms, about 1 s together). */
private const val REPLACE_ATTEMPTS = 10

/** Base wait between two attempts, growing with each attempt. */
private const val REPLACE_RETRY_MS = 20L

/** Renames the finished file [tmp] to [target], replacing it; tries again while Windows refuses it (see [FileTextStore]). */
suspend fun replacePatiently(tmp: Path, target: Path) {
    var attempt = 1
    while (true) {
        try {
            return replace(tmp, target)
        } catch (e: AccessDeniedException) {
            // Someone else has the target open for a moment: wait and try again
            if (attempt >= REPLACE_ATTEMPTS)
                throw e
            delay(REPLACE_RETRY_MS * attempt)
            attempt++
        }
    }
}

@Suppress("SwallowedException") // no atomic move: fall back to a plain replace
private fun replace(tmp: Path, target: Path) {
    try {
        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (e: AtomicMoveNotSupportedException) {
        // E.g. a file system without atomic rename: still a replace, never a write into the target
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
    }
}
