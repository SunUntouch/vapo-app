package sunny.app.sb.vapo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit

/** Strings of the active language; provided by [VapoApp] from the settings. */
val LocalStrings = staticCompositionLocalOf<Strings> { En }

/** Temperature unit for display and input; provided by [VapoApp] from settings and device. */
val LocalTempUnit = staticCompositionLocalOf { TempUnit.Celsius }

/**
 * True in the desktop app (inbox/vapo-app#148): settings that only do something on a phone (widgets, tile, shortcuts, voice, watch,
 * screen) are left out, and texts do not speak of vibration or the phone.
 */
val LocalOnPc = staticCompositionLocalOf { false }

/** Shortcut for composables: `val s = strings`. */
val strings: Strings
    @Composable @ReadOnlyComposable get() = LocalStrings.current
