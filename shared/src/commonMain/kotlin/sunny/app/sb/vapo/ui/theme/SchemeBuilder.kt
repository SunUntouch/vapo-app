package sunny.app.sb.vapo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import sunny.app.sb.vapo.settings.ThemeSettings

/** Highest saturation of the selection color (`secondaryContainer`) in light and dark mode. */
const val SELECTION_SATURATION_LIGHT = 0.32f
const val SELECTION_SATURATION_DARK = 0.28f

/**
 * Builds a complete Material 3 color scheme from the three seed colors of the [ThemeSettings].
 *
 * Approach based on the Material tone system: values like 0.40 are "tones" (perceived
 * lightness, see [tone]), so every color has the same contrast at the same tone.
 * - Every seed color yields four roles: color, "on" color, container, "on" container,
 *   each with fixed tones for light and dark. That keeps text readable on every chosen
 *   color, no matter how light or dark the seed color itself is.
 * - The neutral surfaces (background, cards, outlines) take the hue of the primary color
 *   with very low saturation. That makes the scheme look consistently tinted.
 * - `secondaryContainer` means "selected" and nothing else, so it stays low in saturation.
 *   Device states have their own colors, see [buildStatusColors].
 * - High contrast spreads the tones, pure black sets the surfaces to #000.
 */
fun buildColorScheme(t: ThemeSettings, dark: Boolean): ColorScheme {
    val seeds = Seeds(parseHexColor(t.primary), parseHexColor(t.secondary), parseHexColor(t.tertiary))
    return if (dark) darkScheme(seeds, t.highContrast, t.pureBlack) else lightScheme(seeds, t.highContrast)
}

/** The three seed colors, and the neutral tones that take the hue of the primary one. */
private class Seeds(val p: Color, val s: Color, val te: Color) {
    // Neutral base: hue of the primary color, barely saturated
    private val neutral = p.tone(0.5f, maxSaturation = 0.06f)
    private val neutralVariant = p.tone(0.5f, maxSaturation = 0.14f)

    fun n(l: Float) = neutral.tone(l, 0.06f)

    fun nv(l: Float) = neutralVariant.tone(l, 0.14f)
}

private fun lightScheme(seeds: Seeds, hc: Boolean): ColorScheme = with(seeds) {
    val main = if (hc) 0.30f else 0.40f
    val onCont = if (hc) 0.06f else 0.12f
    lightColorScheme(
        primary = p.tone(main), onPrimary = Color.White,
        primaryContainer = p.tone(0.90f), onPrimaryContainer = p.tone(onCont),
        secondary = s.tone(main), onSecondary = Color.White,
        secondaryContainer = s.tone(0.86f, SELECTION_SATURATION_LIGHT), onSecondaryContainer = s.tone(if (hc) 0.06f else 0.13f),
        tertiary = te.tone(main), onTertiary = Color.White,
        tertiaryContainer = te.tone(0.90f), onTertiaryContainer = te.tone(onCont),
        background = n(0.98f), onBackground = n(if (hc) 0.04f else 0.10f),
        surface = n(0.98f), onSurface = n(if (hc) 0.04f else 0.10f),
        surfaceVariant = nv(0.90f), onSurfaceVariant = nv(if (hc) 0.18f else 0.30f),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = n(0.96f),
        surfaceContainer = n(0.94f),
        surfaceContainerHigh = n(0.92f),
        surfaceContainerHighest = n(0.90f),
        outline = nv(if (hc) 0.35f else 0.50f),
        outlineVariant = nv(0.80f),
        inverseSurface = n(0.20f), inverseOnSurface = n(0.95f),
        inversePrimary = p.tone(0.80f),
    )
}

private fun darkScheme(seeds: Seeds, hc: Boolean, pureBlack: Boolean): ColorScheme = with(seeds) {
    val main = if (hc) 0.85f else 0.78f
    val bg = if (pureBlack) Color.Black else n(0.07f)
    val (low, mid, high, highest) = darkContainerTones(pureBlack)
    darkColorScheme(
        primary = p.tone(main), onPrimary = p.tone(0.15f),
        primaryContainer = p.tone(0.28f), onPrimaryContainer = p.tone(if (hc) 0.96f else 0.90f),
        secondary = s.tone(main), onSecondary = s.tone(0.15f),
        secondaryContainer = s.tone(0.32f, SELECTION_SATURATION_DARK), onSecondaryContainer = s.tone(if (hc) 0.96f else 0.90f),
        tertiary = te.tone(main), onTertiary = te.tone(0.15f),
        tertiaryContainer = te.tone(0.28f), onTertiaryContainer = te.tone(if (hc) 0.96f else 0.90f),
        background = bg, onBackground = n(if (hc) 0.97f else 0.90f),
        surface = bg, onSurface = n(if (hc) 0.97f else 0.90f),
        surfaceVariant = nv(0.30f), onSurfaceVariant = nv(if (hc) 0.90f else 0.80f),
        surfaceContainerLowest = if (pureBlack) Color.Black else n(0.04f),
        surfaceContainerLow = n(low),
        surfaceContainer = n(mid),
        surfaceContainerHigh = n(high),
        surfaceContainerHighest = n(highest),
        outline = nv(if (hc) 0.75f else 0.60f),
        outlineVariant = nv(0.30f),
        inverseSurface = n(0.90f), inverseOnSurface = n(0.20f),
        inversePrimary = p.tone(0.40f),
    )
}

/** Tones of the dark surface containers, low to highest; pure black lowers them all. */
private fun darkContainerTones(pureBlack: Boolean): List<Float> =
    if (pureBlack) listOf(0.06f, 0.09f, 0.13f, 0.17f) else listOf(0.10f, 0.12f, 0.17f, 0.22f)
