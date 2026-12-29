package sunny.app.sb.vapo.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Color math in HSL space (hue, saturation, lightness), so lighter and darker tones can be
 * derived deliberately from any seed color.
 */
data class Hsl(
    /** Hue 0..360 */
    val h: Float,
    /** Saturation 0..1 */
    val s: Float,
    /** Lightness 0..1 */
    val l: Float,
)

fun Color.toHsl(): Hsl {
    val r = red
    val g = green
    val b = blue
    val mx = max(r, max(g, b))
    val mn = min(r, min(g, b))
    val l = (mx + mn) / 2f
    val d = mx - mn
    if (d == 0f) return Hsl(0f, 0f, l)
    val s = d / (1f - abs(2f * l - 1f))
    val h = when (mx) {
        r -> 60f * (((g - b) / d) % 6f)
        g -> 60f * (((b - r) / d) + 2f)
        else -> 60f * (((r - g) / d) + 4f)
    }
    return Hsl((h + 360f) % 360f, s.coerceIn(0f, 1f), l)
}

fun Hsl.toColor(): Color {
    val c = (1f - abs(2f * l - 1f)) * s
    val hp = (h % 360f) / 60f
    val x = c * (1f - abs(hp % 2f - 1f))
    val (r1, g1, b1) = when {
        hp < 1 -> Triple(c, x, 0f)
        hp < 2 -> Triple(x, c, 0f)
        hp < 3 -> Triple(0f, c, x)
        hp < 4 -> Triple(0f, x, c)
        hp < 5 -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val m = l - c / 2f
    return Color((r1 + m).coerceIn(0f, 1f), (g1 + m).coerceIn(0f, 1f), (b1 + m).coerceIn(0f, 1f))
}

/**
 * Same hue/saturation with the **perceived** lightness [tone] (0..1, corresponds to the Material
 * "tone", i.e. CIE L-star divided by 100). Saturation optionally capped.
 *
 * Why not simply HSL lightness? Because e.g. yellow or teal look much brighter than blue at the
 * same HSL lightness, and white text on them would be unreadable. Therefore bisection searches
 * the HSL lightness that hits the target luminance; this way all hues have the same contrast
 * at the same [tone].
 */
fun Color.tone(tone: Float, maxSaturation: Float = 1f): Color {
    val hsl = toHsl()
    val s = min(hsl.s, maxSaturation)
    val targetY = lstarToLuminance(tone.coerceIn(0f, 1f) * 100f)
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) / 2f
        if (Hsl(hsl.h, s, mid).toColor().luminance() < targetY) lo = mid else hi = mid
    }
    return Hsl(hsl.h, s, (lo + hi) / 2f).toColor()
}

/** CIE L-star (0..100) → relative luminance Y (0..1). */
private fun lstarToLuminance(lstar: Float): Float {
    val fy = (lstar + 16f) / 116f
    return if (lstar > 8f) fy * fy * fy else lstar / 903.3f
}

/** Contrast of two opaque colors after WCAG 2: 1 (the same) to 21 (black on white). */
fun contrastRatio(a: Color, b: Color): Float {
    val first = a.luminance() + CONTRAST_FLARE
    val second = b.luminance() + CONTRAST_FLARE
    return max(first, second) / min(first, second)
}

/** Constant of the WCAG contrast formula. */
private const val CONTRAST_FLARE = 0.05f

/**
 * Text and icons on a [background] the user chose: black or white, whichever has the higher contrast. That is always at
 * least 4.5:1, for every color (inbox/vapo-app#148). The one rule for all such places; the theme's own colors
 * do not need it, they are built from fixed tones.
 */
fun readableOn(background: Color): Color =
    if (contrastRatio(background, Color.Black) >= contrastRatio(background, Color.White)) Color.Black else Color.White

/** Contrast a symbol needs whose color has a meaning (status dot, star), after WCAG 2. */
const val SYMBOL_CONTRAST = 3f

/**
 * This color on a [background] the user chose, for symbols whose color means something and so cannot turn black or
 * white: the same hue, made darker or lighter until it reaches [SYMBOL_CONTRAST].
 */
fun Color.visibleOn(background: Color): Color {
    if (contrastRatio(this, background) >= SYMBOL_CONTRAST)
        return this
    val darker = readableOn(background) == Color.Black
    return (1..TONE_STEPS).map { step -> step.toFloat() / TONE_STEPS }.map { tone(if (darker) 1f - it else it) }
        .firstOrNull { contrastRatio(it, background) >= SYMBOL_CONTRAST && (it.luminance() < background.luminance()) == darker }
        ?: readableOn(background)
}

private const val TONE_STEPS = 20

/** Contrast that text needs, after WCAG 2. */
const val TEXT_CONTRAST = 4.5f

/**
 * This text color for a less important text on a [background] the user chose: dimmed by transparency, but only as far
 * as the text keeps [TEXT_CONTRAST].
 */
fun Color.dimmedOn(background: Color): Color =
    (DIM_PERCENT until 100 step DIM_STEP).map { copy(alpha = it / 100f) }
        .firstOrNull { contrastRatio(it.compositeOver(background), background) >= TEXT_CONTRAST }
        ?: this

/** Opacity of a dimmed text where the background allows it, and the steps back to full. */
private const val DIM_PERCENT = 65
private const val DIM_STEP = 5

/** "#RRGGBB" → Color; invalid input yields [fallback]. */
fun parseHexColor(hex: String, fallback: Color = Color(0xFFE0632B)): Color {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6) return fallback
    val v = clean.toLongOrNull(16) ?: return fallback
    return Color(0xFF000000 or v)
}

/** Color → "#RRGGBB". */
fun Color.toHex(): String {
    fun c(f: Float) = (f * 255).roundToInt().coerceIn(0, 255).toString(16).padStart(2, '0').uppercase()
    return "#${c(red)}${c(green)}${c(blue)}"
}
