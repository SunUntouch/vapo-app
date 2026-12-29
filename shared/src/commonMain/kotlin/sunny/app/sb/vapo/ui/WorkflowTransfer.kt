package sunny.app.sb.vapo.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.util.qrMatrix
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange

/**
 * What the platform does to move workflows in and out of the app. Results that bring workflows in
 * go to VapoController: files (opened, shared to the app) to offerImportFile, texts (QR code, shared text) to offerImport.
 */
interface WorkflowTransfer {
    /** Whether [share] exists here (false on the desktop: there is no share sheet). */
    val canShare: Boolean get() = true

    /** Whether [scanQr] exists here (false on the desktop: no camera scanner). */
    val canScanQr: Boolean get() = true

    /** Share sheet with a file (messenger, mail, cloud). */
    fun share(fileName: String, content: String)

    /** "Save as" dialog of the system. [saved] is reported once the file is completely written (a failure always is). */
    fun save(fileName: String, content: String, saved: AppMessage? = null)

    /** The same for a full backup, which is too large for one text in memory. */
    fun save(fileName: String, text: JsonText<*>, saved: AppMessage? = null)

    /** "Open" dialog of the system for an exported file. */
    fun open()

    /** Camera scan of a workflow QR code. */
    fun scanQr()
}

/**
 * Import and export entries of the workflows tab's menu: import from file, clipboard or QR code;
 * export or share all. [close] closes the surrounding menu.
 */
@Composable
fun TransferMenuItems(all: List<Workflow>, transfer: WorkflowTransfer?, onPaste: () -> Unit, close: () -> Unit) {
    val s = strings
    if (transfer != null)
        DropdownMenuItem(text = { Text(s.importFile) }, leadingIcon = { VIcon(VapoIcons.FolderOpen) }, onClick = { close(); transfer.open() })
    DropdownMenuItem(text = { Text(s.importClipboard) }, leadingIcon = { VIcon(VapoIcons.ContentCopy) }, onClick = { close(); onPaste() })
    if (transfer != null) {
        if (transfer.canScanQr)
            DropdownMenuItem(text = { Text(s.importQr) }, leadingIcon = { VIcon(VapoIcons.QrCodeScanner) }, onClick = { close(); transfer.scanQr() })
        DropdownMenuItem(
            text = { Text(s.exportAllFile) },
            leadingIcon = { VIcon(VapoIcons.Save) },
            enabled = all.isNotEmpty(),
            onClick = { close(); transfer.save(WorkflowExchange.fileName(all), WorkflowExchange.toFile(all)) },
        )
        if (transfer.canShare)
            DropdownMenuItem(
                text = { Text(s.shareAll) },
                leadingIcon = { VIcon(VapoIcons.Share) },
                enabled = all.isNotEmpty(),
                onClick = { close(); transfer.share(WorkflowExchange.fileName(all), WorkflowExchange.toFile(all)) },
            )
    }
}

/**
 * Asks which of the offered workflows to import (all ticked), with their facts, so nothing unknown
 * lands in the list unnoticed.
 */
@Composable
fun ImportDialog(offered: List<Workflow>, onImport: (List<Workflow>) -> Unit, onDismiss: () -> Unit) {
    val s = strings
    val chosen = rememberSaveable(offered) { mutableStateOf(offered.map { it.id }.toSet()) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.importTitle) },
        text = {
            Column {
                offered.forEach { w ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH_TARGET).toggleable(value = w.id in chosen.value, role = Role.Checkbox) { ticked ->
                            chosen.value = if (ticked) chosen.value + w.id else chosen.value - w.id
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = w.id in chosen.value, onCheckedChange = null)
                        Column(Modifier.padding(start = 8.dp, top = 6.dp, bottom = 6.dp)) {
                            Text(w.name, style = MaterialTheme.typography.titleSmall)
                            Text(w.metaLine(s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onImport(offered.filter { it.id in chosen.value }) }, enabled = chosen.value.isNotEmpty()) {
                Text(s.importButton(chosen.value.size))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}

/**
 * Shows that an opened file is being read, for a large backup some seconds (inbox/vapo-app#140); closing it drops the file.
 * It appears after [READING_HINT_MS] only, so it does not flash up for the usual small file.
 */
@Composable
fun ReadingFileDialog(reading: Boolean, onCancel: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(reading) {
        if (reading)
            delay(READING_HINT_MS)
        visible = reading
    }
    if (!visible || !reading)
        return
    val s = strings
    AppDialog(
        onDismissRequest = onCancel,
        title = { Text(s.readingFile) },
        text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = onCancel) { Text(s.cancel) } },
    )
}

private const val READING_HINT_MS = 400L

/** Shows [workflow] as a QR code to scan with another phone (black on white, as scanners expect). */
@Composable
fun QrDialog(workflow: Workflow, onDismiss: () -> Unit) {
    val s = strings
    val text = WorkflowExchange.toCompact(listOf(workflow))
    val matrix = remember(text) { if (text.length <= WorkflowExchange.QR_MAX_CHARS) qrMatrix(text) else null }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(workflow.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (matrix == null) {
                    Text(s.qrTooBig)
                } else {
                    Canvas(Modifier.fillMaxWidth().aspectRatio(1f).background(Color.White)) {
                        val cell = size.width / matrix.size
                        matrix.forEachIndexed { y, row ->
                            row.forEachIndexed { x, dark ->
                                if (dark)
                                    drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
                            }
                        }
                    }
                    Text(s.qrHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(s.close) } },
    )
}
