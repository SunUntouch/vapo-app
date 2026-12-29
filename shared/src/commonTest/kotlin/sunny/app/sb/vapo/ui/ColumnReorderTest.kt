package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/** Where a dragged row of the step list belongs. */
class ColumnReorderTest {

    /** Four rows of 100 px with 2 px between them. */
    private val rows = listOf(100, 100, 100, 100)

    @Test
    fun staysUntilItPassesTheMiddleOfANeighbour() {
        assertEquals(1, reorderTarget(1, 0f, rows, 2f))
        assertEquals(1, reorderTarget(1, 52f, rows, 2f))
        assertEquals(2, reorderTarget(1, 53f, rows, 2f))
        assertEquals(1, reorderTarget(1, -52f, rows, 2f))
        assertEquals(0, reorderTarget(1, -53f, rows, 2f))
    }

    @Test
    fun canPassSeveralNeighbours() {
        assertEquals(3, reorderTarget(0, 300f, rows, 2f))
        assertEquals(0, reorderTarget(3, -300f, rows, 2f))
    }

    @Test
    fun stopsAtTheEnds() {
        assertEquals(3, reorderTarget(1, 10_000f, rows, 2f))
        assertEquals(0, reorderTarget(1, -10_000f, rows, 2f))
        assertEquals(0, reorderTarget(0, -500f, rows, 2f))
        assertEquals(7, reorderTarget(7, 500f, rows, 2f))
    }

    @Test
    fun heightOfTheNeighbourDecides() {
        // A tall neighbour (an open step) needs a longer drag
        val mixed = listOf(100, 300, 100)
        assertEquals(0, reorderTarget(0, 140f, mixed, 2f))
        assertEquals(1, reorderTarget(0, 160f, mixed, 2f))
    }

    @Test
    fun shiftIsTheRoomOfThePassedRows() {
        assertEquals(102f, reorderShift(1, 2, rows, 2f))
        assertEquals(204f, reorderShift(0, 2, rows, 2f))
        assertEquals(-102f, reorderShift(2, 1, rows, 2f))
        assertEquals(0f, reorderShift(2, 2, rows, 2f))
    }

    @Test
    fun noSwapBackRightAfterASwap() {
        // Just past the threshold the row moves, and with the corrected offset it stays there
        val offset = 53f
        val target = reorderTarget(0, offset, rows, 2f)
        assertEquals(1, target)
        assertEquals(1, reorderTarget(1, offset - reorderShift(0, target, rows, 2f), rows, 2f))
    }

    @Test
    fun otherIndicesFollowAMove() {
        // Moving 0 to 2: the rows between move up
        assertEquals(2, indexAfterMove(0, 0, 2))
        assertEquals(0, indexAfterMove(1, 0, 2))
        assertEquals(1, indexAfterMove(2, 0, 2))
        assertEquals(3, indexAfterMove(3, 0, 2))
        // Moving 3 to 1: the rows between move down
        assertEquals(1, indexAfterMove(3, 3, 1))
        assertEquals(2, indexAfterMove(1, 3, 1))
        assertEquals(3, indexAfterMove(2, 3, 1))
        assertEquals(0, indexAfterMove(0, 3, 1))
    }
}
