package sunny.app.sb.vapo.ui

import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.indication
import androidx.compose.foundation.focusable
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.takeOrElse

/*
 * Timing of [RepeatButton]: a tap (released before FIRST_DELAY_MS) is one step; held longer, it
 * repeats, and the interval shrinks by ACCELERATION per step down to MIN_INTERVAL_MS – slow at
 * first, faster the longer the button is held.
 */
private const val FIRST_DELAY_MS = 450L
private const val START_INTERVAL_MS = 220L
private const val MIN_INTERVAL_MS = 40L
private const val ACCELERATION = 0.85

/** The keys that press a button. */
private val STEP_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar)

/** Marker for "gesture cancelled" (e.g. taken over by scrolling), distinct from a timeout (null). */
private val CANCELLED = Any()

/**
 * −/+ button that fires [onStep] once on tap and repeatedly while held, accelerating. A scroll
 * gesture starting on the button cancels it.
 * Looks like a tonal button (or outlined with [outlined]); screen readers see a normal button. With the keyboard (PC) it
 * is reached with Tab; Enter or space is one step, held down it repeats as fast as the keyboard does.
 */
@Composable
fun RepeatButton(
    onStep: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    outlined: Boolean = false,
    /** Outline of the button; connected groups round only their outer corners. */
    shape: Shape = ButtonDefaults.shape,
    /** Room around the label; narrow buttons in a group use less than a normal button. */
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    /** Fill and text color of an enabled, not outlined button; default: tonal. */
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    content: @Composable () -> Unit,
) {
    val step by rememberUpdatedState(onStep)
    val active by rememberUpdatedState(enabled)
    val focus = remember { MutableInteractionSource() }
    val inputMode = LocalInputModeManager.current
    val colors = MaterialTheme.colorScheme
    val disabledContent = colors.onSurface.copy(alpha = 0.38f)
    Surface(
        shape = shape,
        color = when {
            outlined -> Color.Transparent
            enabled -> containerColor.takeOrElse { colors.secondaryContainer }
            else -> colors.onSurface.copy(alpha = 0.12f)
        },
        contentColor = when {
            !enabled -> disabledContent
            outlined -> colors.primary
            else -> contentColor.takeOrElse { colors.onSecondaryContainer }
        },
        border = if (outlined) ButtonDefaults.outlinedButtonBorder(enabled) else null,
        modifier = modifier
            // 48 dp touch target around the 40 dp button, like Material buttons
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = ButtonDefaults.MinWidth, minHeight = ButtonDefaults.MinHeight)
            .semantics {
                role = Role.Button
                if (!enabled)
                    disabled()
                onClick {
                    if (active)
                        step()
                    active
                }
            }
            // Never in touch mode, as for every other button: a keyboard on the screen would jump here with "next"
            .focusProperties { canFocus = enabled && inputMode.inputMode != InputMode.Touch }
            .onKeyEvent { event ->
                val isStep = active && event.key in STEP_KEYS
                if (isStep && event.type == KeyEventType.KeyDown)
                    step()
                isStep
            }
            .focusable(interactionSource = focus)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    if (!active) return@awaitEachGesture
                    // Like a normal button: nothing happens on touch-down. A quick release is a tap
                    // (one step); a scroll that starts on the button cancels it (null) – otherwise
                    // swiping through a list would change values by accident.
                    val firstUp = withTimeoutOrNull(FIRST_DELAY_MS) { waitForUpOrCancellation() ?: CANCELLED }
                    when {
                        firstUp === CANCELLED -> return@awaitEachGesture
                        firstUp != null -> { step(); return@awaitEachGesture }
                    }
                    // Held: repeat, accelerating, until the finger lifts or the gesture is cancelled
                    var interval = START_INTERVAL_MS
                    while (true) {
                        if (active) step()
                        val released = withTimeoutOrNull(interval) { waitForUpOrCancellation() ?: CANCELLED }
                        if (released != null) break
                        interval = (interval * ACCELERATION).toLong().coerceAtLeast(MIN_INTERVAL_MS)
                    }
                }
            },
    ) {
        Box(Modifier.indication(focus, LocalIndication.current).padding(contentPadding), contentAlignment = Alignment.Center) { content() }
    }
}
