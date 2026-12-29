package sunny.app.sb.vapo.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.workflow.RunState

/**
 * Keep-alive: while enabled, a device is connected and heating, push its automatic shutdown back
 * whenever the remaining time runs low. At most once per [MIN_GAP_MS].
 *
 * While a workflow is paused or waits for a tap, maybe nobody comes back: then the device's own switch-off counts
 * (inbox/vapo-app#136). It is pushed back once more when the waiting begins, so the user has its full time; without
 * that a pause of half a minute could already switch the heater off.
 *
 * @param enabled the setting, read on every check
 * @param run what the workflow runner does
 * @param clock sleep-proof clock (ms)
 */
internal class KeepAlive(
    private val enabled: () -> Boolean,
    private val run: StateFlow<RunState>,
    private val owedOff: OwedOff,
    private val clock: () -> Long,
    private val bleLog: BleLog,
) {
    /** Watches the [active] device. Runs until cancelled. */
    suspend fun follow(active: StateFlow<Vaporizer?>): Unit = active.collectLatest { device ->
        if (device == null) return@collectLatest
        var lastSent = Long.MIN_VALUE / 2
        var extended = false // for the current waiting
        var failedAt = Long.MIN_VALUE / 2
        val waiting = run.map { (it as? RunState.Running)?.waitsForUser == true }.distinctUntilChanged()
        device.state.combine(waiting, ::Pair).collect { (s, waitsForUser) ->
            if (!waitsForUser)
                extended = false
            val remaining = s.autoOffRemainingSec ?: return@collect
            val now = clock()
            val due = if (waitsForUser) !extended && remaining > 0 && now - failedAt >= MIN_GAP_MS
                else remaining in 1..device.keepAliveThresholdSec && now - lastSent >= MIN_GAP_MS
            if (due && mayExtend(device, s)) {
                lastSent = now
                bleLog.info("keep-alive: auto-off in $remaining s → extend")
                try {
                    device.extendAutoOff()
                    extended = waitsForUser
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // In a waiting this is the only extension, so it is tried again
                    failedAt = now
                    bleLog.info("keep-alive failed: ${e.message}")
                }
            }
        }
    }

    /** Only a connected, heating device; a heater that still has to go off is not kept on (#98). */
    private fun mayExtend(device: Vaporizer, s: VaporizerState): Boolean =
        enabled() && s.heaterOn && !owedOff.isOwed(device.address, SwitchPart.Heater) &&
            device.connectionState.value == ConnectionState.Connected

    private companion object {
        const val MIN_GAP_MS = 10_000L
    }
}
