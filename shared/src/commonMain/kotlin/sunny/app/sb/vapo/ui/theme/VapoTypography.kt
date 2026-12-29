package sunny.app.sb.vapo.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.math.min

/** OpenType feature for digits of equal width, so a rising temperature does not jitter. */
const val TABULAR_NUMBERS = "tnum"

/** Size of the big temperature number, and the most it may grow to with a large font. */
const val DIAL_NUMBER_SP = 56f
const val DIAL_NUMBER_MAX_SP = 76f

/**
 * Font size for a text of [base] sp that never gets larger than [max] sp would be at font scale 1,
 * whatever the effective [fontScale] (system setting times the app's own factor) is.
 */
fun cappedSp(base: Float, max: Float, fontScale: Float): TextUnit =
    min(base, max / fontScale.coerceAtLeast(0.01f)).sp

/** The Material 3 type scale with the sizes and weights of the design concept; system font. */
fun vapoMaterialTypography(): Typography {
    val m = Typography()
    return m.copy(
        titleLarge = m.titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Medium),
        titleMedium = m.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        bodyMedium = m.bodyMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Normal),
        // Button texts: no hyphenation in the middle of a word ("hinzufüge/n")
        labelLarge = m.labelLarge.copy(hyphens = Hyphens.None, lineBreak = LineBreak.Heading),
        labelMedium = m.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
    )
}

/**
 * Text styles that the Material type scale does not have.
 *
 * @property dialNumber the current temperature, big; set the size with [cappedSp]
 * @property statusSentence the sentence that says what the device is doing
 */
@Immutable
data class VapoTypography(
    val dialNumber: TextStyle = TextStyle(
        fontSize = DIAL_NUMBER_SP.sp,
        fontWeight = FontWeight(750),
        fontFeatureSettings = TABULAR_NUMBERS,
        letterSpacing = (-0.02).sp,
    ),
    val statusSentence: TextStyle = TextStyle(
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight(650),
        fontFeatureSettings = TABULAR_NUMBERS,
    ),
)

/** The additional text styles of the current theme; provided by `VapoTheme`. */
val LocalVapoTypography = staticCompositionLocalOf { VapoTypography() }
