package sunny.app.sb.vapo.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import sunny.app.sb.vapo.settings.COLOR_PRESETS
import sunny.app.sb.vapo.settings.ThemeSettings
import sunny.app.sb.vapo.ui.theme.Hsl
import sunny.app.sb.vapo.ui.theme.buildColorScheme
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.ui.theme.toColor
import sunny.app.sb.vapo.ui.theme.toHex
import sunny.app.sb.vapo.ui.theme.toHsl

/** Color math and readability of the generated color schemes. */
class ThemeTest {

    /** WCAG contrast ratio of two colors (1..21). */
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return max(la, lb).toDouble() / min(la, lb)
    }

    /** Every role [buildColorScheme] sets (ColorScheme has no value equality). */
    private fun roles(s: ColorScheme): List<Color> = listOf(
        s.primary, s.onPrimary, s.primaryContainer, s.onPrimaryContainer,
        s.secondary, s.onSecondary, s.secondaryContainer, s.onSecondaryContainer,
        s.tertiary, s.onTertiary, s.tertiaryContainer, s.onTertiaryContainer,
        s.background, s.onBackground, s.surface, s.onSurface, s.surfaceVariant, s.onSurfaceVariant,
        s.surfaceContainerLowest, s.surfaceContainerLow, s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest,
        s.outline, s.outlineVariant, s.inverseSurface, s.inverseOnSurface, s.inversePrimary,
    )

    @Test
    fun hexRoundTrip() {
        assertEquals("#E0632B", parseHexColor("#E0632B").toHex())
        assertEquals("#123456", parseHexColor("123456").toHex())
        assertEquals(parseHexColor("#E0632B"), parseHexColor("kaputt", fallback = parseHexColor("#E0632B")))
    }

    @Test
    fun hslRoundTrip() {
        listOf("#E0632B", "#1E88E5", "#2E7D32", "#7E57C2", "#808080", "#000000", "#FFFFFF").forEach { hex ->
            val c = parseHexColor(hex)
            val back = c.toHsl().toColor()
            assertTrue(abs(c.red - back.red) < 0.01f && abs(c.green - back.green) < 0.01f && abs(c.blue - back.blue) < 0.01f, hex)
        }
        assertEquals(0f, Hsl(0f, 0f, 0f).toColor().red)
    }

    /** Every palette and arbitrary hues must stay readable in light and dark. */
    @Test
    fun generatedSchemesAreReadable() {
        val variants = COLOR_PRESETS.map { ThemeSettings(primary = it.primary, secondary = it.secondary, tertiary = it.tertiary) } +
            (0 until 360 step 30).map { h -> ThemeSettings(primary = Hsl(h.toFloat(), 1f, 0.5f).toColor().toHex()) } +
            listOf(ThemeSettings(primary = "#FFFF00"), ThemeSettings(primary = "#000000"), ThemeSettings(primary = "#FFFFFF"))

        for (t in variants) for (dark in listOf(false, true)) for (pure in listOf(false, true)) for (hc in listOf(false, true)) {
            val s = buildColorScheme(t.copy(pureBlack = pure, highContrast = hc), dark)
            val label = "${t.primary} dark=$dark pure=$pure hc=$hc"
            assertTrue(contrast(s.primary, s.onPrimary) >= 3.0, "primary $label")
            assertTrue(contrast(s.secondary, s.onSecondary) >= 3.0, "secondary $label")
            assertTrue(contrast(s.primaryContainer, s.onPrimaryContainer) >= 4.5, "container $label")
            assertTrue(contrast(s.surface, s.onSurface) >= 7.0, "surface $label")
            assertTrue(contrast(s.surface, s.primary) >= 3.0, "primary on surface $label")
        }
    }

    @Test
    fun pureBlackOnlyInDark() {
        assertEquals(Color.Black, buildColorScheme(ThemeSettings(pureBlack = true), dark = true).background)
        assertTrue(buildColorScheme(ThemeSettings(pureBlack = true), dark = false).background.luminance() > 0.9f)
    }

    /** High contrast spreads the tones away from the middle, pure black darkens every dark surface. */
    @Test
    fun highContrastAndPureBlackMoveTheTones() {
        val t = ThemeSettings()
        val light = buildColorScheme(t, dark = false)
        val lightHc = buildColorScheme(t.copy(highContrast = true), dark = false)
        assertTrue(lightHc.primary.luminance() < light.primary.luminance())
        assertTrue(lightHc.onSurface.luminance() < light.onSurface.luminance())
        assertTrue(lightHc.outline.luminance() < light.outline.luminance())
        assertEquals(light.primaryContainer, lightHc.primaryContainer)
        assertEquals(Color.White, light.surfaceContainerLowest)
        // Pure black means nothing in light mode
        assertEquals(roles(light), roles(buildColorScheme(t.copy(pureBlack = true), dark = false)))

        val dark = buildColorScheme(t, dark = true)
        val darkHc = buildColorScheme(t.copy(highContrast = true), dark = true)
        assertTrue(darkHc.primary.luminance() > dark.primary.luminance())
        assertTrue(darkHc.onSurface.luminance() > dark.onSurface.luminance())
        assertTrue(darkHc.outline.luminance() > dark.outline.luminance())
        assertEquals(dark.primaryContainer, darkHc.primaryContainer)

        val black = buildColorScheme(t.copy(pureBlack = true), dark = true)
        assertEquals(Color.Black, black.surface)
        assertEquals(Color.Black, black.surfaceContainerLowest)
        listOf<(ColorScheme) -> Color>(
            { it.surfaceContainerLow }, { it.surfaceContainer }, { it.surfaceContainerHigh }, { it.surfaceContainerHighest },
        ).forEach { role -> assertTrue(role(black).luminance() < role(dark).luminance()) }
        assertEquals(dark.primary, black.primary)
    }
}
