package de.mvvroute.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import de.mvvroute.app.data.preferences.ThemeMode

private val LightColors = lightColorScheme(
    primary = MvvBlueLight,
    onPrimary = Color.White,
    primaryContainer = MvvBlueContainerLight,
    onPrimaryContainer = MvvOnBlueContainerLight,
    secondary = MvvBlueLight,
    onSecondary = Color.White,
    secondaryContainer = MvvBlueContainerLight,
    onSecondaryContainer = MvvOnBlueContainerLight,
    background = MvvBackgroundLight,
    onBackground = MvvOnSurfaceLight,
    surface = MvvBackgroundLight,
    onSurface = MvvOnSurfaceLight,
    surfaceVariant = MvvSurfaceContainerLight,
    onSurfaceVariant = MvvOnSurfaceVariantLight,
    surfaceContainer = MvvSurfaceContainerLight,
    surfaceContainerLow = Color(0xFFF3F3FA),
    surfaceContainerHigh = Color(0xFFE7E8EE),
    outline = MvvOutlineLight,
    outlineVariant = MvvOutlineVariantLight,
    error = MvvErrorLight,
)

private val DarkColors = darkColorScheme(
    primary = MvvBlueDark,
    onPrimary = MvvOnBlueDark,
    primaryContainer = MvvBlueContainerDark,
    onPrimaryContainer = MvvOnBlueContainerDark,
    secondary = MvvBlueDark,
    onSecondary = MvvOnBlueDark,
    secondaryContainer = MvvSecondaryContainerDark,
    onSecondaryContainer = MvvOnBlueContainerDark,
    background = MvvBackgroundDark,
    onBackground = MvvOnSurfaceDark,
    surface = MvvSurfaceDark,
    onSurface = MvvOnSurfaceDark,
    surfaceVariant = MvvSurfaceContainerDark,
    onSurfaceVariant = MvvOnSurfaceVariantDark,
    surfaceContainer = MvvSurfaceContainerDark,
    surfaceContainerLow = Color(0xFF1E2128),
    surfaceContainerHigh = Color(0xFF2E3138),
    outline = MvvOutlineDark,
    outlineVariant = MvvOutlineVariantDark,
    error = MvvErrorDark,
)

/**
 * The MVV-App's own fixed colors (not Material You's wallpaper-derived palette), in a light and
 * a dark variant; [themeMode] only chooses between the two.
 */
@Composable
fun MvvRouteTheme(themeMode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val useDarkColors = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    CompactScale {
        MaterialTheme(colorScheme = if (useDarkColors) DarkColors else LightColors, typography = compactTypography(), content = content)
    }
}
