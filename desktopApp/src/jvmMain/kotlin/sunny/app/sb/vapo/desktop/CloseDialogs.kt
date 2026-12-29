package sunny.app.sb.vapo.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.ui.AppDialog

/** The questions and the progress while the window closes, see [AppCloser]. Nothing while it stays open. */
@Composable
fun CloseDialogs(step: CloseStep, closer: AppCloser, s: Strings) {
    when (step) {
        CloseStep.Open -> Unit
        CloseStep.AskAboutHeater -> AppDialog(
            onDismissRequest = closer::cancel,
            title = { Text(s.closeHeaterTitle) },
            text = { Text(s.closeHeaterText) },
            confirmButton = {
                Buttons(
                    s.cancel to closer::cancel,
                    s.closeHeaterKeep to { closer.switchOffAndQuit(heaterOff = false) },
                    s.closeHeaterOff to { closer.switchOffAndQuit(heaterOff = true) },
                )
            },
        )
        CloseStep.SwitchingOff -> Progress(s.closeSwitchingOff)
        is CloseStep.NotConfirmed -> AppDialog(
            // Only by a button: a click beside it must not decide anything here
            onDismissRequest = {},
            title = { Text(step.parts.sorted().joinToString("\n") { s.switchOffOpenTitle(it) }) },
            text = { Text(s.closeOpenText) },
            confirmButton = { Buttons(s.closeAnyway to closer::quit, s.closeReconnect to closer::stayOpen) },
        )
        CloseStep.Saving -> Progress(s.closeSaving)
    }
}

/** Text and action of each button, the suggested one last; they wrap in a narrow window. */
@Composable
private fun Buttons(vararg buttons: Pair<String, () -> Unit>) {
    FlowRow(horizontalArrangement = Arrangement.End) {
        buttons.forEach { (text, action) -> TextButton(onClick = action) { Text(text) } }
    }
}

@Composable
private fun Progress(text: String) {
    AppDialog(
        onDismissRequest = {},
        confirmButton = {},
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text(text)
            }
        },
    )
}
