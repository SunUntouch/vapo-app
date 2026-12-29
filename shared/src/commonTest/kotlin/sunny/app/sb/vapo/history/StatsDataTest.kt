package sunny.app.sb.vapo.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.dateParts
import sunny.app.sb.vapo.protocol.VolcanoProtocol.decodeTemp
import sunny.app.sb.vapo.protocol.VolcanoProtocol.encodeTemp
import sunny.app.sb.vapo.i18n.epochOfDate
import sunny.app.sb.vapo.storage.InMemoryTextStore

/** Periods, heating time per day and hour, list groups and sorting, curve limit of the repository. */
class StatsDataTest {

    /** Wednesday, 2026-11-11, 15:00 local time. */
    private val now = epochOfDate(2026, 11, 11) + 15 * 3_600_000L

    @Test
    fun periodsAndBrowsing() {
        val week = statsRange(StatsPeriod.Week, 0, now, null)
        assertEquals(epochOfDate(2026, 11, 9), week.from) // Monday
        assertEquals(epochOfDate(2026, 11, 16), week.to)
        assertEquals(7, week.days().size)
        assertEquals(epochOfDate(2026, 11, 2), statsRange(StatsPeriod.Week, -1, now, null).from)

        val month = statsRange(StatsPeriod.Month, 0, now, null)
        assertEquals(30, month.days().size)
        // Back over the turn of the year
        val january = statsRange(StatsPeriod.Month, -10, now, null)
        assertEquals(DayKey(2026, 1, 1), DayKey.of(january.from))
        assertEquals(DayKey(2025, 12, 1), DayKey.of(statsRange(StatsPeriod.Month, -11, now, null).from))

        val year = statsRange(StatsPeriod.Year, -1, now, null)
        assertEquals(DayKey(2025, 1, 1), DayKey.of(year.from))
        assertEquals(365, year.days().size)

        val all = statsRange(StatsPeriod.All, 0, now, epochOfDate(2025, 3, 7) + 20 * 3_600_000L)
        assertEquals(DayKey(2025, 3, 7), DayKey.of(all.from))
        assertEquals(DayKey(2026, 11, 12), DayKey.of(all.to))
    }

    private fun summary(id: String, start: Long, heatingSec: Int, dayHour: Map<String, Int> = emptyMap(), label: String = "Volcano") =
        SessionSummary(
            id, "addr", label, DeviceModel.VolcanoHybrid, start, start + heatingSec * 1000L,
            SessionStats(durationSec = heatingSec, heatingSec = heatingSec, pumpSec = 0, pumpPhases = 0, dayHourSeconds = dayHour),
        )

    @Test
    fun heatingPerDayAndHour() {
        val day = DayKey(2026, 11, 10)
        val heat = listOf(
            // New sessions carry the exact split, here over midnight-free hours 20 and 21
            summary("a", day.epoch() + 20 * 3_600_000L, 1_800, mapOf(dayHourKey(day, 20) to 600, dayHourKey(day, 21) to 1_200)),
            // Old sessions without the detail count at their start hour
            summary("b", day.epoch() + 9 * 3_600_000L, 900),
        ).heatIndex()
        assertEquals(600, heat.at(day, 20))
        assertEquals(1_200, heat.at(day, 21))
        assertEquals(900, heat.at(day, 9))
        assertEquals(2_700, heat.day(day))
        assertEquals(2_700, heat.sum(statsRange(StatsPeriod.Week, 0, now, null)))
        assertEquals(0, heat.sum(statsRange(StatsPeriod.Week, -1, now, null)))
    }

    @Test
    fun sessionsSplitTheirHeatingPerDayAndHour() {
        // Heater on from 23:59:00 for 2 minutes: one minute on each day
        val start = epochOfDate(2026, 11, 10) + (23 * 3_600 + 59 * 60) * 1000L
        val session = Session(
            "s", "addr", "Volcano", DeviceModel.VolcanoHybrid, start, start + 120_000,
            samples = listOf(Sample(0, heater = true), Sample(60, heater = true), Sample(120)),
        )
        val stats = session.stats()
        assertEquals(60, stats.dayHourSeconds[dayHourKey(DayKey(2026, 11, 10), 23)])
        assertEquals(60, stats.dayHourSeconds[dayHourKey(DayKey(2026, 11, 11), 0)])
    }

    @Test
    fun opensOnTheNewestPeriodWithData() {
        fun offset(list: List<SessionSummary>, period: StatsPeriod) = latestPeriodWithData(list, list.heatIndex(), period, now)
        // Nothing stored: the current period
        assertEquals(0, offset(emptyList(), StatsPeriod.Month))
        // The newest session lies in September 2026, week of the 14th
        val old = listOf(summary("a", epochOfDate(2025, 11, 3), 600), summary("b", epochOfDate(2026, 9, 16) + 3_600_000L, 600))
        assertEquals(-2, offset(old, StatsPeriod.Month))
        assertEquals(-8, offset(old, StatsPeriod.Week))
        assertEquals(0, offset(old, StatsPeriod.Year))
        assertEquals(0, offset(old, StatsPeriod.All))
        assertEquals(-1, offset(old.take(1), StatsPeriod.Year))
        // Every offset leads to a period that holds the session
        listOf(StatsPeriod.Week, StatsPeriod.Month, StatsPeriod.Year).forEach { period ->
            val range = statsRange(period, offset(old, period), now, null)
            assertTrue(old.last().startedAt in range.from until range.to, "$period")
        }
        // Heating that runs over midnight into the current month counts for that month
        val over = summary("c", epochOfDate(2026, 10, 31) + 23 * 3_600_000L, 1_200, mapOf(dayHourKey(DayKey(2026, 11, 1), 0) to 600))
        assertEquals(0, offset(listOf(over), StatsPeriod.Month))
        // A session from the future (clock set back) never leads past today
        assertEquals(0, offset(listOf(summary("d", epochOfDate(2027, 1, 5), 60)), StatsPeriod.Month))
    }

    @Test
    fun listGroupsAndSorting() {
        val h = 3_600_000L
        assertEquals(SessionGroup.Today, sessionGroup(epochOfDate(2026, 11, 11) + 8 * h, now))
        assertEquals(SessionGroup.Yesterday, sessionGroup(epochOfDate(2026, 11, 10) + 22 * h, now))
        assertEquals(SessionGroup.ThisWeek, sessionGroup(epochOfDate(2026, 11, 9) + 1 * h, now))
        assertEquals(SessionGroup.ThisMonth, sessionGroup(epochOfDate(2026, 11, 3), now))
        assertEquals(SessionGroup.Month(2026, 10), sessionGroup(epochOfDate(2026, 10, 31) + 23 * h, now))

        val a = summary("a", epochOfDate(2026, 11, 1), 600)
        val b = summary("b", epochOfDate(2026, 11, 2), 300)
        val c = summary("c", epochOfDate(2026, 11, 3), 900)
        assertEquals(listOf("c", "b", "a"), sortSessions(listOf(a, b, c), SessionSort.Newest, true).map { it.id })
        assertEquals(listOf("c", "a", "b"), sortSessions(listOf(a, b, c), SessionSort.Heating, true).map { it.id })
        assertEquals(listOf("b", "a", "c"), sortSessions(listOf(a, b, c), SessionSort.Heating, false).map { it.id })
    }

    @Test
    fun keyFiguresStayWhileOldCurvesGo() = runTest {
        val store = InMemoryTextStore()
        val repo = SessionRepository(store, this, keepCurves = { 20 }).apply { load() }
        repeat(25) { i ->
            val start = epochOfDate(2026, 10, 1 + i)
            repo.save(Session("s$i", "addr", "Volcano", DeviceModel.VolcanoHybrid, start, start + 60_000, samples = listOf(Sample(0, heater = true), Sample(60))))
            advanceUntilIdle()
        }
        val list = repo.summaries.value
        assertEquals(25, list.size, "all key figures stay")
        assertEquals(20, list.count { it.hasCurve })
        // The five oldest lost their curve file, the newest still have it
        assertFalse(list.first { it.id == "s0" }.hasCurve)
        assertNull(repo.get("s0"))
        assertNotNull(repo.get("s24"))
        assertTrue(list.first { it.id == "s24" }.hasCurve)

        // Reloading keeps everything
        val again = SessionRepository(store, this, keepCurves = { 20 })
        again.load()
        advanceUntilIdle()
        assertEquals(25, again.summaries.value.size)
        assertEquals(60, again.summaries.value.first { it.id == "s3" }.stats.heatingSec)
        assertEquals(10, dateParts(again.summaries.value.last().startedAt).month)
    }

    /** 359 and 360 °F are both 182 °C: kept in whole °C, the statistics showed a target nobody had set (inbox/vapo-app#150). */
    @Test
    fun targetsSetInFahrenheitStayApart() {
        val f = TempUnit.Fahrenheit
        fun session(vararg fahrenheit: Int) = Session(
            "f", "addr", "Volcano", DeviceModel.VolcanoHybrid, 0, 60_000L * fahrenheit.size,
            samples = fahrenheit.mapIndexed { i, t -> Sample(60 * i, target = checkNotNull(decodeTemp(encodeTemp(f.toC(t.toDouble())))), heater = true) } +
                Sample(60 * fahrenheit.size),
        ).summary()
        val inFahrenheit = session(360, 359, 360)
        assertEquals(listOf(360 to 120, 359 to 60), secondsPerShownTarget(listOf(inFahrenheit), f))
        assertEquals(f.whole(checkNotNull(inFahrenheit.stats.targetRange()).first), 359)
        // Together with sessions stored before, which know whole °C only
        val old = inFahrenheit.copy(stats = inFahrenheit.stats.copy(targetSeconds = mapOf("180" to 600), exactTargetSeconds = emptyMap()))
        assertEquals(listOf(356 to 600, 360 to 120, 359 to 60), secondsPerShownTarget(listOf(inFahrenheit, old), f))
        assertEquals(emptyMap(), session(356).stats.exactTargetSeconds, "whole °C need no second list")
    }

    /** On the 3rd of a month the whole month before counted, so the comparison always read about -90 %. */
    @Test
    fun aRunningPeriodIsComparedWithTheSameTimeBefore() {
        val h = 3_600_000L
        fun index(vararg at: Triple<DayKey, Int, Int>) =
            at.map { (day, hour, sec) -> summary("$day-$hour", day.epoch() + hour * h, sec, mapOf(dayHourKey(day, hour) to sec)) }.heatIndex()
        val october = index(
            Triple(DayKey(2026, 10, 1), 20, 600), Triple(DayKey(2026, 10, 3), 9, 60), Triple(DayKey(2026, 10, 3), 10, 100),
            Triple(DayKey(2026, 10, 3), 11, 900), Triple(DayKey(2026, 10, 20), 20, 5_000),
        )
        val third = epochOfDate(2026, 11, 3) + 10 * h + h / 2
        assertEquals(600 + 60 + 50, october.sumBefore(StatsPeriod.Month, 0, third), "to 10:30 on the third day")
        assertEquals(6_660, october.sumBefore(StatsPeriod.Month, -1, epochOfDate(2026, 12, 3)), "November is over")
        // A shorter month before: March 31 has no counterpart in February
        val february = index(Triple(DayKey(2026, 2, 1), 8, 10), Triple(DayKey(2026, 2, 28), 23, 20))
        assertEquals(30, february.sumBefore(StatsPeriod.Month, 0, epochOfDate(2026, 3, 31) + h))
        // Wednesday 12:00 against Monday to Wednesday 12:00 of the week before
        val week = index(Triple(DayKey(2026, 11, 2), 8, 10), Triple(DayKey(2026, 11, 4), 11, 20), Triple(DayKey(2026, 11, 4), 12, 40))
        assertEquals(30, week.sumBefore(StatsPeriod.Week, 0, epochOfDate(2026, 11, 11) + 12 * h))
    }

    @Test
    fun compareAlignmentAndFading() {
        val sn = Session(
            "c", "addr", "Volcano", DeviceModel.VolcanoHybrid, 0, 600_000,
            samples = listOf(Sample(0), Sample(30, heater = true), Sample(200, heater = true, pump = true)),
            markers = listOf(SessionMarker(120, "W", 0, sunny.app.sb.vapo.workflow.WorkflowStep.Pump(10))),
        )
        assertEquals(0, sn.alignOffset(CompareAlign.Start))
        assertEquals(30, sn.alignOffset(CompareAlign.HeaterOn))
        assertEquals(120, sn.alignOffset(CompareAlign.FirstWorkflow))
        // Without a workflow: heater on, without heater: start
        assertEquals(30, sn.copy(markers = emptyList()).alignOffset(CompareAlign.FirstWorkflow))
        assertEquals(0, sn.copy(samples = listOf(Sample(0)), markers = emptyList()).alignOffset(CompareAlign.HeaterOn))

        assertEquals(1f, ageAlpha(0, 5))
        assertEquals(MIN_AGE_ALPHA, ageAlpha(4, 5))
        assertTrue(ageAlpha(1, 5) > ageAlpha(2, 5))
        assertEquals(1f, ageAlpha(0, 1))
    }

    @Test
    fun compareColorModes() {
        val h = 3_600_000L
        // Newest first: two sessions this week (Wed, Mon), one last week (Fri)
        val starts = listOf(epochOfDate(2026, 11, 11) + 20 * h, epochOfDate(2026, 11, 9) + 20 * h, epochOfDate(2026, 11, 6) + 20 * h)
        assertEquals(listOf(0 to 1f, 1 to 0.725f, 2 to MIN_AGE_ALPHA), compareShades(starts, CompareColors.Distinct, CompareGroup.Week))
        assertEquals(listOf(0 to 1f, 0 to 0.725f, 0 to MIN_AGE_ALPHA), compareShades(starts, CompareColors.Single, CompareGroup.Week))
        // Weeks: the two of this week share color 0 and fade inside it, last week gets color 1 at full strength
        assertEquals(listOf(0 to 1f, 0 to MIN_AGE_ALPHA, 1 to 1f), compareShades(starts, CompareColors.Grouped, CompareGroup.Week))
        // Months: all three in November
        assertEquals(listOf(0, 0, 0), compareShades(starts, CompareColors.Grouped, CompareGroup.Month).map { it.first })
        assertEquals(DayKey(2026, 11, 9), compareGroupOf(starts[1], CompareGroup.Week))
    }
}
