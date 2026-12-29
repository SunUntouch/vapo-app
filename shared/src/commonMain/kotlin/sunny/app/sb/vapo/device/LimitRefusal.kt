package sunny.app.sb.vapo.device

/**
 * Why a boost mode of the Venty, or an offset for it, is refused: it adds so much to the target that the
 * device would pass the safety limit even with the lowest target it accepts (inbox/vapo-app#135).
 * Lowering the target, the usual way to keep the limit in a boost mode, does not help then.
 *
 * @property mode the boost mode that would get too hot
 * @property coolestC what the device would heat to in [mode] with its lowest target, in °C
 * @property limitC the safety limit in °C
 * @property byOffset true = an offset was to be raised, false = [mode] was to be switched on
 */
data class LimitRefusal(val mode: HeatMode, val coolestC: Double, val limitC: Double, val byOffset: Boolean = false) {

    /** Text of the run log entry (an `Error`, readable by older versions) for a refused command. */
    val logText: String get() = if (byOffset) LOG_OFFSET else LOG_MODE

    companion object {
        /** Run log: a mode was refused. celsius = limit, reported = [coolestC], number = [HeatMode.ordinal]. */
        const val LOG_MODE = "limit-mode-refused"

        /** Run log: an offset was refused; same values as [LOG_MODE]. */
        const val LOG_OFFSET = "limit-offset-refused"

        /** Run log: a mode chosen on the device was switched back to normal; same values as [LOG_MODE]. */
        const val LOG_LEFT = "limit-mode-left"
    }
}

/** A command the device class did not send because of [refusal]. */
class LimitRefusedException(val refusal: LimitRefusal) : Exception(
    "${refusal.mode} refused: at least ${refusal.coolestC} °C, limit ${refusal.limitC} °C",
)
