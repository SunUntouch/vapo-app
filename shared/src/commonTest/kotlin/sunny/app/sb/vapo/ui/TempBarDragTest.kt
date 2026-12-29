package sunny.app.sb.vapo.ui

import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.theme.Spacing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Setting the target by touching the bar (#121) and the start button's room below it. */
class TempBarDragTest {
    @Test
    fun edgesGiveMinAndMax() {
        assertEquals(40, barTargetAt(0f, 1000f, 40, 230))
        assertEquals(230, barTargetAt(1000f, 1000f, 40, 230))
    }

    @Test
    fun middleGivesTheMiddleInWholeDegrees() {
        // 40 + 0.5 * 190 = 135
        assertEquals(135, barTargetAt(500f, 1000f, 40, 230))
        // 40 + 0.3337 * 190 = 103.4 -> 103
        assertEquals(103, barTargetAt(333.7f, 1000f, 40, 230))
    }

    @Test
    fun outsideTheBarIsClamped() {
        assertEquals(40, barTargetAt(-80f, 1000f, 40, 230))
        assertEquals(230, barTargetAt(1300f, 1000f, 40, 230))
    }

    @Test
    fun fahrenheitRange() {
        // 104..446 °F: a quarter = 104 + 85.5 = 189.5 -> 190
        assertEquals(190, barTargetAt(250f, 1000f, 104, 446))
        assertEquals(446, barTargetAt(1000f, 1000f, 104, 446))
    }

    @Test
    fun lockedOrUnmeasuredSetsNothing() {
        assertNull(barTargetAt(500f, 1000f, 40, 230, locked = true))
        assertNull(barTargetAt(10f, 0f, 40, 230))
    }

    @Test
    fun narrowRowPutsTheStartButtonOnItsOwnLine() {
        // 350 dp content: 350 - 2 * (56 + 12) - 2 * 8 = 198 dp between the switches: too narrow
        val row = 350.dp
        assertEquals(198.dp, barMiddleWidth(row, Spacing.s))
        assertTrue(barStartOnOwnLine(row, Spacing.s))
        // On its own line it gets the whole row, at least 200 dp
        val startWidth = if (barStartOnOwnLine(row, Spacing.s)) row else barMiddleWidth(row, Spacing.s)
        assertTrue(startWidth >= BAR_START_MIN_WIDTH)
    }

    @Test
    fun wideRowKeepsTheStartButtonBetweenTheSwitches() {
        // 360 dp: 208 dp in the middle, enough for name and arrow
        assertFalse(barStartOnOwnLine(360.dp, Spacing.s))
        assertTrue(barMiddleWidth(360.dp, Spacing.s) >= BAR_START_MIN_WIDTH)
    }
}
