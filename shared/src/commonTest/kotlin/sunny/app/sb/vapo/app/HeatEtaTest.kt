package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The estimate of the seconds until the target is reached. */
class HeatEtaTest {

    /** One reading per second from [from] °C rising by [perSecond], [count] readings. */
    private fun rising(from: Double, perSecond: Double, count: Int, startMs: Long = 0L) =
        List(count) { TempSample(startMs + it * 1_000L, from + it * perSecond) }

    @Test
    fun risingTemperatureGivesTheRemainingTime() {
        // 150 → 165 °C in 30 s (0.5 °C/s), 25 °C left → 50 s
        assertEquals(50, estimateHeatSeconds(rising(150.0, 0.5, 31), 190.0))
    }

    @Test
    fun tooFewReadingsGiveNothing() {
        assertNull(estimateHeatSeconds(emptyList(), 190.0))
        assertNull(estimateHeatSeconds(rising(150.0, 0.5, 1), 190.0))
        // Under 10 s of span
        assertNull(estimateHeatSeconds(rising(150.0, 0.5, 9), 190.0))
    }

    @Test
    fun fallingOrFlatGivesNothing() {
        assertNull(estimateHeatSeconds(rising(200.0, -0.5, 20), 190.0))
        assertNull(estimateHeatSeconds(rising(150.0, 0.0, 20), 190.0))
        // Rising, but slower than 0.05 °C/s
        assertNull(estimateHeatSeconds(rising(150.0, 0.04, 20), 190.0))
    }

    @Test
    fun reachedTargetGivesNothing() {
        assertNull(estimateHeatSeconds(rising(180.0, 0.5, 21), 190.0))
    }

    @Test
    fun longEstimatesAreCapped() {
        // 0.06 °C/s and 100 °C to go: almost 28 minutes
        assertNull(estimateHeatSeconds(rising(40.0, 0.06, 20), 140.0))
    }

    @Test
    fun aboveOneMinuteInStepsOfFive() {
        // 0.3 °C/s, 150 + 20 · 0.3 = 156 °C, 34 °C left → 113.3 s → 115 s
        val eta = estimateHeatSeconds(rising(150.0, 0.3, 21), 190.0)
        assertEquals(115, eta)
    }

    @Test
    fun onlyTheLastThirtySecondsCount() {
        // Slow at first (0.1 °C/s for 60 s), then fast (1 °C/s for 30 s): the fast part decides
        val slow = rising(100.0, 0.1, 60)
        val fast = rising(106.0, 1.0, 31, startMs = 60_000L)
        // 136 °C after the fast part, 54 °C left at 1 °C/s → 54 s
        assertEquals(54, estimateHeatSeconds(slow + fast, 190.0))
    }

    @Test
    fun addingDropsOldReadings() {
        var samples = emptyList<TempSample>()
        for (i in 0..200)
            samples = addHeatSample(samples, TempSample(i * 1_000L, 100.0 + i))
        assertTrue(samples.first().atMs >= 200_000L - HEAT_ETA_WINDOW_MS * 2)
    }
}
