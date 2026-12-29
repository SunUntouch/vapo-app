package sunny.app.sb.vapo.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Default and limits of the corner setting (`ThemeSettings.cornerRadius`). */
const val DEFAULT_CORNER_RADIUS = 16
val CORNER_RADIUS_RANGE = 0..32

/**
 * All corner radii of the app, derived from the user's corner setting. With 0 everything is
 * square, including the connected groups.
 */
@Immutable
data class VapoShapes(val cornerRadius: Int = DEFAULT_CORNER_RADIUS) {
    private val r = cornerRadius.coerceIn(CORNER_RADIUS_RANGE).toFloat()

    val extraSmall: Dp = (r * 0.33f).dp
    val small: Dp = (r * 0.66f).dp
    val medium: Dp = r.dp
    val large: Dp = (r * 1.33f).dp
    val extraLarge: Dp = (r * 1.75f).dp

    /** Outer corners of a connected group, and all corners of the selected element in it. */
    val groupOuter: Dp = if (r == 0f) 0.dp else maxOf(r * 1.25f, 20f).dp

    /** Corners between the elements of a connected group. */
    val groupInner: Dp = minOf(r * 0.33f, 6f).dp

    /** The matching Material 3 shape scale. */
    fun material(): Shapes = Shapes(
        extraSmall = RoundedCornerShape(extraSmall),
        small = RoundedCornerShape(small),
        medium = RoundedCornerShape(medium),
        large = RoundedCornerShape(large),
        extraLarge = RoundedCornerShape(extraLarge),
    )
}

/**
 * Shape of element [index] of [count] connected elements: [outer] corners at the two ends of the
 * group, [inner] corners in between. [vertical] for rows stacked above each other (list groups).
 */
fun connectedShape(index: Int, count: Int, outer: Dp, inner: Dp, vertical: Boolean = false): Shape {
    val first = if (index == 0) outer else inner
    val last = if (index == count - 1) outer else inner
    return if (vertical)
        RoundedCornerShape(topStart = first, topEnd = first, bottomStart = last, bottomEnd = last)
    else
        RoundedCornerShape(topStart = first, bottomStart = first, topEnd = last, bottomEnd = last)
}

/** The corner tokens of the current theme; provided by `VapoTheme`. */
val LocalVapoShapes = staticCompositionLocalOf { VapoShapes() }
