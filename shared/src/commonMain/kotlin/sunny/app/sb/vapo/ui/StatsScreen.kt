package sunny.app.sb.vapo.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sunny.app.sb.vapo.history.DayKey
import sunny.app.sb.vapo.history.HeatIndex
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.history.StatsPeriod
import sunny.app.sb.vapo.history.StatsRange
import sunny.app.sb.vapo.history.days
import sunny.app.sb.vapo.history.heatIndex
import sunny.app.sb.vapo.history.latestPeriodWithData
import sunny.app.sb.vapo.history.secondsPerShownTarget
import sunny.app.sb.vapo.history.statsRange
import sunny.app.sb.vapo.history.sumBefore
import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.dateParts
import sunny.app.sb.vapo.i18n.epochOfDate
import sunny.app.sb.vapo.i18n.formatHour
import sunny.app.sb.vapo.i18n.formatHourShort
import sunny.app.sb.vapo.i18n.isoWeekOf
import sunny.app.sb.vapo.i18n.monthName
import sunny.app.sb.vapo.i18n.weekdayLong
import sunny.app.sb.vapo.i18n.weekdayShort
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.util.formatDurationReadable
import sunny.app.sb.vapo.util.formatDurationShort

/** Which heat map is shown. */
private enum class HeatMap { Calendar, YearMonth, DayHour, WeekdayHour }

/** At most this many days in the day × hour map (the newest of the period). */
private const val DAY_HOUR_MAX_DAYS = 31

/** Up to this many bars are written out as rows with their value; more (a month) become columns. */
private const val MAX_BAR_ROWS = 12

/** From this share of the strongest cell on, text on a heat map cell takes the color made for it. */
private const val STRONG_CELL_SHARE = 0.5f

/**
 * Statistics for a chosen period (week / month / year / all, browsable with ‹ ›), optionally without
 * some devices, from the overview to the details: key figures, heating time over the period,
 * favorite temperatures, use per device, workflows and four heat maps (calendar, year × month,
 * day × hour, weekday × hour). Until the user browses, the page shows the newest period that holds
 * data ([latestPeriodWithData]), so it never opens on an empty month.
 *
 * Heating time per day and hour comes from [HeatIndex], so the maps also cover sessions whose curve
 * is no longer stored.
 */
@Composable
fun StatsScreen(repo: SessionRepository, switcher: @Composable () -> Unit) {
    val s = strings
    val u = LocalTempUnit.current
    val all by repo.summaries.collectAsState()
    val loaded by repo.loaded.collectAsState()
    var period by rememberSaveable { mutableStateOf(StatsPeriod.Month) }
    /** Steps back from the current period as browsed with ‹ ›; null = the newest one with data. */
    var browsed by rememberSaveable { mutableStateOf<Int?>(null) }
    /** Device labels switched off by their chip. */
    @Suppress("DoubleMutabilityForCollection") // ArrayList because rememberSaveable stores it; replaced, never mutated
    var hidden by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var map by rememberSaveable { mutableStateOf(HeatMap.Calendar) }
    val language = if (s === De) "de" else "en"
    val now = rememberNow()

    val sessions = remember(all, hidden) { all.filterNot { it.label in hidden } }
    val heat = remember(sessions) { sessions.heatIndex() }
    // Years of sessions: worked out only when the sessions or the period change
    val earliest = remember(sessions) { sessions.minOfOrNull { it.startedAt } }
    val offset = browsed ?: remember(sessions, period, now) { latestPeriodWithData(sessions, heat, period, now) }
    val range = remember(period, offset, earliest, now) { statsRange(period, offset, now, earliest) }
    val inRange = remember(sessions, range) { sessions.filter { it.startedAt in range.from until range.to } }
    val perHour = remember(heat, range) { weekdayHourSums(range, heat) }

    // Top bar fixed above the scrolling content, as on the sessions and protocol pages: the section
    // switcher then stays in the same place when switching between them
    Column(Modifier.fillMaxSize()) {
        VapoTopBar(s.history)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(start = Spacing.screenEdge, end = Spacing.screenEdge, bottom = Spacing.screenEdge),
            verticalArrangement = Arrangement.spacedBy(Spacing.betweenCards),
        ) {
            switcher()
            // Nothing at all until the stored sessions are read, so no empty state flashes up
            if (!loaded)
                return@Column
            if (all.isEmpty()) {
                EmptyState(VapoIcons.ShowChart, s.noSessions)
                return@Column
            }

            // Device filter
            val devices = all.map { it.label }.distinct()
            if (devices.size > 1)
                FilterChipRow(
                    devices.map { it to it },
                    devices.filterNot { it in hidden }.toSet(),
                    { d -> hidden = ArrayList(if (d in hidden) hidden - d else hidden + d) },
                )

            // Period: kind + browsing
            ChoiceGroup(
                listOf(
                    StatsPeriod.Week to s.periodWeek,
                    StatsPeriod.Month to s.periodMonth,
                    StatsPeriod.Year to s.periodYear,
                    StatsPeriod.All to s.periodAll,
                ),
                period,
                { p -> period = p; browsed = null },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                val canGoBack = period != StatsPeriod.All && earliest != null && range.from > earliest
                IconAction(VapoIcons.ChevronLeft, s.previous, { browsed = offset - 1 }, enabled = canGoBack)
                Text(rangeLabel(range, language), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                IconAction(VapoIcons.ChevronRight, s.next, { browsed = offset + 1 }, enabled = period != StatsPeriod.All && offset < 0)
            }

            KeyFigures(inRange, heat, range, period, offset, now)

            if (inRange.isEmpty() && heat.sum(range) == 0) {
                Text(s.statsNoData, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                SectionCard(s.statsHeatingOverTime) {
                    val bars = remember(range, heat, s) { heatingBars(range, heat, language, s) }
                    if (bars.size <= MAX_BAR_ROWS)
                        BarRows(bars)
                    else
                        BarColumns(bars)
                }
            }

            // Favorite temperatures: heating time per target
            val perTarget = secondsPerShownTarget(inRange, u).take(6)
            if (perTarget.isNotEmpty()) {
                SectionCard(s.favoriteTemps) {
                    val max = perTarget.first().second.coerceAtLeast(1)
                    perTarget.forEach { (target, sec) -> ShareRow(withUnit(target, u.symbol), formatDurationReadable(sec), sec / max.toFloat()) }
                }
            }

            // Per device (only when more than one is shown)
            if (inRange.map { it.label }.distinct().size > 1) {
                SectionCard(s.perDevice) {
                    val perDevice = inRange.groupBy { it.label }.mapValues { (_, list) -> list.sumOf { it.stats.heatingSec } }
                        .entries.sortedByDescending { it.value }
                    val max = perDevice.first().value.coerceAtLeast(1)
                    perDevice.forEach { (name, sec) ->
                        ShareRow(name, s.statsSessions(inRange.count { it.label == name }) + " · " + formatDurationReadable(sec), sec / max.toFloat())
                    }
                }
            }

            // Workflows: how often each one ran
            val runs = inRange.flatMap { it.stats.workflowRuns.entries }
                .groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
                .entries.sortedByDescending { it.value }.take(8)
            if (runs.isNotEmpty()) {
                SectionCard(s.workflows) {
                    val max = runs.first().value.coerceAtLeast(1)
                    // A count, not a heating time: the accent color instead of the heat color
                    runs.forEach { (name, n) -> ShareRow(name, "${n}×", n / max.toFloat(), MaterialTheme.colorScheme.primary) }
                }
            }

            // Heat maps
            SectionCard(s.heatmaps) {
                WrappingChoiceGroup(
                    listOf(
                        HeatMap.Calendar to s.heatCalendar,
                        HeatMap.YearMonth to s.heatYearMonth,
                        HeatMap.DayHour to s.heatDayHour,
                        HeatMap.WeekdayHour to s.heatWeekdayHour,
                    ),
                    map,
                    { map = it },
                    Modifier.padding(bottom = Spacing.m),
                    perRow = 2,
                )
                val busiest = busiestCells(map, range, heat, now, language, s)
                val spoken = if (busiest.isEmpty()) s.statsNoData else s.chartSummary(busiest)
                // Hundreds of cells that only differ in color: a screen reader gets the strongest ones in one sentence
                Column(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
                when (map) {
                    HeatMap.Calendar -> CappedFontScale(CHART_MAX_FONT_SCALE) { CalendarMap(range, heat, now, language) }
                    HeatMap.YearMonth -> {
                        CappedFontScale(CHART_MAX_FONT_SCALE) { YearMonthMap(heat, now, language) }
                        Text(s.heatHoursInCells, modifier = Modifier.padding(top = Spacing.s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HeatMap.DayHour -> CappedFontScale(CHART_MAX_FONT_SCALE) { DayHourMap(range, heat, now, language) }
                    HeatMap.WeekdayHour -> {
                        if (perHour.isEmpty())
                            Text(s.statsNoData, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else
                            TimeOfDay(perHour, language)
                    }
                }
                }
                // No color scale under an empty map
                if (map != HeatMap.WeekdayHour || perHour.isNotEmpty())
                    Legend()
            }
        }
    }
}

/** "KW 45 · 3. Nov. – 9. Nov. 2026", "November 2026", "2026" or "Mar 2025 – today". */
@Composable
private fun rangeLabel(range: StatsRange, language: String): String {
    val s = strings
    val first = dateParts(range.from)
    val last = dateParts(range.to - 1)
    fun dayMonth(p: sunny.app.sb.vapo.i18n.DateParts) = s.dayMonth(p.day, monthName(p.month, language, short = true))
    return when (range.period) {
        StatsPeriod.Week -> s.weekLabel(isoWeekOf(range.from), dayMonth(first), dayMonth(last) + " " + last.year)
        StatsPeriod.Month -> monthName(first.month, language, short = false) + " " + first.year
        StatsPeriod.Year -> "${first.year}"
        StatsPeriod.All -> monthName(first.month, language, short = true) + " " + first.year + " – " + s.today
    }
}

/**
 * Tiles with the key figures of the period: sessions, heating time (with the change against the
 * period before), mean session length, pump time, favorite and mean temperature.
 */
@Composable
private fun KeyFigures(
    inRange: List<SessionSummary>,
    heat: HeatIndex,
    range: StatsRange,
    period: StatsPeriod,
    offset: Int,
    now: Long,
) {
    val s = strings
    val u = LocalTempUnit.current
    val heating = heat.sum(range)
    // Change against the period before (not for "all", and not for an empty period: "-100 %" says nothing new)
    val delta = if (period == StatsPeriod.All || heating == 0) null else {
        val before = heat.sumBefore(period, offset, now)
        if (before > 0) ((heating - before) * 100L / before).toInt() else null
    }
    val meanSession = if (inRange.isEmpty()) 0 else inRange.sumOf { it.stats.durationSec } / inRange.size
    val pump = inRange.sumOf { it.stats.pumpSec }
    val favorite = secondsPerShownTarget(inRange, u).firstOrNull()?.first
    // Mean temperature weighted by heating time
    val weighted = inRange.filter { it.stats.avgTemp != null && it.stats.heatingSec > 0 }
    val meanTemp = weighted.sumOf { checkNotNull(it.stats.avgTemp) * it.stats.heatingSec } / weighted.sumOf { it.stats.heatingSec }.coerceAtLeast(1)

    val tiles = listOfNotNull(
        "${inRange.size}" to s.kpiSessions,
        formatDurationReadable(heating) to s.kpiHeating + (delta?.let { "\n" + s.vsBefore(it, running = now < range.to) }.orEmpty()),
        formatDurationReadable(meanSession) to s.kpiMeanSession,
        formatDurationReadable(pump) to s.kpiPump,
        favorite?.let { withUnit(it, u.symbol) to s.kpiFavoriteTemp },
        meanTemp.takeIf { weighted.isNotEmpty() }?.let { s.temp(it, u) to s.kpiMeanTemp },
    )
    // With a large font two tiles per row, so a duration still fits
    val columns = if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE) 2 else 3
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        tiles.chunked(columns).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                row.forEach { (value, label) ->
                    Card(Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(VapoTheme.shapes.large), colors = vapoCardColors()) {
                        Column(Modifier.padding(Spacing.m)) {
                            // "169 h 06 min" may take two lines, a number never parts from its unit
                            Text(value, style = MaterialTheme.typography.titleMedium)
                            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                // Keep the tiles of a short last row as wide as the others
                repeat(columns - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/** One bar of the heating time over the period: its axis [label], the written-out [name], heating seconds. */
private data class Bar(val label: String, val name: String, val seconds: Int)

/**
 * Heating time over the period: per day (week, month), per month (year) or per year / month (all).
 */
private fun heatingBars(range: StatsRange, heat: HeatIndex, language: String, s: Strings): List<Bar> {
    fun monthBar(year: Int, month: Int): Bar {
        val short = monthName(month, language, short = true).take(3)
        val span = StatsRange(range.period, epochOfDate(year, month, 1), epochOfDate(year, month + 1, 1))
        return Bar(short, short, heat.sum(span))
    }
    fun dayBar(d: DayKey, label: String): Bar {
        val weekday = weekdayShort(dateParts(d.epoch()).weekday, language)
        return Bar(label, weekday + " " + s.dayMonth(d.day, monthName(d.month, language, short = true)), heat.day(d))
    }
    return when (range.period) {
        StatsPeriod.Week -> range.days().map { d -> dayBar(d, weekdayShort(dateParts(d.epoch()).weekday, language)) }
        StatsPeriod.Month -> range.days().map { d -> dayBar(d, if (d.day == 1 || d.day % 5 == 0) "${d.day}" else "") }
        StatsPeriod.Year -> (1..12).map { m -> monthBar(dateParts(range.from).year, m) }
        StatsPeriod.All -> {
            val first = dateParts(range.from)
            val last = dateParts(range.to - 1)
            if (last.year > first.year)
                (first.year..last.year).map { y ->
                    Bar("$y", "$y", heat.sum(StatsRange(range.period, epochOfDate(y, 1, 1), epochOfDate(y + 1, 1, 1))))
                }
            else
                (first.month..last.month).map { m -> monthBar(first.year, m) }
        }
    }
}

/** So many cells of a heat map or bars of a chart are read out. */
private const val SPOKEN_CELLS = 5

/** The strongest cells of [map] with their heating time, the strongest first, e.g. "Mon 21:00 2 h 10 min". */
private fun busiestCells(map: HeatMap, range: StatsRange, heat: HeatIndex, now: Long, language: String, s: Strings): List<String> {
    fun day(d: DayKey) = weekdayShort(dateParts(d.epoch()).weekday, language) + " " + s.dayMonth(d.day, monthName(d.month, language, short = true))
    val cells: List<Pair<String, Int>> = when (map) {
        HeatMap.Calendar -> calendarSpan(range, now).days().map { day(it) to heat.day(it) }
        HeatMap.YearMonth -> heat.days.groupBy { it.year to it.month }.map { (month, days) ->
            monthName(month.second, language, short = false) + " " + month.first to days.sumOf(heat::day)
        }
        HeatMap.DayHour -> dayHourDays(range, now).flatMap { d -> (0..23).map { h -> "${day(d)} ${formatHour(h)}" to heat.at(d, h) } }
        HeatMap.WeekdayHour -> weekdayHourSums(range, heat).map { (key, sec) ->
            val (weekday, hour) = key.split("-")
            weekdayShort(weekday.toInt(), language) + " " + formatHour(hour.toInt()) to sec
        }
    }
    return strongest(cells)
}

/** The strongest of [entries] (name and heating seconds) in words. */
private fun strongest(entries: List<Pair<String, Int>>): List<String> =
    entries.filter { it.second > 0 }.sortedByDescending { it.second }.take(SPOKEN_CELLS).map { (name, sec) -> name + " " + formatDurationReadable(sec) }

/** The days the calendar map shows: the month of a week or month, the year, or the last 53 weeks up to today. */
private fun calendarSpan(range: StatsRange, now: Long): StatsRange = when (range.period) {
    StatsPeriod.Week, StatsPeriod.Month -> dateParts(range.from).let { p ->
        StatsRange(StatsPeriod.Month, epochOfDate(p.year, p.month, 1), epochOfDate(p.year, p.month + 1, 1))
    }
    StatsPeriod.Year -> range
    StatsPeriod.All -> dateParts(now).let { p ->
        StatsRange(StatsPeriod.All, epochOfDate(p.year, p.month, p.day - 7 * 53 + 1), epochOfDate(p.year, p.month, p.day + 1))
    }
}

/** The days the day × hour map shows: the newest [DAY_HOUR_MAX_DAYS] of [range] up to today. */
private fun dayHourDays(range: StatsRange, now: Long): List<DayKey> =
    StatsRange(range.period, range.from, minOf(range.to, DayKey.of(now).next().epoch())).days().takeLast(DAY_HOUR_MAX_DAYS)

/** Heating seconds per "weekday-hour" in [range], for [TimeOfDay]. */
private fun weekdayHourSums(range: StatsRange, heat: HeatIndex): Map<String, Int> {
    val sums = mutableMapOf<String, Int>()
    range.days().forEach { d ->
        val weekday = dateParts(d.epoch()).weekday
        for (h in 0..23) {
            val sec = heat.at(d, h)
            if (sec > 0)
                sums["$weekday-$h"] = (sums["$weekday-$h"] ?: 0) + sec
        }
    }
    return sums
}

/** Color of a heat map cell: a faint grid when empty, stronger with more heating time. */
@ReadOnlyComposable
@Composable
private fun cellColor(share: Float): Color =
    if (share > 0f)
        VapoTheme.status.heat.color.copy(alpha = 0.2f + 0.8f * share.coerceIn(0f, 1f))
    else
        MaterialTheme.colorScheme.surfaceVariant

/** Text on a heat map cell of this [share]: readable on the faint and on the strong color. */
@ReadOnlyComposable
@Composable
private fun onCellColor(share: Float): Color =
    if (share > STRONG_CELL_SHARE)
        VapoTheme.status.heat.onColor
    else
        MaterialTheme.colorScheme.onSurface

/** "less ▢▢▢▢ more" below the heat maps. */
@Composable
private fun Legend() {
    val s = strings
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.padding(top = 8.dp)) {
        Text(s.legendLess, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { share ->
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(cellColor(share)))
        }
        Text(s.legendMore, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Calendar heat map. Week and month: the month as a classic calendar (rows = weeks, one cell per
 * day with its number). Year: the year, and "all": the last 53 weeks, as columns of weeks
 * (Monday on top), like a contribution graph.
 */
@Composable
private fun CalendarMap(range: StatsRange, heat: HeatIndex, now: Long, language: String) {
    val colors = MaterialTheme.colorScheme
    when (range.period) {
        StatsPeriod.Week, StatsPeriod.Month -> {
            val month = calendarSpan(range, now)
            val days = month.days()
            val max = days.maxOfOrNull { heat.day(it) }?.coerceAtLeast(1) ?: 1
            // Leading empty cells up to the weekday of the 1st
            val lead = dateParts(month.from).weekday - 1
            val cells: List<DayKey?> = List(lead) { null } + days
            val today = DayKey.of(now)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (wd in 1..7) {
                        Text(weekdayShort(wd, language), fontSize = 10.sp, color = colors.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    }
                }
                cells.chunked(7).forEach { week ->
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        week.forEach { d ->
                            Box(
                                Modifier.weight(1f).aspectRatio(1.4f).clip(RoundedCornerShape(4.dp))
                                    .background(if (d == null) Color.Transparent else cellColor(heat.day(d) / max.toFloat()))
                                    .then(if (d == today) Modifier.border(1.5.dp, colors.primary, RoundedCornerShape(4.dp)) else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (d != null)
                                    Text("${d.day}", fontSize = 11.sp, color = onCellColor(heat.day(d) / max.toFloat()))
                            }
                        }
                        repeat(7 - week.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
        StatsPeriod.Year, StatsPeriod.All -> {
            val span = calendarSpan(range, now)
            val days = span.days()
            val max = days.maxOfOrNull { heat.day(it) }?.coerceAtLeast(1) ?: 1
            val lead = dateParts(span.from).weekday - 1
            val weeks = (List<DayKey?>(lead) { null } + days).chunked(7)
            // Month of each week column (its first day), and runs of weeks of the same month for the labels
            val weekMonths = weeks.map { w -> w.firstNotNullOf { it }.month }
            val segments = mutableListOf<Pair<Int, Int>>()
            weekMonths.forEach { m ->
                if (segments.lastOrNull()?.first == m)
                    segments[segments.lastIndex] = m to segments.last().second + 1
                else
                    segments += m to 1
            }
            val today = DayKey.of(now)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val labelWidth = 20.dp
                val gap = 1.dp
                // Square cells that fill the width: label column + one column per week
                val cell = (maxWidth - labelWidth - gap * weeks.size) / weeks.size
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row {
                        Box(Modifier.width(labelWidth + gap))
                        segments.forEach { (month, count) ->
                            Box(Modifier.width((cell + gap) * count)) {
                                // Only months with room for the name get one
                                if (count >= 2)
                                    Text(
                                        monthName(month, language, short = true).take(3), fontSize = 9.sp, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false,
                                        modifier = Modifier.wrapContentSize(align = Alignment.CenterStart, unbounded = true),
                                    )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        // Weekday labels: Monday, Wednesday, Friday
                        Column(Modifier.width(labelWidth), verticalArrangement = Arrangement.spacedBy(gap)) {
                            for (wd in 1..7) {
                                Box(Modifier.height(cell), contentAlignment = Alignment.CenterStart) {
                                    if (wd == 1 || wd == 3 || wd == 5)
                                        Text(
                                            weekdayShort(wd, language).take(2), fontSize = 8.sp, color = colors.onSurfaceVariant,
                                            maxLines = 1, softWrap = false, modifier = Modifier.wrapContentSize(unbounded = true),
                                        )
                                }
                            }
                        }
                        weeks.forEach { week ->
                            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                                for (i in 0 until 7) {
                                    val d = week.getOrNull(i)
                                    Box(
                                        Modifier.size(cell).clip(RoundedCornerShape(1.dp))
                                            .background(if (d == null) Color.Transparent else cellColor(heat.day(d) / max.toFloat()))
                                            .then(if (d == today) Modifier.border(1.dp, colors.onSurface, RoundedCornerShape(1.dp)) else Modifier),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Years (rows) × months (columns) over all data, with the heating hours in each cell. */
@Composable
private fun YearMonthMap(heat: HeatIndex, now: Long, language: String) {
    val colors = MaterialTheme.colorScheme
    val lastYear = dateParts(now).year
    val firstYear = heat.days.minOfOrNull { it.year } ?: lastYear
    fun month(y: Int, m: Int) = heat.sum(StatsRange(StatsPeriod.Month, epochOfDate(y, m, 1), epochOfDate(y, m + 1, 1)))
    val values = (firstYear..lastYear).associateWith { y -> (1..12).map { m -> month(y, m) } }
    val max = values.values.flatten().maxOrNull()?.coerceAtLeast(1) ?: 1
    val yearWidth = maxOf(34.dp, widestText(values.keys.map { "$it" }, 10.sp))
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(Modifier.width(yearWidth))
            for (m in 1..12) {
                Text(monthName(m, language, short = true).take(1), fontSize = 10.sp, color = colors.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        values.entries.sortedByDescending { it.key }.forEach { (year, months) ->
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$year", fontSize = 10.sp, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false, modifier = Modifier.width(yearWidth))
                months.forEach { sec ->
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(3.dp)).background(cellColor(sec / max.toFloat())),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (sec > 0)
                            Text(wholeHours(sec), fontSize = 9.sp, color = onCellColor(sec / max.toFloat()), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** Heating time as whole hours for the narrow cells of the year × month map: "<1", "3". */
private fun wholeHours(sec: Int): String = if (sec < 3_600) "<1" else "${(sec + 1_800) / 3_600}"

/**
 * Days (rows, newest at the bottom) × hours (columns) of the period; for long periods the last
 * [DAY_HOUR_MAX_DAYS] days of it (up to today).
 */
@Composable
private fun DayHourMap(range: StatsRange, heat: HeatIndex, now: Long, language: String) {
    val colors = MaterialTheme.colorScheme
    val days = dayHourDays(range, now)
    val max = days.flatMap { d -> (0..23).map { heat.at(d, it) } }.maxOrNull()?.coerceAtLeast(1) ?: 1
    val labels = days.map { d -> weekdayShort(dateParts(d.epoch()).weekday, language).take(2) + " ${d.day}." }
    // Label column as wide as the longest label ("Mo 14." is wider than a guessed width)
    val labelWidth = widestText(labels, 9.sp)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        days.forEachIndexed { i, d ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(labels[i], fontSize = 9.sp, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false, modifier = Modifier.width(labelWidth))
                for (h in 0..23) {
                    Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(1.dp)).background(cellColor(heat.at(d, h) / max.toFloat())))
                }
            }
        }
        HourAxis(labelWidth, 1.dp)
    }
}

/**
 * Width of the widest of [texts] at [fontSize] with the current text style and density, plus 3 dp
 * of room to the cells.
 * Call it inside [CappedFontScale] so the measurement uses the same font scale as the drawn text.
 */
@Composable
private fun widestText(texts: List<String>, fontSize: TextUnit): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // The style the labels are drawn with: its letter spacing is part of the width
    val style = LocalTextStyle.current.copy(fontSize = fontSize)
    return with(density) { (texts.maxOfOrNull { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width } ?: 0).toDp() } + 3.dp
}

/**
 * Hour labels every 6 hours under a row of 24 cells with [gap] between them, after a label
 * column of [labelWidth]. Each number starts at the left edge of its cell and may run past it,
 * so two-digit hours are not cut off.
 */
@Composable
private fun HourAxis(labelWidth: Dp, gap: Dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        Box(Modifier.width(labelWidth))
        for (hour in 0..23) {
            Box(Modifier.weight(1f)) {
                if (hour % 6 == 0)
                    Text(
                        formatHourShort(hour), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false,
                        modifier = Modifier.wrapContentSize(align = Alignment.CenterStart, unbounded = true),
                    )
            }
        }
    }
}

/** A horizontal bar of [share] of the track. */
@Composable
private fun ShareBar(share: Float, color: Color, height: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(height / 2)
    Box(modifier.height(height).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (share > 0f)
            Box(Modifier.fillMaxHeight().fillMaxWidth(share.coerceIn(0.02f, 1f)).clip(shape).background(color))
    }
}

/** One row per bar: name, bar and the value written out ("1 h 05 min"). */
@Composable
private fun BarRows(bars: List<Bar>) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = MaterialTheme.typography.bodySmall
    val values = bars.map { if (it.seconds > 0) formatDurationShort(it.seconds) else "–" }
    // Both text columns as wide as their longest entry, so the bars start and end in one line
    fun widest(texts: List<String>): Dp = with(density) { texts.maxOf { measurer.measure(it, style).size.width }.toDp() } + 1.dp
    val labelWidth = widest(bars.map { it.label })
    val valueWidth = widest(values)
    val max = bars.maxOf { it.seconds }.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        bars.forEachIndexed { i, bar ->
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                Text(bar.label, style = style, maxLines = 1, softWrap = false, modifier = Modifier.width(labelWidth))
                ShareBar(bar.seconds / max.toFloat(), VapoTheme.status.heat.color, 12.dp, Modifier.weight(1f))
                Text(values[i], style = style, maxLines = 1, softWrap = false, textAlign = TextAlign.End, modifier = Modifier.width(valueWidth))
            }
        }
    }
}

/**
 * Many bars (the days of a month) as columns with their label below; the strongest one is named with
 * its value under the chart.
 */
@Composable
private fun BarColumns(bars: List<Bar>) {
    val s = strings
    val max = bars.maxOf { it.seconds }.coerceAtLeast(1)
    val spoken = strongest(bars.map { it.name to it.seconds })
    CappedFontScale(CHART_MAX_FONT_SCALE) {
        // The numbers of the days alone say nothing: a screen reader gets the strongest days in words
        Row(
            Modifier.fillMaxWidth().height(150.dp).clearAndSetSemantics { contentDescription = s.chartSummary(spoken) },
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            bars.forEach { bar ->
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    // The bar area takes what the label leaves, so tall bars never push it out
                    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Bottom) {
                        if (bar.seconds > 0)
                            Box(
                                Modifier.fillMaxWidth().fillMaxHeight((bar.seconds / max.toFloat()).coerceAtLeast(0.02f))
                                    .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                    .background(VapoTheme.status.heat.color),
                            )
                    }
                    // The label of a day may be wider than its narrow column
                    Text(bar.label, fontSize = 9.sp, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.wrapContentSize(unbounded = true))
                }
            }
        }
    }
    bars.maxBy { it.seconds }.takeIf { it.seconds > 0 }?.let { peak ->
        Text(
            s.statsPeak(peak.name, formatDurationShort(peak.seconds)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.s),
        )
    }
}

/** A row with a label, its value and a bar below ([share] of the full width). */
@Composable
private fun ShareRow(label: String, value: String, share: Float, color: Color = VapoTheme.status.heat.color) {
    Column(Modifier.padding(vertical = 3.dp).semantics(mergeDescendants = true) {}) {
        // The value moves to its own line when both do not fit beside each other
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = Spacing.s))
            Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ShareBar(share.coerceAtLeast(0.02f), color, 6.dp, Modifier.fillMaxWidth())
    }
}

/**
 * When the device is used: a heatmap of weekday (rows, Monday first) × hour (columns), the stronger
 * the color the more heating time; below it the day profile over all weekdays and a summary line
 * with the busiest hours and day.
 *
 * @param perHour heating seconds per "weekday-hour" key
 */
@Composable
private fun TimeOfDay(perHour: Map<String, Int>, language: String) {
    val s = strings
    val colors = MaterialTheme.colorScheme
    fun at(day: Int, hour: Int) = perHour["$day-$hour"] ?: 0
    val max = (perHour.values.maxOrNull() ?: 1).coerceAtLeast(1)

    // Day profile values over all weekdays (also used by the summary)
    val profileColor = VapoTheme.status.heat.color
    val byHour = (0..23).map { hour -> (1..7).sumOf { at(it, hour) } }
    val hourMax = (byHour.maxOrNull() ?: 1).coerceAtLeast(1)

    // Heatmap: label column + 24 cells per weekday. The label width is measured inside the capped
    // font scale and also shifts the day profile below, so its bars stay under the cells.
    // CappedFontScale only provides a density, so both children still go into the caller's column.
    CappedFontScale(CHART_MAX_FONT_SCALE) {
        val labelWidth = widestText((1..7).map { weekdayShort(it, language) }, 10.sp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (day in 1..7) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(weekdayShort(day, language), fontSize = 10.sp, color = colors.onSurfaceVariant, modifier = Modifier.width(labelWidth), maxLines = 1, softWrap = false)
                    for (hour in 0..23) {
                        Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(2.dp)).background(cellColor(at(day, hour) / max.toFloat())))
                    }
                }
            }
            HourAxis(labelWidth, 2.dp)
        }

        // Day profile over all weekdays
        Row(Modifier.fillMaxWidth().height(48.dp).padding(top = 10.dp, start = labelWidth + 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
            byHour.forEach { sec ->
                Box(
                    Modifier.weight(1f).height((36 * sec / hourMax).coerceAtLeast(if (sec > 0) 2 else 0).dp)
                        .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                        .background(profileColor),
                )
            }
        }
    }

    // Summary: the busiest two-hour window and weekday
    val bestHour = (0..23).maxByOrNull { h -> byHour[h] + byHour[(h + 1) % 24] } ?: 0
    val byDay = (1..7).map { day -> (0..23).sumOf { at(day, it) } }
    val bestDay = byDay.indices.maxByOrNull { byDay[it] }?.plus(1) ?: 1
    Text(
        s.timeOfDaySummary(formatHour(bestHour), formatHour(bestHour + 2), weekdayLong(bestDay, language)),
        style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}
