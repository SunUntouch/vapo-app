package sunny.app.sb.vapo.workflow

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.syncBalloon
import sunny.app.sb.vapo.storage.ChangeTimes
import sunny.app.sb.vapo.storage.DamagedFiles
import sunny.app.sb.vapo.storage.StorageProblems
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.StoredDocument
import sunny.app.sb.vapo.storage.SyncCount
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.storage.TolerantList
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.storage.marked
import sunny.app.sb.vapo.storage.mergedTombstones
import sunny.app.sb.vapo.storage.syncDeletes
import sunny.app.sb.vapo.storage.unmarked
import sunny.app.sb.vapo.util.realtimeMillis

/**
 * A workflow just deleted by the user, so [WorkflowRepository.restore] can bring it back.
 *
 * @property before the ids of the workflows that stood before it in the own order
 * @property offeredSince when it was deleted, by the monotonic clock, for how long the undo is offered
 */
data class DeletedWorkflow(val workflow: Workflow, val before: List<String>, val offeredSince: Long = realtimeMillis()) {
    /** Its place in [order] now: behind the nearest workflow it stood behind that is still there. */
    internal fun placeIn(order: List<String>): Int =
        1 + (before.asReversed().firstNotNullOfOrNull { id -> order.indexOf(id).takeIf { it >= 0 } } ?: -1)
}

/**
 * Stores the workflows as a JSON file ([FILE]) in the [TextStore].
 * On the very first start (file missing) the [defaults] are created; the app passes the example
 * workflows in the current language.
 *
 * Every change by the user sets [Workflow.changedAt]; a deletion by the user leaves a marker ([deleted]) for the
 * history sync with the other device ([syncIn], inbox/vapo-app#128).
 *
 * A change made before [load] has finished is applied to the loaded workflows, see [StoredDocument].
 */
class WorkflowRepository(
    store: TextStore,
    scope: CoroutineScope,
    private val defaults: () -> List<Workflow> = { DefaultWorkflows.all(En) },
    /** Wall clock for "last used", change times and deletion markers (injectable for tests). */
    private val clock: () -> Long = { sunny.app.sb.vapo.util.currentTimeMillis() },
    /** Keeps a damaged file before the defaults are written over it (inbox/vapo-app#100). */
    damaged: DamagedFiles = DamagedFiles(store),
    /** Told when reading or saving fails (inbox/vapo-app#138). */
    problems: StorageProblems = StorageProblems(),
    /** This device is the PC, see [ChangeTimes]. */
    onPc: Boolean = false,
) {
    private val times = ChangeTimes(clock, onPc)

    /** File format with a version number for later migrations. */
    @Serializable
    private data class FileFormat(
        val version: Int = FILE_VERSION,
        @Serializable(with = TolerantList::class) val workflows: List<Workflow>,
        /** Deletion markers (inbox/vapo-app#128); missing in older files. */
        val deleted: List<Tombstone> = emptyList(),
    )

    private val document = StoredDocument(
        store, scope, StoredData.Workflows, FILE, FileFormat(workflows = emptyList()), FileFormat.serializer(), damaged, problems,
    )

    val workflows: StateFlow<List<Workflow>> = document.view { it.workflows }

    /** Markers of the workflows the user deleted (id + time only), for the history sync. */
    val deleted: StateFlow<List<Tombstone>> = document.view { it.deleted }

    /** Loads the stored workflows. A corrupt file yields the defaults instead of a crash and is set aside first. */
    suspend fun load() {
        var created = false
        document.load(
            fresh = { FileFormat(workflows = defaults()).also { created = true } },
            // No markers either: a damaged file deletes nothing on the other device
            reset = { FileFormat(workflows = defaults()) },
            isNewer = { it.version > FILE_VERSION },
            // Target changes behind the end of their pump/balloon step (stored by older versions)
            // are moved into the step, otherwise they would never be sent
            migrate = { stored -> stored.copy(version = FILE_VERSION, workflows = stored.workflows.map { it.withDuringInRange() }) },
        )
        if (created)
            document.saveNow()
    }

    /** Waits until every change is on the disk; false = that failed, it is tried again later. */
    suspend fun flush(): Boolean = document.files.flush()

    fun get(id: String): Workflow? = workflows.value.firstOrNull { it.id == id }

    /**
     * Replaces all workflows (restoring a backup). Sets no new deletion markers; a restored workflow that was
     * deleted here loses its marker and counts as changed now, so the old marker does not delete it again.
     *
     * @param markers the deletion markers in the backup: they stay in force, or the sync would bring those workflows back
     * @param keep whether a workflow stays as it is here instead of the version in the backup (null = it is not in there)
     */
    fun replaceAll(
        replacement: List<Workflow>,
        markers: List<Tombstone> = emptyList(),
        keep: (here: Workflow, inBackup: Workflow?) -> Boolean = { _, _ -> false },
    ) = change { stored ->
        val inBackup = replacement.associateBy { it.id }
        val kept = stored.workflows.filter { keep(it, inBackup[it.id]) }.associateBy { it.id }
        stored.copy(
            workflows = replacement.map { kept[it.id] ?: it.takenOver(stored.deleted) } + (kept - inBackup.keys).values,
            deleted = mergedTombstones(stored.deleted, markers).unmarked(inBackup.keys + kept.keys),
        )
    }

    /** This workflow from outside, ready for the own list. */
    private fun Workflow.takenOver(markers: List<Tombstone>): Workflow = withDuringInRange().broughtBack(markers)

    /** This workflow, changed now when it was deleted here ([markers]): later than the marker, so that one does not delete it again. */
    private fun Workflow.broughtBack(markers: List<Tombstone>): Workflow =
        markers.firstOrNull { it.id == id }?.let { changedFrom(this, times.after(it.at, changedAt)) } ?: this

    /** [incoming] with those deleted here counted as changed now, like the functions that take workflows over do it. */
    fun broughtBack(incoming: List<Workflow>): List<Workflow> = incoming.map { it.broughtBack(deleted.value) }

    /**
     * Appends the workflows of [incoming] whose id is missing here (merging a backup, inbox/vapo-app#122);
     * workflows with a known id keep their local version, the first of several with the same id wins.
     * Workflows deleted here come back on purpose: they lose their marker and count as changed now.
     *
     * An example nobody touched here ([DefaultWorkflows.isUntouched]) counts as missing: every new installation
     * creates the examples under the same ids, so the user's edited version would be left out. It takes the place of
     * the example (inbox/vapo-app#139).
     *
     * @return how many workflows were added
     */
    fun mergeIn(incoming: List<Workflow>): Int {
        var added = 0
        val change = document.update { stored ->
            val (untouched, own) = stored.workflows.partition(DefaultWorkflows::isUntouched)
            val known = own.map { it.id }.toSet()
            val examples = untouched.map { it.id }.toSet()
            val candidates = incoming.distinctBy { it.id }
                .filter { it.id !in known && !(it.id in examples && DefaultWorkflows.isUntouched(it)) }
            added = candidates.size
            if (candidates.isEmpty())
                return@update stored
            val taken = candidates.associate { it.id to it.takenOver(stored.deleted) }
            stored.copy(
                workflows = stored.workflows.map { taken[it.id] ?: it } + (taken - examples).values,
                deleted = stored.deleted.unmarked(taken.keys),
            )
        }
        if (change.new !== change.old)
            document.save()
        return added
    }

    /**
     * Adds [workflow] or replaces the workflow with the same id. The usage statistics are kept from
     * the stored version, as the editor may have opened it before the last run. A fully locked
     * workflow is not replaced. The workflow counts as changed now ([Workflow.changedAt]); one saved again
     * after its deletion loses the deletion marker.
     */
    fun save(workflow: Workflow) {
        change { stored ->
            val list = stored.workflows
            val index = list.indexOfFirst { it.id == workflow.id }
            val old = list.getOrNull(index)
            val saved = when {
                old == null -> list + workflow.addedAfter(stored.deleted)
                !old.canEdit -> list
                else -> list.toMutableList().also {
                    it[index] = workflow.copy(runCount = old.runCount, lastRunAt = old.lastRunAt).changedFrom(old, times.after(old.changedAt))
                }
            }
            stored.copy(workflows = saved, deleted = stored.deleted.unmarked(listOf(workflow.id)))
        }
    }

    /** This workflow, which is not in the list, as changed now; when it was deleted here ([markers]), later than that. */
    private fun Workflow.addedAfter(markers: List<Tombstone>): Workflow {
        val at = times.after(changedAt, markers.firstOrNull { it.id == id }?.at ?: 0)
        return if (changedAt == 0L) withoutTimes().copy(changedAt = at) else changedFrom(this, at)
    }

    /**
     * Saves what the user made in the editor out of the version [opened] ([edited], built on the version stored now). When the
     * content was replaced meanwhile, by the sync or by restoring a backup, or the workflow was locked, both have to stay: the
     * edits become a workflow of their own with [copySuffix] in the name. The stored version keeps the id, because the other
     * device has it under that id, too. A workflow deleted meanwhile comes back with the edits.
     *
     * @return the workflow that holds the edits now; it has another id than [opened] when it is a copy
     */
    fun saveEdit(opened: Workflow, edited: Workflow, copySuffix: String): Workflow {
        val stored = get(edited.id)
        val typed = !edited.hasContentOf(opened)
        val replacedMeanwhile = stored != null && stored.contentVersion != opened.contentVersion && !stored.hasContentOf(opened)
        val saved = when {
            // The edits are a version of their own that the deletion does not cover
            stored == null -> if (opened.changedAt == 0L) edited else edited.changedFrom(opened, opened.changedAt + 1)
            edited.hasContentOf(stored) -> edited
            replacedMeanwhile && !typed -> return stored
            replacedMeanwhile || typed && !stored.canEdit -> edited.freshCopy(copySuffix)
            else -> edited
        }
        save(saved)
        return get(saved.id) ?: saved
    }

    /**
     * Deletes the workflow unless it is protected; returns the deleted workflow (for "undo"). [mark] = false
     * leaves no deletion marker (clean-up of the guided tour, which the other device never saw).
     */
    fun delete(id: String, mark: Boolean = true): Workflow? {
        val target = get(id)?.takeIf { it.canDelete } ?: return null
        lastDeletedIndex = workflows.value.indexOf(target)
        change { stored ->
            val old = stored.workflows.firstOrNull { it.id == id } ?: target
            stored.copy(
                workflows = stored.workflows.filterNot { it.id == id },
                deleted = if (mark) stored.deleted.marked(Tombstone(id, times.after(old.changedAt), old.versions)) else stored.deleted,
            )
        }
        return target
    }

    /** Where the last deleted workflow stood, so [restore] puts it back in its place. */
    private var lastDeletedIndex = -1

    /**
     * Puts a deleted workflow back ("undo"), at its old place in the own order. It loses its deletion marker
     * and counts as changed now, so a marker that already reached the other device does not delete it again.
     *
     * When it is back already, because the sync brought a version changed on the other device, the deleted one is brought together
     * with it like that of another device. It may hold changes nobody else has: then one of the two stays as a copy whose name ends in
     * [copySuffix] (inbox/vapo-app#152).
     */
    fun restore(workflow: Workflow, copySuffix: String = " (copy)") = change { stored ->
        val list = stored.workflows
        val current = list.firstOrNull { it.id == workflow.id }
        if (current == null) {
            val back = workflow.addedAfter(stored.deleted)
            stored.copy(
                workflows = list.toMutableList().also { it.add(lastDeletedIndex.coerceIn(0, it.size), back) },
                deleted = stored.deleted.unmarked(listOf(back.id)),
            )
        } else {
            // Unless the current version was made from the deleted one, the deleted one must not just disappear
            val conflicts = WorkflowConflicts(copySuffix, copySuffix, first = workflow.contentVersion !in current.replaced)
            val synced = broughtTogether(here = workflow, there = current, conflicts)
            val copy = synced.keptCopy(conflicts, taken = { id -> list.any { it.id == id } }, deleted = { id -> stored.deleted.any { it.id == id } })
            stored.copy(workflows = list.map { if (it === current) synced.result else it } + listOfNotNull(copy))
        }
    }

    private val _undoable = MutableStateFlow<List<DeletedWorkflow>>(emptyList())

    /** The workflows of [deleteUndoable] the user can still get back, oldest first; empty after a restart. */
    val undoable: StateFlow<List<DeletedWorkflow>> = _undoable.asStateFlow()

    /** Deletes the workflow like [delete], but keeps it in memory ([undoable]). False = it is protected. */
    fun deleteUndoable(id: String): Boolean {
        // With those that can still come back, so that the places fit whichever of them does
        val order = _undoable.value.fold(ids()) { ids, other -> ids.toMutableList().also { it.add(other.placeIn(ids), other.workflow.id) } }
        val removed = delete(id) ?: return false
        _undoable.update { it + DeletedWorkflow(removed, order.takeWhile { other -> other != id }) }
        return true
    }

    private fun ids() = workflows.value.map { it.id }

    /** Undoes one [deleteUndoable]: puts the workflow back in its place, or brings it together with one that is back already, see the other [restore]. */
    fun restore(deleted: DeletedWorkflow, copySuffix: String = " (copy)") {
        lastDeletedIndex = deleted.placeIn(ids())
        restore(deleted.workflow, copySuffix)
        forget(deleted)
    }

    /** The user does not want [deleted] back any more. */
    fun forget(deleted: DeletedWorkflow) = _undoable.update { it - deleted }

    /** A balloon was measured, renamed or got a new margin: all steps linked to it follow. */
    fun syncBalloon(profile: sunny.app.sb.vapo.settings.BalloonProfile) = modify { list -> list.map { it.syncBalloon(profile) } }

    /** ⭐ on/off (allowed for every lock level). */
    fun setFavorite(id: String, on: Boolean) = mark(id) { it.copy(favorite = on) }

    fun setLock(id: String, lock: WorkflowLock) = mark(id) { it.copy(lock = lock) }

    /** A change by the user that leaves the content as it is. */
    private fun mark(id: String, block: (Workflow) -> Workflow) =
        changeOne(id) { block(it).changedFrom(it, times.after(it.changedAt)) }

    /** Counts a start of the workflow and remembers when it happened. */
    fun recordRun(id: String) = changeOne(id) { it.copy(runCount = it.runCount + 1, lastRunAt = clock()) }

    private fun changeOne(id: String, block: (Workflow) -> Workflow) = modify { list ->
        list.map { if (it.id == id) block(it) else it }
    }

    /**
     * Swaps the places of workflows [a] and [b] in the stored ("own") order. The list arrows swap with
     * the neighbour that is visible, so moving also works while the list is filtered or reversed.
     */
    fun swap(a: String, b: String) = modify { list ->
        val i = list.indexOfFirst { it.id == a }
        val j = list.indexOfFirst { it.id == b }
        if (i < 0 || j < 0 || i == j) list
        else list.toMutableList().also { it[i] = list[j]; it[j] = list[i] }
    }

    /** Copy with a new id, e.g. as a template for a variant. [nameSuffix] e.g. " (copy)". */
    fun duplicate(id: String, nameSuffix: String) {
        val original = get(id) ?: return
        save(original.freshCopy(nameSuffix))
    }

    /** A copy under a new id, which starts fresh: unlocked, no star, no statistics, never changed. */
    private fun Workflow.freshCopy(nameSuffix: String): Workflow = copy(
        id = Workflow.newId(),
        name = name + nameSuffix,
        favorite = false,
        lock = WorkflowLock.None,
        runCount = 0,
        lastRunAt = null,
    ).withoutTimes()

    /**
     * Syncs the workflows with the other device's backup ([incoming], deletion markers [deleted]), unlike
     * [mergeIn] also deleting and overwriting (inbox/vapo-app#128):
     * - For a workflow known on both sides see [broughtTogether]: a version made from the other one wins; when both
     *   devices changed it, the later one wins and the other one stays as a copy ([conflicts]), which counts as added.
     * - A workflow missing here is appended to the own order (which stays per device), unless a newer
     *   marker deletes it.
     * - A marker of either side newer than the workflow's last change deletes it here ([syncDeletes]), except a
     *   workflow protected here against deleting ([Workflow.canDelete]) and content or a lock the marker did not know
     *   ([Tombstone.knew]), which were changed on one device while the workflow was deleted on the other.
     * - The markers of the other device are taken over, also for workflows unknown here.
     *
     * The caller links the balloon steps first ([sunny.app.sb.vapo.settings.linkedTo]). Times taken
     * over stay as they are, so two devices settle instead of outbidding each other.
     */
    fun syncIn(incoming: List<Workflow>, deleted: List<Tombstone>, conflicts: WorkflowConflicts = WorkflowConflicts()): SyncCount {
        var count = SyncCount()
        val change = document.update { stored -> stored.synced(incoming, deleted, conflicts).also { count = it.second }.first }
        if (change.new !== change.old)
            document.save()
        return count
    }

    /** What [syncIn] makes of these workflows, and the count; the same object when nothing changes. */
    private fun FileFormat.synced(incoming: List<Workflow>, deletedThere: List<Tombstone>, conflicts: WorkflowConflicts): Pair<FileFormat, SyncCount> {
        val localIds = workflows.map { it.id }.toSet()
        val remote = incoming.distinctBy { it.id }.map { it.withDuringInRange() }.associateBy { it.id }
        val markers = mergedTombstones(deleted, deletedThere)
        val markerOf = markers.associateBy { it.id }
        val deletedHere = deleted.map { it.id }.toSet()
        var changed = 0
        var gone = 0
        val copies = mutableListOf<Workflow>()
        val kept = workflows.mapNotNull { here ->
            if (markerOf[here.id].deletes(here, remote[here.id]))
            {
                gone++
                return@mapNotNull null
            }
            val synced = remote[here.id]?.let { there -> broughtTogether(here, there, conflicts) } ?: return@mapNotNull here
            synced.keptCopy(conflicts, taken = { it in localIds || it in remote }, deleted = { it in markerOf })?.let { copies += it }
            if (synced.result != here)
                changed++
            synced.result
        }
        val added = remote.values.filter { it.id !in localIds && !markerOf[it.id].deletes(null, it, it.id in deletedHere) }
        val all = kept + copies + added
        val alive = all.map { it.id }.toSet()
        val result = copy(workflows = all, deleted = markers.filter { it.id !in alive })
        return (if (result == this) this else result) to SyncCount(added = added.size + copies.size, changed = changed, deleted = gone)
    }

    /**
     * Whether this marker deletes the workflow known as [here] and [there]: later than the last change of each, and none has content
     * or a lock the user did not know when deleting. [deletedHere] = the marker was set on this device.
     */
    private fun Tombstone?.deletes(here: Workflow?, there: Workflow?, deletedHere: Boolean = false): Boolean {
        val versions = listOfNotNull(here, there)
        return this != null && here?.canDelete != false && syncDeletes(at, versions.maxOf { it.changedAt }, deletedHere) &&
            versions.all { knew(it.contentVersion) && knew(it.lockVersion) }
    }

    /**
     * The copy of the version that lost, null when there is none to keep or it exists already ([taken]). One the user has [deleted]
     * does not come back from the other device's file, which is read again and again; a version replaced here is always kept.
     */
    private fun SyncedWorkflow.keptCopy(conflicts: WorkflowConflicts, taken: (String) -> Boolean, deleted: (String) -> Boolean): Workflow? {
        val lost = loser ?: return null
        val copy = lost.asConflictCopy(if (loserIsThere) conflicts.otherSuffix else conflicts.ownSuffix)
        return when {
            taken(copy.id) -> null
            !deleted(copy.id) -> copy
            loserIsThere -> null
            else -> copy.copy(id = Workflow.newId())
        }
    }

    private fun modify(block: (List<Workflow>) -> List<Workflow>) = change { it.copy(workflows = block(it.workflows)) }

    /** Changes and stores workflows and markers; before loading [block] runs a second time, on the loaded ones. */
    private fun change(block: (FileFormat) -> FileFormat) {
        document.update(block)
        document.save()
    }

    companion object {
        const val FILE = "workflows.json"
        private const val FILE_VERSION = 1
    }
}

/**
 * Counts every start of a workflow in [repo] (for "last used" and the usage counter): each change
 * from "not running" to "running" is one start, the steps in between are not.
 *
 * @param skip true = this start is not counted (a run during the guided tour, #18)
 */
fun CoroutineScope.trackWorkflowRuns(runner: WorkflowRunner, repo: WorkflowRepository, skip: () -> Boolean = { false }) = launch {
    var runningId: String? = null
    runner.state.collect { st ->
        val id = (st as? RunState.Running)?.workflow?.id
        if (id != null && id != runningId && !skip())
            repo.recordRun(id)
        runningId = id
    }
}
