package sunny.app.sb.vapo.app

import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import sunny.app.sb.vapo.history.HistoryExport
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.i18n.dateParts
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.SettingsSerializer
import sunny.app.sb.vapo.settings.migrateDesign
import sunny.app.sb.vapo.settings.linkedTo
import sunny.app.sb.vapo.settings.withLostCurveLimit
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.FileContent
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.OwnFile
import sunny.app.sb.vapo.storage.SyncCount
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.TolerantList
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.storage.mergedTombstones
import sunny.app.sb.vapo.storage.readOwn
import sunny.app.sb.vapo.storage.unmarked
import sunny.app.sb.vapo.usage.UsageStats
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowConflicts
import sunny.app.sb.vapo.workflow.WorkflowRepository

/**
 * A full backup of the app in one JSON file: all settings (with balloons, remembered devices,
 * design and history options), all workflows (with stars, locks and usage), the history (the
 * key figures of every session and the temperature curves that are still kept) and the usage statistics.
 *
 * The widget bindings ([AppSettings.widgetDevices], [AppSettings.widgetHidden]) belong to the widgets
 * of one phone, so a restore keeps the current ones ([restoredOver]). The same goes for the automatic
 * backup ([AppSettings.autoBackup]): its folder permission only exists on this phone, and the folder
 * address may contain an account name, so a backup never contains it ([create]).
 *
 * The safety limits ([AppSettings.safety]) also stay those of this phone (inbox/vapo-app#94): a foreign
 * or old backup must never switch the protection off. The price is that on a new phone the limits are
 * set up once again.
 *
 * For the history sync between phone and PC (inbox/vapo-app#128, [syncInto]) a backup also names its [source]
 * and carries the deletion markers of sessions and workflows ([deletedSessions], [deletedWorkflows]; those of
 * the balloons live in [AppSettings.deletedBalloons]). All of these are new with the same [VERSION]: an older
 * app ignores them, and an older backup reads with empty values.
 */
@Serializable
data class Backup(
    /**
     * Marks the file as a backup (a workflow export never has it). Must be present in the file: the default only serves
     * writing, otherwise any JSON object would read as an empty backup and restoring it would delete everything.
     */
    @Required override val format: String = FORMAT,
    override val version: Int = VERSION,
    /** When it was made (epoch ms). */
    val createdAt: Long = 0,
    @Serializable(with = SettingsSerializer::class) val settings: AppSettings = AppSettings(),
    @Serializable(with = TolerantList::class) val workflows: List<Workflow> = emptyList(),
    @Serializable(with = TolerantList::class) val sessions: List<SessionSummary> = emptyList(),
    /** Full sessions with their samples, for the summaries that still have a curve. */
    @Serializable(with = TolerantList::class) val curves: List<Session> = emptyList(),
    /** Which kind of app wrote it ([BackupSource.key]); "" = not known (older backups, the manual export of older versions). */
    val source: String = "",
    /** Deletion markers of the sessions (inbox/vapo-app#128). */
    val deletedSessions: List<Tombstone> = emptyList(),
    /** Deletion markers of the workflows (inbox/vapo-app#128). */
    val deletedWorkflows: List<Tombstone> = emptyList(),
    /** When the history sync was switched on on the device that wrote it (epoch ms), 0 = it is off (inbox/vapo-app#123). */
    val syncSince: Long = 0,
    /**
     * The usage statistics (inbox/vapo-app#139), null = none counted, or an older backup. Only "Replace" takes them over
     * ([BackupWork]): added up with those of another device they would no longer say anything.
     */
    val usage: UsageStats? = null,
    /** The file holds values this version does not know, probably from a newer app; they are missing here. */
    @Transient val incomplete: Boolean = false,
) : OwnFile {
    /** The file as it is written. Compact JSON (no indentation): the curves make backups large, and nobody reads them by hand. */
    val text: JsonText<Backup> get() = JsonText(Compact, serializer(), this)

    /** The file as one text in memory, for small ones; to write a file see [text]. */
    fun encode(): String = text.asString()

    /** See the function [holdsNothingOwn]. */
    val holdsNothingOwn: Boolean get() = holdsNothingOwn(settings, workflows, sessions)

    /**
     * The backup's settings with the widget bindings, the automatic backup, the tour state and the
     * safety limits of this phone ([current]) kept. The balloon deletion markers of both count, without those of the
     * balloons that come back with the backup: otherwise the sync would bring back what was deleted before the backup.
     */
    fun restoredOver(current: AppSettings): AppSettings =
        settings.copy(
            widgetDevices = current.widgetDevices,
            widgetHidden = current.widgetHidden,
            autoBackup = current.autoBackup,
            tutorial = current.tutorial,
            safety = current.safety,
            deletedBalloons = mergedTombstones(current.deletedBalloons, settings.deletedBalloons).unmarked(settings.balloons.map { it.id }),
        ).migrateDesign()

    /**
     * [current] with the balloons of the backup that are missing here (same [BalloonProfile.id]) appended;
     * known balloons and all other settings, the safety limits included, stay those of this device.
     * A balloon deleted here comes back on purpose and loses its deletion marker.
     */
    fun balloonsMergedInto(current: AppSettings): AppSettings {
        val known = current.balloons.map { it.id }.toSet()
        val added = settings.balloons.distinctBy { it.id }.filter { it.id !in known }
        return if (added.isEmpty()) current
        else current.copy(balloons = current.balloons + added, deletedBalloons = current.deletedBalloons.unmarked(added.map { it.id }))
    }

    /**
     * [current] with the balloons of the backup that are missing here and were not deleted here
     * ([AppSettings.deletedBalloons]) appended, for the history sync: balloons stay settings of each device,
     * so deleting one does not travel, but a balloon deleted here does not come back either.
     */
    fun balloonsSyncedInto(current: AppSettings): AppSettings {
        val deleted = current.deletedBalloons.map { it.id }.toSet()
        val known = current.balloons.map { it.id }.toSet()
        val practice = settings.tutorial.balloonIds.toSet()
        val added = settings.balloons.distinctBy { it.id }.filter { it.id !in known && it.id !in deleted && it.id !in practice }
        return if (added.isEmpty()) current else current.copy(balloons = current.balloons + added)
    }

    /**
     * This backup with only the deletion markers that may delete on this device: not the [old] ones
     * ([HistorySyncSettings.withOldMarkersOf]), and none at all while the sync is off on the other device.
     */
    fun withoutMarkers(old: List<Tombstone>): Backup {
        val ignored = old.map { it.id to it.at }.toSet()
        fun List<Tombstone>.travelling() = if (syncSince > 0) filter { (it.id to it.at) !in ignored } else emptyList()
        return copy(deletedSessions = deletedSessions.travelling(), deletedWorkflows = deletedWorkflows.travelling())
    }

    /**
     * Syncs this backup of the other device into this one (inbox/vapo-app#128), unlike [mergeInto] in both
     * directions of a change: sessions (with note and stars) and workflows take the newer version, and what
     * was deleted on one side is deleted on the other ([SessionRepository.syncIn], [WorkflowRepository.syncIn]).
     * Balloons are settings: missing ones are added because workflows point to them ([balloonsSyncedInto]),
     * deletions do not travel. All other settings, the safety limits included, stay those of this device.
     *
     * Practice items of a guided tour that is not finished there do not come along: the tour may still remove them, without a
     * marker (inbox/vapo-app#141). Neither do sessions with demo devices: they stay on their device. The deletion markers count
     * for all, so one brought here by an older app can still be deleted from either side.
     *
     * Called by [HistorySync], which first drops the deletion markers that must not travel ([withoutMarkers]).
     *
     * Call it on the app's main scope, where all other changes to the repositories happen: it plans from a
     * snapshot, so a change made on another thread at the same moment could be lost.
     *
     * @param runningId the session being recorded right now, which is never deleted
     * @param conflicts what happens to a workflow changed on both devices
     * @return what was added, changed and deleted
     */
    suspend fun syncInto(
        settingsRepo: SettingsRepository,
        workflowRepo: WorkflowRepository,
        sessionRepo: SessionRepository?,
        runningId: String? = null,
        conflicts: WorkflowConflicts = WorkflowConflicts(),
    ): SyncResult {
        val balloonsBefore = settingsRepo.settings.value.balloons.size
        settingsRepo.updateUncounted { balloonsSyncedInto(it) }
        val balloons = settingsRepo.settings.value.balloons
        val finished = workflows.filter { it.id != settings.tutorial.workflowId }
        val workflowCount = workflowRepo.syncIn(finished.map { it.linkedTo(balloons) }, deletedWorkflows, conflicts)
        val real = sessions.filterNot { DemoBlePlatform.isDemo(it.address) }
        val sessionCount = sessionRepo?.syncIn(real, curves, deletedSessions, runningId) ?: SyncCount()
        return SyncResult(sessions = sessionCount, workflows = workflowCount, balloonsAdded = balloons.size - balloonsBefore)
    }

    /**
     * Merges the backup into this device instead of replacing it (inbox/vapo-app#122): sessions,
     * workflows and balloons whose id is missing here are added, everything else stays as it is,
     * also where the backup holds a different version under the same id. The one exception is a session
     * that ends later in the backup: it was still running when its first part came here and is completed
     * ([SessionRepository.mergeIn]). Added workflows link their
     * balloon steps to the balloons after the merge ([linkedTo]), like an imported workflow.
     *
     * A curve limit that was lost here ([HistorySettings.curveLimitLost]) stays lost: the one of another device could be
     * lower and would later delete curves without a question.
     *
     * @return how much was added (completed sessions count as added)
     */
    suspend fun mergeInto(settingsRepo: SettingsRepository, workflowRepo: WorkflowRepository, sessionRepo: SessionRepository?): MergeResult {
        val balloonsBefore = settingsRepo.settings.value.balloons.size
        // Not counted as setting changes: the user did not choose them one by one
        settingsRepo.updateUncounted { balloonsMergedInto(it) }
        val balloons = settingsRepo.settings.value.balloons
        val workflowsAdded = workflowRepo.mergeIn(workflows.map { it.linkedTo(balloons) })
        val sessionsAdded = sessionRepo?.mergeIn(sessions, curves) ?: 0
        return MergeResult(sessions = sessionsAdded, workflows = workflowsAdded, balloons = balloons.size - balloonsBefore)
    }

    companion object {
        const val FORMAT = "vapo-control-backup"

        /** Format version this app writes and reads; a newer file is refused ([isNewer]) instead of half restored. */
        const val VERSION = 1

        /** Like [VapoJson], without pretty printing. */
        internal val Compact = kotlinx.serialization.json.Json(from = VapoJson) { prettyPrint = false }

        /** Reads the backup in [source], or says why it is none ([readOwn]); see there for what the call can throw. */
        fun read(source: TextSource): FileContent<Backup> = when (val content = source.readOwn(serializer(), FORMAT, VERSION)) {
            is FileContent.Found -> if (content.complete) content else content.copy(
                // The curve limit may be the default instead of the user's: it must not delete curves (inbox/vapo-app#147)
                value = content.value.run { copy(settings = settings.withLostCurveLimit(), incomplete = true) },
            )
            else -> content
        }

        /** The backup in [text], or null when it is something else (e.g. a workflow export, `{}`), damaged or from a newer app. */
        fun parse(text: String): Backup? = (read(TextInMemory(text)) as? FileContent.Found)?.value

        /** [text] is a backup of a newer app version, which this one must not restore. */
        fun isNewer(text: String): Boolean = read(TextInMemory(text)) == FileContent.TooNew

        /**
         * "vapo-backup-2026-11-10.json" for a backup made at [epochMs] on the phone,
         * "vapo-desktop-backup-2026-11-10.json" on the PC ([source], [BackupSource.prefix]).
         */
        fun fileName(epochMs: Long, source: BackupSource = BackupSource.Phone): String {
            val d = dateParts(epochMs)
            fun two(v: Int) = v.toString().padStart(2, '0')
            return "${source.prefix}${d.year}-${two(d.month)}-${two(d.day)}.json"
        }

        /**
         * Collects everything for a backup made at [now] by [source] (null = not named, the manual export); reads the kept curves and the session
         * deletion markers from [sessions]. [deletedWorkflows] = the workflow deletion markers
         * ([WorkflowRepository.deleted]), [usage] = the usage statistics.
         *
         * @throws Exception when a curve cannot be read: a backup without it would look complete
         */
        suspend fun create(
            now: Long,
            settings: AppSettings,
            workflows: List<Workflow>,
            sessions: SessionRepository?,
            deletedWorkflows: List<Tombstone> = emptyList(),
            source: BackupSource? = null,
            usage: UsageStats? = null,
        ): Backup {
            val history = sessions?.export() ?: HistoryExport()
            // The automatic backup belongs to this phone (folder permission, maybe an account name)
            val portable = settings.copy(autoBackup = AutoBackupSettings())
            return Backup(
                createdAt = now,
                settings = portable,
                workflows = workflows,
                sessions = history.summaries,
                curves = history.curves,
                source = source?.key.orEmpty(),
                deletedSessions = history.deleted,
                deletedWorkflows = deletedWorkflows,
                syncSince = settings.autoBackup.sync.let { if (it.enabled) it.since else 0 },
                usage = usage?.takeUnless { it.isEmpty },
            )
        }
    }
}

/**
 * Nothing of the user's own is there, as on a new installation: no session, balloon or maintenance task, and no
 * workflow but untouched examples. Restoring has nothing to lose there, and a backup of it is worth nothing. Remembered
 * devices and chosen settings do not count: connecting the device before restoring is what most people do first.
 */
fun holdsNothingOwn(settings: AppSettings, workflows: List<Workflow>, sessions: List<SessionSummary>): Boolean =
    sessions.isEmpty() && settings.balloons.isEmpty() && settings.maintenance.values.all { it.isEmpty() } &&
        workflows.all(DefaultWorkflows::isUntouched)

/**
 * Which kind of app writes a backup (inbox/vapo-app#128). Both write into the same folder for the history sync,
 * so their daily files must not overwrite or rotate out each other: the phone keeps the old name (a service on
 * the home server looks for exactly that pattern), the PC writes its own.
 */
enum class BackupSource(
    /** Stored in [Backup.source]. */
    val key: String,
    /** Start of the daily file name ([Backup.fileName]). */
    val prefix: String,
    /** Start of the name of a kept copy ([AutoBackup.run]); must not start like a daily file. */
    val keptPrefix: String,
) {
    Phone("phone", "vapo-backup-", "vapo-kept-backup-"),
    Desktop("desktop", "vapo-desktop-backup-", "vapo-desktop-kept-backup-"),
    ;

    /** The other side of the history sync. */
    val other: BackupSource get() = if (this == Phone) Desktop else Phone
}

/** What syncing a backup did ([Backup.syncInto]); [balloonsAdded] = balloons added (they are never deleted or changed). */
@Serializable
data class SyncResult(val sessions: SyncCount = SyncCount(), val workflows: SyncCount = SyncCount(), val balloonsAdded: Int = 0) {
    /** Nothing was added, changed or deleted. */
    val isEmpty: Boolean get() = sessions.isEmpty && workflows.isEmpty && balloonsAdded == 0
}

/** What merging a backup added ([Backup.mergeInto]). */
data class MergeResult(val sessions: Int, val workflows: Int, val balloons: Int)
