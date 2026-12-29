package sunny.app.sb.vapo.ui.theme

import androidx.compose.runtime.Composable

/**
 * True if the user switched animations off in the system ("remove animations"). Decorative motion
 * such as the pulsing glow or the wavy arc then stands still.
 */
@Composable
expect fun rememberReducedMotion(): Boolean
