package sunny.app.sb.vapo.ui

import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.ui.tour.tourTarget
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import sunny.app.sb.vapo.ui.theme.Spacing

/**
 * The floating toolbar of an editor: undo, redo and a filled "Save" button stay in reach at the
 * bottom while the content scrolls. [more] adds further actions behind them.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EditorToolbar(
    canUndo: Boolean,
    onUndo: () -> Unit,
    canRedo: Boolean,
    onRedo: () -> Unit,
    canSave: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    more: @Composable RowScope.() -> Unit = {},
) {
    val s = strings
    val tint = MaterialTheme.colorScheme.onSurface
    HorizontalFloatingToolbar(expanded = true, modifier = modifier) {
        IconAction(VapoIcons.Undo, s.undo, onUndo, enabled = canUndo, tint = tint)
        IconAction(VapoIcons.Redo, s.redo, onRedo, enabled = canRedo, tint = tint)
        Spacer(Modifier.width(Spacing.xs))
        Button(onClick = onSave, enabled = canSave, modifier = Modifier.behindTour().tourTarget(TutorialTargets.EDITOR_SAVE)) { IconLabel(VapoIcons.Save, s.save) }
        more()
    }
}
