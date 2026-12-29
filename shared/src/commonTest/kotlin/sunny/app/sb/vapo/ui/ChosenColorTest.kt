package sunny.app.sb.vapo.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.COLOR_PRESETS
import sunny.app.sb.vapo.settings.WidgetFunctionColors
import sunny.app.sb.vapo.ui.theme.SYMBOL_CONTRAST
import sunny.app.sb.vapo.ui.theme.contrastRatio
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.ui.theme.readableOn

/** Text and icons on colors the user chose are readable, for every color (inbox/vapo-app#148). */
class ChosenColorTest {
    private val random = Random(148)

    /** Every preset, a grid through all colors and random ones. */
    private val chosen: List<Color> = buildList {
        COLOR_PRESETS.forEach { p -> listOf(p.primary, p.secondary, p.tertiary).forEach { add(parseHexColor(it)) } }
        val steps = 0..255 step 51
        for (r in steps) for (g in steps) for (b in steps) add(Color(r, g, b))
        repeat(500) { add(Color(random.nextInt(256), random.nextInt(256), random.nextInt(256))) }
    }

    private fun assertContrast(content: Int, background: Int, least: Float, what: String) {
        val ratio = contrastRatio(Color(content), Color(background))
        assertTrue(ratio >= least, "$what: $ratio on ${background.toUInt().toString(16)}")
    }

    @Test
    fun textOnAnyColorHasEnoughContrast() = chosen.forEach { c ->
        assertContrast(readableOn(c).toArgb(), c.toArgb(), TEXT, "text")
    }

    /** What the finding named: yellow and amber got white text (1.2:1 and 1.8:1). */
    @Test
    fun lightColorsGetBlackAndDarkOnesWhite() {
        listOf("#FFFF00", "#FFB300", "#FFFFFF", "#9CCC65").forEach { assertEquals(Color.Black, readableOn(parseHexColor(it)), it) }
        listOf("#000000", "#3949AB", "#2E7D32", "#1E1916").forEach { assertEquals(Color.White, readableOn(parseHexColor(it)), it) }
    }

    /** The accent is the user's palette, the background of "own color" the user's choice. */
    @Test
    fun widgetsStayReadableOnEveryChosenColor() = chosen.forEach { c ->
        val other = chosen.random(random).toArgb()
        listOf(WidgetColors.likeApp(c.toArgb()), WidgetColors.forBackground(c.toArgb(), accent = other)).forEach { w ->
            assertContrast(w.text, w.background, TEXT, "text")
            listOf(false, true).forEach { highlighted ->
                val button = w.button(WidgetFunction.Heater, AppSettings(), highlighted)
                assertContrast(button.content, button.background, TEXT, "button, highlighted $highlighted")
            }
        }
    }

    @Test
    fun buttonsColoredByFunctionStayReadable() = chosen.forEach { c ->
        val hex = "#" + (c.toArgb() and 0xFFFFFF).toString(16).padStart(6, '0')
        val settings = AppSettings(widgetColorByFunction = true, widgetFunctionColors = WidgetFunctionColors(hex, hex, hex, hex, hex))
        WidgetFunction.entries.forEach { f ->
            listOf(false, true).forEach { highlighted ->
                val button = WidgetColors.Default.button(f, settings, highlighted)
                assertContrast(button.content, button.background, TEXT, "$f, highlighted $highlighted")
            }
        }
    }

    /** The device name behind the temperatures of the one-line widget: less important, but not less readable. */
    @Test
    fun dimmedTextIsDimmedOnlyAsFarAsItStaysReadable() {
        chosen.forEach { c ->
            val background = c.toArgb()
            val shown = Color(dimmedOn(WidgetColors.forBackground(background, accent = background).text, background)).compositeOver(c)
            assertContrast(shown.toArgb(), background, TEXT, "dimmed text")
        }
        fun opacity(background: Long) = Color(background).let { Color(dimmedOn(readableOn(it.toArgb()), it.toArgb())).alpha }
        assertEquals(0.65f, opacity(0xFF1E1916), 0.01f, "dark: as before")
        assertEquals(0.65f, opacity(0xFFFFFFFF), 0.01f, "light: as before")
        assertTrue(opacity(0xFF808080) > 0.8f, "mid grey: hardly dimmed")
    }

    /** The status dot and the star keep their hue, so they cannot turn black or white like text. */
    @Test
    fun symbolsStayVisibleOnEveryBackground() {
        val symbols = listOf(0xFF4CAF50, 0xFFFFB300, 0xFFE53935, 0xFF8A817C, 0xFFF5B400).map { it.toInt() }
        chosen.forEach { c -> symbols.forEach { assertContrast(visibleOn(it, c.toArgb()), c.toArgb(), SYMBOL_CONTRAST, "symbol") } }
        assertEquals(symbols.first(), visibleOn(symbols.first(), 0xFF1E1916.toInt()), "unchanged where it is visible anyway")
    }

    private companion object {
        /** WCAG AA for normal text. */
        const val TEXT = 4.5f
    }
}
