package sunny.app.sb.vapo.app

import kotlin.coroutines.cancellation.CancellationException
import sunny.app.sb.vapo.storage.FileContent
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.TooLargeException
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange

/** What an opened file, a scanned QR code or a pasted text offers ([readImport]). */
sealed interface ImportOffer {
    /** A full backup, to restore or merge. */
    data class Restore(val backup: Backup) : ImportOffer

    /** Shared workflows, to choose from. [message] = what the user has to know about the others, null = nothing. */
    data class Workflows(val workflows: List<Workflow>, val message: AppMessage? = null) : ImportOffer

    /** Nothing usable; [message] says why. */
    data class Refused(val message: AppMessage) : ImportOffer
}

/** Reads [source] as a full backup or shared workflows. A large backup takes seconds, so call it off the UI thread. */
@Suppress("SwallowedException") // the message says it in the user's words
fun readImport(source: TextSource): ImportOffer = try {
    when (val backup = Backup.read(source)) {
        is FileContent.Found -> ImportOffer.Restore(backup.value)
        FileContent.TooNew -> ImportOffer.Refused(AppMessage.BackupTooNew)
        FileContent.Unreadable -> ImportOffer.Refused(AppMessage.FileNewerOrDamaged)
        FileContent.Other -> when (val workflows = WorkflowExchange.read(source)) {
            is FileContent.Found -> offerRunnable(workflows.value)
            FileContent.TooNew -> ImportOffer.Refused(AppMessage.WorkflowsTooNew)
            FileContent.Unreadable -> ImportOffer.Refused(AppMessage.FileNewerOrDamaged)
            FileContent.Other -> ImportOffer.Refused(AppMessage.ImportNothing)
        }
    }
} catch (e: CancellationException) {
    throw e
} catch (e: TooLargeException) {
    ImportOffer.Refused(AppMessage.FileTooLarge)
} catch (e: Exception) {
    ImportOffer.Refused(AppMessage.ReadFailed)
}

/** Leaves out workflows with too many steps ([Workflow.hasTooManySteps]): they come from a mistake or from bad intent. */
private fun offerRunnable(found: List<Workflow>): ImportOffer {
    val (tooLong, runnable) = found.partition { it.hasTooManySteps }
    val message = if (tooLong.isEmpty()) null else AppMessage.ImportTooLong(tooLong.map { it.name })
    return if (message != null && runnable.isEmpty()) ImportOffer.Refused(message) else ImportOffer.Workflows(runnable, message)
}
