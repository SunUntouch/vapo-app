package sunny.app.sb.vapo.backup

import androidx.core.net.toUri
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.VapoApplication
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.AutoBackup
import sunny.app.sb.vapo.app.AutoBackupOutcome
import sunny.app.sb.vapo.app.AutoBackupSettings
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.BackupFolder
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.HistorySync
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.StreamSource
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.writeTo
import sunny.app.sb.vapo.systemLog

/**
 * Runs the automatic backup (inbox/vapo-app#4) without WorkManager and without new permissions:
 * when the app starts, when it goes to the background and when a session has ended or a stored one was changed. The data
 * only changes while the app or its service runs, so these moments catch every change. Each run writes
 * only when the content differs from today's file ([AutoBackup.run]). The session being recorded is no such change
 * ([sunny.app.sb.vapo.history.SessionRecorder.finished]); if the app is killed meanwhile, the next start backs it up.
 *
 * A failure is stored in the settings (shown on the backup page) and reported once as a message,
 * not again until a run worked: no flood of messages while e.g. the folder is gone.
 *
 * Every run waits until the data is loaded ([VapoApplication.ready]): the settings come first, and
 * on the phone (2026-12-06) leaving the app 0.5 s after a cold start wrote the day's file while
 * the history was still loading; the complete run 2 s later fixed it, but a process ending in
 * between would have left a nearly empty backup.
 *
 * With the history sync switched on (inbox/vapo-app#123) the PC's newest backup is read first ([HistorySync]):
 * on start, when the app comes to the front ([foreground]), when the sync is switched on and for "sync now".
 * During the guided tour nothing runs then, so its practice items never reach the PC.
 */
class AutoBackupRunner(private val app: VapoApplication) {
    private val mutex = Mutex()

    private val sync = HistorySync(
        BackupSource.Phone, app.settings, app.workflows, app.sessions,
        runningId = { runningId },
        copySuffix = { " (${stringsFor(app.settings.settings.value.language).deviceKind(it)})" },
        report = app.controller::report,
        io = Dispatchers.IO,
        clock = System::currentTimeMillis,
    )

    private val auto: AutoBackupSettings get() = app.settings.settings.value.autoBackup

    /** The session being recorded right now. */
    private val runningId: String? get() = app.sessionRecorder.live.value?.id

    private val outcome = AutoBackupOutcome(app.settings, app.controller::report)

    /**
     * Data could not be read at start, or a restore is not completely written yet: what the app has now is not
     * all there is. A backup made of it would replace today's good one.
     */
    private val incomplete: Boolean get() = !app.storageProblems.complete || app.backupWork.restoring.value

    /** Practice items of the guided tour must not reach the other device. */
    private val pausedByTour: Boolean
        get() = auto.sync.enabled && (app.controller.tutorialActive.value || app.settings.settings.value.tutorial.unfinished)

    /** Watches for changes of the stored sessions (session end, note, deletion) and runs once now (app start). */
    fun start() {
        app.appScope.launch {
            app.sessionRecorder.finished.drop(1).collect { trigger("session") }
        }
        app.appScope.launch {
            app.backupWork.restoring.drop(1).filter { !it }.collect { trigger("restored") }
        }
        // Switched on, or another folder: sync right away
        app.appScope.launch {
            app.settings.settings.map { s -> s.autoBackup.takeIf { it.syncReady }?.sync?.since }.distinctUntilChanged().drop(1)
                .filterNotNull().collect { syncThenBackUp("sync on") }
        }
        app.appScope.launch { syncThenBackUp("start") }
    }

    /** The app came to the front: looks for a new backup of the PC, and backs up when that changed something. */
    fun foreground() {
        // Before the settings are loaded this is false; the start looks as well
        if (auto.syncReady)
            app.appScope.launch {
                if (sync(force = false))
                    run("sync", force = false)
            }
    }

    /** "Sync now" on the settings page: reports the outcome in any case. */
    fun syncNow() {
        app.appScope.launch { syncThenBackUp("sync now", force = true) }
    }

    /** Reads the PC's backup first, so the own one written afterwards holds the result. */
    private suspend fun syncThenBackUp(reason: String, force: Boolean = false) {
        sync(force)
        if (auto.ready && !pausedByTour)
            run(reason, force = false)
    }

    /** One look for the PC's newest backup ([HistorySync.run]); true when it changed something here. */
    private suspend fun sync(force: Boolean): Boolean = mutex.withLock {
        app.ready.await()
        val uri = auto.folderUri
        if (uri == null || !auto.syncReady || pausedByTour || incomplete)
            return@withLock false
        val changed = sync.run(SafBackupFolder(app, uri.toUri()), force)
        systemLog.detail(TAG) { "history sync: changed=$changed, error=${auto.sync.lastError}" }
        changed
    }

    /** Runs in the background if switched on and a folder is chosen. [reason] goes to the log. */
    fun trigger(reason: String) {
        if (!auto.ready || pausedByTour)
            return
        app.appScope.launch { run(reason, force = false) }
    }

    /** "Back up now" on the settings page: writes in any case and reports the file name. */
    fun backupNow() {
        app.appScope.launch { run("now", force = true) }
    }

    private suspend fun run(reason: String, force: Boolean) = mutex.withLock {
        app.ready.await()
        val settings = app.settings.settings.value
        val auto = settings.autoBackup
        val uri = auto.folderUri ?: return@withLock
        if (incomplete) {
            val s = stringsFor(settings.language)
            if (force)
                app.controller.report(AppMessage.AutoBackupFailed(if (app.storageProblems.complete) s.notSavedTitle else s.unreadableTitle))
            return@withLock
        }
        val now = System.currentTimeMillis()
        val running = runningId
        val result = withContext(Dispatchers.IO) {
            AutoBackup.run(SafBackupFolder(app, uri.toUri()), auto, force, runningId = running) {
                Backup.create(
                    now, settings, app.workflows.workflows.value, app.sessions, app.workflows.deleted.value, BackupSource.Phone,
                    app.usage.stats.value,
                )
            }
        }
        // The error of a provider can hold the address of the folder; the settings page shows it
        systemLog.detail(TAG) { "auto backup ($reason): $result" }
        outcome.note(result, now, force)
    }

    companion object {
        private const val TAG = "VapoBackup"

        /** Keeps the access to a folder from the system picker across restarts. */
        fun takePermission(context: Context, tree: Uri) {
            context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }

        /** Gives up the access to a folder that is no longer used. */
        fun releasePermission(context: Context, tree: String?) {
            tree ?: return
            runCatching {
                context.contentResolver.releasePersistableUriPermission(tree.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }

        /** The folder's name as the picker showed it, e.g. "Vapo" (null if the provider does not say). */
        fun folderName(context: Context, tree: Uri): String? = runCatching {
            val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}

/**
 * A folder from the system picker (Storage Access Framework), straight through DocumentsContract
 * (no extra library). Works for local folders and for providers such as the Nextcloud app.
 */
private class SafBackupFolder(private val context: Context, private val tree: Uri) : BackupFolder {
    private val resolver get() = context.contentResolver
    private val folderDoc: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    /** One file in the folder: its document URI, size in bytes and time of writing (null = the provider does not say). */
    private class Child(val uri: Uri, val size: Long?, val modified: Long?)

    private fun queryChildren(): Cursor? {
        val listUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        return resolver.query(listUri, columns, null, null, null)
    }

    /** Name to document of every file in the folder. */
    private fun children(): Map<String, Child> {
        val result = mutableMapOf<String, Child>()
        queryChildren()?.use { c ->
            while (c.moveToNext())
            {
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                result[c.getString(1)] = Child(
                    uri,
                    size = c.longOrNull(DocumentsContract.Document.COLUMN_SIZE),
                    modified = c.longOrNull(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                )
            }
        }
        return result
    }

    /** The value of [column], null when the provider leaves it out or empty. */
    private fun Cursor.longOrNull(column: String): Long? =
        getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong)

    /**
     * The Nextcloud app answers from its cache and, when that is older than a minute, loads the folder in the
     * background ([DocumentsContract.EXTRA_LOADING]) and notifies the cursor afterwards. The cursor has to stay
     * open meanwhile (closing it cancels the loading). Offline or without a notification the wait ends after
     * [REFRESH_MS] and the cached listing counts.
     */
    override suspend fun refresh() {
        queryChildren()?.use { c ->
            if (!c.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
                return
            val loaded = CompletableDeferred<Unit>()
            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) {
                    loaded.complete(Unit)
                }
            }
            c.registerContentObserver(observer)
            try {
                withTimeoutOrNull(REFRESH_MS) { loaded.await() }
            } finally {
                c.unregisterContentObserver(observer)
            }
        }
    }

    /** Null when the provider does not say when the file was written: then it is read every time. */
    override suspend fun version(name: String): String? =
        children()[name]?.let { file -> file.modified?.let { "${file.size}:$it" } }

    override suspend fun list(): Map<String, Long?> = children().mapValues { it.value.size }

    override suspend fun open(name: String): TextSource? =
        children()[name]?.let { file -> StreamSource(size = { file.size }) { inputOf(file, name) } }

    private fun inputOf(file: Child, name: String): InputStream = resolver.openInputStream(file.uri) ?: error("cannot open $name")

    /**
     * Not "write to a temporary file and rename" (#75, tried again and taken back in #101): with
     * the Nextcloud provider createDocument uploads an empty file at once, the content is uploaded
     * later on close under the path it had then, and renameDocument is an immediate MOVE on the
     * server, so a rename turns the still empty upload into the day's file (seen in logcat on
     * 19.12.2026). Instead the bytes are ready in a file of the app ([withPreparedFile]) before "wt" empties the document, and
     * [AutoBackup.run] writes again when today's file is found empty or incomplete.
     */
    override suspend fun write(name: String, text: JsonText<*>): Long = put(name) { text.writeTo(it) }

    override suspend fun copy(name: String, copy: String) {
        val source = children()[name] ?: error("$name is gone")
        put(copy) { stream -> inputOf(source, name).use { it.copyTo(stream) } }
    }

    /** Puts what [fill] writes into the document [name] and returns its size, see [write]. */
    private fun put(name: String, fill: (OutputStream) -> Unit): Long = withPreparedFile(context, fill) { file ->
        file.inputStream().use { content -> openEmpty(name).use { content.copyTo(it) } }
        file.length()
    }

    /** The document [name] to be written from its start; a file of that name is emptied. */
    private fun openEmpty(name: String): OutputStream {
        // Overwrite today's file instead of letting the provider create "name (1).json"
        val existing = children()[name]?.uri
        val truncated = existing?.let { runCatching { resolver.openOutputStream(it, "wt") }.getOrNull() }
        return truncated ?: run {
            // No file yet, or the provider cannot truncate ("w" alone may leave old bytes at the
            // end): a new file instead
            existing?.let { DocumentsContract.deleteDocument(resolver, it) }
            val created = DocumentsContract.createDocument(resolver, folderDoc, MIME, name) ?: error("cannot create $name")
            resolver.openOutputStream(created, "w") ?: error("cannot write $name")
        }
    }

    override suspend fun delete(name: String) {
        children()[name]?.let { DocumentsContract.deleteDocument(resolver, it.uri) }
    }

    private companion object {
        const val MIME = "application/json"

        /** Longest wait for a provider that loads the folder in the background. */
        const val REFRESH_MS = 10_000L
    }
}
