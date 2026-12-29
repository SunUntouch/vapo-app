package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/** How a long choice (quick temperatures) wraps into rows. */
class ButtonGroupsTest {

    @Test
    fun fitsInOneRow() {
        assertEquals(listOf(5), choiceRows(5, 6))
        assertEquals(listOf(6), choiceRows(6, 6))
    }

    @Test
    fun splitsEvenly() {
        // 7 become 4 + 3, not 6 + 1
        assertEquals(listOf(4, 3), choiceRows(7, 6))
        assertEquals(listOf(5, 5), choiceRows(10, 6))
        // Large font: 3 per row
        assertEquals(listOf(3, 2), choiceRows(5, 3))
        assertEquals(listOf(3, 3, 2), choiceRows(8, 3))
    }

    @Test
    fun nothingToSplit() {
        assertEquals(emptyList(), choiceRows(0, 6))
        assertEquals(listOf(1, 1), choiceRows(2, 0))
    }
}
