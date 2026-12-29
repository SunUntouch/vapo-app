package sunny.app.sb.vapo

import android.content.BroadcastReceiver
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** Longest wait for the stored data; Android ends a broadcast after about 10 s. */
private const val READY_WAIT_MS = 8_000L

private const val TAG = "VapoReceiver"

/**
 * Runs [block] once the settings and workflows are loaded. A widget tap or update can start the process; without the
 * wait it saw no device and did nothing, or drew the default look (inbox/vapo-app#148).
 */
fun BroadcastReceiver.whenReady(app: VapoApplication, block: () -> Unit) {
    if (app.ready.isCompleted) {
        block()
        return
    }
    val pending = goAsync()
    app.appScope.launch {
        try {
            if (awaitReady(app))
                block()
        } finally {
            pending.finish()
        }
    }
}

/** Waits until the settings and workflows are loaded; false (logged) if that takes longer than a broadcast may last. */
suspend fun awaitReady(app: VapoApplication): Boolean {
    val isReady = withTimeoutOrNull(READY_WAIT_MS) { app.ready.await() } != null
    if (!isReady)
        systemLog.note(TAG, "The stored data was not loaded in time: ignored", warning = true)
    return isReady
}

/** The last failure logged per task, see [logFailure]. */
private val loggedFailures = ConcurrentHashMap<String, String>()

/**
 * Runs [block], which hands something to the system (widget, notification, shortcuts), and logs a failure instead of
 * passing it on: the app must not end because of it, but it must be found (inbox/vapo-app#148). A task that is repeated every second
 * logs the same failure once until it worked again.
 */
fun logFailure(what: String, block: () -> Unit) {
    runCatching(block)
        .onSuccess { loggedFailures.remove(what) }
        .onFailure { e -> if (loggedFailures.put(what, e.toString()) != e.toString()) systemLog.failure(TAG, "$what failed", e) }
}
