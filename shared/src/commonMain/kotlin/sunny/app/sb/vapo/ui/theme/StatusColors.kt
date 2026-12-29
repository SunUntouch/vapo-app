package sunny.app.sb.vapo.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/**
 * The four tones of one status color: the [color] itself (fills such as the dial arc or a toggle
 * that is on), the text on it, a soft [container] (status sentence, badges) and the text on that.
 */
data class StatusRole(
    val color: Color,
    val onColor: Color,
    val container: Color,
    val onContainer: Color,
)

/**
 * Colors that mean a device state, the same in every palette. They never mark a selection (that is
 * `secondaryContainer`), and every use carries a second signal (icon, shape, wave), because a
 * palette may itself be green or orange.
 *
 * @property heat heater on (dial arc, glow, heater toggle), also once the target is reached
 * @property ready the sentence "ready" and a live connection
 * @property air pump running, balloon progress; with the heater on as a gradient from [heat]
 * @property warn maintenance due, safety limits, favorite star
 */
data class StatusColors(
    val heat: StatusRole,
    val ready: StatusRole,
    val air: StatusRole,
    val warn: StatusRole,
)

/** Hue distance by which a status color is turned towards the palette at most, in degrees. */
const val MAX_HARMONIZE_DEGREES = 15f

/**
 * Turns the hue of [color] towards the hue of [toward] by half of their distance, at most
 * [MAX_HARMONIZE_DEGREES] (like Material's "harmonize"): green stays green but fits the palette.
 * Gray colors (and gray targets) have no hue and stay as they are.
 */
fun harmonize(color: Color, toward: Color): Color {
    val from = color.toHsl()
    val to = toward.toHsl()
    if (from.s == 0f || to.s == 0f) return color
    // Shortest way around the hue circle: -180..180
    val distance = ((to.h - from.h + 540f) % 360f) - 180f
    val turn = sign(distance) * min(abs(distance) * 0.5f, MAX_HARMONIZE_DEGREES)
    return from.copy(h = (from.h + turn + 360f) % 360f).toColor()
}

/** Base tones of the roles, taken unchanged from the accepted design concept. */
private object BaseStatus {
    val heatLight = role(0xFFA8431A, 0xFFFFFFFF, 0xFFFFDBCF, 0xFF3A0B00)
    val heatDark = role(0xFFFFB59B, 0xFF5A1A00, 0xFF7F2B07, 0xFFFFDBCF)
    val readyLight = role(0xFF2E6B30, 0xFFFFFFFF, 0xFFB6F2AE, 0xFF002204)
    val readyDark = role(0xFF9BD595, 0xFF00390A, 0xFF1F5221, 0xFFB6F2AE)
    val airLight = role(0xFF00677D, 0xFFFFFFFF, 0xFFB4EBFF, 0xFF001F27)
    val airDark = role(0xFF86D1EA, 0xFF003543, 0xFF004E5F, 0xFFB4EBFF)
    val warnLight = role(0xFF7A5900, 0xFFFFFFFF, 0xFFFFDF9E, 0xFF261A00)
    val warnDark = role(0xFFF2BF48, 0xFF3F2E00, 0xFF5B4300, 0xFFFFDF9E)

    private fun role(color: Long, onColor: Long, container: Long, onContainer: Long) =
        StatusRole(Color(color), Color(onColor), Color(container), Color(onContainer))
}

/**
 * The status colors for light or [dark] mode, harmonized with the palette's [primary] color.
 * [highContrast] spreads the tones the same way [buildColorScheme] does for the accent colors.
 */
fun buildStatusColors(primary: Color, dark: Boolean, highContrast: Boolean = false): StatusColors {
    fun adapt(base: StatusRole): StatusRole {
        var color = harmonize(base.color, primary)
        val onColor = harmonize(base.onColor, primary)
        val container = harmonize(base.container, primary)
        var onContainer = harmonize(base.onContainer, primary)
        if (highContrast) {
            color = color.tone(if (dark) 0.85f else 0.30f)
            onContainer = onContainer.tone(if (dark) 0.96f else 0.06f)
        }
        return StatusRole(color, onColor, container, onContainer)
    }
    return StatusColors(
        heat = adapt(if (dark) BaseStatus.heatDark else BaseStatus.heatLight),
        ready = adapt(if (dark) BaseStatus.readyDark else BaseStatus.readyLight),
        air = adapt(if (dark) BaseStatus.airDark else BaseStatus.airLight),
        warn = adapt(if (dark) BaseStatus.warnDark else BaseStatus.warnLight),
    )
}

/** The status colors of the current theme; provided by `VapoTheme`. */
val LocalStatusColors = staticCompositionLocalOf {
    buildStatusColors(parseHexColor("#E0632B"), dark = true)
}
