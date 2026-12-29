package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.ble.LogDirection
import sunny.app.sb.vapo.ble.format
import sunny.app.sb.vapo.ble.isVentyPoll
import sunny.app.sb.vapo.ui.theme.Spacing

/**
 * The raw Bluetooth data (newest entries on top), a tool for troubleshooting reached from the menu
 * of the protocol. Filters hide Venty polls and unchanged repetitions so changes stand out. "Copy"
 * puts the whole log into the clipboard, e.g. to pass it on for analysis. The log lines themselves
 * are always English (technical tool).
 */
@Suppress("DEPRECATION") // LocalClipboardManager: simplest cross-platform option
@Composable
fun LogScreen(log: BleLog, onBack: () -> Unit) {
    val s = strings
    val entries by log.entries.collectAsState()
    var hidePolls by rememberSaveable { mutableStateOf(true) }
    var onlyChanges by rememberSaveable { mutableStateOf(true) }
    val clipboard = LocalClipboardManager.current

    val visible = entries.asReversed().filter { e ->
        !(hidePolls && e.isVentyPoll) && !(onlyChanges && e.isRepeat && e.direction != LogDirection.Write)
    }

    Column(Modifier.fillMaxSize()) {
        VapoTopBar(s.bleRaw, onBack = onBack) {
            IconAction(VapoIcons.ContentCopy, s.copyLog, { clipboard.setText(AnnotatedString(log.export())) })
            IconAction(VapoIcons.Delete, s.clearLog, log::clear)
        }
        Column(Modifier.weight(1f).padding(start = Spacing.screenEdge, end = Spacing.screenEdge)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            ToggleChip(s.hidePolls, hidePolls) { hidePolls = !hidePolls }
            ToggleChip(s.onlyChanges, onlyChanges) { onlyChanges = !onlyChanges }
        }
        Text(
            s.logSummary(visible.size, entries.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        if (entries.isEmpty())
            EmptyState(VapoIcons.ReceiptLong, s.bleLogEmpty)
        else SelectionContainer {
            LazyColumn {
                items(visible) { e ->
                    Text(
                        e.format(),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = when (e.direction) {
                            LogDirection.Write -> MaterialTheme.colorScheme.primary
                            LogDirection.Notify -> MaterialTheme.colorScheme.secondary
                            LogDirection.Read -> MaterialTheme.colorScheme.tertiary
                            LogDirection.Info -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(vertical = 1.dp),
                    )
                }
            }
        }
        }
    }
}
