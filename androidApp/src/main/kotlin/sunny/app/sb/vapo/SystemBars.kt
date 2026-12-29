package sunny.app.sb.vapo

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import sunny.app.sb.vapo.settings.ThemeSettings
import sunny.app.sb.vapo.ui.isDark

/**
 * Clock, battery and navigation buttons stay readable on the app's own design: `enableEdgeToEdge` only looks at the design of
 * the phone, so with "Light" in the app on a dark phone they were white on white (inbox/vapo-app#154).
 */
@Composable
fun ComponentActivity.SystemBarIcons(theme: ThemeSettings) {
    val dark = theme.isDark()
    SideEffect {
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}
