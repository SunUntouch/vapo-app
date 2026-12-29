package sunny.app.sb.vapo.ui

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The dial-or-bar choice in a landscape pane (#17 phone test: the dial fits a phone in landscape). */
class TempBarLayoutTest {
    @Test
    fun phoneLandscapePaneGetsTheDial() {
        // ~300 dp visible pane on a phone in landscape: 300 - 56 = 244 dp dial
        assertEquals(244.dp, paneDialSize(300.dp, 1f))
    }

    @Test
    fun tallPaneGrowsTheDial() {
        // Tablet or desktop window: the dial grows with the height (#117), 500 - 56 = 444 dp
        assertEquals(444.dp, paneDialSize(500.dp, 1f))
    }

    @Test
    fun veryTallPaneIsCappedAt480() {
        // Maximized desktop window, ~1000 dp pane
        assertEquals(480.dp, paneDialSize(1000.dp, 1f))
    }

    @Test
    fun narrowWindowKeepsTheBarHoweverTall() {
        // Desktop window of 400 px at 150 % = 267 dp: the switches would cover the start button (#121)
        assertTrue(windowTakesBar(267.dp, 480.dp))
        assertTrue(windowTakesBar(267.dp, 1260.dp))
        // Phones keep the dial, a low window takes the bar at any width
        assertFalse(windowTakesBar(360.dp, 640.dp))
        assertFalse(windowTakesBar(411.dp, 890.dp))
        assertTrue(windowTakesBar(411.dp, 400.dp))
    }

    @Test
    fun tooLittleRoomTakesTheBar() {
        // 220 - 56 = 164 dp < 180 dp
        assertNull(paneDialSize(220.dp, 1f))
        // A larger font makes the sentence taller: 260 - 56 * 1.45 = 178.8 dp < 180 dp
        assertNull(paneDialSize(260.dp, 1.45f))
    }
}
