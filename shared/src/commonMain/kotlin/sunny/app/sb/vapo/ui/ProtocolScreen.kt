package sunny.app.sb.vapo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.history.DayKey
import sunny.app.sb.vapo.history.ProtocolFilter
import sunny.app.sb.vapo.history.ProtocolLine
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRecorder
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.history.byDay
import sunny.app.sb.vapo.history.isProblem
import sunny.app.sb.vapo.history.mergedLines
import sunny.app.sb.vapo.history.protocolLines
import sunny.app.sb.vapo.history.protocolSessions
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.formatDate
import sunny.app.sb.vapo.i18n.formatTimeOfDay
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.theme.connectedShape
import sunny.app.sb.vapo.util.currentTimeMillis

/** Days with sessions that are read at first, and how many more "load older" reads. */
private const val FIRST_DAYS = 3
private const val MORE_DAYS = 7

/**
 * The third sub page of the history: what the app did and what the devices reported, over all
 * sessions, newest first and under a heading per day. The events live in the curve files of the
 * sessions, so only the newest days are read until "load older" is tapped. The menu copies the
 * shown lines or opens the raw Bluetooth data.
 */
@Suppress("DEPRECATION") // LocalClipboardManager: simplest cross-platform option
@Composable
internal fun ProtocolPage(
    recorder: SessionRecorder?,
    repo: SessionRepository,
    opts: HistorySettings,
    onUpdate: ((HistorySettings) -> HistorySettings) -> Unit,
    onOpenRaw: () -> Unit,
    switcher: @Composable () -> Unit,
) {
    val s = strings
    val u = LocalTempUnit.current
    val clipboard = LocalClipboardManager.current
    val live = recorder?.live?.collectAsState()?.value
    val summaries by repo.summaries.collectAsState()
    var days by rememberSaveable { mutableIntStateOf(FIRST_DAYS) }
    @Suppress("DoubleMutabilityForCollection") // ArrayList because rememberSaveable stores it; replaced, never mutated
    var hidden by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var errorsOnly by rememberSaveable { mutableStateOf(false) }
    var technical by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    val (ids, older) = remember(summaries, days) { protocolSessions(summaries, days) }
    /** The stored sessions read so far; set once per round of reading, so the lines are not worked out again for each one. */
    var read by remember { mutableStateOf(emptyMap<String, Session>()) }
    var unreadable by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var reading by remember { mutableStateOf(true) }
    // The running session comes from the recorder. The others are read again when they grew (sync, end of the recording)
    val wanted = remember(ids, summaries, live?.id) {
        val endOf = summaries.associate { it.id to it.endedAt }
        ids.filter { it != live?.id }.map { it to endOf[it] }
    }
    LaunchedEffect(wanted, attempt) {
        val found = wanted.map { (id, endedAt) -> read[id]?.takeIf { it.endedAt == endedAt } ?: repo.getOrNull(id) }
        read = found.filterNotNull().associateBy { it.id }
        unreadable = found.count { it == null }
        reading = false
    }
    val filter = ProtocolFilter(hidden.toSet(), errorsOnly, technical)
    // The recorder brings a new state of the running session every 2 s: the stored ones must not be gone through each time
    val storedLines = remember(read, filter) { protocolLines(read.values.toList(), filter) }
    val liveLines = remember(live?.id, live?.events, filter) { live?.let { protocolLines(listOf(it), filter) }.orEmpty() }
    val lines = remember(liveLines, storedLines) { mergedLines(liveLines, storedLines) }
    val groups = remember(lines) { lines.byDay() }
    // The device name only when the shown lines come from more than one device (as in the session list);
    // the copied text always carries it
    val showDevice = remember(lines) { lines.map { it.session.label }.distinct().size > 1 }
    val devices = remember(summaries, live?.label) { (listOfNotNull(live?.label) + summaries.map { it.label }).distinct() }
    val language = if (s === De) "de" else "en"
    val today = DayKey.of(currentTimeMillis())
    val yesterday = DayKey.of(currentTimeMillis() - 24 * 60 * 60 * 1000L)

    Column(Modifier.fillMaxSize()) {
        VapoTopBar(s.history) {
            IconAction(VapoIcons.Settings, s.historySettings, { settingsOpen = true })
            Box {
                IconAction(VapoIcons.MoreVert, s.more, { menuOpen = true })
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(s.copyLog) },
                        leadingIcon = { VIcon(VapoIcons.ContentCopy) },
                        enabled = lines.isNotEmpty(),
                        onClick = {
                            menuOpen = false
                            clipboard.setText(AnnotatedString(lines.joinToString("\n") { it.text(s, u, formatDate(it.atMs, language) + " ") }))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(s.bleRaw) },
                        leadingIcon = { VIcon(VapoIcons.ReceiptLong) },
                        onClick = { menuOpen = false; onOpenRaw() },
                    )
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = Spacing.screenEdge, end = Spacing.screenEdge, bottom = Spacing.screenEdge),
        ) {
            item {
                Column(Modifier.padding(bottom = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.betweenCards)) {
                    switcher()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        if (devices.size > 1)
                            devices.forEach { d -> ToggleChip(d, d !in hidden) { hidden = ArrayList(if (d in hidden) hidden - d else hidden + d) } }
                        ToggleChip(s.errorsOnly, errorsOnly) { errorsOnly = !errorsOnly }
                        ToggleChip(s.technicalEntries, technical) { technical = !technical }
                    }
                    if (unreadable > 0)
                        ReadFailedCard(s.sessionsUnreadable(unreadable), onRetry = { attempt++ })
                }
            }
            if (lines.isEmpty() && !reading && unreadable == 0)
                item {
                    val filtered = errorsOnly || hidden.isNotEmpty()
                    EmptyState(
                        VapoIcons.ReceiptLong,
                        when {
                            filtered -> s.protocolNoMatch
                            !opts.runLog -> s.protocolOff
                            else -> s.protocolEmpty
                        },
                        action = when {
                            filtered -> StateAction(s.resetFilter) { hidden = arrayListOf(); errorsOnly = false }
                            !opts.runLog -> StateAction(s.historySettings) { settingsOpen = true }
                            else -> null
                        },
                    )
                }
            groups.forEach { (day, entries) ->
                item {
                    val title = when (day) {
                        today -> s.today
                        yesterday -> s.yesterday
                        else -> formatDate(entries.first().atMs, language)
                    }
                    SectionLabel(title, Modifier.padding(top = Spacing.m))
                }
                // One card per day, built from its lines so that long days stay lazy
                itemsIndexed(entries) { i, line ->
                    val shape = connectedShape(i, entries.size, VapoTheme.shapes.large, 0.dp, vertical = true)
                    SelectionContainer {
                        Text(
                            line.text(s, u, withDevice = showDevice),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (line.event.isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainer, shape)
                                .padding(horizontal = Spacing.m, vertical = 3.dp),
                        )
                    }
                }
            }
            if (older)
                item {
                    FilledTonalButton(onClick = { days += MORE_DAYS }, modifier = Modifier.padding(top = Spacing.m)) { Text(s.loadOlder) }
                }
        }
    }
    if (settingsOpen)
        HistorySettingsSheet(opts, repo, onUpdate, onDismiss = { settingsOpen = false })
}

/**
 * "21:12:04  Volcano  target 190 °C sent", with [prefix] in front (the date when copying);
 * without the device name when [withDevice] is false.
 */
private fun ProtocolLine.text(s: Strings, u: TempUnit, prefix: String = "", withDevice: Boolean = true): String =
    prefix + formatTimeOfDay(atMs, seconds = true) + "  " + (if (withDevice) session.label + "  " else "") +
        s.event(event, u, stepOf(session, event, s, u))
