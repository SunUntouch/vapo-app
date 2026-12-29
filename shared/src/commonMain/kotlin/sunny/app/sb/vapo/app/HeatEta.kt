package sunny.app.sb.vapo.app

import kotlin.math.ceil
import kotlin.math.roundToInt

/** One reading of the current temperature: when ([atMs], wall clock) and how warm ([celsius]). */
data class TempSample(val atMs: Long, val celsius: Double)

/** Only the readings of the last this many milliseconds count for the slope. */
const val HEAT_ETA_WINDOW_MS = 30_000L

/** The readings must span at least this long, or the slope is too noisy to show. */
private const val MIN_SPAN_MS = 10_000L

/** Below this slope (°C per second) the device is not really heating: no estimate. */
private const val MIN_SLOPE = 0.05

/** Estimates above this many seconds are not shown (far too uncertain). */
private const val MAX_ETA_SEC = 15 * 60

/** From this many seconds on, the estimate is rounded to steps of [ROUND_STEP_SEC]. */
private const val ROUND_FROM_SEC = 60
private const val ROUND_STEP_SEC = 5

/** Seconds below which a result counts as the whole number under it. */
private const val ROUNDING_TOLERANCE = 1e-6

/**
 * Seconds until [target] (°C) is reached, from the rise of the current temperature over the last
 * [HEAT_ETA_WINDOW_MS]. A least-squares line through the readings gives the slope, which is
 * steadier than comparing the first and the last reading.
 *
 * Returns null when there is no honest estimate: fewer than two readings, a span under 10 s, a
 * flat or falling temperature, the target already reached, or more than 15 minutes to go.
 * The result is whole seconds below one minute and 5-second steps above (rounded up, so the
 * countdown does not promise too much).
 *
 * Example: 150 °C → 165 °C within 30 s (0.5 °C/s), target 190 °C → 25 °C left → 50 s.
 */
fun estimateHeatSeconds(samples: List<TempSample>, target: Double): Int? {
    val last = samples.lastOrNull() ?: return null
    val recent = samples.filter { last.atMs - it.atMs <= HEAT_ETA_WINDOW_MS }
    if (recent.size < 2 || last.atMs - recent.first().atMs < MIN_SPAN_MS)
        return null
    val slope = slopePerSecond(recent)
    val left = target - last.celsius
    if (slope <= MIN_SLOPE || left <= 0.0)
        return null
    // The tolerance keeps a float error (49.9999… or 50.0000…1) from adding a whole second
    val seconds = ceil(left / slope - ROUNDING_TOLERANCE).toInt()
    return when {
        seconds > MAX_ETA_SEC -> null
        seconds < ROUND_FROM_SEC -> seconds.coerceAtLeast(1)
        else -> ceil(seconds / ROUND_STEP_SEC.toDouble()).roundToInt() * ROUND_STEP_SEC
    }
}

/** Slope of the least-squares line through [samples], in °C per second. */
private fun slopePerSecond(samples: List<TempSample>): Double {
    val t0 = samples.first().atMs
    val xs = samples.map { (it.atMs - t0) / 1000.0 }
    val meanX = xs.average()
    val meanY = samples.map { it.celsius }.average()
    var covariance = 0.0
    var variance = 0.0
    samples.forEachIndexed { i, sample ->
        val dx = xs[i] - meanX
        covariance += dx * (sample.celsius - meanY)
        variance += dx * dx
    }
    return if (variance == 0.0) 0.0 else covariance / variance
}

/**
 * Adds [sample] to [samples] and drops what is older than the window (plus a margin), so the
 * list stays short while the heater runs for a long time.
 */
fun addHeatSample(samples: List<TempSample>, sample: TempSample): List<TempSample> =
    (samples + sample).filter { sample.atMs - it.atMs <= HEAT_ETA_WINDOW_MS * 2 }
