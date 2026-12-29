package sunny.app.sb.vapo.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import kotlin.test.Test
import kotlin.test.assertEquals
import sunny.app.sb.vapo.desktop.windows.minimumPixels

/** The parts of the window's own Windows and keyboard handling that need no window. */
class WindowInputTest {

    @Test
    fun theSmallestSizeGrowsWithTheScalingOfTheMonitor() {
        assertEquals(400, minimumPixels(400f, dpi = 96, screen = 1920))
        assertEquals(500, minimumPixels(400f, dpi = 120, screen = 1920))
        // The measured case of inbox/vapo-app#124: 400 pixels at 150 % were only 267 dp
        assertEquals(600, minimumPixels(400f, dpi = 144, screen = 1920))
        assertEquals(960, minimumPixels(640f, dpi = 144, screen = 1040))
        // Rounded up, never a pixel too small
        assertEquals(701, minimumPixels(400.1f, dpi = 168, screen = 1920))
    }

    @Test
    fun theSmallestSizeStillFitsOnASmallScreen() {
        assertEquals(1040, minimumPixels(640f, dpi = 192, screen = 1040))
    }

    @Test
    fun aHeldEscapeKeyGoesBackOnlyOnce() {
        val filter = EscapeRepeatFilter()
        fun escape(type: KeyEventType) = filter.isRepeat(Key.Escape, type)
        assertEquals(false, escape(KeyEventType.KeyDown))
        assertEquals(true, escape(KeyEventType.KeyDown))
        assertEquals(true, escape(KeyEventType.KeyDown))
        assertEquals(false, escape(KeyEventType.KeyUp))
        assertEquals(false, escape(KeyEventType.KeyDown), "pressed again")
        assertEquals(false, filter.isRepeat(Key.A, KeyEventType.KeyDown))
        assertEquals(false, filter.isRepeat(Key.A, KeyEventType.KeyDown), "other keys repeat")
    }
}
