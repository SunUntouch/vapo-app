package sunny.app.sb.vapo.history

import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.epochOfDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Edge cases of [HeatIndex] / [StatsRange] and the comparison colors ([compareHue], [compareGroupOf]). */
class HeatIndexCompareTest {

    private val day = DayKey(2026, 11, 10)

    private fun summary(start: Long, heatingSec: Int, dayHour: Map<String, Int> = emptyMap()) = SessionSummary(
        "id$start", "addr", "Volcano", DeviceModel.VolcanoHybrid, start, start + heatingSec * 1000L,
        SessionStats(durationSec = heatingSec, heatingSec = heatingSec, pumpSec = 0, pumpPhases = 0, dayHourSeconds = dayHour),
    )

    @Test
    fun malformedDayHourKeysAreIgnored() {
        val index = listOf(
            summary(
                day.epoch(), 100,
                mapOf(
                    dayHourKey(day, 8) to 100,
                    "2026-11-10-24" to 50, // hour out of range
                    "2026-11-10" to 50, // too short
                    "x-11-10-8" to 50, // not a number
                ),
            ),
        ).heatIndex()
        assertEquals(100, index.at(day, 8))
        assertEquals(100, index.day(day))
        assertEquals(setOf(day), index.days)
    }

    @Test
    fun oldSessionsWithoutHeatingAreNotCounted() {
        val index = listOf(summary(day.epoch() + 3_600_000L, 0)).heatIndex()
        assertTrue(index.days.isEmpty())
        assertEquals(0, index.day(day))
        assertEquals(0, index.at(day, 1))
    }

    @Test
    fun unknownDaysReadAsZero() {
        val index = HeatIndex(emptyMap())
        assertEquals(0, index.at(day, 5))
        assertEquals(0, index.day(day))
    }

    @Test
    fun sumCountsDaysInsideTheHalfOpenRange() {
        val next = day.next()
        val index = HeatIndex(
            mapOf(
                day to IntArray(24).also { it[10] = 60; it[11] = 40 },
                next to IntArray(24).also { it[0] = 30 },
            ),
        )
        // from inclusive, to exclusive
        assertEquals(100, index.sum(StatsRange(StatsPeriod.Week, day.epoch(), next.epoch())))
        assertEquals(130, index.sum(StatsRange(StatsPeriod.Week, day.epoch(), next.next().epoch())))
        assertEquals(30, index.sum(StatsRange(StatsPeriod.Week, next.epoch(), next.next().epoch())))
        assertEquals(0, index.sum(StatsRange(StatsPeriod.Week, 0, day.epoch())))
    }

    @Test
    fun compareHueUsesTheGoldenAngle() {
        assertEquals(0f, compareHue(0))
        assertEquals(137.508f, compareHue(1), 0.001f)
        assertEquals(275.016f, compareHue(2), 0.001f)
        // Wraps around and always stays in 0..360
        assertEquals((3 * 137.508f) % 360f, compareHue(3), 0.001f)
        for (i in 0 until 100) assertTrue(compareHue(i) in 0f..360f, "index $i")
    }

    @Test
    fun neighborHuesAreClearlyApart() {
        for (i in 0 until 10) {
            val d = kotlin.math.abs(compareHue(i + 1) - compareHue(i))
            val distance = minOf(d, 360f - d)
            assertTrue(distance > 80f, "index $i: $distance")
        }
    }

    @Test
    fun compareGroupsStartAtDayWeekAndMonth() {
        // Wednesday, 2026-11-11, 15:00
        val wed = epochOfDate(2026, 11, 11) + 15 * 3_600_000L
        assertEquals(DayKey(2026, 11, 11), compareGroupOf(wed, CompareGroup.Day))
        assertEquals(DayKey(2026, 11, 9), compareGroupOf(wed, CompareGroup.Week))
        assertEquals(DayKey(2026, 11, 1), compareGroupOf(wed, CompareGroup.Month))
        // A week across the month border: Sunday 2026-11-01 belongs to Monday 2026-10-26
        assertEquals(DayKey(2026, 10, 26), compareGroupOf(epochOfDate(2026, 11, 1) + 3_600_000L, CompareGroup.Week))
    }
}
