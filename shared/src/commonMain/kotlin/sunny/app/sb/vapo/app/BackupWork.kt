package sunny.app.sb.vapo.app

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.StorageProblems
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.storage.TooLargeException
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.storage.patiently
import sunny.app.sb.vapo.storage.withLargeText
import sunny.app.sb.vapo.usage.UsageTracker
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository

/** What the user started on the backup page. */
@Serializable
enum class BackupTask { Create, Merge, Replace }

/** What a backup never holds and has to be set up once more on a new installation. */
enum class SetUpAgain { Safety, AutoBackup, Sync }

/**
 * A finished backup waiting for the "save as" dialog; [saved] is reported once the file is completely written. The [text] is made
 * only then, so a large history is not in memory twice.
 */
class BackupExport(val fileName: String, val text: JsonText<Backup>, val saved: AppMessage)

/** What the UI shows of [BackupWork]. */
sealed interface BackupWorkState {
    data object Idle : BackupWorkState

    data class Running(val task: BackupTask) : BackupWorkState

    /** [task] ended without having changed anything; [detail] = the technical reason, unless it was too little memory ([outOfMemory]). */
    data class Failed(val task: BackupTask, val detail: String, val outOfMemory: Boolean = false) : BackupWorkState

    /** A restore was interrupted several times and is given up: it may be incomplete. Told until the user has seen it. */
    data object GaveUp : BackupWorkState

    /** An interrupted restore cannot go on in this run of the app, because a file cannot be read; the next start tries again. */
    data object Waiting : BackupWorkState

    /** Restored, but [data] could not be written yet; the app keeps trying. */
    data class NotSaved(val data: Set<StoredData>) : BackupWorkState

    /** Restored on a device that held nothing yet; [what] is still switched off there. */
    data class Restored(val what: Set<SetUpAgain>) : BackupWorkState
}

/**
 * Creates full backups and restores them (inbox/vapo-app#139), in a scope that lives as long as the app: turning the phone,
 * switching Bluetooth off or leaving the page ends the UI, but no longer the work. The UI only shows [state].
 *
 * **All or nothing.** A restore touches several files (settings, workflows, history index, one file per curve, usage
 * statistics). Before the first of them the whole backup is written into one file, [JOURNAL]. If that fails, e.g. on a
 * full disk, nothing has changed. From then on an interruption (the app swiped away, the battery empty) is made good by
 * [resume] at the next start, which carries out the rest. So there is always the old or the new state, never curves
 * without an index. [PROGRESS] lists what is on the disk already: that is not done twice, because the user may have gone
 * on using the app meanwhile. In the parts that are done again, what is newer than the restore stays ([Former]).
 *
 * Success is only reported when everything is on the disk. Until then [restoring] is true and neither the automatic backup
 * nor the sync runs: they would read curves that are not written yet.
 *
 * All functions are called on the app's main scope [scope].
 *
 * @param own the kind of this device: a file saved into the shared folder must not pass for one of the other device
 */
class BackupWork(
    private val own: BackupSource,
    private val store: TextStore,
    private val scope: CoroutineScope,
    private val settings: SettingsRepository,
    private val workflows: WorkflowRepository,
    private val sessions: SessionRepository,
    private val usage: UsageTracker,
    private val problems: StorageProblems,
    private val report: (AppMessage) -> Unit,
    private val clock: () -> Long = { currentTimeMillis() },
) {
    /** A restore under way. */
    @Serializable
    private class Journal(
        val task: BackupTask,
        val backup: Backup,
        /** The device held nothing of the user's own before. */
        val emptyDevice: Boolean,
        val former: Former,
    )

    /**
     * What was here when the restore began. Whatever is different from that and from the backup was recorded or changed
     * since then, e.g. while the restore waited for a file, and stays. Told by comparing with the state before and not
     * by the time of the restore: the clock may have been set back in between.
     */
    @Serializable
    private class Former(
        val sessions: Map<String, Stamp>,
        /** Sessions that had a curve file, see [SessionRepository.replaceAll]. */
        val curves: List<String>,
        /** Workflow ids with [Workflow.changedAt]. */
        val workflows: Map<String, Long>,
        val balloons: Set<String>,
    ) {
        fun isNewer(here: SessionSummary, inBackup: SessionSummary?): Boolean = sessions[here.id] != Stamp(here) &&
            (inBackup == null || here.endedAt > inBackup.endedAt || here.changedAt > inBackup.changedAt)

        fun isNewer(here: Workflow, inBackup: Workflow?): Boolean =
            workflows[here.id] != here.changedAt && (inBackup == null || here.changedAt > inBackup.changedAt)

        /** The settings of [backup] over the [current] ones, with the balloons made since then. */
        fun restore(backup: Backup, current: AppSettings): AppSettings {
            val restored = backup.restoredOver(current)
            val known = balloons + restored.balloons.map { it.id }
            return restored.copy(balloons = restored.balloons + current.balloons.filter { it.id !in known })
        }
    }

    /** Tells whether a session went on ([endedAt]) or was edited ([changedAt]). */
    @Serializable
    private data class Stamp(val endedAt: Long, val changedAt: Long) {
        constructor(session: SessionSummary) : this(session.endedAt, session.changedAt)
    }

    /** How far the restore of the [Journal] is; written before it, so it never belongs to an earlier one. */
    @Serializable
    private data class Progress(
        val saved: Set<StoredData> = emptySet(),
        /** How often a start took it up again, see [MAX_RESUMES]. */
        val resumes: Int = 0,
    )

    private val _state = MutableStateFlow<BackupWorkState>(BackupWorkState.Idle)
    val state: StateFlow<BackupWorkState> = _state.asStateFlow()

    private val _restoring = MutableStateFlow(false)

    /** A restore is under way and not completely on the disk. */
    val restoring: StateFlow<Boolean> = _restoring.asStateFlow()

    private val _export = MutableStateFlow<BackupExport?>(null)

    /** Set until the UI has opened the "save as" dialog ([exportTaken]); it may be away for a moment. */
    val export: StateFlow<BackupExport?> = _export.asStateFlow()

    private val _ready = MutableStateFlow(false)

    /** All data is loaded ([resume] has run): only then it is known whether this device [isEmpty]. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private var job: Job? = null

    /** Data that could not be written yet, for a user who tries again meanwhile. */
    private var unsaved: Set<StoredData> = emptySet()

    /** An interrupted restore cannot go on before the next start ([BackupWorkState.Waiting]). */
    private var waiting = false

    /** Nothing of the user's own is here, so "Replace" is what restoring should do. */
    val isEmpty: Boolean get() = holdsNothingOwn(settings.settings.value, workflows.workflows.value, sessions.summaries.value)

    fun exportTaken() {
        _export.value = null
    }

    /** The user has seen the result (a running task cannot be dismissed). */
    fun dismiss() {
        val seen = _state.value
        if (seen is BackupWorkState.Running)
            return
        _state.value = BackupWorkState.Idle
        if (seen == BackupWorkState.GaveUp)
            scope.launch { ignoringFailure { store.delete(GAVE_UP) } }
    }

    /** Collects everything into a backup and offers it as [export]. */
    fun create() = start(BackupTask.Create) {
        val now = clock()
        val backup = try {
            // Several MB with a long history: off the UI thread
            withContext(Dispatchers.Default) {
                withLargeText { Backup.create(now, settings.settings.value, workflows.workflows.value, sessions, workflows.deleted.value, own, usage.stats.value) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = failed(BackupTask.Create, e)
            return@start
        }
        val saved = AppMessage.BackupSaved(backup.sessions.size, backup.workflows.size, backup.settings.balloons.size)
        _export.value = BackupExport(Backup.fileName(now, own), backup.text, saved)
        _state.value = BackupWorkState.Idle
    }

    /** Replaces everything by [backup], except what belongs to this device ([Backup.restoredOver]). */
    fun replace(backup: Backup) = restore(BackupTask.Replace, backup)

    /** Adds what is missing here from [backup] ([Backup.mergeInto]). */
    fun merge(backup: Backup) = restore(BackupTask.Merge, backup)

    private fun restore(task: BackupTask, backup: Backup) = start(task) {
        _restoring.value = true
        val journal = Journal(
            task,
            backup.broughtBack(),
            emptyDevice = isEmpty,
            former = Former(
                sessions = sessions.summaries.value.associate { it.id to Stamp(it) },
                curves = sessions.summaries.value.filter { it.hasCurve }.map { it.id },
                workflows = workflows.workflows.value.associate { it.id to it.changedAt },
                balloons = settings.settings.value.balloons.map { it.id }.toSet(),
            ),
        )
        try {
            write(PROGRESS, Progress.serializer(), Progress())
            write(JOURNAL, Journal.serializer(), journal)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            finishFiles()
            _state.value = failed(task, e)
            _restoring.value = false
            return@start
        }
        carryOut(journal, Progress())
    }

    /** Runs [block] as the only task, unless data is missing in this run of the app: then the user is told that once more. */
    private fun start(task: BackupTask, block: suspend () -> Unit) {
        if (job?.isActive == true) {
            // Still trying to write the last restore
            if (unsaved.isNotEmpty())
                _state.value = BackupWorkState.NotSaved(unsaved)
            return
        }
        if (!problems.complete) {
            problems.remind()
            return
        }
        if (waiting) {
            _state.value = BackupWorkState.Waiting
            return
        }
        _state.value = BackupWorkState.Running(task)
        job = scope.launch { block() }
    }

    /**
     * Finishes a restore that was interrupted. Call it once at start when everything is loaded, before anything reads
     * the data (automatic backup, sync).
     */
    suspend fun resume() {
        takeUp()
        // Not told yet: the start that gave up may have been one without a UI (widget, tile)
        if (_state.value == BackupWorkState.Idle && ignoringFailure { store.read(GAVE_UP) } != null)
            _state.value = BackupWorkState.GaveUp
        _ready.value = true
    }

    private suspend fun takeUp() {
        val stored = ignoringFailure { store.read(PROGRESS) }
        val found = lookForJournal()
        if (found == Found.Nothing) {
            // The app ended while the journal was written, before anything was changed
            if (stored != null)
                finishFiles()
            return
        }
        // Restoring over data that is not there would lose what it holds
        if (!problems.complete) {
            // When no file at all can be read, nothing says that there is a restore
            if (found == Found.Journal || stored != null)
                waitForNextStart()
            return
        }
        val progress = stored?.let { runCatching { VapoJson.decodeFromString(Progress.serializer(), it) }.getOrNull() } ?: Progress()
        val next = progress.copy(resumes = progress.resumes + 1)
        // It fails every time, maybe it even ends the app: rather an incomplete restore than an app that does not start
        if (next.resumes > MAX_RESUMES)
            return giveUp()
        // Counted before the journal is taken apart, which may be what ends the app
        ignoringFailure { write(PROGRESS, Progress.serializer(), next) }
        if (found == Found.Unreadable)
            return waitForNextStart()
        val journal = readJournal() ?: return
        _restoring.value = true
        apply(journal, next)
        job = scope.launch { save(journal, next, merged = null) }
    }

    /** The [JOURNAL], read piece by piece like a backup. Null when that is not possible: then the restore is given up or waits. */
    @Suppress("SwallowedException") // the user is told what it means
    private suspend fun readJournal(): Journal? = try {
        withContext(Dispatchers.Default) { withLargeText { store.open(JOURNAL)?.decode(VapoJson, Journal.serializer()) } }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalArgumentException) {
        // Damaged for good
        giveUp()
        null
    } catch (e: Exception) {
        // In use, or the memory was not enough this time
        waitForNextStart()
        null
    }

    /** Nothing may copy the half restored data until then, so [restoring] stays set. */
    private fun waitForNextStart() {
        waiting = true
        _restoring.value = true
        _state.value = BackupWorkState.Waiting
    }

    /** Ends the restore for good. Without the note [GAVE_UP] the journal stays, so that the next start tells it again. */
    private suspend fun giveUp() {
        _state.value = BackupWorkState.GaveUp
        if (ignoringFailure { store.write(GAVE_UP, "{}") } != null)
            finishFiles()
    }

    private enum class Found { Nothing, Journal, Unreadable }

    /** Whether there is a [JOURNAL]. An empty one is none. */
    private suspend fun lookForJournal(): Found {
        val start = ignoringFailure { patiently { withContext(Dispatchers.Default) { store.open(JOURNAL)?.start(1).orEmpty() } } }
        return when (start) {
            null -> Found.Unreadable
            "" -> Found.Nothing
            else -> Found.Journal
        }
    }

    private suspend fun carryOut(journal: Journal, progress: Progress) = save(journal, progress, apply(journal, progress))

    /** Changes the data in memory (and starts saving it), except what [progress] lists; returns what a merge added. */
    private suspend fun apply(journal: Journal, progress: Progress): MergeResult? {
        val backup = journal.backup
        if (journal.task == BackupTask.Merge)
            return backup.without(progress.saved).mergeInto(settings, workflows, sessions)
        // Not counted as setting changes: the user did not choose them one by one
        if (StoredData.Settings !in progress.saved)
            settings.updateUncounted { journal.former.restore(backup, it) }
        if (StoredData.Workflows !in progress.saved)
            workflows.replaceAll(backup.workflows, backup.deletedWorkflows, journal.former::isNewer)
        if (StoredData.Usage !in progress.saved && backup.usage != null)
            usage.restore(backup.usage)
        if (StoredData.History !in progress.saved)
            sessions.replaceAll(backup.sessions, backup.curves, backup.deletedSessions, journal.former.curves, journal.former::isNewer)
        return null
    }

    /** Waits until everything is on the disk, as long as it takes, and only then ends the restore and reports it. */
    private suspend fun save(journal: Journal, progress: Progress, merged: MergeResult?) {
        var saved = progress.saved
        var attempt = 0
        while (true)
        {
            saved = saved + StoredData.entries.filter { it !in saved && flush(it) }
            unsaved = StoredData.entries.toSet() - saved
            ignoringFailure { write(PROGRESS, Progress.serializer(), progress.copy(saved = saved)) }
            if (unsaved.isEmpty())
                break
            // A file held by a virus scanner for a moment is no news
            attempt++
            if (attempt == 2)
                _state.value = BackupWorkState.NotSaved(unsaved)
            delay(if (attempt == 1) FIRST_RETRY_MS else RETRY_MS)
        }
        finishFiles()
        _restoring.value = false
        tellResult(journal, merged)
    }

    private fun tellResult(journal: Journal, merged: MergeResult?) {
        val open = if (journal.emptyDevice && journal.task == BackupTask.Replace) stillOff(settings.settings.value) else emptySet()
        _state.value = if (open.isEmpty()) BackupWorkState.Idle else BackupWorkState.Restored(open)
        if (merged != null)
            report(AppMessage.BackupMerged(merged.sessions, merged.workflows, merged.balloons))
        else if (open.isEmpty() && journal.task == BackupTask.Replace)
            report(AppMessage.BackupRestored)
    }

    private fun stillOff(now: AppSettings): Set<SetUpAgain> = buildSet {
        if (!now.safety.maxTargetOn && !now.safety.heatWarnOn)
            add(SetUpAgain.Safety)
        if (!now.autoBackup.ready)
            add(SetUpAgain.AutoBackup)
        if (!now.autoBackup.syncReady)
            add(SetUpAgain.Sync)
    }

    /** Whether all changes of [data] are on the disk. */
    private suspend fun flush(data: StoredData): Boolean = when (data) {
        StoredData.Settings -> settings.flush()
        StoredData.Workflows -> workflows.flush()
        StoredData.History -> sessions.flush()
        // The user was told at start that these counts are not saved in this run of the app
        StoredData.Usage -> StoredData.Usage in problems.unreadable.value || usage.flush()
    }

    /** What the user deleted here and gets back counts as changed now, already in the journal: a repetition no longer knows it. */
    private fun Backup.broughtBack(): Backup = copy(
        sessions = this@BackupWork.sessions.broughtBack(sessions),
        workflows = this@BackupWork.workflows.broughtBack(workflows),
    )

    /** This backup without the parts in [saved]. */
    private fun Backup.without(saved: Set<StoredData>): Backup = copy(
        settings = if (StoredData.Settings in saved) AppSettings() else settings,
        workflows = if (StoredData.Workflows in saved) emptyList() else workflows,
        sessions = if (StoredData.History in saved) emptyList() else sessions,
    )

    /** The restore is over. The progress goes last: without it a journal that is still there would be carried out again. */
    private suspend fun finishFiles() {
        unsaved = emptySet()
        ignoringFailure { store.delete(JOURNAL) }
        if (lookForJournal() == Found.Nothing)
            ignoringFailure { store.delete(PROGRESS) }
    }

    private suspend fun <T> write(name: String, serializer: KSerializer<T>, value: T) =
        withContext(Dispatchers.Default) { withLargeText { store.write(name, JsonText(Backup.Compact, serializer, value)) } }

    /** The result of [access] to one of the two files, null when it failed: then a restart at worst repeats something. */
    @Suppress("SwallowedException")
    private suspend fun <T> ignoringFailure(access: suspend () -> T): T? = try {
        access()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun failed(task: BackupTask, e: Exception) =
        BackupWorkState.Failed(task, e.message ?: e::class.simpleName ?: "error", outOfMemory = e is TooLargeException)

    companion object {
        /** The backup being restored; there only while that is not finished. */
        const val JOURNAL = "restore.json"
        const val PROGRESS = "restore-progress.json"

        /** There from giving up a restore until the user has seen the message. */
        const val GAVE_UP = "restore-gave-up.json"

        /** After this many interrupted starts the restore is given up; the message about unsaved data names the number. */
        const val MAX_RESUMES = 3

        const val FIRST_RETRY_MS = 2_000L
        const val RETRY_MS = 30_000L
    }
}
