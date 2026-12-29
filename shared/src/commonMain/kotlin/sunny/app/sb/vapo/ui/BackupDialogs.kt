package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.BackupTask
import sunny.app.sb.vapo.app.BackupWork
import sunny.app.sb.vapo.app.BackupWorkState
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.clearBackup
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.formatDateTime

/** A task shorter than this shows no progress dialog, which would only flash up. */
private const val PROGRESS_AFTER_MS = 300L

/**
 * Everything the user sees of creating and restoring a full backup: the question what to do with an opened one, the
 * progress and the result. The work itself is done by [work], which goes on when these dialogs are gone.
 *
 * @param transfer opens the "save as" dialog for a finished backup
 * @param onReplace called before a backup replaces everything
 */
@Composable
fun BackupDialogs(controller: VapoController, work: BackupWork, transfer: WorkflowTransfer?, onReplace: () -> Unit) {
    val usage = LocalUsage.current
    val state by work.state.collectAsState()
    val ready by work.ready.collectAsState()
    val offered by controller.pendingBackup.collectAsState()
    val export by work.export.collectAsState()

    LaunchedEffect(export, transfer) {
        val finished = export ?: return@LaunchedEffect
        if (transfer != null) {
            transfer.save(finished.fileName, finished.text, finished.saved)
            work.exportTaken()
        }
    }

    BackupWorkDialog(state, onDismiss = work::dismiss)
    // Not before everything is loaded: until then every device looks empty, and "Replace" would be suggested
    offered?.takeIf { ready && state == BackupWorkState.Idle }?.let { backup ->
        RestoreDialog(
            backup,
            emptyDevice = remember(backup) { work.isEmpty },
            onMerge = {
                usage?.action("backup.merge")
                controller.clearBackup()
                work.merge(backup)
            },
            onReplace = {
                usage?.action("backup.restore")
                controller.clearBackup()
                onReplace()
                work.replace(backup)
            },
            onDismiss = {
                usage?.action("backup.restore-cancel")
                controller.clearBackup()
            },
        )
    }
}

/** The progress or result of [BackupWork]. */
@Composable
private fun BackupWorkDialog(state: BackupWorkState, onDismiss: () -> Unit) {
    val s = strings
    when (state) {
        BackupWorkState.Idle -> Unit
        is BackupWorkState.Running -> ProgressDialog(s.backupRunning(state.task))
        is BackupWorkState.Failed -> ResultDialog(s.backupFailedTitle(state.task), onDismiss) {
            Text(if (state.outOfMemory) s.notEnoughMemory(state.task) else s.backupFailedText(state.task, state.detail))
        }
        BackupWorkState.GaveUp -> ResultDialog(s.backupFailedTitle(BackupTask.Replace), onDismiss) { Text(s.restoreGaveUp) }
        BackupWorkState.Waiting -> ResultDialog(s.restoreWaitingTitle, onDismiss) { Text(s.restoreWaitingText) }
        is BackupWorkState.NotSaved -> ResultDialog(s.restoreNotSavedTitle, onDismiss) { Text(s.restoreNotSavedText(state.data.sorted())) }
        is BackupWorkState.Restored -> ResultDialog(s.restoredTitle, onDismiss) {
            Text(s.restoredText)
            state.what.sorted().forEach { Text("• " + s.setUpAgain(it)) }
        }
    }
}

/** Covers the app while [title] is going on; it cannot be dismissed. */
@Composable
private fun ProgressDialog(title: String) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(PROGRESS_AFTER_MS)
        shown = true
    }
    if (shown)
        AppDialog(
            onDismissRequest = {},
            title = { Text(title) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = {},
        )
}

@Composable
private fun ResultDialog(title: String, onDismiss: () -> Unit, text: @Composable ColumnScope.() -> Unit) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { DialogText(text) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(strings.ok) } },
    )
}

/** Paragraphs with some room between them. */
@Composable
private fun DialogText(content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

/**
 * Asks what to do with an opened [backup]: what it holds, and what comes along with "Replace" and "Merge" (inbox/vapo-app#122).
 * The suggested one is explained first and is the main button: "Replace" on an [emptyDevice], where there is nothing
 * to lose and merging would leave out the settings, "Merge" everywhere else (inbox/vapo-app#139).
 */
@Composable
internal fun RestoreDialog(backup: Backup, emptyDevice: Boolean, onMerge: () -> Unit, onReplace: () -> Unit, onDismiss: () -> Unit) {
    val s = strings
    val merge = RestoreChoice(s.backupMerge, s.restoreMergeText, isDangerous = false, onMerge)
    // In the error colour where it deletes something
    val replace = RestoreChoice(s.backupReplace, s.restoreReplaceText, isDangerous = !emptyDevice, onReplace)
    val (suggested, other) = if (emptyDevice) replace to merge else merge to replace
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.restoreTitle) },
        text = {
            DialogText {
                Text(contents(backup, s))
                if (backup.incomplete)
                    Text(s.restoreIncomplete)
                if (emptyDevice)
                    Text(s.restoreEmptyDevice)
                for (choice in listOf(suggested, other))
                {
                    Column {
                        Text(choice.label, fontWeight = FontWeight.Bold)
                        Text(choice.text)
                    }
                }
            }
        },
        confirmButton = { ChoiceButton(suggested) },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
            ChoiceButton(other)
        },
    )
}

private class RestoreChoice(val label: String, val text: String, val isDangerous: Boolean, val choose: () -> Unit)

@Composable
private fun ChoiceButton(choice: RestoreChoice) {
    TextButton(onClick = choice.choose) {
        Text(choice.label, color = if (choice.isDangerous) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    }
}

private fun contents(backup: Backup, s: Strings): String = s.restoreContents(
    formatDateTime(backup.createdAt, if (s === De) "de" else "en"),
    backup.workflows.size,
    backup.settings.balloons.size,
    backup.sessions.size,
)
