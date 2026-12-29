package sunny.app.sb.vapo.desktop

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitDialogParent
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.openDirectoryPicker
import java.awt.Window
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.AutoBackup
import sunny.app.sb.vapo.app.AutoBackupOutcome
import sunny.app.sb.vapo.app.AutoBackupSettings
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.BackupFolder
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.HistorySync
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.StreamSource
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.writeByRename
import sunny.app.sb.vapo.storage.writeTo

/**
 * A plain folder on the PC as the target of the automatic backup (inbox/vapo-app#116), e.g. a
 * folder the Nextcloud desktop client syncs. `AutoBackupSettings.folderUri` holds its absolute path.
 */
class FileBackupFolder(private val dir: File) : BackupFolder {
    override suspend fun list(): Map<String, Long?> {
        val files = dir.listFiles() ?: throw IOException("Folder not found: ${dir.path}")
        return files.filter { it.isFile && !isTemporary(it.name) }.associate { it.name to it.length() }
    }

    override suspend fun open(name: String): TextSource? =
        File(dir, name).takeIf { it.isFile }?.let { file -> StreamSource(size = { file.length() }) { file.inputStream() } }

    /**
     * Writes a temporary file beside it and renames that, so the end of the app in the middle of it (closing waits only
     * a few seconds for a slow network folder) leaves the good file of the day untouched (inbox/vapo-app#137).
     *
     * [BackupFolder.write] advises against it because of cloud providers that rename on the server while the content is
     * still on its way. Here the content is complete in a real folder before the rename, and "~*.tmp" is on the list of
     * names the Nextcloud client never uploads.
     */
    override suspend fun write(name: String, text: JsonText<*>): Long = put(name) { text.writeTo(it) }

    override suspend fun copy(name: String, copy: String) {
        put(copy) { stream -> File(dir, name).inputStream().use { it.copyTo(stream) } }
    }

    private suspend fun put(name: String, fill: (OutputStream) -> Unit): Long {
        if (!dir.isDirectory)
            throw IOException("Folder not found: ${dir.path}")
        deleteLeftovers()
        // A network folder may not be able to force it to the disk, the next run finds a file that is damaged by that
        return writeByRename(File(dir, "~$name.tmp"), File(dir, name), mustReachDisk = false, fill = fill)
    }

    private fun isTemporary(name: String) = name.startsWith("~vapo-") && name.endsWith(".tmp")

    /** Temporary files of an app that ended while writing. A new one can belong to another PC that writes right now. */
    private fun deleteLeftovers() {
        val limit = System.currentTimeMillis() - LEFTOVER_AFTER_MS
        dir.listFiles().orEmpty().filter { isTemporary(it.name) && it.lastModified() < limit }.forEach { it.delete() }
    }

    override suspend fun delete(name: String) {
        File(dir, name).delete()
    }

    override suspend fun version(name: String): String? =
        File(dir, name).takeIf { it.isFile }?.let { "${it.length()}:${it.lastModified()}" }

    private companion object {
        /** Far longer than any write takes. */
        const val LEFTOVER_AFTER_MS = 60 * 60 * 1_000L
    }
}

/**
 * Runs the automatic backup on the PC, like `AutoBackupRunner` on Android: when the app starts,
 * when a session has ended or a stored one was changed, when the window closes ([runOnClose]) and for "back up now". Each run
 * writes only when the content differs from today's file ([AutoBackup.run]). The session being recorded is no such
 * change; if the app is killed meanwhile, the next start backs it up. A failure is stored in
 * the settings and reported once per failure streak (always for "back up now").
 * The PC writes "vapo-desktop-backup-<date>.json" ([BackupSource.Desktop], inbox/vapo-app#128).
 *
 * With the history sync switched on (inbox/vapo-app#123) the phone's newest backup is read first ([sync]): on
 * start, when the window gets the focus ([focused]), when the sync is switched on and for "sync now". During the
 * guided tour nothing runs then, so its practice items never reach the phone.
 *
 * @param ready completed once all data is loaded; every run waits for it, so a backup never misses
 *   the history that is still loading.
 * @param createBackup collects the backup made at the given time from the current data.
 * @param report shows a message in the app.
 * @param sync the history sync with the phone, null = none (tests).
 * @param tourActive the guided tour is running; a tour the app was closed in counts as well until the user ends it.
 * @param dataComplete false when data could not be read at start: a backup or sync made without it would replace a
 *   good backup with a nearly empty one, so none runs.
 * @param restoring a backup is being restored and not completely written yet: nothing runs until then, for the same reason.
 * @param runningId id of the session being recorded right now, null = none.
 * @param clock the current time in epoch ms (tests).
 */
class DesktopAutoBackup(
    private val scope: CoroutineScope,
    private val ready: Deferred<Unit>,
    private val settings: SettingsRepository,
    private val createBackup: suspend (now: Long, settings: AppSettings) -> Backup,
    private val report: (AppMessage) -> Unit,
    private val sync: HistorySync? = null,
    private val tourActive: () -> Boolean = { false },
    private val dataComplete: () -> Boolean = { true },
    private val restoring: StateFlow<Boolean> = MutableStateFlow(false),
    private val runningId: () -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()

    private val auto: AutoBackupSettings get() = settings.settings.value.autoBackup

    private val outcome = AutoBackupOutcome(settings, report)

    /** What the app has now is not all there is. */
    private val incomplete: Boolean get() = !dataComplete() || restoring.value

    /** Practice items of the guided tour must not reach the other device. */
    private val pausedByTour: Boolean get() = auto.sync.enabled && (tourActive() || settings.settings.value.tutorial.unfinished)

    /** Runs whenever [sessionChanges] changes after its first value (`SessionRecorder.finished`), and once now. */
    fun start(sessionChanges: Flow<Any>) {
        scope.launch { sessionChanges.drop(1).distinctUntilChanged().collect { trigger("session") } }
        scope.launch { restoring.drop(1).filter { !it }.collect { trigger("restored") } }
        // Switched on, or another folder: sync right away
        scope.launch {
            settings.settings.map { s -> s.autoBackup.takeIf { it.syncReady }?.sync?.since }.distinctUntilChanged().drop(1)
                .filterNotNull().collect { syncThenBackUp("sync on") }
        }
        scope.launch { syncThenBackUp("start") }
    }

    /** The window got the focus: looks for a new backup of the phone, and backs up when that changed something. */
    fun focused() {
        if (auto.syncReady && ready.isCompleted)
            scope.launch {
                if (sync(force = false))
                    run("sync", force = false)
            }
    }

    /** "Sync now" on the settings page: reports the outcome in any case. */
    fun syncNow() {
        scope.launch { syncThenBackUp("sync now", force = true) }
    }

    /** Reads the phone's backup first, so the own one written afterwards holds the result. */
    internal suspend fun syncThenBackUp(reason: String, force: Boolean = false) {
        sync(force)
        if (auto.ready && !pausedByTour)
            run(reason, force = false)
    }

    /** One look for the phone's newest backup ([HistorySync.run]); true when it changed something here. */
    private suspend fun sync(force: Boolean): Boolean = mutex.withLock {
        ready.await()
        val path = auto.folderUri
        if (sync == null || path == null || !auto.syncReady || pausedByTour || incomplete)
            return@withLock false
        sync.run(FileBackupFolder(File(path)), force)
    }

    /** Runs in the background if switched on and a folder is chosen. */
    fun trigger(reason: String) {
        if (auto.ready && !pausedByTour)
            scope.launch { run(reason, force = false) }
    }

    /** "Back up now" on the settings page: writes in any case and reports the file name. */
    fun backupNow() {
        scope.launch { run("now", force = true) }
    }

    /** The last run before the window closes (waits for it, so the caller can close afterwards). */
    suspend fun runOnClose() {
        if (auto.ready && !pausedByTour)
            run("close", force = false)
    }

    /** One run; [force] writes even when nothing changed. */
    internal suspend fun run(reason: String, force: Boolean) = mutex.withLock {
        ready.await()
        val current = settings.settings.value
        val auto = current.autoBackup
        val path = auto.folderUri ?: return@withLock
        if (incomplete) {
            if (force)
                report(AppMessage.AutoBackupFailed(stringsFor(current.language).let { if (dataComplete()) it.notSavedTitle else it.unreadableTitle }))
            return@withLock
        }
        val now = clock()
        val running = runningId()
        val result = withContext(Dispatchers.IO) {
            // Its own file name, so the phone's files in a shared folder are neither overwritten nor rotated out
            AutoBackup.run(FileBackupFolder(File(path)), auto, force, BackupSource.Desktop, running) { createBackup(now, current) }
        }
        // An error can hold the path of the folder; the settings page shows it
        systemLog.detail("Backup") { "Auto backup ($reason): $result" }
        outcome.note(result, now, force)
    }

    /**
     * Shows the folder dialog (modal to [owner]), starting in the folder chosen before, and stores
     * the chosen folder. Cancelling keeps the old choice.
     */
    fun chooseFolder(owner: Window) {
        scope.launch {
            val previous = settings.settings.value.autoBackup.folderUri?.let(::File)?.takeIf { it.isDirectory }
            val picked = try {
                FileKit.openDirectoryPicker(
                    directory = previous?.let(::PlatformFile),
                    dialogSettings = FileKitDialogSettings(parent = FileKitDialogParent.awt(owner)),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                systemLog.failure("Backup", "Folder dialog failed", e)
                report(AppMessage.SaveFailed)
                null
            } ?: return@launch
            setFolder(picked.file)
        }
    }

    /** Stores [dir] as the backup folder; a new folder starts without a last write or error. */
    internal fun setFolder(dir: File) {
        val path = dir.absolutePath
        settings.update { old ->
            old.copy(autoBackup = old.autoBackup.withFolder(path, dir.name.ifEmpty { path }, clock()))
        }
    }
}
