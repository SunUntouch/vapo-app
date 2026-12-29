package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/** Color wheel math: ARGB ↔ HSV round trips and the hex text. */
class HsvTest {
    @Test
    fun roundTrips() {
        listOf(0xFFC2410C.toInt(), 0xFF2563EB.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF15803D.toInt()).forEach { argb ->
            assertEquals(argbToHex(argb), argbToHex(Hsv.fromArgb(argb).toArgb()))
        }
        assertEquals("#C2410C", argbToHex(0xFFC2410C.toInt()))
        // Right of the center = hue 0 (red), at the edge = full saturation
        val red = Hsv(200f, 0f, 1f).atWheelPoint(10f, 0f, 10f)
        assertEquals(0f, red.hue)
        assertEquals(1f, red.saturation)
    }
}
