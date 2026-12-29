package sunny.app.sb.vapo.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.theme.connectedShape
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.describe

/*
 * The steps of the workflow editor as one connected list: compact rows that are tapped to choose a
 * step and dragged to move it.
 */

/** The icon of a step type, shared by the step list and the "Add step" chips. */
fun WorkflowStep.icon(): ImageVector = when (this) {
    is WorkflowStep.SetTarget -> VapoIcons.DeviceThermostat
    is WorkflowStep.Pump -> VapoIcons.Air
    is WorkflowStep.FillBalloon -> VapoIcons.Balloon
    is WorkflowStep.Wait -> VapoIcons.HourglassEmpty
    is WorkflowStep.Heater -> VapoIcons.PowerSettingsNew
    is WorkflowStep.SetHeatMode -> VapoIcons.RocketLaunch
    is WorkflowStep.Notify -> VapoIcons.Notifications
    is WorkflowStep.WaitForTap -> VapoIcons.BackHand
    is WorkflowStep.Repeat -> VapoIcons.Repeat
    is WorkflowStep.Unknown -> VapoIcons.Info
}

/**
 * The steps as rows of one group. A tap chooses a step ([onSelect], again to close it), the chosen
 * one is framed and, with [editor] given, shows its settings below its row and a delete button
 * ([onDelete]) in it. A long press on a row,
 * or dragging its handle, moves it ([reorder]); screen readers get "move up" and "move down" instead.
 */
@Composable
fun StepList(
    steps: List<WorkflowStep>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onDelete: (index: Int) -> Unit,
    reorder: ColumnReorderState,
    modifier: Modifier = Modifier,
    editor: (@Composable (index: Int) -> Unit)? = null,
) {
    reorder.count = steps.size
    Column(
        modifier.fillMaxWidth().onGloballyPositioned { reorder.columnTop = it.positionInRoot().y },
        verticalArrangement = Arrangement.spacedBy(Spacing.groupGap),
    ) {
        steps.forEachIndexed { i, step ->
            StepRow(i, steps.size, step, i == selected, onSelect, onMove, onDelete, reorder, editor)
        }
    }
}

/** One row of [StepList] with the settings of the step below it while it is chosen. */
@Composable
private fun StepRow(
    index: Int,
    count: Int,
    step: WorkflowStep,
    chosen: Boolean,
    onSelect: (Int?) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onDelete: (index: Int) -> Unit,
    reorder: ColumnReorderState,
    editor: (@Composable (index: Int) -> Unit)?,
) {
    val s = strings
    val colors = MaterialTheme.colorScheme
    val shapes = VapoTheme.shapes
    val label = step.describe(s, LocalTempUnit.current)
    val dragged = reorder.draggedIndex == index

    Surface(
        modifier = Modifier.fillMaxWidth().reorderEntry(reorder, index),
        shape = connectedShape(index, count, shapes.large, shapes.groupInner, vertical = true),
        color = colors.surfaceContainer,
        border = if (chosen) BorderStroke(SELECTED_BORDER, colors.primary) else null,
        shadowElevation = if (dragged) DRAGGED_ELEVATION else 0.dp,
    ) {
        Column {
            Row(
                Modifier.behindTour().fillMaxWidth()
                    .clickable { onSelect(if (chosen) null else index) }
                    .semantics {
                        selected = chosen
                        customActions = listOfNotNull(
                            CustomAccessibilityAction(s.moveUp) { onMove(index, index - 1); true }.takeIf { index > 0 },
                            CustomAccessibilityAction(s.moveDown) { onMove(index, index + 1); true }.takeIf { index < count - 1 },
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Long press here picks the row up; the handle next to it does so right away
                Row(
                    Modifier.weight(1f).reorderGrip(reorder, index).padding(start = ROW_PADDING, top = Spacing.m, bottom = Spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    VIcon(step.icon())
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                }
                // Only with the settings below: elsewhere the card with the settings has the button
                if (chosen && editor != null)
                    IconAction(VapoIcons.Delete, s.delete, { onDelete(index) }, tint = colors.error)
                Box(Modifier.size(HANDLE_SIZE).reorderGrip(reorder, index, immediate = true), contentAlignment = Alignment.Center) {
                    VIcon(VapoIcons.DragIndicator, tint = colors.onSurfaceVariant)
                }
            }
            // Folded while the row is dragged, so a tall entry does not have to be hauled around
            if (editor != null && chosen && !dragged)
                Column(Modifier.padding(start = Spacing.m, end = Spacing.m, bottom = Spacing.m)) {
                    editor(index)
                }
        }
    }
}

private val SELECTED_BORDER = 2.dp
private val DRAGGED_ELEVATION = 6.dp
private val ROW_PADDING = 14.dp
private val HANDLE_SIZE = 48.dp
