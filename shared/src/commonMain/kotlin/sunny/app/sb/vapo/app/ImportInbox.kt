package sunny.app.sb.vapo.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.workflow.Workflow

/**
 * What was opened or shared with the app and waits for the user's answer: workflows to take over or a full
 * backup to restore. Reads it, keeps it until the UI has asked, and changes nothing by itself.
 */
class ImportInbox internal constructor(
    private val scope: CoroutineScope,
    private val report: (AppMessage) -> Unit,
) {
    private val _workflows = MutableStateFlow<List<Workflow>?>(null)

    /** Workflows offered for import (file, share, clipboard, QR); the UI asks which to take. */
    val workflows: StateFlow<List<Workflow>?> = _workflows.asStateFlow()

    private val _backup = MutableStateFlow<Backup?>(null)

    /** A full backup that was opened and waits for "restore" (or cancel). */
    val backup: StateFlow<Backup?> = _backup.asStateFlow()

    private val _readingFile = MutableStateFlow(false)

    /** An opened file is being read ([offerFile]); a large backup takes some seconds. */
    val readingFile: StateFlow<Boolean> = _readingFile.asStateFlow()

    private var readJob: Job? = null

    fun offer(text: String) = offer(readImport(TextInMemory(text)))

    private fun offer(found: ImportOffer) = when (found) {
        is ImportOffer.Restore -> _backup.value = found.backup
        is ImportOffer.Workflows -> {
            _workflows.value = found.workflows
            found.message?.let(report)
        }
        is ImportOffer.Refused -> report(found.message)
    }

    fun offerFile(source: TextSource) {
        val before = readJob
        before?.cancel()
        readJob = scope.launch {
            // Reading cannot be interrupted, and two large files at once might not fit into the memory
            before?.join()
            _readingFile.value = true
            try {
                offer(withContext(Dispatchers.Default) { readImport(source) })
            } finally {
                _readingFile.value = false
            }
        }
    }

    fun cancelReading() {
        readJob?.cancel()
    }

    fun clearBackup() {
        _backup.value = null
    }

    fun clearWorkflows() {
        _workflows.value = null
    }
}

/** Offers what a short [text] holds (clipboard, QR code, shared text): workflows or a full backup. */
fun VapoController.offerImport(text: String) = importInbox.offer(text)

/**
 * Reads an opened file in the background and offers its content like [offerImport]. A file that cannot be read
 * at all or is too large for the memory gets its own message (inbox/vapo-app#125, inbox/vapo-app#140).
 */
fun VapoController.offerImportFile(source: TextSource) = importInbox.offerFile(source)

/** The user no longer wants the file that is being read. */
fun VapoController.cancelReading() = importInbox.cancelReading()

/** The question about [VapoController.pendingImport] is answered. */
fun VapoController.clearImport() = importInbox.clearWorkflows()

/** The question about [VapoController.pendingBackup] is answered. */
fun VapoController.clearBackup() = importInbox.clearBackup()
