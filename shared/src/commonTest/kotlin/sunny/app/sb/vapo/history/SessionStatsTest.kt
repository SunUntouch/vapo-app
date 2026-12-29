package sunny.app.sb.vapo.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.epochOfDate
import sunny.app.sb.vapo.i18n.weekdayAndHour
import sunny.app.sb.vapo.workflow.WorkflowStep

/** Every key figure of [Session.stats] from one small, hand-checked session. */
class SessionStatsTest {

    @Test
    fun allKeyFiguresOfOneSession() {
        // 10:59:50 local time, so the heating splits over the hours 10 and 11
        val start = epochOfDate(2026, 11, 10) + (10 * 3_600 + 59 * 60 + 50) * 1000L
        val step = WorkflowStep.Wait(5)
        val session = Session(
            "s", "addr", "Volcano", DeviceModel.VolcanoHybrid, start, start + 50_000,
            samples = listOf(
                Sample(0, current = 100.0, target = 180.0, heater = true),
                Sample(10, current = 150.0, target = 180.4, heater = true, pump = true),
                Sample(20, current = null, target = null, heater = true, pump = true),
                Sample(30, current = 170.0, target = 190.0),
                Sample(40, current = 175.0, target = 185.6, heater = true, pump = true),
                Sample(50, current = 160.0),
            ),
            markers = listOf(
                SessionMarker(0, "A", 0, step), SessionMarker(5, "A", 1, step),
                SessionMarker(25, "B", 0, step), SessionMarker(35, "A", 0, step),
            ),
            hits = listOf(3, 7),
        )
        val st = session.stats()
        assertEquals(50, st.durationSec)
        assertEquals(40, st.heatingSec)
        assertEquals(30, st.pumpSec)
        assertEquals(2, st.pumpPhases)
        // Only samples with the heater on and a reading count
        assertEquals((100.0 + 150.0 + 175.0) / 3, st.avgTemp)
        assertEquals(175.0, st.maxTemp)
        // 190 was set while the heater was off
        assertEquals(185.6, st.maxTarget)
        assertEquals(listOf("A", "B"), st.workflows)
        assertEquals(mapOf("A" to 2, "B" to 1), st.workflowRuns)
        // Heating with an unknown target counts as heating, but for no target
        assertEquals(mapOf("180" to 20, "186" to 10), st.targetSeconds)
        assertEquals(2, st.hits)

        fun hourKey(at: Long) = weekdayAndHour(at).let { (d, h) -> "$d-$h" }
        assertEquals(mapOf(hourKey(start) to 10, hourKey(start + 10_000) to 30), st.hourSeconds)
        val day = DayKey(2026, 11, 10)
        assertEquals(mapOf(dayHourKey(day, 10) to 10, dayHourKey(day, 11) to 30), st.dayHourSeconds)
    }

    /** The hours are looked up once per quarter of an hour: the sums must be those of every single sample. */
    @Test
    fun hoursOfALongSessionAreThoseOfItsSamples() {
        // From the evening over midnight, starting at an odd second
        val start = epochOfDate(2026, 10, 24) + (21 * 3_600 + 7 * 60 + 13) * 1000L
        val samples = List(10_000) { Sample(it * 2, 180.0, 180.0, heater = it % 7 != 0) }
        val st = Session("s", "addr", "Volcano", DeviceModel.VolcanoHybrid, start, start + 20_000_000, samples).stats()
        val expected = mutableMapOf<String, Int>()
        samples.dropLast(1).filter { it.heater }.forEach {
            expected.merge(weekdayAndHour(start + it.t * 1000L).let { (d, h) -> "$d-$h" }, 2, Int::plus)
        }
        assertEquals(expected, st.hourSeconds)
        assertEquals(6, st.dayHourSeconds.size)
        assertEquals(st.heatingSec, st.dayHourSeconds.values.sum())
    }

    @Test
    fun emptySessionHasNoFigures() {
        val st = Session("e", "addr", "Venty", DeviceModel.Venty, 0, 0).stats()
        assertEquals(SessionStats(durationSec = 0, heatingSec = 0, pumpSec = 0, pumpPhases = 0), st)
        assertNull(st.avgTemp)
    }
}
