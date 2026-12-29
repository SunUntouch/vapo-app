package sunny.app.sb.vapo.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.WidgetSpacing
import sunny.app.sb.vapo.ui.theme.dimmedOn
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.ui.theme.readableOn
import sunny.app.sb.vapo.ui.theme.visibleOn

/**
 * Look of the home screen widgets that the Android widgets and the in-app preview share: the sizes
 * of a spacing level and the button colors by function.
 */

/** What a widget button does; decides its color when the buttons are colored by function. */
enum class WidgetFunction { Temperature, Heater, Pump, Connect, Favorite }

/**
 * Sizes in dp of one spacing level: [padding] around the content, [gap] between buttons and rows,
 * the height of the control [button]s and of a favorite entry ([item], [compactItem] in compact mode).
 */
data class WidgetMetrics(val padding: Int, val gap: Int, val button: Int, val item: Int, val compactItem: Int)

/** The sizes of this spacing level. */
fun WidgetSpacing.metrics(): WidgetMetrics = when (this) {
    WidgetSpacing.Compact -> WidgetMetrics(padding = 8, gap = 3, button = 38, item = 34, compactItem = 26)
    WidgetSpacing.Normal -> WidgetMetrics(padding = 12, gap = 6, button = 44, item = 40, compactItem = 30)
    WidgetSpacing.Airy -> WidgetMetrics(padding = 16, gap = 10, button = 52, item = 48, compactItem = 36)
}

/** Background and content (icon, text) color of a widget button, ARGB. */
data class ButtonColors(val background: Int, val content: Int)

/**
 * Colors of a widget button for function [f]. Without [AppSettings.widgetColorByFunction] all buttons
 * have the plain button color and a [highlighted] one (heater or pump on, running favorite) the
 * accent. By function, every button has its own color; heater and pump are muted while off and
 * full while on, a running favorite turns to the accent. The content color always stays readable.
 */
fun WidgetColors.button(f: WidgetFunction, settings: AppSettings, highlighted: Boolean = false): ButtonColors {
    if (!settings.widgetColorByFunction)
        return if (highlighted) ButtonColors(accent, onAccent) else ButtonColors(button, onButton)
    val colors = settings.widgetFunctionColors
    val base = parseRgbOr(
        when (f) {
            WidgetFunction.Temperature -> colors.temperature
            WidgetFunction.Heater -> colors.heater
            WidgetFunction.Pump -> colors.pump
            WidgetFunction.Connect -> colors.connect
            WidgetFunction.Favorite -> colors.favorites
        },
        button,
    )
    val toggle = f == WidgetFunction.Heater || f == WidgetFunction.Pump
    val background = when {
        f == WidgetFunction.Favorite && highlighted -> accent
        toggle && !highlighted -> mixArgb(button, base, 0.4f)
        else -> base
    }
    return ButtonColors(background, readableOn(background))
}

/** "#RRGGBB" as an opaque ARGB int, or [fallback] when it cannot be read. */
fun parseRgbOr(hex: String, fallback: Int): Int = parseHexColor(hex, Color(fallback)).toArgb()

/** [from] moved by [amount] (0..1) towards [to], opaque. */
fun mixArgb(from: Int, to: Int, amount: Float): Int {
    fun ch(c: Int, shift: Int) = (c shr shift) and 0xFF
    fun m(shift: Int) = (ch(from, shift) + (ch(to, shift) - ch(from, shift)) * amount).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0)
}

/** [readableOn] for ARGB ints, as the widgets use them. */
fun readableOn(color: Int): Int = readableOn(Color(color)).toArgb()

/** [visibleOn] for ARGB ints, as the widgets use them. */
fun visibleOn(color: Int, background: Int): Int = Color(color).visibleOn(Color(background)).toArgb()

/** [dimmedOn] for ARGB ints, as the widgets use them. */
fun dimmedOn(text: Int, background: Int): Int = Color(text).dimmedOn(Color(background)).toArgb()
