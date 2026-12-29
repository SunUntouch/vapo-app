package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.formatDate
import sunny.app.sb.vapo.usage.UsageStats
import sunny.app.sb.vapo.usage.UsageTracker
import sunny.app.sb.vapo.util.formatDurationReadable

/**
 * Usage statistics of the app for screens deep in the tree (actions like "target.dial");
 * null = not counted (previews, tests).
 */
val LocalUsage = staticCompositionLocalOf<UsageTracker?> { null }

/** The four views of the usage page. */
private enum class UsageView { Screens, Actions, Settings, QuickExits }

/** Sort keys of the usage lists; [Time] only applies to screens. */
private enum class UsageSort { Count, Time, Name }

/** One row of a usage list: technical key, detail line and the numbers it can be sorted by. */
private data class UsageRow(val key: String, val detail: String, val count: Long, val time: Long)

/**
 * Shows the usage statistics ([UsageTracker], inbox/vapo-app#3): screens with visits and time, actions,
 * changed settings and quick exits. "Copy as JSON" hands the raw numbers on for analysis; "Reset"
 * starts counting again (e.g. right after a redesign, for a before/after comparison).
 *
 * The keys stay technical (like the BLE log): they are the stable names the numbers are compared by.
 */
@OptIn(ExperimentalLayoutApi::class)
@Suppress("DEPRECATION") // LocalClipboardManager: simplest cross-platform option
@Composable
fun UsageScreen(
    tracker: UsageTracker,
    onBack: () -> Unit,
    /** The "count app usage" setting, shown on top (it moved here from the old app menu, #38). */
    counting: Boolean,
    onCounting: (Boolean) -> Unit,
) {
    val s = strings
    val stats by tracker.stats.collectAsState()
    val clipboard = LocalClipboardManager.current
    var view by rememberSaveable { mutableStateOf(UsageView.Screens) }
    var sort by rememberSaveable { mutableStateOf(UsageSort.Count) }
    var descending by rememberSaveable { mutableStateOf(true) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    val language = if (s === De) "de" else "en"

    // Sort keys: the chosen one again flips the direction
    val sortKeys = buildList {
        add(UsageSort.Count to s.usageSortCount)
        if (view == UsageView.Screens)
            add(UsageSort.Time to s.usageSortTime)
        add(UsageSort.Name to s.usageSortName)
    }
    val activeSort = if (sortKeys.any { it.first == sort }) sort else UsageSort.Count
    val rows = sortRows(usageRows(stats, view, s), activeSort, descending)

    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp)) {
        VapoTopBar(s.usageTitle, Modifier.bleed(16.dp), onBack = onBack)
        // The switch and the controls scroll with the list: on a phone on its side they fill the height (inbox/vapo-app#150)
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SwitchRow(s.usageSetting, counting, onCounting, s.usageSettingHint)
                    if (stats.isEmpty) {
                        Text(if (counting) s.usageEmpty else s.usageOff, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        return@Column
                    }
                    Text(
                        s.usageSince(formatDate(stats.since, language), stats.firstVersion),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    CollapsibleHint(s.usageHint)

                    // Copy and reset: one connected pair
                    ActionGroup(
                        listOf(
                            GroupAction(VapoIcons.ContentCopy, s.usageCopy) { clipboard.setText(AnnotatedString(tracker.export())) },
                            GroupAction(VapoIcons.Delete, s.usageReset) { confirmReset = true },
                        ),
                    )

                    ChoiceGroup(
                        listOf(
                            UsageView.Screens to s.usageScreens,
                            UsageView.Actions to s.usageActions,
                            UsageView.Settings to s.usageSettings,
                            UsageView.QuickExits to s.usageQuickExits,
                        ),
                        selected = view,
                        onSelect = { view = it },
                    )

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        sortKeys.forEach { (key, label) ->
                            FilterChip(
                                selected = activeSort == key,
                                onClick = {
                                    if (activeSort == key)
                                        descending = !descending
                                    else {
                                        sort = key
                                        // Numbers start with the largest, names with A
                                        descending = key != UsageSort.Name
                                    }
                                },
                                label = { Text(label) },
                                trailingIcon = if (activeSort == key) ({ SortArrow(descending) }) else null,
                            )
                        }
                    }
                }
            }
            items(rows, key = { it.key }) { row ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(row.key, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                    Text(row.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
            }
        }
    }

    if (confirmReset)
        AppDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(s.usageReset) },
            text = { Text(s.usageResetText) },
            confirmButton = {
                TextButton(onClick = { tracker.reset(); confirmReset = false }) { Text(s.usageReset, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(s.cancel) } },
        )
}

@Composable
private fun SortArrow(descending: Boolean) = VIcon(
    if (descending) VapoIcons.ArrowDownward else VapoIcons.ArrowUpward,
    if (descending) strings.sortDescendingState else strings.sortAscendingState,
    size = 16.dp,
)

/** The rows of [view]; quick exits lists only screens that had at least one. */
private fun usageRows(stats: UsageStats, view: UsageView, s: sunny.app.sb.vapo.i18n.Strings): List<UsageRow> = when (view) {
    UsageView.Screens -> stats.screens.map { (key, u) ->
        UsageRow(key, s.usageScreenLine(u.opens, formatDurationReadable((u.totalMs / 1000).toInt()), u.quickExits), u.opens.toLong(), u.totalMs)
    }
    UsageView.Actions -> stats.actions.map { (key, n) -> UsageRow(key, s.usageCount(n), n.toLong(), 0) }
    UsageView.Settings -> stats.settings.map { (key, u) -> UsageRow(key, s.usageSettingLine(u.changes, u.lastValue), u.changes.toLong(), 0) }
    UsageView.QuickExits -> stats.screens.filter { it.value.quickExits > 0 }.map { (key, u) ->
        UsageRow(key, s.usageQuickLine(u.quickExits, u.opens), u.quickExits.toLong(), 0)
    }
}

/** Sorts by [sort]; ties and the name order go by the key (technical, plain ASCII order is enough). */
private fun sortRows(rows: List<UsageRow>, sort: UsageSort, descending: Boolean): List<UsageRow> {
    val comparator = when (sort) {
        UsageSort.Count -> compareBy<UsageRow> { it.count }.thenBy { it.key }
        UsageSort.Time -> compareBy<UsageRow> { it.time }.thenBy { it.key }
        UsageSort.Name -> compareBy { it.key }
    }
    return rows.sortedWith(if (descending) comparator.reversed() else comparator)
}
