package sunny.app.sb.vapo.app

/** What to do with the alarm that checks the widgets, see [WidgetCheckTimer]. */
enum class WidgetCheckStep { Set, Keep, Cancel }

/**
 * Decides when the alarm behind the home screen widgets is set (inbox/vapo-app#148). While the widgets show an active device,
 * it is always ahead by [CHECK_AFTER_MS] at most and by [CHECK_AFTER_MS] − [MOVE_AFTER_MS] at least; it only goes off
 * when nothing updated the widgets for so long, or when the process is gone.
 */
class WidgetCheckTimer {
    private var setAt: Long? = null

    /** An earlier process may have left an alarm, so the first update without a device cancels too. */
    private var cancelled = false

    /** The widgets were just drawn at [now] (a clock that never goes back); [live] = with an active device. */
    fun update(live: Boolean, now: Long): WidgetCheckStep {
        if (!live) {
            val step = if (cancelled) WidgetCheckStep.Keep else WidgetCheckStep.Cancel
            cancelled = true
            setAt = null
            return step
        }
        // The widgets are drawn up to once per second: moving the alarm each time would be a system call for nothing
        if (setAt?.let { now - it < MOVE_AFTER_MS } == true)
            return WidgetCheckStep.Keep
        cancelled = false
        setAt = now
        return WidgetCheckStep.Set
    }

    companion object {
        /** So long after the last update the alarm goes off. */
        const val CHECK_AFTER_MS = 5 * 60_000L

        /** An alarm older than this is moved on. */
        const val MOVE_AFTER_MS = 60_000L
    }
}
