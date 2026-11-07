package de.mvvroute.app.widget

import android.content.Context
import androidx.core.content.edit

/**
 * Which route each single-route widget shows, by its app widget id. A widget with no entry
 * (placed before routes could be chosen, or set to "first favourite") follows the first
 * pinned route.
 */
class WidgetRouteStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("route_widgets", Context.MODE_PRIVATE)

    /** The chosen route id, or null to follow the first pinned route. */
    fun routeFor(appWidgetId: Int): Long? =
        prefs.getLong(key(appWidgetId), FOLLOW_FIRST_PINNED).takeIf { it != FOLLOW_FIRST_PINNED }

    fun hasChoice(appWidgetId: Int): Boolean = prefs.contains(key(appWidgetId))

    /** [routeId] null means "follow the first pinned route". */
    fun set(appWidgetId: Int, routeId: Long?) {
        prefs.edit { putLong(key(appWidgetId), routeId ?: FOLLOW_FIRST_PINNED) }
    }

    fun remove(appWidgetIds: IntArray) {
        prefs.edit { appWidgetIds.forEach { remove(key(it)) } }
    }

    private fun key(appWidgetId: Int) = "route_$appWidgetId"

    private companion object {
        const val FOLLOW_FIRST_PINNED = -1L
    }
}
