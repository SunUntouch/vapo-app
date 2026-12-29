package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

/** "Target reached" is reported once, for the last target, after a quiet cooldown. */
class ReadyDebouncerTest {

    @Test
    fun stepwiseRaisingReportsOnlyTheLastTarget() = runTest {
        val reports = mutableListOf<Double>()
        val d = ReadyDebouncer(backgroundScope, { 10_000L }) { reports += it }

        // 180 reached, raised to 185 within the cooldown, reached, raised to 190, reached
        d.update(heaterOn = true, reached = true, target = 180.0)
        advanceTimeBy(4_000)
        d.update(heaterOn = true, reached = false, target = 185.0)
        advanceTimeBy(3_000)
        d.update(heaterOn = true, reached = true, target = 185.0)
        advanceTimeBy(5_000)
        d.update(heaterOn = true, reached = false, target = 190.0)
        d.update(heaterOn = true, reached = true, target = 190.0)
        advanceTimeBy(9_000)
        assertEquals(emptyList(), reports)
        // The same state again (polling) does not restart the cooldown
        d.update(heaterOn = true, reached = true, target = 190.0)
        advanceTimeBy(2_000)
        assertEquals(listOf(190.0), reports)

        // Reported once per target; heater off resets
        d.update(heaterOn = true, reached = true, target = 190.0)
        advanceTimeBy(20_000)
        assertEquals(listOf(190.0), reports)
        d.update(heaterOn = false, reached = false, target = 190.0)
        d.update(heaterOn = true, reached = true, target = 190.0)
        advanceTimeBy(11_000)
        assertEquals(listOf(190.0, 190.0), reports)
    }

    @Test
    fun lostConnectionDropsThePendingReportOnly() = runTest {
        val reports = mutableListOf<Double>()
        val d = ReadyDebouncer(backgroundScope, { 10_000L }) { reports += it }

        // Reached, then the connection drops within the cooldown: no report from the old state
        d.update(heaterOn = true, reached = true, target = 185.0)
        advanceTimeBy(5_000)
        d.pause()
        advanceTimeBy(20_000)
        assertEquals(emptyList(), reports)

        // Back and still reached: reported after a full cooldown
        d.update(heaterOn = true, reached = true, target = 185.0)
        advanceTimeBy(11_000)
        assertEquals(listOf(185.0), reports)

        // A drop after the report does not repeat it after the reconnect
        d.pause()
        d.update(heaterOn = true, reached = true, target = 185.0)
        advanceTimeBy(20_000)
        assertEquals(listOf(185.0), reports)
    }

    @Test
    fun heaterOffCancelsAPendingReport() = runTest {
        val reports = mutableListOf<Double>()
        val d = ReadyDebouncer(backgroundScope, { 10_000L }) { reports += it }
        d.update(heaterOn = true, reached = true, target = 180.0)
        advanceTimeBy(5_000)
        d.update(heaterOn = false, reached = false, target = 180.0)
        advanceTimeBy(20_000)
        assertEquals(emptyList(), reports)
    }
}
