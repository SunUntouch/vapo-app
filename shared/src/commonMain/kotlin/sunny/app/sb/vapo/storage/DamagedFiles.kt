package sunny.app.sb.vapo.storage

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.SetSerializer

/** The kinds of local data whose file can be found damaged at start (inbox/vapo-app#100). */
@Serializable
enum class StoredData { History, Settings, Workflows, Usage }

/**
 * Keeps damaged local files and remembers to tell the user about them (inbox/vapo-app#100).
 *
 * A store that cannot read its file falls back to its defaults, and its next save writes them over
 * the file. Before that, [setAside] copies the unreadable text to `<name>.damaged` (an existing copy
 * is never overwritten, further ones are numbered `<name>.damaged-2`, `-3` …), so it can still be
 * recovered by hand.
 *
 * A file of a newer app that this version can read only in part is copied aside as well, before the next save
 * drops the rest ([partlyRead], inbox/vapo-app#140).
 *
 * A list that is missing or damaged can be made anew from other files ([rebuilt], inbox/vapo-app#142).
 *
 * Which data was affected is kept in [NOTICE_FILE], [PARTLY_FILE] and [REBUILT_FILE] until the user has seen the message
 * ([dismiss]), so it is shown exactly once, even if the app is closed before. It is a file of its
 * own because the settings themselves may be the damaged file. Failing to read or write the notice only loses
 * the reminder after a restart, it never stops the app (inbox/vapo-app#138).
 */
class DamagedFiles(
    private val store: TextStore,
) {
    private val reset = Notice(NOTICE_FILE)
    private val partly = Notice(PARTLY_FILE)
    private val madeAnew = Notice(REBUILT_FILE)

    /** Data whose damaged file was set aside and that the user has not been told about yet. */
    val pending: StateFlow<Set<StoredData>> = reset.data.asStateFlow()

    /** Data of which only the known part was read and that the user has not been told about yet. */
    val partlyRead: StateFlow<Set<StoredData>> = partly.data.asStateFlow()

    /** Data of which a part was rebuilt from other files and that the user has not been told about yet. */
    val rebuilt: StateFlow<Set<StoredData>> = madeAnew.data.asStateFlow()

    private val lock = Mutex()

    /** Reads the notice left by an earlier start that ended before the message was seen. */
    suspend fun load() = lock.withLock {
        reset.load()
        partly.load()
        madeAnew.load()
    }

    /**
     * Copies the [content] of the file [name] (data kind [data]) aside, because it cannot be read or only in part
     * ([partlyRead]), and notes it for the message. The same text already set aside (the damaged file was loaded again before
     * anything overwrote it) is neither copied nor reported a second time.
     *
     * @return the name of the copy, null if this text was already set aside before
     * @throws Exception when the copy could not be written: then the damaged file must not be overwritten
     */
    suspend fun setAside(data: StoredData, name: String, content: String, partlyRead: Boolean = false): String? = lock.withLock {
        val copy = freeCopyName(name, content) ?: return@withLock null
        store.write(copy, content)
        (if (partlyRead) partly else reset).add(data)
        copy
    }

    /** Notes for the message that [data] was rebuilt from what was left of it. */
    suspend fun noteRebuilt(data: StoredData) = lock.withLock { madeAnew.add(data) }

    /** Takes [noteRebuilt] back: [data] is complete again, e.g. from a backup. */
    suspend fun withdrawRebuilt(data: StoredData) = lock.withLock { madeAnew.remove(data) }

    /** The user has seen the message: it is not shown again. */
    suspend fun dismiss() = lock.withLock {
        reset.clear()
        partly.clear()
        madeAnew.clear()
    }

    /** One message to the user, remembered in [file]. */
    private inner class Notice(private val file: String) {
        val data = MutableStateFlow<Set<StoredData>>(emptySet())

        suspend fun load() {
            val stored = read()
            data.update { it + stored }
        }

        suspend fun add(affected: StoredData) {
            val all = read() + data.value + affected
            ignoringFailure { store.write(file, VapoJson.encodeToString(NoticeSerializer, all)) }
            data.value = all
        }

        suspend fun remove(complete: StoredData) {
            val all = read() + data.value
            if (complete !in all)
                return
            if (all.size == 1)
                return clear()
            ignoringFailure { store.write(file, VapoJson.encodeToString(NoticeSerializer, all - complete)) }
            data.value = all - complete
        }

        suspend fun clear() {
            data.value = emptySet()
            ignoringFailure { store.delete(file) }
        }

        /** A damaged notice file only loses the reminder, never data: it reads as "nothing pending". */
        private suspend fun read(): Set<StoredData> =
            ignoringFailure { store.read(file) }?.let { runCatching { VapoJson.decodeFromString(NoticeSerializer, it) }.getOrNull() }.orEmpty()
    }

    /**
     * The first free name of `<name>.damaged`, `<name>.damaged-2`, `-3` …; null when one of them
     * already holds [content]. Numbers, not time stamps: the file stays damaged until the next save,
     * so each start finds it again, and only a fixed sequence lets that start find the copy of the
     * start before (with a time stamp every start made a new copy and a new message).
     */
    private suspend fun freeCopyName(name: String, content: String): String? {
        var n = 1
        while (true) {
            val candidate = if (n == 1) "$name$SUFFIX" else "$name$SUFFIX-$n"
            val text = store.read(candidate) ?: return candidate
            if (text == content) return null
            n++
        }
    }

    /** The result of [access] to the notice file, null when it failed. */
    @Suppress("SwallowedException") // see the class comment: only the reminder is lost
    private suspend fun <T> ignoringFailure(access: suspend () -> T): T? = try {
        access()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        /** Remembers the data whose message is still to be shown. */
        const val NOTICE_FILE = "damaged-files.json"

        /** The same for data that was read in part. */
        const val PARTLY_FILE = "partly-read-files.json"

        /** The same for data that was rebuilt. */
        const val REBUILT_FILE = "rebuilt-files.json"

        /** Appended to the name of a set aside damaged file. */
        const val SUFFIX = ".damaged"

        private val NoticeSerializer = SetSerializer(StoredData.serializer())
    }
}
