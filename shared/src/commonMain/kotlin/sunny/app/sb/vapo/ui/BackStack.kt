package sunny.app.sb.vapo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember

/**
 * The "back" handlers of a platform without its own back gesture (Escape in the desktop app), stacked like
 * `BackHandler` on Android: of all handlers in the composition the last registered enabled one gets the event.
 *
 * A single slot is not enough (inbox/vapo-app#130): a page that registers its own handler and disables it
 * would empty the slot, and the app's handler behind it is not composed again to refill it.
 */
class BackStack {
    private class Entry(var enabled: Boolean, var onBack: () -> Unit)

    /** Registration order, the innermost (last) one wins. */
    private val entries = mutableListOf<Entry>()

    /** Registers [onBack] while it is in the composition; it only gets events while [enabled]. */
    @Composable
    fun Handler(enabled: Boolean, onBack: () -> Unit) {
        val entry = remember(this) { Entry(enabled, onBack) }
        SideEffect {
            entry.enabled = enabled
            entry.onBack = onBack
        }
        DisposableEffect(this) {
            entries += entry
            onDispose { entries -= entry }
        }
    }

    /** Calls the innermost enabled handler; false when there is nothing to go back from. */
    fun back(): Boolean {
        val entry = entries.lastOrNull { it.enabled } ?: return false
        entry.onBack()
        return true
    }
}
