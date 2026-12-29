package sunny.app.sb.vapo.device

import kotlin.math.floor

/**
 * The temperature the device actually heats to: the (base) target, plus the offsets of the Venty's
 * boost modes (see [offsetOf]). This is what the real Venty shows and reports as its target.
 */
fun VaporizerState.effectiveTarget(): Double? {
    val target = targetTemp ?: return null
    return target + offsetOf(heatMode)
}

/**
 * How far the Venty heats above the target in [mode], in °C (0 outside the boost modes). Superboost
 * adds both offsets: measured on the real device with boost +12 and superboost +5, target 180 °C
 * gave 197 °C (inbox/vapo-app#97, 19.12.2026). An unknown offset counts as 0.
 */
fun VaporizerState.offsetOf(mode: HeatMode): Int = when (mode) {
    HeatMode.Boost -> boostOffset ?: 0
    HeatMode.SuperBoost -> (boostOffset ?: 0) + (superBoostOffset ?: 0)
    else -> 0
}

/**
 * The highest target that keeps the device at or below [limit] in [state]'s heat mode (whole
 * degrees, never below the device minimum [lowest]).
 */
fun limitedTarget(state: VaporizerState, limit: Double, lowest: Double): Double =
    floor(limit - state.offsetOf(state.heatMode)).coerceAtLeast(lowest)
