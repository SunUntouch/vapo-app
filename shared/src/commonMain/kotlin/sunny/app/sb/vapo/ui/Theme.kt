package sunny.app.sb.vapo.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.settings.ThemeSettings
import sunny.app.sb.vapo.ui.theme.LocalStatusColors
import sunny.app.sb.vapo.ui.theme.LocalVapoShapes
import sunny.app.sb.vapo.ui.theme.LocalVapoTypography
import sunny.app.sb.vapo.ui.theme.StatusColors
import sunny.app.sb.vapo.ui.theme.VapoShapes
import sunny.app.sb.vapo.ui.theme.VapoTypography
import sunny.app.sb.vapo.ui.theme.buildColorScheme
import sunny.app.sb.vapo.ui.theme.buildStatusColors
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.ui.theme.vapoMaterialTypography

/**
 * Provides the "Material You" color scheme (from the wallpaper) on Android 12+.
 * Passed in by the platform; null = not available (e.g. desktop).
 */
typealias DynamicColorProvider = (dark: Boolean) -> ColorScheme

/** The app shows its dark design: chosen, or by the system. */
@Composable
@ReadOnlyComposable
fun ThemeSettings.isDark(): Boolean = when (mode) {
    ThemeMode.System -> isSystemInDarkTheme()
    ThemeMode.Light -> false
    ThemeMode.Dark -> true
}

/**
 * App theme based on [ThemeSettings]:
 * - color scheme from the three seed colors (or Material You, if chosen and available)
 * - light/dark/system, optionally pure black and high contrast
 * - fixed status colors (heat, ready, air, warn), harmonized with the palette
 * - corner radius for all Material components and connected groups
 * - additional font factor (multiplied with the system font size)
 * - Material 3 Expressive motion (springs for shape changes)
 *
 * The additional tokens are read through the [VapoTheme] object. See docs/design-system.md.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun VapoTheme(
    settings: ThemeSettings = ThemeSettings(),
    dynamicColors: DynamicColorProvider? = null,
    content: @Composable () -> Unit,
) {
    val dark = settings.isDark()
    val dynamic = settings.dynamicColor && dynamicColors != null
    val scheme = if (dynamic) {
        dynamicColors(dark).let { if (dark && settings.pureBlack) it.copy(background = Black, surface = Black) else it }
    } else {
        buildColorScheme(settings, dark)
    }
    // Status colors keep their hue; they only lean towards the palette (wallpaper color with Material You)
    val seed = if (dynamic) scheme.primary else parseHexColor(settings.primary)
    val status = buildStatusColors(seed, dark, settings.highContrast && !dynamic)
    val shapes = VapoShapes(settings.cornerRadius)

    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * settings.fontScale.coerceIn(0.7f, 1.6f)),
        LocalStatusColors provides status,
        LocalVapoShapes provides shapes,
        LocalVapoTypography provides VapoTypography(),
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            shapes = shapes.material(),
            typography = vapoMaterialTypography(),
            content = content,
        )
    }
}

/** The design tokens that go beyond [androidx.compose.material3.MaterialTheme]. */
object VapoTheme {
    /** Colors of the device states. */
    val status: StatusColors
        @Composable @ReadOnlyComposable get() = LocalStatusColors.current

    /** Corner radii derived from the corner setting. */
    val shapes: VapoShapes
        @Composable @ReadOnlyComposable get() = LocalVapoShapes.current

    /** Text styles the Material scale does not have. */
    val typography: VapoTypography
        @Composable @ReadOnlyComposable get() = LocalVapoTypography.current
}

private val Black = androidx.compose.ui.graphics.Color.Black
