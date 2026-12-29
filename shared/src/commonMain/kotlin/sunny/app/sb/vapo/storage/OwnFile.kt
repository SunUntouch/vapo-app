package sunny.app.sb.vapo.storage

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A file format of this app that travels between devices: a full backup or shared workflows. */
interface OwnFile {
    /** Marks the file as one of ours, a fixed text per kind of file. */
    val format: String

    /** Raised only when an older app must not read the file at all, see [readOwn]. */
    val version: Int
}

/** What reading a text as an [OwnFile] gave ([readOwn]). */
sealed interface FileContent<out T> {
    /**
     * The file was read. [complete] = false: it holds values this version does not know, probably from a newer app;
     * they were left out or replaced by their default ([TolerantJson]).
     */
    data class Found<T>(val value: T, val complete: Boolean) : FileContent<T>

    /** Its version is newer than this app reads. */
    data object TooNew : FileContent<Nothing>

    /** It is of the wanted kind, but damaged (e.g. cut off) or written by a newer app in a way this one cannot read. */
    data object Unreadable : FileContent<Nothing>

    /** Something else: another kind of file, or no JSON at all. */
    data object Other : FileContent<Nothing>
}

/**
 * Reads this text as a file of the kind [format], up to [version]. A good file is read once. Only when that fails, it
 * is read again to find out why: first just the header, then once more leaving out what is unknown.
 *
 * What a later version of the app may do so that this one still reads its files: add fields, enum values and
 * types of workflow steps. Anything else (a field with another meaning or type) needs a higher version.
 */
fun <T : OwnFile> TextSource.readOwn(serializer: KSerializer<T>, format: String, version: Int): FileContent<T> {
    fun judged(value: T, complete: Boolean): FileContent<T> = when {
        value.format != format -> FileContent.Other
        value.version > version -> FileContent.TooNew
        else -> FileContent.Found(value, complete)
    }
    decodeOrNull(VapoJson, serializer)?.let { return judged(it, complete = true) }
    // Skips over everything else without building anything, so it is cheap for a large file as well
    val header = decodeOrNull(VapoJson, FileHeader.serializer())
    return when {
        (header?.kind ?: formatAtStart()) != format -> FileContent.Other
        // No valid JSON to the end: the file is cut off
        header == null -> FileContent.Unreadable
        header.version > version -> FileContent.TooNew
        else -> decodeOrNull(TolerantJson, serializer)?.let { judged(it, complete = false) } ?: FileContent.Unreadable
    }
}

@Serializable
private data class FileHeader(@SerialName("format") val kind: String? = null, val version: Int = 1)

/** The format named at the very start, where the app writes it; readable in a cut-off file as well. */
private fun TextSource.formatAtStart(): String? = FORMAT_AT_START.find(start(HEADER_CHARS))?.groupValues?.get(1)

private val FORMAT_AT_START = Regex("""^\s*\{\s*"format"\s*:\s*"([^"]*)"""")
private const val HEADER_CHARS = 200
