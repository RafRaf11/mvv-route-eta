package de.mvvroute.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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
 * should shift with the user's wallpaper.
 */
@Composable
fun MvvRouteTheme(content: @Composable () -> Unit) {
    val colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors
    MaterialTheme(colorScheme = colorScheme, content = content)
}
