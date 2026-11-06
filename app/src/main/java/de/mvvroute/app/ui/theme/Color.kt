package de.mvvroute.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Colors sampled from screenshots of the current official MVV-App: a Material 3 tonal palette
 * built around a light blue, on near-black slate in dark mode. The old lime green is gone; green
 * only appears where the S-Bahn itself is green.
 */
// Dark
val MvvBlueDark = Color(0xFFAAC7FF)
val MvvOnBlueDark = Color(0xFF0A305F)
val MvvBlueContainerDark = Color(0xFF00458D)
val MvvOnBlueContainerDark = Color(0xFFD6E3FF)
val MvvBackgroundDark = Color(0xFF181C22)
val MvvSurfaceDark = Color(0xFF181C22)
val MvvSurfaceContainerDark = Color(0xFF272A31)
val MvvSecondaryContainerDark = Color(0xFF1C2A40)
val MvvOnSurfaceDark = Color(0xFFE0E2EC)
val MvvOnSurfaceVariantDark = Color(0xFFA9ABB4)
val MvvOutlineDark = Color(0xFF8E9099)
val MvvOutlineVariantDark = Color(0xFF5B5E66)
val MvvErrorDark = Color(0xFFFF897D)

// Light
val MvvBlueLight = Color(0xFF0058AA)
val MvvBlueContainerLight = Color(0xFFD6E3FF)
val MvvOnBlueContainerLight = Color(0xFF001B3E)
val MvvBackgroundLight = Color(0xFFF9F9FF)
val MvvSurfaceContainerLight = Color(0xFFEDEDF4)
val MvvOnSurfaceLight = Color(0xFF191C20)
val MvvOnSurfaceVariantLight = Color(0xFF44474E)
val MvvOutlineLight = Color(0xFF74777F)
val MvvOutlineVariantLight = Color(0xFFC4C6D0)
val MvvErrorLight = Color(0xFFBA1A1A)

/** Live time that is on schedule, the reference app's mint green. */
val MvvOnTime = Color(0xFF2FD6A0)

/** Warning amber for disruption notes, from the reference app's notice chips. */
val MvvWarning = Color(0xFFFFB342)
/** Disruption-note chip colors, sampled from the reference app's notice cards. */
val MvvWarningContainer = Color(0xFF4B3600)
val MvvWarningBorder = Color(0xFFDAA200)
val MvvOnWarningContainer = Color(0xFFFFDEA6)

// Line-badge fallback colors - see de.mvvroute.app.ui.components.LineColors for sourcing notes.
val MvvUBahnBlue = Color(0xFF0065AE)
val MvvSBahnGreen = Color(0xFF408335)
val MvvGenericTransferGray = Color(0xFF9E9E9E)
val MvvBusOrangeDefault = Color(0xFFEC6726)
