package de.mvvroute.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import de.mvvroute.app.R

enum class BottomTab { ROUTES, SETTINGS }

/** Bottom tab bar styled like the MVV-App's own, following the current theme (white in light mode, the dark surface color in dark mode) rather than a color fixed to light mode. */
@Composable
fun MvvBottomNavBar(selected: BottomTab, onSelect: (BottomTab) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationBarItem(
            selected = selected == BottomTab.ROUTES,
            onClick = { onSelect(BottomTab.ROUTES) },
            icon = { Icon(Icons.Filled.Home, contentDescription = null) },
            label = { Text(stringResource(R.string.nav_routes)) },
            colors = mvvNavItemColors(),
        )
        NavigationBarItem(
            selected = selected == BottomTab.SETTINGS,
            onClick = { onSelect(BottomTab.SETTINGS) },
            icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
            label = { Text(stringResource(R.string.nav_settings)) },
            colors = mvvNavItemColors(),
        )
    }
}

@Composable
private fun mvvNavItemColors() = NavigationBarItemDefaults.colors(
    // onPrimaryContainer is the color actually designed to contrast with primaryContainer; using
    // onPrimary here was a bug - in dark mode both primaryContainer and onPrimary resolve to the
    // same navy, making the selected tab's icon/label invisible against its own indicator pill.
    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
    selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
)
