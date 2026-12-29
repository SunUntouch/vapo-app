package sunny.app.sb.vapo.storage

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** How often reading is tried in all (waits 100, 200, ... ms, about 1 s together). */
private const val READ_ATTEMPTS = 5
private const val READ_RETRY_MS = 100L

internal suspend fun TextStore.readPatiently(name: String): String? = patiently { read(name) }

/** The result of [read]. Another program (virus scanner, search indexer) may hold the file for a moment, so a failed read is repeated. */
@Suppress("SwallowedException") // the last attempt throws
internal suspend fun <T> patiently(read: suspend () -> T): T {
    repeat(READ_ATTEMPTS - 1) { attempt ->
        try {
            return read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            delay(READ_RETRY_MS * (attempt + 1))
        }
    }
    return read()
}

/** The value before and after a change of a [StoredDocument]. */
class Change<T>(val old: T, val new: T)

/**
 * The value a repository keeps in memory and stores as one JSON file ([name]), with the guard against writing
 * defaults over the file (inbox/vapo-app#138). The app can be started by a broadcast that changes something at
 * once (a removed widget), before the file is read. Therefore the guard sits here and not in the callers:
 *
 * - A change made before [load] has finished is visible at once (on top of [initial]) and remembered. [load]
 *   applies the remembered changes, in order, to what it read, and only then the file is written.
 * - If the file cannot be read (another program holds it, a disk error), the value stays what it is, and nothing
 *   is written until the app ends. The user is told ([StorageProblems.unreadable]). A file that can be read but
 *   holds no valid JSON is another matter: it is set aside and replaced ([DamagedFiles]). The same goes for a file of a
 *   newer app of which only a part can be read (inbox/vapo-app#140); that part is taken over.
 *
 * All writes go through [files], also those of further files that belong to the document.
 */
class StoredDocument<T>(
    private val store: TextStore,
    scope: CoroutineScope,
    private val data: StoredData,
    private val name: String,
    initial: T,
    private val serializer: KSerializer<T>,
    private val damaged: DamagedFiles,
    private val problems: StorageProblems,
) {
    /** The value and the changes to repeat on the loaded one; [early] null = loading is over. */
    private class Held<T>(val value: T, val early: List<(T) -> T>?)

    private val held = MutableStateFlow(Held(initial, emptyList()))

    /** Writes this document and its further files. */
    val files = SaveQueue(store, scope, data, problems)

    val value: T get() = held.value.value

    /** A part of the value as a flow of its own; it changes together with [value]. */
    fun <R> view(part: (T) -> R): StateFlow<R> = PartOfState(held) { part(it.value) }

    /**
     * Reads the file. Call it once at start, before that nothing is written.
     *
     * @param fresh the value when there is no file (a new installation)
     * @param reset the value when the file is damaged; the file is set aside first
     * @param partlyRead adapts a value of which only a part could be read; the file is set aside first as well
     * @param isNewer whether a newer app stored the value in a format this one does not know completely
     * @param migrate adapts a value written by an older (or newer) version
     * @return what was read and what the early changes made of it, null when the file could not be read
     */
    suspend fun load(
        fresh: suspend () -> T,
        reset: suspend () -> T = fresh,
        partlyRead: (T) -> T = { it },
        isNewer: (T) -> Boolean = { false },
        migrate: (T) -> T = { it },
    ): Change<T>? {
        if (files.isClosed)
            return null
        val stored = try {
            val text = store.readPatiently(name)
            if (text == null) fresh() else migrate(read(text, reset, partlyRead, isNewer))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Also when a damaged file could not be copied: then it must not be overwritten either
            files.close()
            stopHoldingBack()
            problems.unreadable(data, e)
            return null
        }
        while (true) {
            val before = held.value
            val after = Held(before.early.orEmpty().fold(stored) { value, change -> change(value) }, null)
            if (held.compareAndSet(before, after)) {
                files.open()
                return Change(stored, after.value)
            }
        }
    }

    private fun stopHoldingBack() {
        while (true) {
            val before = held.value
            if (held.compareAndSet(before, Held(before.value, null)))
                return
        }
    }

    /** The value in [text]. Unless everything in it is understood, the file is set aside first. */
    private suspend fun read(text: String, reset: suspend () -> T, partlyRead: (T) -> T, isNewer: (T) -> Boolean): T {
        decode(VapoJson, text)?.takeIf { !isNewer(it) }?.let { return it }
        val part = decode(TolerantJson, text)
        damaged.setAside(data, name, text, partlyRead = part != null)
        return part?.let(partlyRead) ?: reset()
    }

    /** Null when [text] is no valid document. */
    private fun decode(json: Json, text: String): T? = runCatching { json.decodeFromString(serializer, text) }.getOrNull()

    /**
     * Changes the value in memory; [save] stores it. [change] must build the new value only from the one it is
     * given: before loading it runs a second time, on the loaded value.
     */
    fun update(change: (T) -> T): Change<T> {
        while (true) {
            val before = held.value
            val after = Held(change(before.value), before.early?.let { it + change })
            if (held.compareAndSet(before, after))
                return Change(before.value, after.value)
        }
    }

    /** Stores the value in the background. The newest value is written, also when it changes again before that. */
    fun save() {
        queueSave()
        files.start()
    }

    /**
     * Stores the value and waits until it was written (or the attempt failed, then it is repeated later).
     *
     * @return whether everything is on the disk
     */
    suspend fun saveNow(): Boolean {
        // Also started in the background: the writing goes on when the caller is cancelled
        save()
        return files.flush()
    }

    private fun queueSave() = files.put(name) { VapoJson.encodeToString(serializer, value) }
}

/**
 * [part] of the state [source], readable at once like the source itself. Not `stateIn`, whose value lags behind
 * until its coroutine has run: callers read a repository right after changing it.
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class PartOfState<S, R>(private val source: StateFlow<S>, private val part: (S) -> R) : StateFlow<R> {
    override val value: R get() = part(source.value)
    override val replayCache: List<R> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        source.map { part(it) }.distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}
