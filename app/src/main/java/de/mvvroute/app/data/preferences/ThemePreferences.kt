package de.mvvroute.app.data.preferences

import androidx.core.content.edit
import android.app.UiModeManager
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val PREFS_NAME = "mvv_route_prefs"
private const val KEY_DARK_MAP = "dark_map"

/** Whether the map follows the dark mode. The mode itself is in [de.mvvroute.app.Look]. */
class ThemePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _darkMap = MutableStateFlow(prefs.getBoolean(KEY_DARK_MAP, true))
    /** Darken the map in dark mode (Settings > Map). On by default. */
    val darkMap: StateFlow<Boolean> = _darkMap

    fun setDarkMap(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_DARK_MAP, enabled) }
        _darkMap.value = enabled
    }

    companion object {
        /** Up to 1.1.x the light/dark choice was kept here; it moves to where [de.mvvroute.app.Look] reads it. */
        fun moveOldChoice(context: Context) {
            val old = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val mode = when (old.getString("theme_mode", null)) { "LIGHT" -> UiModeManager.MODE_NIGHT_NO; "DARK" -> UiModeManager.MODE_NIGHT_YES; null -> return; else -> UiModeManager.MODE_NIGHT_AUTO }
            context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit { putInt("theme", mode) }
            old.edit { remove("theme_mode") }
        }
    }
}
