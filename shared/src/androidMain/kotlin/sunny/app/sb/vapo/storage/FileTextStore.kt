package sunny.app.sb.vapo.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [TextStore] based on plain files in [dir], e.g. `context.filesDir/data`. */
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
        val tmp = File(dir, "$name.tmp")
        // A half file left behind would keep a full disk full (inbox/vapo-app#139)
        var needed = false
        try {
            FileOutputStream(tmp).use { stream ->
                fill(stream)
                stream.fd.sync()
            }
            val target = File(dir, name)
            // Should renaming over an existing file fail, the old file goes first. Never write into the
            // target itself: a write cut off there would leave a half file (inbox/vapo-app#101)
            if (!tmp.renameTo(target)) {
                // Without the old file this one is the only copy
                needed = target.delete()
                if (!needed || !tmp.renameTo(target))
                    throw IOException("cannot replace $target")
            }
        } finally {
            if (!needed)
                tmp.delete()
        }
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
