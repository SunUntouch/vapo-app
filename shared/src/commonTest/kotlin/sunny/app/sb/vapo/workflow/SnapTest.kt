package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals

/** How dragged times snap in the sequencer. */
class SnapTest {

    @Test
    fun takesTheNearestGridValue() {
        assertEquals(10, snapSeconds(10, 5, 1..600))
        assertEquals(10, snapSeconds(12, 5, 1..600))
        assertEquals(15, snapSeconds(13, 5, 1..600))
    }

    @Test
    fun staysWithinTheRange() {
        // 0 is not allowed for a length, so the first grid value is the shortest
        assertEquals(5, snapSeconds(2, 5, 1..600))
        assertEquals(5, snapSeconds(-30, 5, 1..600))
        assertEquals(600, snapSeconds(900, 5, 1..600))
        assertEquals(3_600, snapSeconds(4_000, 5, 1..3_600))
    }

    @Test
    fun snapsToTheEndsOfABlock() {
        val edges = listOf(0, 22)
        assertEquals(0, snapSeconds(1, 5, 0..22, edges))
        assertEquals(22, snapSeconds(22, 5, 0..22, edges))
        assertEquals(22, snapSeconds(40, 5, 0..22, edges))
        assertEquals(20, snapSeconds(19, 5, 0..22, edges))
    }

    @Test
    fun aTieGoesToTheSmallerValue() {
        // 21 is as close to 20 as to the end at 22
        assertEquals(20, snapSeconds(21, 5, 0..22, listOf(0, 22)))
    }

    @Test
    fun withoutAFittingValueOnlyLimits() {
        // A range between two grid values and without edges
        assertEquals(3, snapSeconds(3, 5, 1..4))
        assertEquals(7, snapSeconds(7, 0, 1..600))
    }
}
