package sunny.app.sb.vapo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonShapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.theme.Spacing

/**
 * "Start" with variants: the wide part starts right away, the narrow part opens a menu with the
 * other ways to start ([variants]). Without variants it is just the start button.
 *
 * While [running], it turns into one stop button in the error colors ([onStop]), which works even
 * when starting is not possible.
 *
 * @param fill takes the whole width; otherwise the button is only as wide as its content (cards).
 * @param iconOnly shows only ▶ / ■ without the word, for narrow places like the one-line entries of the workflow list; screen
 *   readers still hear the label.
 * @param tonal the quieter color of [androidx.compose.material3.FilledTonalButton], for a list with many start buttons
 * @param paint state colors instead of the accent ([SplitPaint]); ignored while disabled or running
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StartSplitButton(
    label: String,
    onStart: () -> Unit,
    variants: List<MenuEntry>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    running: Boolean = false,
    onStop: () -> Unit = {},
    fill: Boolean = true,
    iconOnly: Boolean = false,
    tonal: Boolean = false,
    paint: SplitPaint? = null,
) {
    var open by remember { mutableStateOf(false) }
    val showMenu = variants.isNotEmpty() && !running
    val count = if (showMenu) 2 else 1
    val minHeight = if (fill) 48.dp else 40.dp
    val colors = MaterialTheme.colorScheme
    // A painted button draws its brush behind a transparent container; disabled it stays plain
    val painted = paint?.takeIf { enabled && !running }
    val startColors = when {
        painted != null -> ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = painted.content)
        tonal -> ButtonDefaults.filledTonalButtonColors()
        else -> ButtonDefaults.buttonColors()
    }
    Row(
        if (fill) modifier.fillMaxWidth() else modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.groupGap),
    ) {
        SplitButtonDefaults.LeadingButton(
            onClick = if (running) onStop else onStart,
            modifier = (if (fill) Modifier.weight(1f) else Modifier)
                .heightIn(min = minHeight)
                .then(if (painted != null) Modifier.background(painted.lead, groupShape(0, count)) else Modifier),
            enabled = running || enabled,
            shapes = partShapes(0, count),
            colors = if (running) ButtonDefaults.buttonColors(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer) else startColors,
        ) {
            val text = if (running) strings.stop else label
            VIcon(if (running) VapoIcons.StopFilled else VapoIcons.PlayArrowFilled, if (iconOnly) text else null)
            if (!iconOnly) {
                Spacer(Modifier.width(Spacing.s))
                Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (showMenu)
            Box {
                val description = strings.startOptions
                SplitButtonDefaults.TrailingButton(
                    checked = open,
                    onCheckedChange = { open = it },
                    modifier = Modifier
                        .heightIn(min = minHeight)
                        .then(if (painted != null) Modifier.background(painted.trail, groupShape(1, count)) else Modifier)
                        .semantics { contentDescription = description },
                    enabled = enabled,
                    shapes = partShapes(1, count),
                    colors = startColors,
                ) {
                    VIcon(VapoIcons.ArrowDropDown)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    variants.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text(entry.label) },
                            leadingIcon = { VIcon(entry.icon) },
                            onClick = { open = false; entry.action() },
                        )
                    }
                }
            }
    }
}

/**
 * Colors of a [StartSplitButton] that shows a device state instead of the accent (the start in the
 * dial, #58): [lead] is drawn behind the wide part, [trail] behind the arrow, so a gradient can end
 * in the arrow's color.
 *
 * @property content text and icon color on top of the brushes
 */
class SplitPaint(val lead: Brush, val trail: Brush, val content: Color)

/** Group corners for one half of the split button, following the corner setting. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun partShapes(index: Int, count: Int): SplitButtonShapes {
    val shape = groupShape(index, count)
    return SplitButtonShapes(shape, RoundedCornerShape(VapoTheme.shapes.groupInner), shape)
}
