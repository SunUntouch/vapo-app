package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.theme.Spacing

/** The one thing that can be done about an empty or failed view. */
data class StateAction(val label: String, val onClick: () -> Unit)

/** What a list shows when there is nothing in it: an icon, one sentence and at most one action. */
@Composable
fun EmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier, action: StateAction? = null) =
    MessageState(icon, text, MaterialTheme.colorScheme.onSurfaceVariant, action, modifier)

/** Something did not work: like [EmptyState], in the error color and with a warning sign. */
@Composable
fun ErrorState(text: String, modifier: Modifier = Modifier, action: StateAction? = null) =
    MessageState(VapoIcons.Warning, text, MaterialTheme.colorScheme.error, action, modifier)

@Composable
private fun MessageState(icon: ImageVector, text: String, tint: Color, action: StateAction?, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        VIcon(icon, size = 48.dp, tint = tint)
        Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.let { FilledTonalButton(onClick = it.onClick) { Text(it.label) } }
    }
}
