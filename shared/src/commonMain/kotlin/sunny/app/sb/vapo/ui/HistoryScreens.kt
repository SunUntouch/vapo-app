package sunny.app.sb.vapo.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionMarker
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.SessionEvent
import sunny.app.sb.vapo.history.SessionRecorder
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.history.SessionStats
import sunny.app.sb.vapo.history.isProblem
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.settings.HistoryStat
import sunny.app.sb.vapo.i18n.De
import kotlin.math.roundToInt
import sunny.app.sb.vapo.history.SessionSummary
import androidx.compose.runtime.remember
import sunny.app.sb.vapo.i18n.formatDateTime
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.util.formatDuration
import sunny.app.sb.vapo.util.formatDurationReadable
import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.workflow.describe

/** Time windows to choose from, in seconds; null = the whole session. */
private val RANGES = listOf(5 * 60, 15 * 60, 60 * 60, null)

/**
 * Small history card on the control page: the last 15 minutes of the running session. A tap opens
 * the `HistoryScreen`.
 */
@Composable
fun HistoryCard(recorder: SessionRecorder, opts: HistorySettings, onOpen: () -> Unit) {
    val s = strings
    val live by recorder.live.collectAsState()
    Card(Modifier.behindTour().fillMaxWidth().clickable(onClick = onOpen), colors = vapoCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                VIcon(VapoIcons.ShowChart, size = 22.dp, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(s.history, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                VIcon(VapoIcons.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val session = live
            if (session == null || session.samples.size < 2) {
                // Recording already runs, but idle phases only get a point every 30 s
                Text(if (session != null) s.historyRecording else s.historyEmpty, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val end = session.samples.last().t
                TempChart(
                    session.samples, session.markers, (end - opts.cardMinutes * 60).coerceAtLeast(0), end, LocalTempUnit.current,
                    xLabel = { relativeLabel(s, it - end) },
                    modifier = Modifier.fillMaxWidth().height(110.dp),
                    options = opts,
                )
            }
        }
    }
}

/** "−15 min" / "−20 s" / "now" for the live chart. */
internal fun relativeLabel(s: sunny.app.sb.vapo.i18n.Strings, deltaSec: Int): String = when {
    deltaSec >= -5 -> s.now
    deltaSec > -60 -> "−" + withUnit(-deltaSec, "s")
    else -> "−" + s.minutes((-deltaSec + 30) / 60)
}

/**
 * One session: chart with time window and position ("zoom"), the workflow steps and the key
 * figures. The running one (its id is that of [SessionRecorder.live]) follows the recording, with time windows
 * counted back from now.
 *
 * @param onDelete deletes a stored session and leaves the page
 */
@Composable
fun SessionDetailScreen(
    id: String,
    repo: SessionRepository,
    recorder: SessionRecorder?,
    opts: HistorySettings,
    onUpdate: ((HistorySettings) -> HistorySettings) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    val s = strings
    val live = recorder?.live?.collectAsState()?.value?.takeIf { it.id == id }
    val summaries by repo.summaries.collectAsState()
    val summary = summaries.firstOrNull { it.id == id }
    var stored by remember { mutableStateOf<Session?>(null) }
    var unreadable by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    // Read again once the recording of this session has ended, or a sync brought a longer version of it
    LaunchedEffect(id, live == null, summary?.endedAt, summary?.curveEnd, attempt) {
        if (live != null)
            return@LaunchedEffect
        val read = repo.getOrNull(id)
        unreadable = read == null && repo.summaries.value.any { it.id == id && it.hasCurve }
        // Deleted while the page is open: what it shows stays until the user leaves it
        if (read != null)
            stored = read
    }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    /**
     * The note being typed, null = the dialog is closed. Held by the page and not by the card, because the dialog has to
     * survive a rotation and the end of the recording.
     */
    var noteDraft by rememberSaveable(id) { mutableStateOf<String?>(null) }
    /** The note as it was when the dialog opened: the sync may bring another one meanwhile. */
    var noteOpened by rememberSaveable(id) { mutableStateOf("") }
    val language = if (s === De) "de" else "en"

    Column(Modifier.fillMaxSize()) {
        VapoTopBar(s.history, onBack = onBack) {
            IconAction(VapoIcons.Settings, s.historySettings, { settingsOpen = true })
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = Spacing.screenEdge, end = Spacing.screenEdge, bottom = Spacing.screenEdge),
            verticalArrangement = Arrangement.spacedBy(Spacing.betweenCards),
        ) {
            val session = live ?: stored
            if (session == null && summary == null) {
                Text(s.noSessions, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            // A sync brought only the first part of the curve so far
            val curveIsPartial = live == null && summary?.curveUntil != null
            val title = if (live != null) s.runningNow else formatDateTime(session?.startedAt ?: summary?.startedAt ?: 0, language)
            Text(title + " · " + (session?.label ?: summary?.label.orEmpty()), style = MaterialTheme.typography.titleMedium)
            if (summary != null)
                SessionNoteCard(summary, onRate = { repo.annotate(id, summary.note, it) }, onEditNote = { noteOpened = summary.note; noteDraft = summary.note })
            when {
                session != null -> VapoCard {
                    if (live != null)
                        LiveCurve(live, opts)
                    else
                        StoredCurve(session, opts)
                    if (curveIsPartial)
                        Text(s.curveOfFirstPart(formatDuration(session.durationSec)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TempChartLegend(opts, hasCurrent = session.samples.any { it.current != null }, hasPump = session.samples.any { it.pump })
                    if (session.model == DeviceModel.Venty)
                        Text(s.ventyHistoryNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                unreadable -> ReadFailedCard(s.curveUnreadable, onRetry = { attempt++ })
                // Older sessions keep only their key figures
                summary?.hasCurve == false ->
                    Text(s.curveGone, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            VapoCard {
                val stats = if (session != null && !curveIsPartial) remember(session) { session.stats() } else summary?.stats
                if (stats != null)
                    StatsBlock(stats, opts.stats)
                if (session != null) {
                    if (opts.showMarkers)
                        MarkerList(session.markers)
                    RunLogSection(session, recording = opts.runLog, onOpenSettings = { settingsOpen = true })
                }
            }
            // The running session cannot be deleted: it would be saved again at once
            if (live == null && summary != null)
                OutlinedButton(onClick = onDelete) { Text(s.delete) }
        }
    }
    if (settingsOpen)
        HistorySettingsSheet(opts, repo, onUpdate, onDismiss = { settingsOpen = false })
    noteDraft?.let { draft ->
        // The sync must not delete the session under the typed text
        DisposableEffect(id) {
            repo.noteBegun(id)
            onDispose { repo.noteDone(id) }
        }
        SessionNoteDialog(
            draft,
            changed = draft != noteOpened,
            onChange = { noteDraft = it },
            onSave = {
                repo.saveNote(id, noteOpened, draft)
                noteDraft = null
            },
            onDismiss = { noteDraft = null },
        )
    }
}

/** Says that something stored could not be read right now ([text]), with a button to try it again. */
@Composable
internal fun ReadFailedCard(text: String, onRetry: () -> Unit, modifier: Modifier = Modifier) = VapoCard(modifier) {
    Text(text, color = MaterialTheme.colorScheme.error)
    TextButton(onClick = onRetry) { Text(strings.tryAgain) }
}

/** The curve of the running session: the last minutes up to now. */
@Composable
private fun LiveCurve(session: Session, opts: HistorySettings) {
    val s = strings
    var range by rememberSaveable { mutableStateOf(opts.defaultMinutes.takeIf { it > 0 }?.let { it * 60 }) }
    if (session.samples.size < 2) {
        Text(s.historyRecording, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    RangeChips(range) { range = it }
    val end = session.samples.last().t
    val from = range?.let { (end - it).coerceAtLeast(0) } ?: 0
    TempChart(session.samples, session.markers, from, end, LocalTempUnit.current, xLabel = { relativeLabel(s, it - end) }, modifier = Modifier.fillMaxWidth().height(240.dp), options = opts)
}

/** The curve of a stored session: a time window that can be moved over the whole length. */
@Composable
private fun StoredCurve(session: Session, opts: HistorySettings) {
    val s = strings
    var range by rememberSaveable { mutableStateOf<Int?>(null) }
    var position by rememberSaveable { mutableFloatStateOf(1f) }
    RangeChips(range) { range = it; position = 1f }
    val total = session.samples.lastOrNull()?.t ?: 0
    val window = range?.coerceAtMost(total) ?: total
    // Position of the window inside the session, when it shows only a part
    val from = ((total - window) * position).toInt()
    TempChart(session.samples, session.markers, from, from + window, LocalTempUnit.current, xLabel = { formatDuration(it) }, modifier = Modifier.fillMaxWidth().height(240.dp), options = opts)
    if (window < total) {
        Text(s.chartPosition, style = MaterialTheme.typography.bodySmall)
        Slider(
            value = position,
            onValueChange = { position = it },
            modifier = Modifier.sliderText(formatDuration(from) + " – " + formatDuration(from + window), s.chartPosition),
        )
    }
}

@Composable
private fun RangeChips(range: Int?, onChange: (Int?) -> Unit) {
    val s = strings
    ChoiceGroup(RANGES.map { r -> r to (r?.let { s.minutes(it / 60) } ?: s.rangeAll) }, range, onChange)
}

/**
 * The run log of [session]: folded by default (it can be long), a tap on the title opens it. Each
 * line has the time since the session start with tenths; problems (a target that did not arrive,
 * errors, a late countdown, a lost connection) are shown in the error color. "Copy" puts the whole
 * log as text into the clipboard, e.g. for a bug report.
 *
 * @param recording whether the run log is switched on now; without entries and switched off, [onOpenSettings] leads to the switch
 */
@Composable
private fun RunLogSection(session: Session, recording: Boolean, onOpenSettings: () -> Unit) {
    val s = strings
    val u = LocalTempUnit.current
    var open by rememberSaveable { mutableStateOf(false) }
    @Suppress("DEPRECATION") // LocalClipboardManager: simplest cross-platform option (like the BLE log)
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val events = session.events
    Column {
        TextButton(onClick = { open = !open }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) {
            Text(s.runLogTitle(events.size), modifier = Modifier.weight(1f, fill = false))
            VIcon(if (open) VapoIcons.ExpandMore else VapoIcons.ChevronRight, size = 18.dp)
        }
        if (!open)
            return@Column
        if (events.isEmpty()) {
            Text(
                if (recording) s.runLogEmpty else s.protocolOff,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!recording)
                TextButton(onClick = onOpenSettings) { Text(s.historySettings) }
            return@Column
        }
        // Formatting a few thousand lines once per opening, not on every recomposition
        val lines = remember(events, s, u) { events.map { e -> e to "${eventTime(e.t, s.decimalSeparator)}  ${s.event(e, u, stepOf(session, e, s, u))}" } }
        TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(lines.joinToString("\n") { it.second })) }) {
            VIcon(VapoIcons.ContentCopy, size = 18.dp)
            Spacer(Modifier.width(6.dp))
            Text(s.copyLog)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            lines.forEach { (e, line) ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (e.isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** "m:ss.t" (tenths) of milliseconds since the session start. */
private fun eventTime(ms: Long, separator: Char): String = formatDuration((ms / 1000).toInt()) + separator + ((ms % 1000) / 100)

/**
 * Description of the workflow step a [EventKind.StepStart] entry begins: the step stored in the
 * entry, or (for entries recorded before it was stored) the session's step marker with that index
 * that is closest in time. Short steps like "set target" often have no marker (markers are taken
 * every 2 s), so the stored step is the reliable source.
 */
internal fun stepOf(session: Session, e: SessionEvent, s: sunny.app.sb.vapo.i18n.Strings, u: sunny.app.sb.vapo.i18n.TempUnit): String? {
    if (e.kind != EventKind.StepStart)
        return null
    e.step?.let { return it.describe(s, u) }
    val index = e.number?.toInt() ?: return null
    return session.markers
        .filter { it.stepIndex == index }
        .minByOrNull { kotlin.math.abs(it.t * 1000L - e.t) }
        ?.step?.describe(s, u)
}

/** The workflow steps of the session, numbered like the markers in the chart. */
@Composable
private fun MarkerList(markers: List<SessionMarker>) {
    val s = strings
    val u = LocalTempUnit.current
    if (markers.isEmpty())
        return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        markers.forEachIndexed { i, m ->
            Text(
                "${i + 1}  ${formatDuration(m.t)}  ${m.workflow}: ${m.step.describe(s, u)}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun StatsBlock(st: SessionStats, shown: Set<HistoryStat>) {
    val s = strings
    val u = LocalTempUnit.current
    fun on(stat: HistoryStat) = stat in shown
    val rows = listOfNotNull(
        (s.statDuration to formatDurationReadable(st.durationSec)).takeIf { on(HistoryStat.Duration) },
        (s.statHeating to formatDurationReadable(st.heatingSec)).takeIf { on(HistoryStat.Heating) },
        (s.statPump to formatDurationReadable(st.pumpSec) + if (st.pumpPhases > 0) " · " + s.pumpPhases(st.pumpPhases) else "").takeIf { st.pumpSec > 0 && on(HistoryStat.Pump) },
        st.avgTemp?.let { s.statAvg to s.temp(it, u) }?.takeIf { on(HistoryStat.Average) },
        st.maxTemp?.let { s.statMax to s.temp(it, u) }?.takeIf { on(HistoryStat.Max) },
        st.maxTarget?.let { s.statMaxTarget to s.degrees(it, u) }?.takeIf { on(HistoryStat.MaxTarget) },
        st.workflows.takeIf { it.isNotEmpty() && on(HistoryStat.Workflows) }?.let { s.workflows to it.joinToString(", ") },
        // Hose hits only when there were any
        (s.statHits to "${st.hits}").takeIf { st.hits > 0 },
    )
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        rows.forEach { (label, value) -> InfoLine(label, value, MaterialTheme.typography.bodyMedium) }
    }
}

/** Label of a key figure in the settings. */
private fun HistoryStat.label(s: sunny.app.sb.vapo.i18n.Strings) = when (this) {
    HistoryStat.Duration -> s.statDuration
    HistoryStat.Heating -> s.statHeating
    HistoryStat.Pump -> s.statPump
    HistoryStat.Average -> s.statAvg
    HistoryStat.Max -> s.statMax
    HistoryStat.MaxTarget -> s.statMaxTarget
    HistoryStat.Workflows -> s.workflows
}

/**
 * ⚙ of the history: which curves and bands the chart shows, smoothing, the key figures, the card on
 * the control page and the time window when opening. Switches sit directly in the sheet (inside
 * cards they froze the sheet on HyperOS).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HistorySettingsSheet(
    opts: HistorySettings,
    repo: SessionRepository,
    onUpdate: ((HistorySettings) -> HistorySettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = strings
    androidx.compose.material3.ModalBottomSheet(sheetMaxWidth = Dp.Unspecified, onDismissRequest = onDismiss, sheetState = rememberPageSheetState()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(s.historySettings, style = MaterialTheme.typography.titleLarge)

            Text(s.storageSection, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            CurveLimitSetting(opts, repo, onUpdate)
            SwitchRow(s.runLogSetting, opts.runLog, { v -> onUpdate { it.copy(runLog = v) } }, hint = s.runLogSettingHint)

            Text(s.chartSection, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            SwitchRow(s.showCurrent, opts.showCurrent, { v -> onUpdate { it.copy(showCurrent = v) } })
            SwitchRow(s.showTarget, opts.showTarget, { v -> onUpdate { it.copy(showTarget = v) } })
            SwitchRow(s.showPump, opts.showPump, { v -> onUpdate { it.copy(showPump = v) } })
            SwitchRow(s.showHeater, opts.showHeater, { v -> onUpdate { it.copy(showHeater = v) } })
            SwitchRow(s.showMarkers, opts.showMarkers, { v -> onUpdate { it.copy(showMarkers = v) } })

            Text(s.smoothing, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            SwitchRow(s.smoothCurrent, opts.smoothCurrent, { v -> onUpdate { it.copy(smoothCurrent = v) } })
            SwitchRow(s.smoothTarget, opts.smoothTarget, { v -> onUpdate { it.copy(smoothTarget = v) } })

            Text(s.figures, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            HistoryStat.entries.forEach { stat ->
                SwitchRow(stat.label(s), stat in opts.stats, { v -> onUpdate { it.copy(stats = if (v) it.stats + stat else it.stats - stat) } })
            }

            Text(s.controlPageCard, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            SwitchRow(s.controlPageCard, opts.showCard, { v -> onUpdate { it.copy(showCard = v) } })
            if (opts.showCard) {
                Text(s.cardWindow, style = MaterialTheme.typography.bodyMedium)
                ChoiceGroup(listOf(5, 15, 60).map { it to s.minutes(it) }, opts.cardMinutes, { m -> onUpdate { it.copy(cardMinutes = m) } })
            }

            Text(s.defaultWindow, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            ChoiceGroup(
                listOf(5, 15, 60, 0).map { it to if (it == 0) s.rangeAll else s.minutes(it) },
                opts.defaultMinutes,
                { m -> onUpdate { it.copy(defaultMinutes = m) } },
            )
        }
    }
}

/** The slider goes from 20 to 1000 sessions in steps of this many. */
private const val CURVE_LIMIT_STEP = 20

/**
 * How many sessions keep their curve. Deleted curves cannot be brought back, so the limit changes only when the slider is
 * released, and after a question when curves would be deleted (inbox/vapo-app#147).
 */
@Composable
private fun CurveLimitSetting(opts: HistorySettings, repo: SessionRepository, onUpdate: ((HistorySettings) -> HistorySettings) -> Unit) {
    val s = strings
    val summaries by repo.summaries.collectAsState()
    /** The value under the finger, null = not touched. */
    var dragged by remember { mutableStateOf<Int?>(null) }
    /** The limit the user is asked about, null = no question open. */
    var asking by rememberSaveable { mutableStateOf<Int?>(null) }
    val apply: (Int) -> Unit = { limit -> onUpdate { it.withCurveLimit(limit) } }
    val shown = asking ?: dragged ?: opts.keepCurves
    // While the user's limit is lost, "the last 200 keep their curve" would be wrong: all of them do
    if (opts.curveLimitLost && asking == null && dragged == null)
        Text(s.curveLimitLost, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    else
        Text(s.keepCurves(shown), style = MaterialTheme.typography.bodyMedium)
    StepSlider(
        value = shown.toFloat(),
        onValueChange = { v ->
            dragged = ((v / CURVE_LIMIT_STEP).roundToInt() * CURVE_LIMIT_STEP).coerceIn(SessionRepository.MIN_KEEP_CURVES, SessionRepository.MAX_KEEP_CURVES)
        },
        onValueChangeFinished = {
            val limit = dragged ?: opts.keepCurves
            dragged = null
            if (repo.curvesBeyond(limit) > 0) asking = limit else apply(limit)
        },
        valueRange = SessionRepository.MIN_KEEP_CURVES.toFloat()..SessionRepository.MAX_KEEP_CURVES.toFloat(),
        step = CURVE_LIMIT_STEP.toFloat(),
        modifier = Modifier.sliderText(s.keepCurves(shown)),
    )
    Text(s.keepCurvesHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    asking?.let { limit ->
        val count = remember(summaries, limit) { repo.curvesBeyond(limit) }
        AppDialog(
            onDismissRequest = { asking = null },
            title = { Text(s.deleteCurvesTitle(count)) },
            text = { Text(s.deleteCurvesText(limit)) },
            confirmButton = { TextButton(onClick = { apply(limit); asking = null }) { Text(s.delete, color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(s.cancel) } },
        )
    }
}

/** [rating] gold stars out of five (read-only), e.g. in the session list. */
@Composable
internal fun Stars(rating: Int, size: androidx.compose.ui.unit.Dp) {
    val s = strings
    Row(Modifier.semantics(mergeDescendants = true) { contentDescription = s.ratingLabel(rating) }) {
        repeat(5) { i ->
            VIcon(
                if (i < rating) VapoIcons.StarFilled else VapoIcons.Star,
                size = size,
                tint = if (i < rating) FAVORITE_COLOR else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
        }
    }
}

/**
 * Note and rating of a session: five stars (tap a star to rate, tap it again to clear) and the note,
 * edited in a [SessionNoteDialog]. Saved in the history index (so they are in a backup too).
 */
@Composable
private fun SessionNoteCard(sum: SessionSummary, onRate: (Int) -> Unit, onEditNote: () -> Unit) {
    val s = strings
    Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            // FlowRow: with little room (narrow phone, large font) the note button moves below the stars
            // instead of breaking its label inside a word ("Notiz hin|zufügen")
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Row {
                    repeat(5) { i ->
                        val star = i + 1
                        IconAction(
                            if (star <= sum.rating) VapoIcons.StarFilled else VapoIcons.Star,
                            s.rateStars(star),
                            { onRate(if (sum.rating == star) 0 else star) },
                            tint = if (star <= sum.rating) FAVORITE_COLOR else MaterialTheme.colorScheme.onSurfaceVariant,
                            size = 28.dp,
                        )
                    }
                }
                TextButton(onClick = onEditNote) {
                    IconLabel(VapoIcons.Edit, if (sum.note.isEmpty()) s.addNote else s.editNote)
                }
            }
            if (sum.note.isNotEmpty())
                Text(sum.note, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp))
        }
    }
}

/**
 * Edits the note of a session. A tap beside the dialog does not close it while the text is [changed], so nothing typed
 * gets lost by a slip.
 */
@Composable
private fun SessionNoteDialog(text: String, changed: Boolean, onChange: (String) -> Unit, onSave: () -> Unit, onDismiss: () -> Unit) {
    val s = strings
    AppDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = !changed),
        title = { Text(s.sessionNote) },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = text,
                onValueChange = onChange,
                placeholder = { Text(s.sessionNoteHint) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = onSave) { Text(s.save) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}
