package sunny.app.sb.vapo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import sunny.app.sb.vapo.workflow.RunState

/** How long a button that just changed its role ignores taps: about the length of a double tap. */
private const val ROLE_GUARD_MS = 400L

/** What the main button of a workflow does; it changes in place while the workflow runs. */
internal enum class RunAction { Start, Continue, Pause, Resume }

/**
 * The role of a workflow's main button: the action, and for "continue" also the step ([RunState.Running.planIndex])
 * it ends, because at the next tap step the same button means something new.
 */
internal data class RunButtonRole(val action: RunAction, val step: Int? = null)

/** The role of the main button while [run] runs, "start" when none does. */
internal fun runButtonRole(run: RunState.Running?): RunButtonRole = when {
    run == null -> RunButtonRole(RunAction.Start)
    run.waitingForTap -> RunButtonRole(RunAction.Continue, run.planIndex)
    run.paused -> RunButtonRole(RunAction.Resume)
    else -> RunButtonRole(RunAction.Pause)
}

/**
 * Protects a button that changes its [role] in place from the second tap of a double tap (or from a tap
 * meant for the old role): the returned check is false for [ROLE_GUARD_MS] after a change. Example: a
 * double tap on "start" would start the workflow and pause it at once (inbox/vapo-app#144).
 *
 * The first role counts right away. Buttons that stop or cancel must not use this: they always work at once.
 */
@Composable
internal fun rememberRoleGuard(role: Any): () -> Boolean {
    /** The role that takes taps; null while a change settles, so a quick change back waits as well. */
    var settledRole by remember { mutableStateOf<Any?>(role) }
    LaunchedEffect(role) {
        if (settledRole != role) {
            settledRole = null
            delay(ROLE_GUARD_MS)
            settledRole = role
        }
    }
    return { settledRole == role }
}
