package sunny.app.sb.vapo.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.StateFlow
import sunny.app.sb.vapo.util.realtimeMillis

/**
 * Shows a message with "Undo" that stays while the user goes on to another page; the second value undoes it. Provided by
 * [VapoApp]; without it (previews, tests of single cards) nothing is offered.
 */
internal val LocalUndoOffer = staticCompositionLocalOf<(String, () -> Unit) -> Unit> { { _, _ -> } }

/** A deletion older than this when the page opens (another tab was open since) is no longer offered. */
internal const val UNDO_MAX_AGE_MS = 60_000L

/**
 * Offers to undo deletions, each message with its own entry: always the newest one first, because "Undo" right after a
 * deletion means that one. The older ones follow, each with its full time, however long the newer ones took. What was
 * deleted is held by the repository ([undoable], oldest first), so the offer survives a rotated screen.
 *
 * @param restore undoes the deletion; it has to take the entry out of [undoable], like [forget]
 * @param forget the user does not want it back
 * @param now the clock [deletedAt] was taken from. Not the time of day: when that is set, a new deletion would look old
 */
@Composable
internal fun <T : Any> UndoDeletion(
    undoable: StateFlow<List<T>>,
    snackbar: SnackbarHostState,
    deletedAt: (T) -> Long,
    message: (T) -> String,
    restore: (T) -> Unit,
    forget: (T) -> Unit,
    now: () -> Long = ::realtimeMillis,
) {
    val s = strings
    /** The age counts up to here only: while the page is open, no deletion loses its offer by waiting for its turn. */
    val openedAt by rememberSaveable { mutableLongStateOf(now()) }
    val next = undoable.collectAsState().value.lastOrNull() ?: return
    val text = message(next)
    val tooOld = openedAt - deletedAt(next) > UNDO_MAX_AGE_MS
    val currentRestore by rememberUpdatedState(restore)
    val currentForget by rememberUpdatedState(forget)
    LaunchedEffect(next) {
        if (tooOld) {
            currentForget(next)
            return@LaunchedEffect
        }
        val answer = snackbar.showSnackbar(text, actionLabel = s.undo, withDismissAction = true, duration = SnackbarDuration.Long)
        if (answer == SnackbarResult.ActionPerformed) currentRestore(next) else currentForget(next)
    }
}
