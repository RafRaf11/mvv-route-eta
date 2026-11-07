package de.mvvroute.app.data.preferences

import androidx.core.content.edit
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

private const val PREFS_NAME = "mvv_route_prefs"
private const val KEY_THEME_MODE = "theme_mode"
private const val KEY_DARK_MAP = "dark_map"

/**
 * Persists the user's manual light/dark/system theme choice from Settings. Separate from MVV's
 * own brand colors (green/navy), which this app deliberately keeps fixed regardless of theme -
 * see [de.mvvroute.app.ui.theme.MvvRouteTheme]'s kdoc.
 */
class ThemePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(readStoredMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode

    private val _darkMap = MutableStateFlow(prefs.getBoolean(KEY_DARK_MAP, true))
    /** Darken the map in dark mode (Settings > Appearance). On by default. */
    val darkMap: StateFlow<Boolean> = _darkMap

    fun setDarkMap(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_DARK_MAP, enabled) }
        _darkMap.value = enabled
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit { putString(KEY_THEME_MODE, mode.name) }
        _themeMode.value = mode
    }

    private fun readStoredMode(): ThemeMode =
        prefs.getString(KEY_THEME_MODE, null)
            ?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
            ?: ThemeMode.SYSTEM
}
