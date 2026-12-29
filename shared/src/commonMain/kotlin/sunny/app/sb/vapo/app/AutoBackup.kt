package sunny.app.sb.vapo.app

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.i18n.dateParts
import sunny.app.sb.vapo.storage.FileContent
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.TooLargeException
import sunny.app.sb.vapo.storage.contentHash
import sunny.app.sb.vapo.storage.withLargeText
import sunny.app.sb.vapo.util.currentTimeMillis

/**
 * Automatic backup into a folder the user chose (inbox/vapo-app#4), off by default. The pattern
 * follows smart-sunrise#2: the normal backup file, written into a folder that e.g. the Nextcloud
 * app uploads, without an internet permission of our own.
 *
 * Everything here belongs to this phone (the folder permission only exists here), so a restore
 * keeps the current values and a backup file never contains them ([Backup.create]).
 */
@Serializable
data class AutoBackupSettings(
    val enabled: Boolean = false,
    /** The chosen folder (Android: tree URI with a persisted permission), null = none chosen yet. */
    val folderUri: String? = null,
    /** Readable name of the folder for the settings page. */
    val folderName: String? = null,
    /** How many daily files stay in the folder; older ones are deleted. */
    val keep: Int = DEFAULT_KEEP,
    /** Last successful write (epoch ms), 0 = never. */
    val lastAt: Long = 0,
    /** Content hash of that write, so an unchanged state is not written again the same day. */
    val lastHash: Int = 0,
    /** Size of the written file in bytes, 0 = not known: a file of this size is complete. */
    val lastSize: Long = 0,
    /** Why the last attempt failed, null = it worked (or none yet). */
    val lastError: String? = null,
    /** The history sync with the other device through the same folder (inbox/vapo-app#123). */
    val sync: HistorySyncSettings = HistorySyncSettings(),
) {
    /** Switched on and a folder is chosen. */
    val ready: Boolean get() = enabled && folderUri != null

    /** [ready], and the history sync is switched on. */
    val syncReady: Boolean get() = ready && sync.enabled

    /**
     * With the folder [uri] ([name] = readable) chosen at [now]: a fresh start without a last write or error.
     * Another folder than before may hold another device's backups, so the sync starts anew as well.
     */
    fun withFolder(uri: String, name: String?, now: Long): AutoBackupSettings = copy(
        folderUri = uri, folderName = name, lastError = null, lastAt = 0,
        sync = if (uri == folderUri || !sync.enabled) sync else HistorySyncSettings(enabled = true, since = now),
    )

    companion object {
        const val DEFAULT_KEEP = 7
        val KEEP_RANGE = 1..30
    }
}

/** A folder the automatic backup writes into (Android: a folder chosen in the system picker). */
interface BackupFolder {
    /** The files in the folder: name to size in bytes (null = the provider does not say). */
    suspend fun list(): Map<String, Long?>

    /**
     * File [name] to read it piece by piece, null when there is none. The platforms implement it without loading the
     * whole text: a backup can be larger than half of the memory the phone gives the app (inbox/vapo-app#140).
     */
    suspend fun open(name: String): TextSource?

    /**
     * Writes [text] as [name], replacing a file of that name. On the phone directly, not as "temporary file in the folder,
     * then rename": with a cloud provider (Nextcloud over SAF) the rename is an immediate server
     * move while the content is still being uploaded under the temporary name, so the day's file
     * ends up empty (inbox/vapo-app#75, tested on the emulator for inbox/vapo-app#101). A cut-off
     * write is found by the next run instead ([AutoBackup.run] reads and checks today's file). On the PC the folder is a real one,
     * so there the file is written beside the old one and renamed when it is complete (inbox/vapo-app#137).
     *
     * On neither side is the whole text in memory, and on both it has been made completely before the old file is touched: when
     * that fails, e.g. for lack of memory, the good file is still there (inbox/vapo-app#151).
     *
     * @return the size of the file in bytes
     */
    suspend fun write(name: String, text: JsonText<*>): Long

    /** Writes the content of file [name] as [copy], in the same way as [write]. */
    suspend fun copy(name: String, copy: String)

    suspend fun delete(name: String)

    /**
     * Brings the listing up to date before the other device's files are looked up. A cloud provider may answer
     * [list] from its cache and load the folder in the background; this waits for it (bounded).
     */
    suspend fun refresh() = Unit

    /** Changes whenever file [name] was written (size and time), null = not known. */
    suspend fun version(name: String): String? = null
}

/** What one run of the automatic backup did. */
sealed interface AutoBackupResult {
    /**
     * [fileName] was written, [deleted] were removed as too old; [hash] = content hash and [size] = bytes, for the next run.
     * [kept] = copy of an older backup with data that is not on this device ([AutoBackup.run]), null = not needed.
     */
    data class Written(val fileName: String, val deleted: List<String>, val hash: Int, val size: Long, val kept: String? = null) : AutoBackupResult

    /** Nothing written: this device holds nothing of the user's own, but the backup [fileName] in the folder does. */
    data class LeftAlone(val fileName: String) : AutoBackupResult

    /** Nothing written: [fileName] holds data that is not on this device, and no further copy of it is kept ([AutoBackup.run]). */
    data class Refused(val fileName: String) : AutoBackupResult

    /** Already written today with the same content: nothing to do. */
    data object Unchanged : AutoBackupResult

    /**
     * Writing failed (folder gone, permission revoked, provider offline …); [detail] for the settings page. [outOfMemory] = the
     * backup is too large for the memory of this device, which the user can do something about.
     */
    data class Failed(val detail: String, val outOfMemory: Boolean = false) : AutoBackupResult
}

/**
 * The platform-neutral part of the automatic backup: one file per calendar day
 * ("vapo-backup-2026-12-06.json", the name of the manual backup), overwritten during the day when
 * the content changed, and only the newest [AutoBackupSettings.keep] files kept. The fixed name
 * pattern lets the home server find the newest file by name (inbox/vapo-app#7).
 *
 * The PC app writes "vapo-desktop-backup-2026-12-06.json" instead ([BackupSource], inbox/vapo-app#128), so both
 * can share one folder for the history sync: each side writes and rotates only the files of its own source and
 * reads the newest one of the other ([newestOther]).
 */
object AutoBackup {
    private val FILE_NAMES = BackupSource.entries.associateWith { Regex(Regex.escape(it.prefix) + """\d{4}-\d{2}-\d{2}\.json""") }
    private val KEPT_NAMES = BackupSource.entries.associateWith { Regex(Regex.escape(it.keptPrefix) + """\d{4}-\d{2}-\d{2}\.json""") }
    private val TEMP_NAME = Regex("""vapo-backup-\d{4}-\d{2}-\d{2}\.tmp\.json""")

    /** A daily backup file of [source] (other files in the folder are never touched). */
    fun isBackupFile(name: String, source: BackupSource = BackupSource.Phone): Boolean = FILE_NAMES.getValue(source).matches(name)

    /**
     * A temporary file "vapo-backup-2026-12-18.tmp.json" left over by the test builds of
     * 19.12.2026 that wrote a temporary file first (inbox/vapo-app#101, taken back): it is no
     * [isBackupFile], so it neither counts as a kept day nor stays.
     */
    fun isTempFile(name: String): Boolean = TEMP_NAME.matches(name)

    /**
     * The backup files to delete so that the newest [keep] stay (the date in the name sorts them).
     * [files] maps name to size. An empty file (0 bytes) is a write that never finished
     * (inbox/vapo-app#75): it is always deleted and does not count, so it cannot push out a good
     * backup. An unknown size (null) counts as a good file. Leftover temporary files
     * ([isTempFile]) of a cut-off write are deleted as well. Only files of [source] count and go: the
     * other app's files in a shared folder are never touched.
     *
     * A file dated in the future (after tomorrow at [now]) neither counts nor goes (inbox/vapo-app#141). It was written while the
     * clock was wrong. If it counted, it would push out each new file right after writing. If it went, a clock that is behind
     * now would delete all good files.
     */
    fun toDelete(files: Map<String, Long?>, keep: Int, source: BackupSource = BackupSource.Phone, now: Long = currentTimeMillis()): List<String> {
        val backups = files.filterKeys { isBackupFile(it, source) }
        val empty = backups.filterValues { it == 0L }.keys
        val tomorrow = dateOf(tomorrow(now))
        val good = (backups.keys - empty).filter { dateOf(it) <= tomorrow }.sortedDescending().drop(keep.coerceIn(AutoBackupSettings.KEEP_RANGE))
        // The temporary files only ever came from the phone's test builds
        val temp = if (source == BackupSource.Phone) files.keys.filter(::isTempFile) else emptyList()
        return (good + empty + temp).sortedDescending()
    }

    /** The daily file of the day after [now]. Files up to that date are taken seriously: the other device may be ahead by a time zone. */
    private fun tomorrow(now: Long) = Backup.fileName(now + DAY_MS)

    /** The date at the end of the daily file [name], which sorts like the day it stands for. */
    private fun dateOf(name: String) = name.takeLast(DATE_AND_EXTENSION)

    /**
     * Daily files, newest first by the date in the name. Those dated in the future come last (inbox/vapo-app#141): a file written
     * once with a wrong clock would otherwise be the newest for years. They are not left out, because it may be this device's clock
     * that is wrong.
     */
    private fun newestFirst(names: Collection<String>, now: Long): List<String> {
        val tomorrow = dateOf(tomorrow(now))
        return names.sortedWith(compareBy<String> { dateOf(it) > tomorrow }.thenByDescending(::dateOf).thenByDescending { it })
    }

    /**
     * The newest daily file of either device in [names] that is dated in the future, null = none. Nobody can tell then which file is the
     * newest: this clock may be behind, the other one ahead, or the file is left over from a wrong clock. The sync goes on with the
     * order of [newestFirst], but says so ([SkipReason.WrongClock], inbox/vapo-app#141). The own files count too: when the clock of
     * this device is behind, its new files look older than those from before to the other device.
     */
    fun futureFile(names: Collection<String>, now: Long): String? {
        val tomorrow = dateOf(tomorrow(now))
        return names.filter { name -> BackupSource.entries.any { isBackupFile(name, it) } && dateOf(name) > tomorrow }.maxByOrNull(::dateOf)
    }

    /**
     * Where the folder picker opens when the user chooses the folder again: the chosen folder
     * [folderUri] as a document address, made by the platform's [toDocument]. The folder is stored
     * as a tree address (Android: `content://…/tree/<id>`), but the picker only takes a document
     * address (`…/tree/<id>/document/<id>`) as its start (inbox/vapo-app#94). Null (open without a
     * start) when there is no folder yet or [toDocument] fails or throws, e.g. for a stored address
     * that is no tree address: a broken value must not stop the user from choosing a new folder.
     */
    fun pickerStart(folderUri: String?, toDocument: (String) -> String?): String? =
        folderUri?.takeIf { it.isNotBlank() }?.let { runCatching { toDocument(it) }.getOrNull() }

    /** [a] and [b] (epoch ms) fall on the same local calendar day; 0 = never. */
    fun sameDay(a: Long, b: Long): Boolean {
        if (a <= 0 || b <= 0)
            return false
        val x = dateParts(a)
        val y = dateParts(b)
        return x.year == y.year && x.month == y.month && x.day == y.day
    }

    /**
     * Hash of the content without the time of creation: equal for an unchanged state. Also without the usage
     * statistics: every tap counts there, so each run would write the whole file again. The same goes for the session
     * [runningId], which is saved every minute; it counts as a change once it has ended.
     */
    fun contentHash(backup: Backup, runningId: String? = null): Int {
        fun <T> List<T>.ended(id: (T) -> String) = if (runningId == null) this else filterNot { id(it) == runningId }
        return backup.copy(
            createdAt = 0, usage = null,
            sessions = backup.sessions.ended { it.id }, curves = backup.curves.ended { it.id },
        ).text.contentHash()
    }

    /**
     * Today's file [name] is still in [folder] and is a complete backup. False when it is missing,
     * empty (inbox/vapo-app#75) or cut off (inbox/vapo-app#101); also false when the folder or file cannot be
     * read, so the write that follows reports the real error.
     *
     * A file with exactly the [expected] size in bytes, that of the last write, is complete: the content is known to be
     * unchanged, and a write that was cut off leaves a shorter file. Only when the provider gives another size or none (some report
     * the size of an older state for a while) the whole file is read (inbox/vapo-app#140).
     */
    @Suppress("SwallowedException") // unreadable folder counts as "not intact", the next write reports the error
    private suspend fun isIntact(folder: BackupFolder, name: String, expected: Long): Boolean = try {
        val files = folder.list()
        val size = files[name]
        name in files && size != 0L && (size == expected || folder.open(name)?.let(Backup::read) is FileContent.Found)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Like the other [run], with the backup made by [create]; if that fails, e.g. on an unreadable curve, the run has failed. */
    suspend fun run(
        folder: BackupFolder,
        settings: AutoBackupSettings,
        force: Boolean = false,
        source: BackupSource = BackupSource.Phone,
        runningId: String? = null,
        create: suspend () -> Backup,
    ): AutoBackupResult = orFailed { run(folder, create(), settings, force, source, runningId) }

    /** The result of [block]. Whatever goes wrong in it, also too little memory, is a failed run and never ends the app. */
    private inline fun orFailed(block: () -> AutoBackupResult): AutoBackupResult = try {
        withLargeText(block)
    } catch (e: CancellationException) {
        throw e
    } catch (e: TooLargeException) {
        failed(e).copy(outOfMemory = true)
    } catch (e: Exception) {
        failed(e)
    }

    private fun failed(e: Exception) = AutoBackupResult.Failed(e.message ?: e::class.simpleName ?: "error")

    /**
     * Writes [backup] into [folder] unless the same content was already written today and that
     * file is still intact, then deletes the files beyond [AutoBackupSettings.keep], every empty
     * backup file and leftover temporary files. [force] writes in any case ("back up now").
     *
     * The day's file is written directly ([BackupFolder.write] says why). A write that is cut off
     * leaves it empty or incomplete; the next run finds that ([isIntact]) and writes it again.
     *
     * [source] names the file and limits the clean-up to the own files ([toDelete]).
     *
     * [runningId] is the session being recorded, null = none. What was recorded so far goes into a file that is written anyway,
     * but alone it is no reason to write one ([contentHash], inbox/vapo-app#142). When the app is killed meanwhile, the session
     * is no longer a running one at the next start, so that run writes it.
     *
     * A backup with data that is not on this device is neither overwritten nor cleaned up (inbox/vapo-app#139): the
     * app was installed anew, or its damaged history was started afresh, and the good backup is still in the folder.
     * [BackupContents.holdsMoreThan] tells it from data the user deleted on purpose. The file is copied to a name of
     * its own ([keepCopy]) and nothing is deleted in that run. The next run finds the own new file as the newest, so there
     * is one copy per loss. While this device has nothing at all, not even that: the folder is left as it is
     * ([AutoBackupResult.LeftAlone]), so today's file is still the one to restore.
     *
     * Two devices of the same kind in one folder find more in each other's file every time. Therefore there is one copy
     * a day and [MAX_KEPT] in all; beyond that nothing is written ([AutoBackupResult.Refused]) and the user is told.
     */
    suspend fun run(
        folder: BackupFolder,
        backup: Backup,
        settings: AutoBackupSettings,
        force: Boolean = false,
        source: BackupSource = BackupSource.Phone,
        runningId: String? = null,
    ): AutoBackupResult = orFailed { attempt(folder, backup, settings, force, source, runningId) }

    /** See [run]; failures reach the caller. */
    private suspend fun attempt(
        folder: BackupFolder, backup: Backup, settings: AutoBackupSettings, force: Boolean, source: BackupSource, runningId: String?,
    ): AutoBackupResult {
        val hash = contentHash(backup, runningId)
        val name = Backup.fileName(backup.createdAt, source)
        if (!force && sameDay(settings.lastAt, backup.createdAt) && hash == settings.lastHash && isIntact(folder, name, settings.lastSize))
            return AutoBackupResult.Unchanged
        val better = newestOwn(folder, name, source, backup.createdAt)?.takeIf { it.contents.holdsMoreThan(BackupContents.of(backup)) }
        if (better != null && !force && backup.holdsNothingOwn)
            return AutoBackupResult.LeftAlone(better.name)
        val kept = better?.let { keepCopy(folder, it, name, source) ?: return AutoBackupResult.Refused(it.name) }
        val size = folder.write(name, backup.text)
        val old = if (better != null) emptyList() else toDelete(folder.list(), settings.keep, source, backup.createdAt)
        old.forEach { folder.delete(it) }
        return AutoBackupResult.Written(name, old, hash, size, kept)
    }

    private class DailyFile(val name: String, val size: Long?, val contents: BackupContents)

    /**
     * The newest complete daily file of [source] in [folder], null when there is none. Not being able to read [today]'s
     * file is an error, because it is about to be overwritten; another day's file is then passed over.
     */
    @Suppress("SwallowedException") // see above
    private suspend fun newestOwn(folder: BackupFolder, today: String, source: BackupSource, now: Long): DailyFile? {
        val files = folder.list().filter { (name, size) -> size != 0L && isBackupFile(name, source) }
        for (name in newestFirst(files.keys, now))
        {
            val contents = try {
                folder.open(name)?.let(BackupContents::of)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (name == today)
                    throw e
                null
            }
            if (contents != null)
                return DailyFile(name, files[name], contents)
        }
        return null
    }

    /**
     * Copies [file] to "vapo-kept-backup-<date of [today]'s file>.json" and returns that name; null = no more copies. The
     * content is copied, not the file renamed ([BackupFolder.write] says why). No [isBackupFile], so it is never cleaned up, never
     * read by the other device and never the newest backup for the home server, which looks for "vapo-backup-*.json".
     * What an older copy holds already is not copied again, e.g. when writing the day's file failed after the copy.
     */
    private suspend fun keepCopy(folder: BackupFolder, file: DailyFile, today: String, source: BackupSource): String? {
        val copies = folder.list().filterKeys { KEPT_NAMES.getValue(source).matches(it) }
        val same = copies.keys.firstOrNull { copies[it] == file.size && file.size != null && contentsOf(folder, it)?.let(file.contents::holdsMoreThan) == false }
        if (same != null)
            return same
        val copy = source.keptPrefix + dateOf(today)
        // Null also for an unfinished copy: that one is written again
        val existing = if (copy in copies) contentsOf(folder, copy) else null
        return when {
            copy !in copies && copies.size >= MAX_KEPT -> null
            existing != null && !file.contents.holdsMoreThan(existing) -> copy
            existing != null && existing.holdsMoreThan(file.contents) -> null
            else -> {
                folder.copy(file.name, copy)
                copy
            }
        }
    }

    private suspend fun contentsOf(folder: BackupFolder, name: String): BackupContents? = folder.open(name)?.let(BackupContents::of)

    /**
     * The backup files in [folder] written by another source than [own], newest first (by the date in the name, see [newestFirst]);
     * empty files are left out. Errors of [BackupFolder.list] reach the caller.
     */
    suspend fun otherFiles(folder: BackupFolder, own: BackupSource, now: Long = currentTimeMillis()): List<String> {
        val others = BackupSource.entries.filter { it != own }
        // The date in the name sorts the files of one source; across sources the newer date wins
        return newestFirst(folder.list().filter { (name, size) -> size != 0L && others.any { isBackupFile(name, it) } }.keys, now)
    }

    /**
     * The newest readable backup in [folder] written by another source than [own] (the phone reads the PC's
     * file and the other way round, inbox/vapo-app#128), with its file name; null when there is none.
     * Empty files, cut-off files and files of a newer app are skipped for the next older one; [onSkipped] is told about
     * each except the empty ones. A file that says it was written by an [own] kind of app is none of the other device, whatever
     * its name is. One that is too large for the memory ends the search, the older ones hardly differ in size.
     * Errors of the folder ([BackupFolder.list], [BackupFolder.open]) reach the caller.
     */
    suspend fun newestOther(
        folder: BackupFolder, own: BackupSource, now: Long = currentTimeMillis(), onSkipped: (SkippedFile) -> Unit = {},
    ): Pair<String, Backup>? {
        for (name in otherFiles(folder, own, now))
        {
            val file = folder.open(name)?.takeIf { it.start(1).isNotEmpty() } ?: continue
            val content = try {
                Backup.read(file)
            } catch (_: TooLargeException) {
                onSkipped(SkippedFile(name, SkipReason.TooLarge))
                return null
            }
            if (content is FileContent.Found) {
                if (content.value.source == own.key)
                    continue
                return name to content.value
            }
            onSkipped(SkippedFile(name, if (content == FileContent.TooNew) SkipReason.TooNew else SkipReason.Unreadable))
        }
        return null
    }

    /** So many copies ([keepCopy]) stay in the folder at most, those of the other device not counted. */
    const val MAX_KEPT = 10

    /** Length of "2026-12-06.json" at the end of every daily file name. */
    private const val DATE_AND_EXTENSION = 15

    private const val DAY_MS = 86_400_000L
}
