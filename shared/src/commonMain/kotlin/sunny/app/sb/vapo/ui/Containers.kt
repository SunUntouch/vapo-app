package sunny.app.sb.vapo.ui

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.theme.connectedShape
import sunny.app.sb.vapo.ui.tour.behindTour

/**
 * Card color of the design tokens, one step below the tracks and chips that sit on it. Plain
 * `Card`s of older screens use it too.
 */
@Composable
fun vapoCardColors() = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)

/**
 * The card of the app: a surface that holds things that belong together, with an optional heading.
 *
 * @param spacing room between the entries of [content]
 */
@Composable
fun VapoCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    spacing: Dp = Spacing.s,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(VapoTheme.shapes.large),
        colors = vapoCardColors(),
    ) {
        Column(Modifier.padding(Spacing.cardPadding), verticalArrangement = Arrangement.spacedBy(spacing)) {
            title?.let { Text(it, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = Spacing.s)) }
            content()
        }
    }
}

/** The one heading style for a group of entries outside a card ("Today", "Favorites"). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = modifier.padding(bottom = 6.dp),
)

/** One row of a [ListGroup]. */
internal class ListGroupEntry(
    val modifier: Modifier,
    val onClick: (() -> Unit)?,
    val onLongClick: (() -> Unit)?,
    val outlined: Boolean,
    val content: @Composable RowScope.() -> Unit,
)

/** Collects the entries of a [ListGroup]. */
class ListGroupScope {
    internal val entries = mutableListOf<ListGroupEntry>()

    /**
     * Adds one row; with [onClick] the whole row can be tapped, with [onLongClick] also held.
     * [outlined] frames the row in the primary color: "this one is current" (the active device),
     * not a selection, which stays secondaryContainer (design system rule 1). [modifier] goes on the
     * row's surface (e.g. a tour mark).
     */
    fun entry(
        onClick: (() -> Unit)? = null,
        onLongClick: (() -> Unit)? = null,
        outlined: Boolean = false,
        modifier: Modifier = Modifier,
        content: @Composable RowScope.() -> Unit,
    ) {
        entries += ListGroupEntry(modifier, onClick, onLongClick, outlined, content)
    }
}

/**
 * Rows that form one list: segmented, with round corners only at the top and bottom of the group.
 *
 * ```
 * ListGroup {
 *     entry(onClick = { open() }) { Text("Balloons") }
 *     entry { Text("Firmware 1.2") }
 * }
 * ```
 */
@Composable
fun ListGroup(modifier: Modifier = Modifier, build: ListGroupScope.() -> Unit) {
    val entries = ListGroupScope().apply(build).entries
    val shapes = VapoTheme.shapes
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.groupGap)) {
        entries.forEachIndexed { i, entry ->
            val onClick = entry.onClick
            val content = entry.content
            val shape = connectedShape(i, entries.size, shapes.large, shapes.groupInner, vertical = true)
            val color = MaterialTheme.colorScheme.surfaceContainer
            val border = if (entry.outlined) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
            val row: @Composable () -> Unit = {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = Spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                    content = content,
                )
            }
            if (entry.onLongClick != null)
                Surface(
                    Modifier.behindTour().then(entry.modifier).fillMaxWidth().clip(shape).combinedClickable(onClick = onClick ?: {}, onLongClick = entry.onLongClick),
                    shape = shape,
                    color = color,
                    border = border,
                    content = row,
                )
            else if (onClick != null)
                Surface(onClick = onClick, modifier = Modifier.behindTour().then(entry.modifier).fillMaxWidth(), shape = shape, color = color, border = border, content = row)
            else
                Surface(modifier = Modifier.behindTour().then(entry.modifier).fillMaxWidth(), shape = shape, color = color, border = border, content = row)
        }
    }
}
