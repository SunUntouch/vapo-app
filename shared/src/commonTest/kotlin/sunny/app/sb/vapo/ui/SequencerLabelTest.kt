package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Labels of the blocks on the editor lanes. */
class SequencerLabelTest {

    @Test
    fun temperatureIsShortenedStepByStep() {
        assertEquals(
            listOf(BlockLabel("180 °C", true), BlockLabel("180°", true), BlockLabel("180°", false)),
            temperatureLabels("180 °C", "°C"),
        )
    }

    @Test
    fun otherLabelsStayAsTheyAre() {
        assertNull(temperatureLabels("25 s", "°C"))
        assertNull(temperatureLabels("", "°F"))
    }
}
