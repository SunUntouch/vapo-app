package sunny.app.sb.vapo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import sunny.app.sb.vapo.i18n.dateParts
import sunny.app.sb.vapo.util.currentTimeMillis

private const val CHECK_MS = 30_000L

/**
 * The time of day for pages that sort by days ("Today", "Yesterday", this week). It moves on when a new hour begins, so a
 * page that stays open past midnight does not keep the day before (inbox/vapo-app#150), and is otherwise left alone,
 * because every change works the whole history out again. Checked at once on coming back to the app.
 *
 * @param clock milliseconds since the epoch, replaced in tests
 */
@Composable
internal fun rememberNow(clock: () -> Long = ::currentTimeMillis): Long {
    var now by remember { mutableLongStateOf(clock()) }
    val currentClock by rememberUpdatedState(clock)
    val visible = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(visible) {
        while (visible) {
            if (dateParts(currentClock()) != dateParts(now))
                now = currentClock()
            delay(CHECK_MS)
        }
    }
    return now
}
