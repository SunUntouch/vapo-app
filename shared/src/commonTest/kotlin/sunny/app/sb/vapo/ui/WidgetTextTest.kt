package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sunny.app.sb.vapo.i18n.APP_NAME
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.settings.WidgetSpacing

/** No widget cuts off what it has to say, down to its smallest size and up to 200 % font (inbox/vapo-app#148). */
class WidgetTextTest {
    private val scales = listOf(1f, 1.3f, 2f)
    private val widths = (110..400 step 10).map { it.toFloat() }
    private val languages = listOf(En, De)

    private fun FittedText.assertFits(room: Float, case: String) {
        val width = estimateTextWidth(text, dp, 1f)
        assertTrue(width <= room + 0.01f, "$case: \"$text\" needs $width of $room dp")
        assertTrue(dp >= ControlWidgetParts.MIN_TEXT - 0.01f, "$case: only $dp dp high")
    }

    private fun everyWidget(check: (width: Float, scale: Float, padding: Int, case: String) -> Unit) =
        WidgetSpacing.entries.forEach { spacing ->
            widths.forEach { w -> scales.forEach { scale -> check(w, scale, spacing.metrics().padding, "$spacing, $w dp, font $scale") } }
        }

    @Test
    fun theSmallWidgetShowsWholeTemperatures() = everyWidget { width, scale, padding, case ->
        listOf(182.0 to 185.0, 25.0 to 230.0, null to null).forEach { (current, target) ->
            smallTemperature(temperatureTexts(De, current, target, TempUnit.Celsius), width, padding, scale).assertFits(smallTextRoom(width, padding), case)
        }
    }

    @Test
    fun anUnboundWidgetSaysChooseDevice() = everyWidget { width, scale, padding, case ->
        languages.forEach { s ->
            val beside = smallTextRoom(width, padding)
            val alone = width - 2 * padding
            val text = unboundText(listOf(s.widgetNoDevice, s.widgetChooseButton), s.widgetChooseButton, beside, alone, 15f, scale)
            text.text.assertFits(if (text.button) beside else alone, case)
        }
    }

    /** The finding: "No device chosen" beside the button at the smallest width showed two letters. */
    @Test
    fun theSmallestUnboundWidgetDropsTheButtonAndNotTheWords() {
        val padding = WidgetSpacing.Normal.metrics().padding
        fun at(width: Float, scale: Float) =
            unboundText(listOf(En.widgetNoDevice, En.widgetChooseButton), En.widgetChooseButton, smallTextRoom(width, padding), width - 2 * padding, 15f, scale)
        assertEquals(false, at(110f, 1f).button)
        assertEquals(En.widgetChooseButton, at(110f, 1f).text.text)
        assertEquals(true, at(300f, 1f).button)
        assertEquals(FittedText(En.widgetNoDevice, 15f), at(300f, 1f).text)
    }

    @Test
    fun theOneLineWidgetShowsWholeTemperatures() = widths.forEach { width ->
        scales.forEach { scale ->
            val temps = temperatureTexts(De, 182.0, 185.0, TempUnit.Celsius)
            val row = rowTemperature(temps, width, scale, De.widgetHeat)
            val forms = if (row.text == temps.current) listOf(temps.current, temps.bare) else listOf(row.text)
            val label = De.widgetHeat.takeIf { row.buttonLabel }
            val text = rowText(forms, width, scale, label)
            text.assertFits(rowTextRoom(width, scale, label), "$width dp, font $scale")
            // One line has the height of the button: larger text was cut at top and bottom
            assertTrue(text.dp <= ControlWidgetParts.ROW_MAX_TEXT && rowLabelDp(scale) <= ControlWidgetParts.ROW_MAX_TEXT)
            languages.forEach { s ->
                val unbound = unboundRow(APP_NAME, s.widgetChooseButton, width, scale)
                if (!unbound.button)
                    unbound.text.assertFits(width - 2 * ControlWidgetParts.ROW_PADDING_HORIZONTAL, "unbound, $width dp, font $scale")
            }
        }
    }

    @Test
    fun aLargeFontTakesAShorterTextBeforeASmallerOne() {
        val texts = temperatureTexts(En, 182.0, 185.0, TempUnit.Celsius)
        val room = estimateTextWidth(texts.short, 20f, 1f)
        assertEquals(FittedText(texts.short, 20f), fitText(texts.forms, room, 20f, 1f))
        // Twice the size fills the same room with half the letters, not with the long form in the old size
        assertEquals(FittedText(texts.current, 40f), fitText(texts.forms, room, 20f, 2f))
    }

    /** The state is in the color of the dot too: rather no words than "Nicht v…". */
    @Test
    fun aStateThatDoesNotFitIsLeftOut() {
        val forms = listOf(De.notConnected, De.widgetOffline)
        assertNull(fitText(forms, 32f, 15f, 1f))
        assertEquals(De.widgetOffline, fitText(forms, 70f, 15f, 1f)?.text)
    }
}
