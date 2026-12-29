package sunny.app.sb.vapo.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import sunny.app.sb.vapo.app.timedWork

/**
 * Keeps the PC awake while there is [work] (the [timedWork] of the controller, inbox/vapo-app#137): asleep, the Bluetooth connection
 * and all timers are gone. At most [LIMIT_MS] after the last change, so a workflow that waits for "continue" overnight does not keep the PC on.
 * The screen may still go dark, and putting the PC to sleep by hand (or closing the lid) still works.
 *
 * @param setAwake asks the system to stay awake, or takes that back
 */
suspend fun followKeepAwake(work: Flow<Set<String>>, setAwake: suspend (Boolean) -> Unit) {
    work.distinctUntilChanged().collectLatest { now ->
        val on = now.isNotEmpty()
        setAwake(on)
        if (on) {
            delay(LIMIT_MS)
            setAwake(false)
        }
    }
}

/** The same limit as the wake lock on Android: longer than any sensible session. */
private const val LIMIT_MS = 3 * 60 * 60 * 1_000L
