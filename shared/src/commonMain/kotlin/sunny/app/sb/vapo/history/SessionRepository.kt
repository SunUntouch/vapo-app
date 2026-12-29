package sunny.app.sb.vapo.history

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.storage.Change
import sunny.app.sb.vapo.storage.ChangeTimes
import sunny.app.sb.vapo.storage.DamagedFiles
import sunny.app.sb.vapo.storage.MAX_REPLACED
import sunny.app.sb.vapo.storage.StorageProblems
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.StoredDocument
import sunny.app.sb.vapo.storage.SyncCount
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.storage.TolerantJson
import sunny.app.sb.vapo.storage.TolerantList
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.storage.decodeOrNull
import sunny.app.sb.vapo.storage.marked
import sunny.app.sb.vapo.storage.mergedTombstones
import sunny.app.sb.vapo.storage.readPatiently
import sunny.app.sb.vapo.storage.unmarked
import sunny.app.sb.vapo.util.realtimeMillis
import sunny.app.sb.vapo.util.runCatchingCancellable

private const val MAX_RATING = 5

/**
 * The history as it goes into a backup ([SessionRepository.export]).
 *
 * @property curves the stored curves; [summaries] says which of them are incomplete ([SessionSummary.curveUntil])
 */
class HistoryExport(
    val summaries: List<SessionSummary> = emptyList(),
    val curves: List<Session> = emptyList(),
    val deleted: List<Tombstone> = emptyList(),
)

/**
 * A session just deleted by the user, complete, so [SessionRepository.restore] can bring it back.
 *
 * @property curve the content of its curve file as it was, null when it had none
 * @property deletedAt the time of its deletion marker
 * @property offeredSince when it was deleted, by the monotonic clock, for how long the undo is offered
 */
class DeletedSession(val summary: SessionSummary, val curve: String?, val deletedAt: Long, val offeredSince: Long = realtimeMillis())

/**
 * Stores sessions: a small index ([INDEX], the summaries for the list) plus one file per session
 * with its samples, so the list loads fast and a session's course is only read when it is opened.
 *
 * The summaries (key figures, a few hundred bytes each) are kept for good, so the statistics reach
 * back over years. Only the curves are limited: the newest [keepCurves] sessions keep their file,
 * older ones lose it and are marked with [SessionSummary.hasCurve] = false.
 *
 * Sessions the user deleted leave a marker ([deleted]) for the history sync with the other device
 * ([syncIn], inbox/vapo-app#128).
 *
 * A change made before [load] has finished is applied to the loaded history, see [StoredDocument]. The curve files
 * go through the same queue as the index, so they are neither written nor deleted before that. The functions that
 * suspend wait for [load].
 */
class SessionRepository(
    private val store: TextStore,
    private val scope: CoroutineScope,
    /** How many of the newest sessions keep their temperature curve (setting, read on every save). */
    private val keepCurves: () -> Int = { DEFAULT_KEEP_CURVES },
    /** Keeps a damaged file before the defaults are written over it (inbox/vapo-app#100). */
    private val damaged: DamagedFiles = DamagedFiles(store),
    /** Wall clock for the change times and deletion markers (injectable for tests). */
    clock: () -> Long = { sunny.app.sb.vapo.util.currentTimeMillis() },
    /** Told when reading or saving fails (inbox/vapo-app#138). */
    problems: StorageProblems = StorageProblems(),
    /** This device is the PC, see [ChangeTimes]. */
    onPc: Boolean = false,
    /** Where curves are turned into JSON and back: hours of samples would hold up the UI (inbox/vapo-app#147). */
    private val coding: CoroutineContext = EmptyCoroutineContext,
) {
    private val times = ChangeTimes(clock, onPc)

    @Serializable
    private data class Index(
        val version: Int = INDEX_VERSION,
        @Serializable(with = TolerantList::class) val sessions: List<SessionSummary> = emptyList(),
        /** Deletion markers (inbox/vapo-app#128); missing in older files. */
        val deleted: List<Tombstone> = emptyList(),
        /** Sessions whose curve file could not be read when the index was rebuilt: tried again at every start ([listUnread]). */
        val unread: List<String> = emptyList(),
    )

    private val document = StoredDocument(store, scope, StoredData.History, INDEX, Index(), Index.serializer(), damaged, problems)

    /** All stored sessions, newest first. */
    val summaries: StateFlow<List<SessionSummary>> = document.view { it.sessions }

    /** Markers of the sessions the user deleted (id + time only), for the history sync; oldest first. */
    val deleted: StateFlow<List<Tombstone>> = document.view { it.deleted }

    private val _loaded = MutableStateFlow(false)

    /** [load] has finished (or failed): only then an empty [summaries] means that there is no history. */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    suspend fun load() {
        // A damaged index is kept as a copy, see rebuiltIndex for what takes its place
        var isRebuilt = false
        val change = document.load(
            fresh = { rebuiltIndex().also { isRebuilt = it.sessions.isNotEmpty() } },
            isNewer = { it.version > INDEX_VERSION },
            migrate = { it.copy(version = INDEX_VERSION) },
        )
        _loaded.value = true
        if (change == null)
            return
        if (removeDroppedCurves(change))
            document.save()
        if (isRebuilt)
            document.save()
        else
            removeLeftoverCurves(change)
        // Sessions stored before v0.25 lack the per-day-and-hour figures: fill them in from their curve
        scope.launch {
            if (!isRebuilt)
                listUnread()
            addDayHourFigures()
            trimCurves()
        }
    }

    /**
     * The index when its file is missing, empty or damaged, e.g. after a power failure: the sessions of the curve files that are
     * still there (inbox/vapo-app#142). On a new installation there are none.
     *
     * The curve files hold everything about the course of a session, so its key figures are complete. Not in them, and lost here:
     * notes, ratings, the deletion markers, and the sessions without a curve (those beyond the curve limit). The sync brings
     * back what the other device has of it, [mergeIn] what a backup has.
     *
     * The sessions have no change time, so a deletion marker of the other device still deletes them. A session deleted here has
     * no file any more ([removeLeftoverCurves]).
     */
    private suspend fun rebuiltIndex(): Index {
        val (sessions, unread) = summariesOfFiles(curveFiles())
        if (sessions.isNotEmpty())
            damaged.noteRebuilt(StoredData.History)
        return Index(sessions = sessions.sortedByDescending { it.startedAt }, unread = unread)
    }

    /**
     * The sessions in the curve files of [ids], and the ids of the files that cannot be read right now (another program holds them, a
     * disk error). These must not keep the others from coming back. A file with damaged content is in neither: it stays on the disk.
     */
    private suspend fun summariesOfFiles(ids: List<String>): Pair<List<SessionSummary>, List<String>> {
        val unread = mutableListOf<String>()
        val sessions = ids.mapNotNull { id ->
            val text = runCatchingCancellable { store.readPatiently(fileOf(id)) }.onFailure { unread += id }.getOrNull()
            text?.let { withContext(coding) { decoded(it)?.takeIf { session -> session.id == id }?.summary() } }
        }
        return sessions to unread
    }

    /**
     * Lists the sessions whose curve file could not be read when the index was rebuilt ([Index.unread]), as far as that works now.
     * Not those that were deleted meanwhile (on the other device) or came back from there or from a backup.
     */
    private suspend fun listUnread() {
        val waiting = document.value.unread
        if (waiting.isEmpty())
            return
        val (found, unread) = summariesOfFiles(waiting)
        var added = emptyList<SessionSummary>()
        val change = document.update { stored ->
            val known = (stored.sessions.map { it.id } + stored.deleted.map { it.id }).toSet()
            added = found.filter { it.id in stored.unread && it.id !in known }
            stored.copy(
                sessions = (stored.sessions + added).sortedByDescending { it.startedAt }.take(MAX_SUMMARIES),
                unread = stored.unread.filter { it in unread && it !in known },
            ).withinCurveLimit()
        }
        if (added.isNotEmpty())
            damaged.noteRebuilt(StoredData.History)
        removeDroppedCurves(change)
        document.save()
    }

    /** The ids of the sessions that have a curve file. */
    private suspend fun curveFiles(): List<String> =
        store.list().filter { it.startsWith(CURVE_PREFIX) && it.endsWith(CURVE_SUFFIX) }.map { it.removeSurrounding(CURVE_PREFIX, CURVE_SUFFIX) }

    /**
     * Deletes the curve files of deleted sessions and of those that have no curve any more, left over when the app ended before it
     * could delete them, by the index as it was [loaded]. Without that [rebuiltIndex] would one day take a deleted session for one
     * that exists. A file the index knows nothing about stays: it may be a session the app could not list any more.
     */
    private suspend fun removeLeftoverCurves(loaded: Change<Index>) {
        val files = runCatchingCancellable { curveFiles() }.getOrNull().orEmpty()
        val withoutCurve = loaded.old.deleted.map { it.id }.toSet() + loaded.old.sessions.filterNot { it.hasCurve }.map { it.id }
        val withCurve = (loaded.old.sessions + document.value.sessions).filter { it.hasCurve }.map { it.id }.toSet()
        val leftOver = files.filter { it in withoutCurve && it !in withCurve }
        leftOver.forEach { document.files.remove(fileOf(it)) }
        if (leftOver.isNotEmpty())
            document.files.start()
    }

    /**
     * Recomputes the key figures of sessions without [SessionStats.dayHourSeconds] from their stored
     * curve (once, after an update). Sessions without a curve keep their figures.
     */
    private suspend fun addDayHourFigures() {
        val missing = summaries.value.filter { it.hasCurve && it.curveUntil == null && it.stats.heatingSec > 0 && it.stats.dayHourSeconds.isEmpty() }
        if (missing.isEmpty())
            return
        val fresh = missing.mapNotNull { getOrNull(it.id)?.summary() }.associateBy { it.id }
        // Recomputed figures keep the user's note and rating
        document.update { stored ->
            stored.copy(
                sessions = stored.sessions.map { old ->
                    fresh[old.id]?.withNoteOf(old) ?: old
                },
            )
        }
        document.saveNow()
    }

    /** Applies the [keepCurves] limit now (e.g. after the setting changed). */
    fun trimCurves() {
        if (removeDroppedCurves(document.update { it.withinCurveLimit() }))
            document.save()
    }

    private val curveLimit: Int get() = keepCurves().coerceAtLeast(MIN_KEEP_CURVES)

    /** How many curves [trimCurves] would delete with a limit of [keep] sessions. */
    fun curvesBeyond(keep: Int): Int = summaries.value.drop(keep.coerceAtLeast(MIN_KEEP_CURVES)).count { it.hasCurve }

    /** Marks the sessions beyond [keepCurves] as "without curve"; [removeDroppedCurves] deletes their files. */
    private fun Index.withinCurveLimit(): Index {
        val keep = curveLimit
        if (sessions.drop(keep).none { it.hasCurve })
            return this
        return copy(sessions = sessions.mapIndexed { i, sum -> if (i >= keep && sum.hasCurve) sum.copy(hasCurve = false) else sum })
    }

    /**
     * Queues deleting the curve files of the sessions that had a curve before [change] and have none now, for
     * whatever reason (deleted, beyond the limit, replaced by a version without curve).
     *
     * @return whether there are any
     */
    private fun removeDroppedCurves(change: Change<Index>): Boolean {
        if (change.old === change.new)
            return false
        val kept = change.new.sessions.filter { it.hasCurve }.map { it.id }.toSet()
        val dropped = change.old.sessions.filter { it.hasCurve && it.id !in kept }
        dropped.forEach { document.files.remove(fileOf(it.id)) }
        return dropped.isNotEmpty()
    }

    private fun writeCurve(session: Session) =
        document.files.put(fileOf(session.id)) { withContext(coding) { VapoJson.encodeToString(Session.serializer(), session) } }

    /**
     * Replaces the whole history (restoring a backup): the [summaries] and the files of the [curves];
     * files of sessions without a restored curve are deleted.
     *
     * Sets no new deletion markers. A restored session that was deleted here loses its marker and counts as
     * changed now ([SessionSummary.changedAt]), so the old marker of the other device does not delete it again.
     *
     * @param markers the deletion markers in the backup: they stay in force, or the sync would bring those sessions back
     * @param formerCurves ids of sessions whose curve file may be left over from an interrupted replacing; those not
     *   in the backup are deleted as well
     * @param keep whether a session stays as it is here instead of the version in the backup (null = it is not in there)
     */
    suspend fun replaceAll(
        summaries: List<SessionSummary>,
        curves: List<Session>,
        markers: List<Tombstone> = emptyList(),
        formerCurves: Collection<String> = emptyList(),
        keep: (here: SessionSummary, inBackup: SessionSummary?) -> Boolean = { _, _ -> false },
    ) {
        document.files.awaitLoaded()
        val withCurve = curves.associateBy { it.id }
        val inBackup = summaries.associateBy { it.id }
        var ownCurves = emptySet<String>()
        val change = document.update { stored ->
            val kept = stored.sessions.filter { keep(it, inBackup[it.id]) }
            // A longer session has its own curve here. Where only the note is newer, the backup's curve is still to be written
            ownCurves = kept.filter { here -> inBackup[here.id].let { it == null || here.endedAt > it.endedAt } }.map { it.id }.toSet()
            val taken = (inBackup - kept.map { it.id }.toSet()).values.map { it.takenOver(withCurve, stored.deleted) }
            stored.copy(
                sessions = (kept + taken).sortedByDescending { it.startedAt },
                deleted = mergedTombstones(stored.deleted, markers).unmarked(inBackup.keys + kept.map { it.id }),
                unread = emptyList(),
            )
        }
        // A restore interrupted on a new device leaves curves without an index, which [load] takes for a lost one
        damaged.withdrawRebuilt(StoredData.History)
        storeTaken(change, withCurve, withCurve.keys - ownCurves, formerCurves + change.old.unread)
    }

    /**
     * Stores the history after [change] took over sessions from outside, those with the ids [taken] with their curve
     * from [curves]. First the new curves are written, then the index, and only then the curves without a session are
     * deleted (also those among [formerCurves]): an interruption in between never leaves an index without its curves.
     */
    private suspend fun storeTaken(
        change: Change<Index>,
        curves: Map<String, Session>,
        taken: Set<String>,
        formerCurves: Collection<String> = emptyList(),
    ) {
        val listed = change.new.sessions.filter { it.hasCurve }.map { it.id }.toSet()
        for (id in listed intersect taken)
            writeCurve(curves.getValue(id))
        document.save()
        removeDroppedCurves(change)
        formerCurves.filter { it !in listed }.forEach { document.files.remove(fileOf(it)) }
        document.files.start()
        document.files.flush()
    }

    /** Waits until every change is on the disk; false = that failed, it is tried again later. */
    suspend fun flush(): Boolean = document.files.flush()

    /** This summary from outside, ready for the own list: without a curve unless it came along in [curves]. */
    private fun SessionSummary.takenOver(curves: Map<String, Session>, markers: List<Tombstone>): SessionSummary =
        withCurve(curves[id]).broughtBack(markers)

    /** This session, changed now when it was deleted here ([markers]): later than the marker, so that one does not delete it again. */
    private fun SessionSummary.broughtBack(markers: List<Tombstone>): SessionSummary =
        markers.firstOrNull { it.id == id }?.let { changedFrom(this, times.after(it.at, changedAt, endedAt)) } ?: this

    /** [incoming] with those deleted here counted as changed now, like the functions that take sessions over do it. */
    fun broughtBack(incoming: List<SessionSummary>): List<SessionSummary> = incoming.map { it.broughtBack(deleted.value) }

    /**
     * The history for a backup: summaries, curves and deletion markers of one moment. The list changes at once while the curve of
     * the running session is still on its way to the disk, so this waits for it. A curve that still does not reach the end of its
     * session (full disk, or taken over from a backup of an older app that did not wait) is marked, here as well, so the other
     * device's complete one replaces it with the next sync (inbox/vapo-app#141).
     *
     * @throws Exception when a curve cannot be read
     */
    suspend fun export(): HistoryExport {
        val written = document.files.flush()
        val index = document.value
        val curves = index.sessions.filter { it.hasCurve }.mapNotNull { get(it.id) }
        val curveOf = curves.associateBy { it.id }
        val summaries = index.sessions.map { sum ->
            val curve = curveOf[sum.id]
            when {
                curve == null -> sum
                // Saved again since the list was taken
                curve.endedAt > sum.endedAt -> curve.summary().withNoteOf(sum)
                else -> sum.withCurve(curve)
            }
        }
        if (written)
            noteShortCurves(summaries)
        return HistoryExport(summaries, curves, index.deleted)
    }

    /** Takes over how far the curves go from the [checked] summaries, unless the session went on meanwhile. */
    private fun noteShortCurves(checked: List<SessionSummary>) {
        val checkedOf = checked.associateBy { it.id }
        val change = document.update { stored ->
            val sessions = stored.sessions.map { sum ->
                val until = checkedOf[sum.id]?.takeIf { it.endedAt == sum.endedAt && it.hasCurve && sum.hasCurve }?.curveUntil
                if (until == null || until == sum.curveUntil) sum else sum.copy(curveUntil = until)
            }
            if (sessions == stored.sessions) stored else stored.copy(sessions = sessions)
        }
        if (change.new !== change.old)
            document.save()
    }

    /**
     * Adds the sessions of a backup that are missing here (merging a backup, inbox/vapo-app#122); the
     * first of several summaries with the same id wins. A summary whose id is already stored keeps its
     * local version, unless the backup's version ends later: a running session is saved every minute, so
     * an earlier backup may have brought only its first part. Then the longer version replaces it, the
     * local note and rating stay, and of the curves the one that goes further (see [completedBy]). A session that has neither here, and never had, gets those of the
     * backup: after [rebuiltIndex] this is how they come back (inbox/vapo-app#142).
     *
     * A summary keeps its curve only when [curves] holds it; curves without a merged summary are
     * ignored. Afterwards the curve limit ([keepCurves]) is applied and the index written again.
     *
     * Merging also brings back sessions deleted here on purpose: they lose their deletion marker and count
     * as changed now, like a restore ([replaceAll]). It never deletes anything.
     *
     * @return how many sessions were added or completed
     */
    suspend fun mergeIn(summaries: List<SessionSummary>, curves: List<Session>): Int {
        document.files.awaitLoaded()
        val withCurve = curves.distinctBy { it.id }.associateBy { it.id }
        var incoming = emptyMap<String, SessionSummary>()
        var curvesTaken = emptySet<String>()
        val change = document.update { stored ->
            val local = stored.sessions.associateBy { it.id }
            val candidates = summaries.distinctBy { it.id }
                .filter { new -> local[new.id].let { it == null || new.endedAt > it.endedAt || it.lacksNoteOf(new) } }
            incoming = candidates.map { it.takenOver(withCurve, stored.deleted) }.associateBy { it.id }
            curvesTaken = incoming.filterValues { new -> local[new.id].let { it == null || new.curveEnd > it.curveEnd } }.keys
            if (incoming.isEmpty())
                return@update stored
            val kept = stored.sessions.map { old -> incoming[old.id]?.let { old.completedBy(it) } ?: old }
            stored.copy(
                sessions = (kept + (incoming - local.keys).values).sortedByDescending { it.startedAt }.take(MAX_SUMMARIES),
                deleted = stored.deleted.unmarked(incoming.keys),
            ).withinCurveLimit()
        }
        if (incoming.isEmpty())
            return 0
        storeTaken(change, withCurve, curvesTaken)
        return incoming.size
    }

    /** Nobody ever wrote a note or gave stars here, but in [other]. */
    private fun SessionSummary.lacksNoteOf(other: SessionSummary): Boolean =
        changedAt == 0L && note.isEmpty() && rating == 0 && (other.note.isNotEmpty() || other.rating > 0)

    /**
     * The longer version of this session and the one in a backup, [other], with the note and rating given here, if there are any, and
     * the curve that goes further.
     */
    private fun SessionSummary.completedBy(other: SessionSummary): SessionSummary {
        val changed = maxOf(changedAt, other.changedAt)
        return (if (other.endedAt > endedAt) other else this).withCurveOf(if (other.curveEnd > curveEnd) other else this).copy(
            note = note.ifEmpty { other.note },
            rating = if (rating > 0) rating else other.rating,
            changedAt = changed,
            noteAt = (if (note.isEmpty()) other.noteVersion else noteVersion).takeIf { it != changed },
            ratingAt = (if (rating > 0) ratingVersion else other.ratingVersion).takeIf { it != changed },
            replaced = (replaced + other.replaced).distinct().sortedDescending().take(MAX_REPLACED),
        )
    }

    /** Sets the user's [note] and [rating] (0–5) of session [id]; a real change counts as changed now ([SessionSummary.changedAt]). */
    fun annotate(id: String, note: String, rating: Int) {
        val text = note.trim()
        val stars = rating.coerceIn(0, MAX_RATING)
        document.update { stored ->
            stored.copy(
                sessions = stored.sessions.map {
                    if (it.id != id || it.note == text && it.rating == stars) it
                    else it.copy(note = text, rating = stars).changedFrom(it, times.after(it.changedAt))
                },
            )
        }
        document.save()
    }

    /** The session whose note is being typed right now, null = none. */
    private val noteInWork = MutableStateFlow<String?>(null)

    /** The user begins to type the note of session [id]: until [noteDone] the sync does not delete it (inbox/vapo-app#152). */
    fun noteBegun(id: String) {
        noteInWork.value = id
    }

    /**
     * The dialog for the note of session [id] is closed. A note saved in it keeps a session that was deleted on the other device
     * meanwhile and brings it back there; without one the next backup of that device deletes it here.
     */
    fun noteDone(id: String) {
        noteInWork.compareAndSet(id, null)
    }

    /**
     * Saves the note [typed] for session [id] by a user who started from the note [opened]. When another one arrived meanwhile by the
     * sync, its new lines are added, and it stays as it is when nothing was typed (inbox/vapo-app#141).
     */
    fun saveNote(id: String, opened: String, typed: String) {
        val here = summaries.value.firstOrNull { it.id == id } ?: return
        val note = when (opened) {
            here.note -> typed
            typed -> here.note
            else -> typed.trim().withLinesOf(here.note, except = opened)
        }
        annotate(id, note, here.rating)
    }

    /**
     * Syncs the history with the other device's backup ([summaries], [curves], deletion markers [deleted]),
     * unlike [mergeIn] also deleting and overwriting (inbox/vapo-app#128):
     * - A session missing here is added, unless a marker newer than its last change and its end deletes it.
     * - A session known on both sides takes the version that ends later (completing a half session, like
     *   [mergeIn]) and the curve that goes further. The note and rating changed later count; when both devices changed
     *   them, the text of both stays (inbox/vapo-app#141).
     * - A marker of either side deletes the session here when it is newer than the last change and the end
     *   of every version and knew them all; the session [runningId] that is still being recorded is never deleted, nor one whose
     *   note is being typed ([noteBegun]).
     * - The markers of the other device are taken over, also for sessions unknown here; markers that lost
     *   against a newer change are dropped.
     *
     * The times taken over stay as they are (never "now"), so two devices settle instead of outbidding each
     * other. Afterwards the curve limit ([keepCurves]) is applied and the index written again.
     */
    suspend fun syncIn(
        summaries: List<SessionSummary>,
        curves: List<Session>,
        deleted: List<Tombstone>,
        runningId: String? = null,
    ): SyncCount {
        document.files.awaitLoaded()
        val withCurve = curves.distinctBy { it.id }.associateBy { it.id }
        val remote = summaries.distinctBy { it.id }
            .map { it.withCurve(withCurve[it.id]) }
        var curvesTaken = emptySet<String>()
        var count = SyncCount()
        val change = document.update { stored ->
            val local = stored.sessions.map { it.id }.toSet()
            val plan = planSessionSync(stored.sessions, stored.deleted, remote, deleted, setOfNotNull(runningId, noteInWork.value), curveLimit)
            curvesTaken = plan.curves
            count = plan.stored.keys.count { it in local }.let { SyncCount(added = plan.stored.size - it, changed = it, deleted = plan.gone.size) }
            if (plan.isEmpty && plan.markers == stored.deleted) stored
            else stored.copy(sessions = plan.appliedTo(stored.sessions).take(MAX_SUMMARIES), deleted = plan.markers).withinCurveLimit()
        }
        if (change.old === change.new)
            return count
        storeTaken(change, withCurve, curvesTaken)
        return count
    }

    /**
     * The full session with its samples as saved last, null if it has no (readable) curve file.
     *
     * @throws Exception when the file cannot be read right now, e.g. because another program holds it
     */
    suspend fun get(id: String): Session? = document.files.read(fileOf(id))?.let { text -> withContext(coding) { decoded(text) } }

    /** The session in the content [text] of a curve file, null when it is damaged. */
    private fun decoded(text: String): Session? =
        TextInMemory(text).run { decodeOrNull(VapoJson, Session.serializer()) ?: decodeOrNull(TolerantJson, Session.serializer()) }

    /** Like [get], but null also when the file cannot be read right now: for pages, which then say so (inbox/vapo-app#138). */
    suspend fun getOrNull(id: String): Session? = runCatchingCancellable { get(id) }.getOrNull()

    /** Adds or replaces [session] (also used for the session that is still running). */
    fun save(session: Session) {
        val change = document.update { stored ->
            val list = stored.sessions
            // A running session is saved again and again: its note, rating and change time stay. One saved again after it was
            // deleted (e.g. the running one) is back: its marker goes
            val summary = session.summary().let { fresh ->
                list.firstOrNull { it.id == fresh.id }?.let(fresh::withNoteOf) ?: fresh.broughtBack(stored.deleted)
            }
            val all = (listOf(summary) + list.filterNot { it.id == session.id }).sortedByDescending { it.startedAt }
            // The upper limit is a safety net only: the key figures are meant to stay
            stored.copy(sessions = all.take(MAX_SUMMARIES), deleted = stored.deleted.unmarked(listOf(session.id))).withinCurveLimit()
        }
        // An old session beyond the curve limit gets no file
        if (change.new.sessions.any { it.id == session.id && it.hasCurve })
            writeCurve(session)
        removeDroppedCurves(change)
        document.save()
    }

    /**
     * Deletes session [id] and leaves a deletion marker for the history sync. [mark] = false leaves none: the
     * recorder drops a connection without heating this way, which nobody deleted (inbox/vapo-app#128).
     */
    fun delete(id: String, mark: Boolean = true) {
        document.update { stored ->
            val old = stored.sessions.firstOrNull { it.id == id }
            val marker = if (old == null) Tombstone(id, times.after())
            else Tombstone(id, times.after(old.changedAt, old.endedAt), old.versions, until = old.endedAt)
            stored.copy(
                sessions = stored.sessions.filterNot { it.id == id },
                deleted = if (mark) stored.deleted.marked(marker) else stored.deleted,
            )
        }
        document.files.remove(fileOf(id))
        document.save()
    }

    private val _undoable = MutableStateFlow<List<DeletedSession>>(emptyList())

    /** The sessions deleted with [deleteUndoable], oldest first, until [restore] or [forget]; not kept over a restart. */
    val undoable: StateFlow<List<DeletedSession>> = _undoable.asStateFlow()

    /**
     * Deletes session [id] like [delete], but keeps it in memory ([undoable]) so that [restore] can undo it. The
     * deletion is stored at once: if the app ends before the undo, the session stays deleted, as the user wanted.
     *
     * @throws Exception when the curve cannot be read right now; nothing is deleted then
     */
    suspend fun deleteUndoable(id: String) {
        val curve = if (summaries.value.any { it.id == id && it.hasCurve }) document.files.read(fileOf(id)) else null
        val summary = summaries.value.firstOrNull { it.id == id } ?: return
        delete(id)
        val at = deleted.value.firstOrNull { it.id == id }?.at ?: 0
        _undoable.update { it + DeletedSession(summary.copy(hasCurve = curve != null), curve, at) }
    }

    /**
     * Undoes [deleteUndoable]. The session counts as changed after the deletion, so a sync that already carried the
     * deletion to the other device brings the session back there as well. Its note and rating keep their times: they do not beat
     * what was written on the other device since then (inbox/vapo-app#141).
     *
     * When the session is back already, by a sync or a merged backup, the deleted version is brought together with it like that of
     * another device: it may hold a note or curve nobody else has.
     */
    fun restore(session: DeletedSession) {
        forget(session)
        val id = session.summary.id
        val old = session.summary
        var takesCurve = false
        val change = document.update { stored ->
            val here = stored.sessions.firstOrNull { it.id == id }
            val marker = stored.deleted.firstOrNull { it.id == id }?.at ?: 0
            val back = if (here == null) old.changedFrom(old, times.after(session.deletedAt, marker, old.changedAt, old.endedAt))
            else broughtTogether(here, old, curveWanted = true)
            takesCurve = back.takesCurveOf(old, here)
            if (back == here) stored
            else stored.copy(
                sessions = (stored.sessions.filterNot { it.id == id } + back).sortedByDescending { it.startedAt },
                deleted = stored.deleted.unmarked(listOf(id)),
            ).withinCurveLimit()
        }
        if (change.old === change.new)
            return
        // A session saved since the deletion may have moved the oldest curve into the limit; it is beyond it again now
        removeDroppedCurves(change)
        if (takesCurve && session.curve != null && change.new.sessions.any { it.id == id && it.hasCurve })
            document.files.put(fileOf(id)) { session.curve }
        document.save()
    }

    /** The time to undo the deletion of [session] is over: its curve is dropped from memory. */
    fun forget(session: DeletedSession) = _undoable.update { list -> list.filterNot { it === session } }

    private fun fileOf(id: String) = CURVE_PREFIX + id + CURVE_SUFFIX

    companion object {
        const val INDEX = "sessions.json"
        private const val INDEX_VERSION = 1
        private const val CURVE_PREFIX = "session-"
        private const val CURVE_SUFFIX = ".json"

        /** Default, lowest and highest limit of the sessions that keep their curve. */
        const val DEFAULT_KEEP_CURVES = 200
        const val MIN_KEEP_CURVES = 20
        const val MAX_KEEP_CURVES = 1_000

        /** Upper limit of stored summaries (years of daily use; protects against a runaway index). */
        const val MAX_SUMMARIES = 20_000
    }
}
