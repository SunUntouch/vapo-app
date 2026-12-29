package sunny.app.sb.vapo.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.MIN_AGE_ALPHA_LIGHT
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session

/** The lines of the comparison chart: prepared once, drawn only where visible and only as fine as the chart. */
class PreparedCurveTest {
    /** Points at 0, 10, 20 … 90 s with 100, 101 … 109 °C. */
    private val line = CurveLine(IntArray(10) { it * 10 }, FloatArray(10) { 100f + it })

    private fun drawn(line: CurveLine, range: IntRange, maxPoints: Int) = buildList { line.forEachPoint(range, maxPoints) { add(it) } }

    @Test
    fun theWindowReachesOnePointBeyondEachEdge() {
        assertEquals(2..6, line.window(25f, 55f))
        assertEquals(2..6, line.window(20f, 55f))
        assertEquals(0..9, line.window(-100f, 500f))
        assertTrue(line.window(91f, 200f).isEmpty())
        assertTrue(line.window(-50f, -1f).isEmpty())
        assertTrue(CurveLine(IntArray(0), FloatArray(0)).window(0f, 10f).isEmpty())
    }

    @Test
    fun aTargetCountsUntilTheNextChange() {
        assertEquals(102f, line.valueAt(29.9f))
        assertEquals(103f, line.valueAt(30f))
        assertEquals(109f, line.valueAt(500f))
        assertNull(line.valueAt(-1f))
    }

    @Test
    fun aLongLineIsThinnedButKeepsItsPeaks() {
        val values = FloatArray(10_000) { 180f + sin(it / 300f) * 5f }
        values[4_321] = 230f
        values[7_777] = 20f
        val long = CurveLine(IntArray(values.size) { it * 2 }, values)
        val points = drawn(long, 0..9_999, 600)
        assertTrue(points.size in 300..700, "${points.size} points")
        assertEquals(points.sorted().distinct(), points, "in order, none twice")
        assertEquals(0 to 9_999, points.first() to points.last())
        assertTrue(4_321 in points && 7_777 in points)
        // Moving the window by one sample keeps the inner points: the line must not flicker while dragging
        val moved = drawn(long, 1..9_999, 600)
        assertEquals(points.drop(3), moved.dropWhile { it <= points[2] })
        assertEquals((3..9).toList(), drawn(line, 3..9, 600))
    }

    @Test
    fun theVisibleSpanFollowsTheWindowTheOffsetAndTheChosenLines() {
        val session = Session(
            "a", "addr", "Volcano", DeviceModel.VolcanoHybrid, 0, 200_000,
            List(101) { Sample(it * 2, 100.0 + it, if (it < 50) 180.0 else 210.0, pump = it in 10..19 || it >= 95) },
        )
        val curve = PreparedCurve(session)
        assertEquals(listOf(20..40, 190..200), curve.pump)
        assertEquals(listOf(0 to 180f, 100 to 210f), curve.target.times.zip(curve.target.values.toList()))
        val both = visibleSpan(listOf(curve to 0), 0f, 60f, current = true, target = true)!!
        assertEquals(180f, both.endInclusive, "the second target lies outside")
        assertEquals(210f, visibleSpan(listOf(curve to 60), 0f, 60f, current = false, target = true)!!.endInclusive, "shifted into view")
        assertEquals(210f..210f, visibleSpan(listOf(curve to 0), 120f, 160f, current = false, target = true), "still in force")
        assertNull(visibleSpan(listOf(curve to 0), 300f, 400f, current = true, target = true))
        assertNull(visibleSpan(listOf(curve to 0), 0f, 60f, current = false, target = false))
    }

    /** Pastel lines on white were hardly visible (inbox/vapo-app#147). */
    @Test
    fun linesStandOutOnALightBackground() {
        val card = Color(0xFFF4F4F4)
        fun contrast(line: Color): Float = (card.luminance() + 0.05f) / (line.compositeOver(card).luminance() + 0.05f)
        for (hue in 0 until 360 step 5) {
            val color = Color.hsv(hue.toFloat(), 0.55f, 0.95f)
            val line = lineColor(color, light = true)
            assertTrue(contrast(line) >= 4f, "hue $hue: ${contrast(line)}")
            assertTrue(contrast(line.copy(alpha = MIN_AGE_ALPHA_LIGHT)) >= 1.9f, "oldest, hue $hue: ${contrast(line.copy(alpha = MIN_AGE_ALPHA_LIGHT))}")
            assertEquals(color, lineColor(color, light = false))
        }
        assertEquals(Color.Black, lineColor(Color.Black, light = true))
    }
}
