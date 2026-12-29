package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.theme.StatusRole

/**
 * A big on/off button for a device function. The [label] is the fixed name ("Heater") and never
 * turns into an action; the state stands below it. Off it is round and neutral, on it gets more
 * angular and takes the color of its [role].
 *
 * @param state what the device does right now ("heating to 190 °C", "off")
 * @param checked the wanted state; show it at once, even before the device reports it
 * @param pending the device has not confirmed [checked] yet: shows "sending …" with a spinner
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StateToggle(
    label: String,
    state: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector,
    role: StatusRole,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pending: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val shapes = VapoTheme.shapes
    val shownState = if (pending) strings.sending else state
    ToggleButton(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.heightIn(min = 64.dp).semantics { stateDescription = shownState },
        enabled = enabled,
        shapes = ToggleButtonShapes(
            shape = RoundedCornerShape(shapes.extraLarge),
            pressedShape = RoundedCornerShape(shapes.extraSmall),
            checkedShape = RoundedCornerShape(shapes.small),
        ),
        colors = ToggleButtonDefaults.toggleButtonColors(
            containerColor = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
            checkedContainerColor = role.color,
            checkedContentColor = role.onColor,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = Spacing.m),
    ) {
        if (pending)
            CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        else
            VIcon(icon)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp))
            Text(shownState, style = MaterialTheme.typography.labelMedium, color = LocalContentColor.current.copy(alpha = 0.85f))
        }
    }
}
