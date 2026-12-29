package sunny.app.sb.vapo.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Collects "target temperature reached" and reports it only after a quiet [cooldownMs]: when the user
 * raises the target step by step while heating, every intermediate step is reached for a moment; only
 * the last one (the one that stays reached for the whole cooldown) leads to [onReady].
 *
 * - A target that is no longer reached (raised again) cancels the pending report.
 * - Heater off resets everything; each target is reported at most once per heating session.
 *
 * Feed it every state change with [update]; it is not thread-safe (call it from one dispatcher).
 */
class ReadyDebouncer(
    private val scope: CoroutineScope,
    private val cooldownMs: () -> Long,
    private val onReady: (target: Double) -> Unit,
) {
    private var pending: Job? = null
    private var pendingFor: Double? = null
    private var reportedFor: Double? = null

    fun update(heaterOn: Boolean, reached: Boolean, target: Double?) {
        if (!heaterOn || target == null) {
            cancel()
            reportedFor = null
            return
        }
        if (!reached) {
            // Raised (or not there yet): an intermediate "reached" is not worth a report
            cancel()
            return
        }
        if (reportedFor == target || (pending?.isActive == true && pendingFor == target))
            return
        cancel()
        pendingFor = target
        pending = scope.launch {
            delay(cooldownMs())
            reportedFor = target
            pendingFor = null
            onReady(target)
        }
    }

    /**
     * The connection is gone, so the last state is no longer current (inbox/vapo-app#86): drops a
     * pending report, but keeps what was reported, so the same target is not reported again after a
     * reconnect while it is still reached.
     */
    fun pause() = cancel()

    private fun cancel() {
        pending?.cancel()
        pending = null
        pendingFor = null
    }
}
