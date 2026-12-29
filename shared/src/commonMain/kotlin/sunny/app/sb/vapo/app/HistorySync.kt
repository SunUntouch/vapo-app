package sunny.app.sb.vapo.app

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.workflow.WorkflowConflicts
import sunny.app.sb.vapo.workflow.WorkflowRepository

/**
 * The history sync between phone and PC (inbox/vapo-app#123), off by default. Part of [AutoBackupSettings]:
 * it needs that folder, and like it belongs to this device, so a backup never contains it.
 */
@Serializable
data class HistorySyncSettings(
    val enabled: Boolean = false,
    /** When the sync was switched on here (epoch ms). */
    val since: Long = 0,
    /** The switch-on time of the other device ([Backup.syncSince]) that [oldMarkers] belongs to, 0 = none seen yet. */
    val otherSince: Long = 0,
    /**
     * Deletions made on the other device before both had the sync switched on; they never travel ([withOldMarkersOf]). Only
     * those of entries that exist here.
     */
    val oldMarkers: List<Tombstone> = emptyList(),
    /** The first sync after switching on is done; until then a workflow replaced here always stays as a copy ([WorkflowConflicts.first]). */
    val firstDone: Boolean = false,
    /** Last time the other device's backup was read (epoch ms), 0 = never. */
    val lastAt: Long = 0,
    /** When the other device made the backup read last (epoch ms). */
    val lastFileAt: Long = 0,
    /** Last sync that changed something here (epoch ms), 0 = none yet. */
    val lastChangeAt: Long = 0,
    /** What that sync did. */
    val lastChange: SyncResult = SyncResult(),
    /** Why the last attempt failed, null = it worked (or none yet). */
    val lastError: String? = null,
    /** The newest backup of the other device, when it could not be read (inbox/vapo-app#140); an older one was taken if there is any. */
    val skipped: SkippedFile? = null,
) {
    /** Switched on or off at [now]: switching on is a new start, with a new first sync. */
    fun switched(on: Boolean, now: Long): HistorySyncSettings = when {
        on == enabled -> this
        on -> HistorySyncSettings(enabled = true, since = now)
        else -> copy(enabled = false, lastError = null, skipped = null)
    }

    /**
     * With the deletion markers noted that the first [backup] of the other device holds after both have switched the sync on: an
     * example workflow tidied up on the PC long before must not vanish from the phone, which has edited it since then
     * (inbox/vapo-app#123). They stay in every later backup of the other device, so they have to be remembered. Their times are
     * no help, because the two clocks differ (inbox/vapo-app#141).
     *
     * @param existsHere whether the entry with this id exists on this device
     */
    fun withOldMarkersOf(backup: Backup, existsHere: (String) -> Boolean): HistorySyncSettings {
        if (backup.syncSince == 0L || backup.syncSince == otherSince)
            return this
        // Synced already by an app that did not note them: the deletions since then count as before
        val until = if (firstDone && otherSince == 0L) maxOf(since, backup.syncSince) else Long.MAX_VALUE
        val old = (backup.deletedSessions + backup.deletedWorkflows).filter { it.at < until && existsHere(it.id) }
        return copy(otherSince = backup.syncSince, oldMarkers = old.map { Tombstone(it.id, it.at) })
    }
}

/** Why the history sync could not read a file. */
@Serializable
enum class SkipReason {
    /** Written by a newer app; this one has to be updated. */
    TooNew,

    /** Cut off, damaged or from a newer app. */
    Unreadable,

    /** Not enough memory on this device. */
    TooLarge,

    /** Dated in the future, so an older file may have been read instead ([AutoBackup.futureFile], inbox/vapo-app#141). */
    WrongClock,
}

/** A backup file that could not be read, or one that makes it doubtful which file is the newest ([SkipReason.WrongClock]). */
@Serializable
data class SkippedFile(val name: String, val reason: SkipReason = SkipReason.Unreadable)

/**
 * Reads the other device's newest backup from the shared folder and syncs it into this device
 * ([Backup.syncInto]). The platform's backup runner calls [run] on the app's main scope, before it writes its
 * own backup and never twice at the same time.
 *
 * @param own the kind of this device; the backups of the other kind are read
 * @param runningId id of the session being recorded right now, null = none
 * @param copySuffix added to the name of a copy of the version made on that device, e.g. " (PC)", in the current language
 * @param io context for reading the folder and decoding the file
 */
class HistorySync(
    private val own: BackupSource,
    private val settings: SettingsRepository,
    private val workflows: WorkflowRepository,
    private val sessions: SessionRepository,
    private val runningId: () -> String?,
    private val copySuffix: (BackupSource) -> String,
    private val report: (AppMessage) -> Unit,
    private val io: CoroutineContext,
    private val clock: () -> Long,
) {
    /** The [newest] file at a look with its [version], the switch-on time [since] and the file dated in the [future], if there is one. */
    private data class Seen(val newest: String, val version: String, val since: Long, val future: String?)

    /** What the last look found: the same file is not read again. */
    private var lastRead: Seen? = null

    /** What one look into the folder found. */
    private sealed interface Found {
        data object SameAsBefore : Found

        /** The newest readable [backup] (null = there is none) and the newest file, when that one was [skipped]. */
        data class Look(val seen: Seen?, val backup: Backup?, val skipped: SkippedFile?) : Found
    }

    /**
     * One sync with [folder]. [force] = "sync now": reads the file even when it is the one read before, and
     * reports the outcome in any case; otherwise only a sync that changed something is reported, and once that a clock
     * seems to be wrong. An error only shows on the settings page (a phone without network is no news).
     *
     * @return true when something changed here, so the own backup is due
     */
    suspend fun run(folder: BackupFolder, force: Boolean): Boolean {
        val sync = settings.settings.value.autoBackup.sync
        if (!sync.enabled)
            return false
        val found = try {
            withContext(io) { find(folder, sync.since, force) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = e.message ?: e::class.simpleName ?: "error"
            note { it.copy(lastError = detail, skipped = null) }
            if (force)
                report(AppMessage.SyncFailed(detail))
            return false
        }
        return when (found) {
            Found.SameAsBefore -> {
                // A skipped file is still the newest one, so that note stays
                note { if (it.skipped == null || it.skipped.isWrongClock) it.copy(lastAt = clock(), lastError = null) else it.copy(lastError = null) }
                false
            }
            is Found.Look -> {
                val changed = found.backup?.let { take(it, sync) }
                lastRead = found.seen
                note { it.copy(lastError = null, skipped = found.skipped) }
                val isClockNews = found.skipped.isWrongClock && !sync.skipped.isWrongClock
                message(found, changed, force || isClockNews)?.let(report)
                changed?.isEmpty == false
            }
        }
    }

    /** Looks for the other device's newest backup; the version is asked before reading, so a change in between is read next time. */
    private suspend fun find(folder: BackupFolder, since: Long, force: Boolean): Found {
        folder.refresh()
        val future = AutoBackup.futureFile(folder.list().keys, clock())
        val newest = AutoBackup.otherFiles(folder, own, clock()).firstOrNull() ?: return Found.Look(null, null, null)
        val version = folder.version(newest)
        if (!force && version != null && lastRead == Seen(newest, version, since, future))
            return Found.SameAsBefore
        var skipped: SkippedFile? = null
        val backup = AutoBackup.newestOther(folder, own, clock()) { if (skipped == null) skipped = it }?.second
        // Read again at the next look: lack of memory may be over, and a cloud folder can show the final size
        // and time while the content is still on its way. Only "written by a newer app" stays as it is
        val again = version == null || skipped.let { it != null && it.reason != SkipReason.TooNew }
        return Found.Look(if (again) null else Seen(newest, version, since, future), backup, skipped ?: future?.let { SkippedFile(it, SkipReason.WrongClock) })
    }

    private val SkippedFile?.isWrongClock: Boolean get() = this?.reason == SkipReason.WrongClock

    /** What to tell the user, null = nothing: see [run]. The file that could not be read counts more than what an older one brought. */
    private fun message(found: Found.Look, changed: SyncResult?, force: Boolean): AppMessage? = when {
        force && found.skipped != null -> AppMessage.SyncSkipped(own.other, found.skipped.reason)
        changed != null && (force || !changed.isEmpty) -> AppMessage.Synced(own.other, changed)
        force -> AppMessage.SyncNoFile(own.other)
        else -> null
    }

    /** Syncs [backup] into this device and notes the outcome. */
    private suspend fun take(backup: Backup, sync: HistorySyncSettings): SyncResult {
        val conflicts = WorkflowConflicts(
            ownSuffix = copySuffix(own), otherSuffix = copySuffix(own.other), first = !sync.firstDone, otherWinsTies = own == BackupSource.Desktop,
        )
        val here = (workflows.workflows.value.map { it.id } + sessions.summaries.value.map { it.id }).toSet()
        val noted = sync.withOldMarkersOf(backup) { it in here }
        note { it.copy(otherSince = noted.otherSince, oldMarkers = noted.oldMarkers) }
        val result = backup.withoutMarkers(noted.oldMarkers).syncInto(settings, workflows, sessions, runningId(), conflicts)
        val now = clock()
        note {
            val read = it.copy(firstDone = true, lastAt = now, lastFileAt = backup.createdAt)
            if (result.isEmpty) read else read.copy(lastChangeAt = now, lastChange = result)
        }
        return result
    }

    /** Bookkeeping, not a choice of the user. */
    private fun note(block: (HistorySyncSettings) -> HistorySyncSettings) =
        settings.updateUncounted { it.withSync(block) }
}

/** These settings with the history sync changed by [block]. */
fun AppSettings.withSync(block: (HistorySyncSettings) -> HistorySyncSettings): AppSettings =
    copy(autoBackup = autoBackup.copy(sync = block(autoBackup.sync)))
