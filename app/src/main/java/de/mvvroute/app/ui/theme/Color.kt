package de.mvvroute.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * MVV-App's brand palette. The core values were pixel-sampled directly from real screenshots of
 * the official MVV-App (verified, not approximated):
 *  - [MvvGreen] (header/button background) and [MvvNavy] (text/icon/accent) from the search and
 *    journey-results screens.
 *  - [MvvInactiveGray] from an unselected tab chip.
 *  - The line-badge colors in [de.mvvroute.app.ui.components.LineColors] similarly.
 */
val MvvGreen = Color(0xFFC0D101)
val MvvNavy = Color(0xFF00355C)
val MvvInactiveGray = Color(0xFFE8E8E8)
val MvvGreenContainerLight = Color(0xFFEFF4C2)
val MvvNavyContainerLight = Color(0xFFD9E3EA)

val MvvBackgroundDark = Color(0xFF0B1E2C)
val MvvSurfaceDark = Color(0xFF122636)
val MvvSurfaceVariantDark = Color(0xFF223748)

// Line-badge fallback colors - see de.mvvroute.app.ui.components.LineColors for sourcing notes.
val MvvUBahnBlue = Color(0xFF0065AE)
val MvvSBahnGreen = Color(0xFF408335)
val MvvGenericTransferGray = Color(0xFF9E9E9E)
val MvvBusOrangeDefault = Color(0xFFEC6726)
