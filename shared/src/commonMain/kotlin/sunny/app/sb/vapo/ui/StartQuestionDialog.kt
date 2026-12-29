package sunny.app.sb.vapo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.app.OutsideStarts
import sunny.app.sb.vapo.app.StartQuestion
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.DemoBlePlatform

/** Asks for the device of a workflow started by a widget or shortcut, while [starts] has a question (inbox/vapo-app#148). */
@Composable
internal fun StartQuestionDialog(starts: OutsideStarts) {
    val question by starts.question.collectAsState()
    question?.let { StartQuestionDialog(it, onChoose = starts::answer, onDismiss = starts::dismiss) }
}

/** The dialog for one [question]; [onChoose] starts, so the hint says what a tap does. */
@Composable
internal fun StartQuestionDialog(question: StartQuestion, onChoose: (KnownDevice) -> Unit, onDismiss: () -> Unit) {
    val s = LocalStrings.current
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.startOnWhich(question.workflow.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(s.startOnWhichHint)
                question.choices.forEach { known ->
                    Card(Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(known) }) {
                        Row(
                            Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            DeviceBadge(known, connected = false, size = 40.dp)
                            Text(
                                known.displayName(s) + if (DemoBlePlatform.isDemo(known.address)) s.demoSuffix else "",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}
