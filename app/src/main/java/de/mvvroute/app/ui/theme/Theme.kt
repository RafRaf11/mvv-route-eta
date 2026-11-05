package de.mvvroute.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import de.mvvroute.app.data.preferences.ThemeMode

private val LightColors = lightColorScheme(
    primary = MvvGreen,
    onPrimary = MvvNavy,
    primaryContainer = MvvGreenContainerLight,
    onPrimaryContainer = MvvNavy,
    secondary = MvvNavy,
    onSecondary = Color.White,
    secondaryContainer = MvvNavyContainerLight,
    onSecondaryContainer = MvvNavy,
    background = Color.White,
    onBackground = MvvNavy,
    surface = Color.White,
    onSurface = MvvNavy,
    surfaceVariant = MvvInactiveGray,
    onSurfaceVariant = Color(0xFF5B6B75),
    outline = Color(0xFF7D93A0),
)

private val DarkColors = darkColorScheme(
    primary = MvvGreen,
    onPrimary = MvvNavy,
    primaryContainer = MvvNavy,
    onPrimaryContainer = MvvGreen,
    secondary = MvvGreen,
    onSecondary = MvvNavy,
    secondaryContainer = MvvSurfaceVariantDark,
    onSecondaryContainer = MvvGreen,
    background = MvvBackgroundDark,
    onBackground = Color.White,
    surface = MvvSurfaceDark,
    onSurface = Color.White,
    surfaceVariant = MvvSurfaceVariantDark,
    onSurfaceVariant = Color(0xFFA9BAC5),
    outline = Color(0xFF6E8392),
)

/**
 * MVV-App's own colors (not Android's per-device dynamic/Material-You palette): this app's whole
 * point is to look like the official MVV-App, which has a fixed brand identity, not one that
 * should shift with the user's wallpaper. [themeMode] only chooses between this app's own light
 * and dark variants (both built from the same green/navy brand colors) - it never adopts a
 * generic, unbranded dark palette.
 */
@Composable
fun MvvRouteTheme(themeMode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val useDarkColors = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = if (useDarkColors) DarkColors else LightColors
    MaterialTheme(colorScheme = colorScheme, content = content)
}
