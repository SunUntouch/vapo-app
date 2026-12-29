package sunny.app.sb.vapo.storage

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The one way a repository writes its files (inbox/vapo-app#138). It exists because a bare
 * `scope.launch { store.write(...) }` crashed the app on a full disk, with the heater or pump on.
 *
 * - **Not before loading:** writes wait until [open]. After [close] (the file could not be read) they are dropped,
 *   so the unread file stays as it is.
 * - **Failures** are caught and the write stays in the queue. It is tried again with the next save, after
 *   [FIRST_RETRY_MS] and then every [RETRY_MS]. When the second attempt fails as well, the user is told once
 *   ([StorageProblems.notSaved]). A file held for a moment by a virus scanner is no news.
 * - **Order:** the files are written in the order they were queued; one file that fails does not hold up the others
 *   (deleting old curves is what frees space on a full disk). A newer content of a file replaces the waiting one.
 *
 * @param data the kind of data, for the message
 */
class SaveQueue(
    private val store: TextStore,
    private val scope: CoroutineScope,
    private val data: StoredData,
    private val problems: StorageProblems,
) {
    /** One waiting write; [content] null = delete the file. Compared by identity: a newer write is another one. */
    private class Write(val content: (suspend () -> String)?)

    private enum class Gate { Waiting, Open, Closed }

    private val gate = MutableStateFlow(Gate.Waiting)

    /** File name to its newest waiting write, in the order they are due. */
    private val pending = MutableStateFlow<Map<String, Write>>(emptyMap())

    private val lock = Mutex()

    /** A coroutine that keeps trying is running (only touched under [lock]). */
    private var retrying = false

    /** The user was told about the failures that go on (only touched under [lock]). */
    private var told = false

    /** Loading succeeded: writes are carried out from now on. */
    val isOpen: Boolean get() = gate.value == Gate.Open

    /** Loading failed for good, see [close]. */
    val isClosed: Boolean get() = gate.value == Gate.Closed

    /** The data was read: starts writing, first what was queued before. */
    fun open() {
        gate.value = Gate.Open
        if (pending.value.isNotEmpty())
            start()
    }

    /** The data could not be read: nothing is written or deleted until the app ends. */
    fun close() {
        gate.value = Gate.Closed
        pending.value = emptyMap()
    }

    /** Suspends until loading has succeeded or failed. */
    suspend fun awaitLoaded() {
        gate.first { it != Gate.Waiting }
    }

    /**
     * Queues writing the file [name]. [content] is asked for when it is written, so it can return the state of
     * that moment. Call [start] or [flush] when everything belonging together is queued.
     */
    fun put(name: String, content: suspend () -> String) = queue(name, Write(content))

    /** Queues deleting the file [name], see [put]. */
    fun remove(name: String) = queue(name, Write(null))

    /**
     * The newest content of the file [name], also when it is still waiting to be written; null when there is no such
     * file or it is about to be deleted.
     *
     * @throws Exception when the file cannot be read right now
     */
    suspend fun read(name: String): String? {
        // A write stays listed until it was carried out, so without one the file on the disk is the newest
        val waiting = pending.value[name] ?: return store.read(name)
        return waiting.content?.invoke()
    }

    private fun queue(name: String, write: Write) {
        if (isClosed)
            return
        // Removed first, so it moves to the end: an index is written after the files it lists
        pending.update { (it - name) + (name to write) }
    }

    /** Carries out the queued writes in the background. */
    fun start() {
        if (isOpen)
            scope.launch { drain() }
    }

    /**
     * Carries out the queued writes now and waits for them; a failed one is tried again later.
     *
     * @return whether everything is on the disk; false also when nothing is written at all ([isOpen])
     */
    suspend fun flush(): Boolean = isOpen && drain()

    /** Tries every waiting write once, returns whether nothing is left. The first failed repetition ([isRetry]) tells the user. */
    private suspend fun drain(isRetry: Boolean = false): Boolean = lock.withLock {
        val failed = mutableSetOf<Write>()
        while (true) {
            val (name, write) = pending.value.entries.firstOrNull { it.value !in failed } ?: break
            if (carryOut(name, write))
                pending.update { if (it[name] === write) it - name else it }
            else
                failed += write
        }
        if (failed.isEmpty()) {
            if (isRetry)
                retrying = false
            told = false
            problems.saved(data)
        } else if (!retrying) {
            retrying = true
            scope.launch { keepTrying() }
        } else if (isRetry && !told) {
            told = true
            problems.notSaved(data)
        }
        failed.isEmpty()
    }

    private suspend fun carryOut(name: String, write: Write): Boolean = try {
        val content = write.content
        if (content == null)
            store.delete(name)
        else
            // Too little memory for a long curve is a failed save as well, not the end of the app (inbox/vapo-app#151)
            withLargeText { store.write(name, content()) }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        problems.attemptFailed(name, e)
        false
    }

    /** Repeats the failed writes until they work. */
    private suspend fun keepTrying() {
        delay(FIRST_RETRY_MS)
        while (!drain(isRetry = true))
            delay(RETRY_MS)
    }

    companion object {
        /** Wait before the first repetition of a failed write. */
        const val FIRST_RETRY_MS = 3_000L

        /** Wait between the later repetitions. */
        const val RETRY_MS = 30_000L
    }
}
