package de.mvvroute.app.data.preferences

import androidx.core.content.edit
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val PREFS_NAME = "mvv_route_recents"
private const val KEY_RECENTS = "recent_route_ids"
private const val MAX_RECENTS = 3

/**
 * Remembers which routes were opened most recently, so the list can surface them first.
 *
 * Deliberately *not* a Room column: the database uses `fallbackToDestructiveMigration`, so adding
 * one would bump the schema and wipe every saved route and the downloaded timetable with it. This
 * is throwaway UI state - losing it costs nothing, and keeping it here costs the user nothing.
 */
class RecentRoutePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Most recently opened first. */
    private val _recentRouteIds = MutableStateFlow(readStoredIds())
    val recentRouteIds: StateFlow<List<Long>> = _recentRouteIds

    fun markOpened(routeId: Long) {
        val updated = (listOf(routeId) + _recentRouteIds.value.filter { it != routeId }).take(MAX_RECENTS)
        prefs.edit { putString(KEY_RECENTS, updated.joinToString(",")) }
        _recentRouteIds.value = updated
    }

    private fun readStoredIds(): List<Long> =
        prefs.getString(KEY_RECENTS, null)
            ?.split(",")
            ?.mapNotNull { it.trim().toLongOrNull() }
            ?.take(MAX_RECENTS)
            .orEmpty()
}
