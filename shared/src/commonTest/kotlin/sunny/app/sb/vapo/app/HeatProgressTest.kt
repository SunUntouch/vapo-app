package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The heating bar of the notification (#40): from the start temperature to the target. */
class HeatProgressTest {

    @Test
    fun runsFromTheStartTemperatureToTheTarget() {
        val t = HeatProgressTracker()
        assertEquals(HeatProgress(0, false), t.update(true, 25.0, 185.0, false))
        assertEquals(HeatProgress(50, false), t.update(true, 105.0, 185.0, false))
        // Never 100 % before the device says "ready"
        assertEquals(HeatProgress(99, false), t.update(true, 185.0, 185.0, false))
        assertEquals(HeatProgress(100, true), t.update(true, 185.0, 185.0, true))
    }

    @Test
    fun aNewTargetStartsANewWayUp() {
        val t = HeatProgressTracker()
        t.update(true, 185.0, 185.0, true)
        assertEquals(HeatProgress(0, false), t.update(true, 185.0, 195.0, false))
        assertEquals(HeatProgress(50, false), t.update(true, 190.0, 195.0, false))
    }

    @Test
    fun noBarWhileOffOrCoolingDown() {
        val t = HeatProgressTracker()
        assertNull(t.update(false, 25.0, 185.0, false))
        t.update(true, 200.0, 200.0, true)
        // Lower target: the device cools down, that is no heating progress
        assertNull(t.update(true, 200.0, 180.0, false))
    }

    @Test
    fun withoutACurrentTemperatureTheBarMoves() {
        // The Venty only reports its target
        val t = HeatProgressTracker()
        assertEquals(HeatProgress(0, false, indeterminate = true), t.update(true, null, 180.0, false))
        assertEquals(HeatProgress(100, true), t.update(true, null, 180.0, true))
    }

    @Test
    fun switchingOffForgetsTheStart() {
        val t = HeatProgressTracker()
        t.update(true, 25.0, 185.0, false)
        t.update(false, 120.0, 185.0, false)
        // Back on at 120 °C: the new way starts there
        assertEquals(HeatProgress(0, false), t.update(true, 120.0, 185.0, false))
    }
}
