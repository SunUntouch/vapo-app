package sunny.app.sb.vapo.ui

import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.MAX_COMPARED
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionGroup
import sunny.app.sb.vapo.history.SessionRecorder
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.history.SessionSort
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.history.sessionGroup
import sunny.app.sb.vapo.history.sortSessions
import sunny.app.sb.vapo.history.targetRange
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.formatDateTime
import sunny.app.sb.vapo.i18n.formatTimeOfDay
import sunny.app.sb.vapo.i18n.monthName
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.util.formatDurationShort
import sunny.app.sb.vapo.util.withUnit

/** Flat lists (sorted by something else than the date) show this many sessions at a time. */
private const val PAGE = 100

/**
 * The first sub page of the history: the running session on top, then the stored sessions with
 * device filters and sort keys (tap the chosen key again to flip the direction); the search by
 * workflow, note and rating opens from the top bar. Sorted by date they are grouped (today,
 * yesterday, this week, this month, then one group per month; months start folded), otherwise shown
 * flat in pages of [PAGE], so the list stays fast with years of sessions.
 *
 * "Compare sessions" turns the list into a choice: a tap ticks a session, a tap on a group heading
 * the whole group.
 */
@Composable
internal fun SessionsPage(
    recorder: SessionRecorder?,
    repo: SessionRepository,
    opts: HistorySettings,
    onUpdate: ((HistorySettings) -> HistorySettings) -> Unit,
    onOpenSession: (String) -> Unit,
    /** Opens the comparison of these sessions (ids). */
    onCompare: (List<String>) -> Unit,
    switcher: @Composable () -> Unit,
    backHandler: @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit,
) {
    val s = strings
    val live = recorder?.live?.collectAsState()?.value?.takeIf { it.samples.size >= 2 }
    val all by repo.summaries.collectAsState()
    val loaded by repo.loaded.collectAsState()
    // The running session is shown above the list, not again in it
    val stored = remember(all, live?.id) { all.filterNot { it.id == live?.id } }

    /** Device labels switched off by their chip. */
    @Suppress("DoubleMutabilityForCollection") // ArrayList because rememberSaveable stores it; replaced, never mutated
    var hidden by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    /** Only sessions with at least this many stars (0 = all). */
    var minRating by rememberSaveable { mutableIntStateOf(0) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var sortKey by rememberSaveable { mutableStateOf(SessionSort.Newest) }
    var descending by rememberSaveable { mutableStateOf(true) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    /** Choosing sessions for the comparison: tapping a session ticks it instead of opening it. */
    var selecting by rememberSaveable { mutableStateOf(false) }
    @Suppress("DoubleMutabilityForCollection") // ArrayList because rememberSaveable stores it; replaced, never mutated
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    /** Groups ([SessionGroup.key]) whose folding the user changed (months start folded, the others open). */
    @Suppress("DoubleMutabilityForCollection") // ArrayList because rememberSaveable stores it; replaced, never mutated
    var toggled by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val now = rememberNow()

    val needle = query.trim()
    // Remembered: while a session is recorded the page is drawn again every 2 s, and years of sessions add up
    val list = remember(stored, hidden, minRating, needle, sortKey, descending) {
        val filtered = stored.filter { sum ->
            sum.label !in hidden && sum.rating >= minRating &&
                (needle.isEmpty() || sum.stats.workflows.any { it.contains(needle, ignoreCase = true) } || sum.note.contains(needle, ignoreCase = true))
        }
        sortSessions(filtered, sortKey, descending)
    }
    // Comparing needs the curves: sessions without one cannot be chosen
    val comparable = remember(list) { list.filter { it.hasCurve }.map { it.id } }

    val select: (Collection<String>) -> Unit = { ids -> selected = ArrayList(ids.distinct().take(MAX_COMPARED)) }
    val full = selected.size >= MAX_COMPARED
    val stopSelecting = {
        selecting = false
        select(emptyList())
    }
    backHandler(selecting || searchOpen) {
        if (selecting)
            stopSelecting()
        else
            searchOpen = false
    }

    Column(Modifier.fillMaxSize()) {
        if (selecting)
            VapoTopBar(s.selectedCount(selected.size), onClose = stopSelecting)
        else
            VapoTopBar(s.history) {
                // Comparing is a page action: in the top bar, where it is seen (a button at the end of the
                // list was not found at the phone test); holding a session also starts it
                if (comparable.size > 1)
                    IconAction(VapoIcons.CompareArrows, s.compareSessions, { selecting = true })
                IconAction(VapoIcons.Search, s.search, { searchOpen = !searchOpen })
                IconAction(VapoIcons.Settings, s.historySettings, { settingsOpen = true })
            }
        // Selection actions stay fixed under the top bar, whatever part of a long list is shown
        if (selecting)
            FlowRow(
                Modifier.padding(start = Spacing.screenEdge, end = Spacing.screenEdge, bottom = Spacing.s),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = { onCompare(selected.toList()) }, enabled = selected.isNotEmpty()) { Text(s.compareSelected(selected.size)) }
                TextButton(onClick = { select(comparable) }, enabled = comparable.isNotEmpty()) { Text(s.selectAll) }
                if (full && comparable.size > MAX_COMPARED)
                    Text(s.compareLimit(MAX_COMPARED), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = Spacing.screenEdge, end = Spacing.screenEdge, bottom = Spacing.screenEdge),
            verticalArrangement = Arrangement.spacedBy(Spacing.betweenCards),
        ) {
            if (!selecting)
                switcher()

            if (!loaded)
                return@Column
            if (live != null && !selecting)
                RunningSession(live, onOpen = { onOpenSession(live.id) })
            if (stored.isEmpty()) {
                // Only with nothing at all: a running session alone is a history too
                if (live == null)
                    EmptyState(VapoIcons.ShowChart, s.noSessions)
                return@Column
            }

            val devices = remember(stored) { stored.map { it.label }.distinct() }
            SortChipRow(
                listOf(
                    SessionSort.Newest to s.sortNewest,
                    SessionSort.Duration to s.sortDuration,
                    SessionSort.Heating to s.sortHeating,
                    SessionSort.Temperature to s.sortTemperature,
                    SessionSort.Rating to s.sortRating,
                ),
                SortChoice(sortKey, descending),
                { sortKey = it.key; descending = it.descending; shown = PAGE },
                startsDescending = { true },
                leading = {
                    if (devices.size > 1)
                        devices.forEach { d ->
                            ToggleChip(d, d !in hidden) {
                                hidden = ArrayList(if (d in hidden) hidden - d else hidden + d)
                                shown = PAGE
                            }
                        }
                },
            )
            if (searchOpen) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; shown = PAGE },
                    label = { Text(s.searchWorkflow) },
                    singleLine = true,
                    trailingIcon = if (query.isNotEmpty()) ({ IconAction(VapoIcons.Close, s.clearText, { query = "" }) }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Narrow by rating (only when sessions are rated at all)
                if (stored.any { it.rating > 0 })
                    ChoiceGroup(
                        listOf(0 to s.allRatings, 3 to s.minStars(3), 4 to s.minStars(4), 5 to "5 ★"),
                        minRating,
                        { minRating = it; shown = PAGE },
                    )
            } else if (needle.isNotEmpty() || minRating > 0)
                // A closed search that still narrows the list stays visible
                InputChip(
                    selected = true,
                    onClick = { query = ""; minRating = 0 },
                    label = { Text(listOfNotNull(needle.ifEmpty { null }, s.minStars(minRating).takeIf { minRating > 0 }).joinToString(" · ")) },
                    trailingIcon = { VIcon(VapoIcons.Close, s.resetFilter, size = Spacing.l) },
                    shape = RoundedCornerShape(VapoTheme.shapes.small),
                )

            if (list.isEmpty()) {
                EmptyState(
                    VapoIcons.Search, s.sessionsNoMatch,
                    action = StateAction(s.resetFilter) { hidden = arrayListOf(); query = ""; minRating = 0 },
                )
                return@Column
            }

            // With two devices of the same model the icon alone does not say which one
            val withLabel = remember(stored) { devices.size > stored.distinctBy { it.model }.size }
            val row: ListGroupScope.(SessionSummary) -> Unit = { sum ->
                val tap = {
                    if (!selecting)
                        onOpenSession(sum.id)
                    else if (sum.hasCurve)
                        select(if (sum.id in selected) selected - sum.id else selected + sum.id)
                }
                // Holding a session starts the compare selection with it
                val hold = if (!selecting && sum.hasCurve && comparable.size > 1) {
                    { selecting = true; select(listOf(sum.id)) }
                } else null
                val chosen = sum.id in selected
                entry(onClick = tap, onLongClick = hold, modifier = if (selecting) Modifier.tickRow(chosen, sum.canTick(chosen, full)) else Modifier) {
                    SessionRow(sum, now, withLabel, if (selecting) chosen else null, full)
                }
            }

            if (sortKey == SessionSort.Newest) {
                // groupBy keeps the order of the sorted list
                val groups = remember(list, now) { list.groupBy { sessionGroup(it.startedAt, now) }.toList() }
                groups.forEach { (group, items) ->
                    val folded = (group is SessionGroup.Month) != (group.key in toggled)
                    // While choosing, a tap on the heading ticks the whole group (again: unticks it)
                    val groupIds = items.filter { it.hasCurve }.map { it.id }
                    val chosen = groupIds.count { it in selected }
                    val groupChecked = when (chosen) {
                        0 -> ToggleableState.Off
                        groupIds.size -> ToggleableState.On
                        else -> ToggleableState.Indeterminate
                    }
                    // A group too big for the comparison can never be ticked completely: then the next tap unticks it
                    val untick = groupChecked == ToggleableState.On || (groupChecked == ToggleableState.Indeterminate && full)
                    GroupHeader(
                        groupTitle(group, if (s === De) "de" else "en"), items, folded,
                        onToggle = { toggled = ArrayList(if (group.key in toggled) toggled - group.key else toggled + group.key) },
                        checked = if (selecting && groupIds.isNotEmpty()) groupChecked else null,
                        onSelect = { select(if (untick) selected - groupIds.toSet() else selected + groupIds) },
                        notComparable = selecting && groupIds.isEmpty(),
                    )
                    if (!folded)
                        ListGroup { items.forEach { row(it) } }
                }
            } else {
                ListGroup { list.take(shown).forEach { row(it) } }
                if (list.size > shown)
                    TextButton(onClick = { shown += PAGE }) { Text(s.showMore(list.size - shown)) }
            }

        }
    }
    if (settingsOpen)
        HistorySettingsSheet(opts, repo, onUpdate, onDismiss = { settingsOpen = false })
}

/** The session that is being recorded: the first entry of the history, with a pulsing dot. */
@Composable
private fun RunningSession(live: Session, onOpen: () -> Unit) {
    val s = strings
    val heating = live.samples.lastOrNull()?.heater == true
    val pulse by rememberInfiniteTransition().animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
    )
    val color = if (heating) VapoTheme.status.heat.color else MaterialTheme.colorScheme.outline
    ListGroup {
        entry(onClick = onOpen) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(12.dp).alpha(if (heating) pulse else 1f).background(color, CircleShape))
            }
            Column(Modifier.weight(1f)) {
                Text(s.runningNow, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    live.label + " · " + formatDurationShort(live.durationSec),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            VIcon(VapoIcons.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Title of a list group. */
@Composable
private fun groupTitle(group: SessionGroup, language: String): String {
    val s = strings
    return when (group) {
        SessionGroup.Today -> s.today
        SessionGroup.Yesterday -> s.yesterday
        SessionGroup.ThisWeek -> s.earlierThisWeek
        SessionGroup.ThisMonth -> s.earlierThisMonth
        is SessionGroup.Month -> monthName(group.month, language, short = false) + " " + group.year
    }
}

/**
 * Group heading with the number of sessions and their heating time. A tap folds / unfolds; while
 * choosing for the comparison ([checked] non-null) it ticks the whole group instead, and only the
 * arrow folds. [notComparable] says why a group has no checkbox while choosing (#17, N5).
 */
@Composable
private fun GroupHeader(
    title: String,
    items: List<SessionSummary>,
    folded: Boolean,
    onToggle: () -> Unit,
    checked: ToggleableState? = null,
    onSelect: () -> Unit = {},
    notComparable: Boolean = false,
) {
    val s = strings
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (checked != null) Modifier.triStateToggleable(checked, role = Role.Checkbox, onClick = onSelect)
                else Modifier.foldable(!folded, onToggle),
            )
            .padding(top = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (checked != null)
            TriStateCheckbox(state = checked, onClick = null, modifier = Modifier.padding(end = Spacing.s))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                s.statsSessions(items.size) + " · " + s.statHeating + " " + formatDurationShort(items.sumOf { it.stats.heatingSec }),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (notComparable)
                Text(s.groupNoCurves, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // The arrow always folds (while choosing it is the only way to); it says so to screen readers (#17, N2)
        TextButton(onClick = onToggle) {
            VIcon(
                if (folded) VapoIcons.ChevronRight else VapoIcons.ExpandMore,
                if (folded) s.groupExpand else s.groupCollapse,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Only sessions with a curve can be compared, and none more once the comparison is [full]. */
private fun SessionSummary.canTick(ticked: Boolean, full: Boolean) = hasCurve && (ticked || !full)

/** Says to screen readers that a tap on the row ticks it; the box inside only shows it. */
private fun Modifier.tickRow(ticked: Boolean, enabled: Boolean): Modifier = semantics {
    role = Role.Checkbox
    toggleableState = ToggleableState(ticked)
    if (!enabled)
        disabled()
}

/**
 * One session of the list: device, start, temperatures, balloons or draws and length, the start of
 * the note and the rating. [checked] non-null = choosing for the comparison (a checkbox instead of
 * the device; sessions without a curve cannot be chosen, and none more once the comparison is [full]).
 */
@Composable
private fun RowScope.SessionRow(sum: SessionSummary, now: Long, withLabel: Boolean, checked: Boolean?, full: Boolean) {
    val s = strings
    val u = LocalTempUnit.current
    if (checked != null)
        Checkbox(checked = checked, onCheckedChange = null, enabled = sum.canTick(checked, full))
    else
        VIcon(
            if (sum.model == DeviceModel.Venty) VapoIcons.VentyDevice else VapoIcons.VolcanoDevice,
            sum.label,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    val language = if (s === De) "de" else "en"
    val title = when (sessionGroup(sum.startedAt, now)) {
        SessionGroup.Today -> s.today + " " + formatTimeOfDay(sum.startedAt)
        SessionGroup.Yesterday -> s.yesterday + " " + formatTimeOfDay(sum.startedAt)
        else -> formatDateTime(sum.startedAt, language)
    }
    val temps = sum.stats.targetRange()?.let { (low, high) ->
        val from = u.whole(low)
        // Whole degrees on both sides: targets are set in whole degrees, "180 → 200,0 °C" read uneven
        val to = u.whole(high)
        val unit = withUnit(to, u.symbol)
        if (from == to) unit else "$from → $unit"
    }
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(
            listOfNotNull(
                sum.label.takeIf { withLabel },
                temps,
                if (sum.stats.hits > 0) s.hoseHits(sum.stats.hits) else sum.stats.pumpPhases.takeIf { it > 0 }?.let { s.pumpPhases(it) },
                formatDurationShort(sum.stats.durationSec),
                s.noCurveShort.takeIf { !sum.hasCurve },
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (sum.note.isNotEmpty())
            Text(sum.note, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (sum.rating > 0)
        Stars(sum.rating, size = 12.dp)
}
