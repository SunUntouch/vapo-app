package sunny.app.sb.vapo.app

import kotlin.math.roundToInt

private const val MAX_PERCENT_BEFORE_READY = 99

/** One reading of the heating progress for the bar in the notification (inbox/vapo-app#40). */
data class HeatProgress(
    /** 0..100: the share of the way from the start temperature to the target. */
    val percent: Int,
    /** The target is reached. */
    val ready: Boolean,
    /** The device reports no current temperature (Venty): a moving bar instead of a share. */
    val indeterminate: Boolean = false,
)

/**
 * Remembers where heating started, so the bar runs from the temperature at switching on (or at the
 * last target change) to the target. Feed it every device state, also while the bar is switched
 * off, so it already knows the start when it is switched on.
 */
class HeatProgressTracker {
    private var startC: Double? = null
    private var lastTarget: Double? = null

    /**
     * The progress for this state, or null for no bar: heater off, no target, or cooling down to a
     * lower target (that is not heating).
     */
    fun update(heaterOn: Boolean, currentC: Double?, targetC: Double?, ready: Boolean): HeatProgress? {
        if (!heaterOn || targetC == null) {
            startC = null
            lastTarget = null
            return null
        }
        // A new target starts a new way up from where the temperature is now
        if (targetC != lastTarget) {
            startC = currentC
            lastTarget = targetC
        }
        if (ready)
            return HeatProgress(100, ready = true)
        // The first temperature may arrive after the heater was reported on
        val start = startC ?: currentC.also { startC = it }
        if (currentC == null || start == null)
            return HeatProgress(0, ready = false, indeterminate = true)
        val span = targetC - start
        if (span <= 0.0)
            return null
        // 100 % only with "ready", which the device decides
        return HeatProgress(((currentC - start) / span * 100).roundToInt().coerceIn(0, MAX_PERCENT_BEFORE_READY), ready = false)
    }
}
