package sunny.app.sb.vapo.storage

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What the user has to be told about reading and saving the app's own files, see [StorageProblems.notice].
 *
 * @property unreadable data that could not be read at start: the app runs without it and never saves it
 * @property unsaved data whose changes could not be saved yet; the app keeps trying
 */
data class StorageNotice(val unreadable: Set<StoredData> = emptySet(), val unsaved: Set<StoredData> = emptySet()) {
    val isEmpty: Boolean get() = unreadable.isEmpty() && unsaved.isEmpty()
}

/**
 * Collects the problems with the app's own files for the whole app (inbox/vapo-app#138), so the UI can tell each
 * one once. Unlike [DamagedFiles] nothing is remembered on disk: the disk is what does not work here.
 *
 * @param log told about each failure: a text that says what failed, and the reason ([sunny.app.sb.vapo.util.SystemLog.failure])
 */
class StorageProblems(private val log: (what: String, cause: Exception) -> Unit = { _, _ -> }) {
    private val _notice = MutableStateFlow(StorageNotice())

    /** What the user has not been told yet. */
    val notice: StateFlow<StorageNotice> = _notice.asStateFlow()

    private val _unreadable = MutableStateFlow<Set<StoredData>>(emptySet())

    /** Data that could not be read at start; unlike [notice] it stays set until the app ends. */
    val unreadable: StateFlow<Set<StoredData>> = _unreadable.asStateFlow()

    /**
     * True when everything the user made was read. Otherwise the app shows less than there is, and a backup made
     * now would replace a good one with a nearly empty one. Missing usage statistics do not count: they are only
     * counters, and the history must not go without a backup because of them.
     */
    val complete: Boolean get() = _unreadable.value.all { it == StoredData.Usage }

    /** The file of [data] could not be read because of [cause]; it is not written in this run of the app. */
    fun unreadable(data: StoredData, cause: Exception) {
        log("Reading $data failed, it is not saved until the next start", cause)
        _unreadable.update { it + data }
        _notice.update { it.copy(unreadable = it.unreadable + data) }
    }

    /** Shows the message about [unreadable] data again: the user tried something that needs all data. */
    fun remind() = _notice.update { it.copy(unreadable = _unreadable.value) }

    /** One attempt to save the file [name] failed (log only, see [notSaved]). */
    internal fun attemptFailed(name: String, cause: Exception) = log("Saving $name failed", cause)

    /** Changes of [data] could not be saved, not even with a second attempt. */
    fun notSaved(data: StoredData) = _notice.update { it.copy(unsaved = it.unsaved + data) }

    /** Everything of [data] is saved again: a message nobody has seen yet is no longer needed. */
    fun saved(data: StoredData) = _notice.update { it.copy(unsaved = it.unsaved - data) }

    /** The user has seen the message. */
    fun dismiss() {
        _notice.value = StorageNotice()
    }
}
