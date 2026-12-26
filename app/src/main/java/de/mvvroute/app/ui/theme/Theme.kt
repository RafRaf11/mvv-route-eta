package de.mvvroute.app.ui.theme

import androidx.compose.runtime.Composable
import de.mvvroute.app.NightlineTheme

/** The colours the owner's apps share (Nightline.kt), at this app's dense scale. Light or dark comes from [de.mvvroute.app.Look]. */
@Composable
fun MvvRouteTheme(content: @Composable () -> Unit) {
    CompactScale { NightlineTheme(compactTypography(), content) }
}
