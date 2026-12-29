package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.tour.behindTour

/*
 * Rows of chips for lists that are long or change (devices, filters, sort keys). They wrap instead
 * of being cut off at the screen edge.
 */

/** Filters that can be combined; a chosen one shows a check mark. */
@Composable
fun <T> FilterChipRow(
    options: List<Pair<T, String>>,
    selected: Set<T>,
    onToggle: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        options.forEach { (value, label) -> ToggleChip(label, value in selected) { onToggle(value) } }
    }
}

/**
 * One chip of a [FilterChipRow], also for rows that mix filters and sort keys (the `leading` slot
 * of [SortChipRow]).
 */
@Composable
fun ToggleChip(label: String, on: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = on,
        onClick = onClick,
        modifier = Modifier.behindTour(),
        label = { Text(label) },
        leadingIcon = if (on) ({ VIcon(VapoIcons.Check, size = ChipIconSize) }) else null,
        shape = RoundedCornerShape(VapoTheme.shapes.small),
    )
}

/** What is sorted by, and in which direction. */
data class SortChoice<T>(val key: T, val descending: Boolean) {
    /** Tapping the chosen key flips the direction; another key starts with its own default. */
    fun tapped(tapped: T, startsDescending: (T) -> Boolean = { false }): SortChoice<T> =
        if (tapped == key) copy(descending = !descending) else SortChoice(tapped, startsDescending(tapped))
}

/**
 * Filters ([leading]) and one sort chip in a wrapping row. The sort chip shows the chosen key with
 * its direction and opens a menu of all keys; choosing the chosen key again flips the direction.
 *
 * One chip instead of one chip per key (#17, N4): with five or six keys plus filters the row took
 * three lines before the list started.
 */
@Composable
fun <T> SortChipRow(
    options: List<Pair<T, String>>,
    sort: SortChoice<T>,
    onSort: (SortChoice<T>) -> Unit,
    modifier: Modifier = Modifier,
    startsDescending: (T) -> Boolean = { false },
    /** Chips in front of the sort chip in the same wrapping row, e.g. a filter. */
    leading: @Composable () -> Unit = {},
) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        leading()
        SortMenuChip(options, sort, onSort, startsDescending)
    }
}

/** The sort chip of a [SortChipRow] with its menu of keys. */
@Composable
private fun <T> SortMenuChip(
    options: List<Pair<T, String>>,
    sort: SortChoice<T>,
    onSort: (SortChoice<T>) -> Unit,
    startsDescending: (T) -> Boolean,
) {
    val s = strings
    var open by remember { mutableStateOf(false) }
    val chosenLabel = options.firstOrNull { it.first == sort.key }?.second ?: s.sortBy
    val direction = if (sort.descending) s.sortDescendingState else s.sortAscendingState
    val arrow = if (sort.descending) VapoIcons.ArrowDownward else VapoIcons.ArrowUpward
    Box {
        FilterChip(
            selected = false,
            onClick = { open = true },
            label = { Text(chosenLabel) },
            leadingIcon = { VIcon(VapoIcons.SwapVert, size = ChipIconSize) },
            trailingIcon = { VIcon(arrow, size = ChipIconSize) },
            shape = RoundedCornerShape(VapoTheme.shapes.small),
            // Read as "Sort: Name, ascending" instead of only the key's name
            modifier = Modifier.behindTour().semantics(mergeDescendants = true) {
                contentDescription = s.sortBy + ": " + chosenLabel
                stateDescription = direction
            },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, label) ->
                val chosen = value == sort.key
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = { if (chosen) VIcon(VapoIcons.Check) else Spacer(Modifier.size(ChipIconSize)) },
                    trailingIcon = if (chosen) ({ VIcon(arrow) }) else null,
                    onClick = {
                        onSort(sort.tapped(value, startsDescending))
                        open = false
                    },
                    modifier = if (chosen) Modifier.semantics { stateDescription = direction } else Modifier,
                )
            }
        }
    }
}

private val ChipIconSize = Spacing.l
