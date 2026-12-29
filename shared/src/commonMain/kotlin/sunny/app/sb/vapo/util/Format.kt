@file:Suppress("MagicNumber") // time and decimal arithmetic of the formatters

package sunny.app.sb.vapo.util

import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Number formatting for display, without String.format so it works in commonMain on every platform.
 * The decimal separator comes from the active language (see sunny.app.sb.vapo.i18n.Strings).
 */

/** Narrow no-break space between a number and its unit, so "190 °C" never breaks apart. */
const val UNIT_SPACE = ' '

/** "190" and "°C" → "190 °C", joined by [UNIT_SPACE]; without a unit just the value. */
fun withUnit(value: Any, unit: String): String = if (unit.isEmpty()) "$value" else "$value$UNIT_SPACE$unit"

/** Always one decimal: 185.25 → "185.3", 185.0 → "185.0" (stable width for live values). */
fun Double.fmt1(separator: Char = '.'): String {
    val t = (this * 10).roundToInt()
    val sign = if (t < 0) "-" else ""
    val a = abs(t)
    return "$sign${a / 10}$separator${a % 10}"
}

/** Like [fmt1] but without a trailing ".0": 185.0 → "185", 185.5 → "185.5" (for sentences). */
fun Double.fmtShort(separator: Char = '.'): String {
    val s = fmt1(separator)
    return if (s.endsWith("${separator}0")) s.dropLast(2) else s
}

/**
 * Seconds as a readable duration (same in German and English): "45 s", "12 min", "12 min 30 s",
 * "2 h", "2 h 05 min" (from one hour on rounded to whole minutes). For totals (sessions, statistics, workflow lengths); live countdowns keep
 * the steady "m:ss" of [formatDuration].
 */
fun formatDurationReadable(sec: Int): String {
    val t = sec.coerceAtLeast(0)
    return when {
        t < 60 -> withUnit(t, "s")
        t < 3_600 -> {
            val rest = t % 60
            withUnit(t / 60, "min") + if (rest > 0) " " + withUnit(rest, "s") else ""
        }
        else -> {
            // Rounded to the nearest minute like formatDurationShort, so a total reads the same everywhere
            val totalMinutes = (t + 30) / 60
            val min = totalMinutes % 60
            withUnit(totalMinutes / 60, "h") + if (min > 0) " " + withUnit(min.toString().padStart(2, '0'), "min") else ""
        }
    }
}

/** Seconds as "m:ss" (language independent). */
fun formatDuration(sec: Int): String = "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"

/** From this many hours on, [formatDurationShort] leaves the minutes away. */
private const val SHORT_HOURS_ONLY = 10

/**
 * A duration for lists and chart bars, always in the "h min" form: "45 s", "18 min", "2 h 05 min",
 * from ten hours on "87 h". Number and unit are joined by [UNIT_SPACE].
 */
fun formatDurationShort(sec: Int): String {
    if (sec < 60)
        return withUnit("$sec", "s")
    val minutes = (sec + 30) / 60
    if (minutes < 60)
        return withUnit("$minutes", "min")
    if (minutes >= SHORT_HOURS_ONLY * 60)
        return withUnit("${(minutes + 30) / 60}", "h")
    val rest = minutes % 60
    return withUnit("${minutes / 60}", "h") + if (rest == 0) "" else " " + withUnit(rest.toString().padStart(2, '0'), "min")
}
