package de.mvvroute.app.ui.routelist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mvvroute.app.data.preferences.RecentRoutePreferences
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.domain.model.PreferredRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class RouteListViewModel(
    private val routeRepository: PreferredRouteRepository,
    private val gtfsSyncRepository: GtfsSyncRepository,
    private val recentRoutePreferences: RecentRoutePreferences,
    /** Called after a pin changes, so the home-screen widget can follow the new favourite. */
    private val onFavouritesChanged: () -> Unit = {},
) : ViewModel() {

    val routes: StateFlow<List<PreferredRoute>> = routeRepository.observeRoutes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * The routes opened most recently, in that order. Ids of routes that have since been deleted
     * simply drop out, so a stale id never shows up as a missing row.
     */
    val recentRoutes: StateFlow<List<PreferredRoute>> =
        combine(routeRepository.observeRoutes(), recentRoutePreferences.recentRouteIds) { routes, recentIds ->
            recentIds.mapNotNull { id -> routes.firstOrNull { it.id == id } }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun markRouteOpened(route: PreferredRoute) = recentRoutePreferences.markOpened(route.id)

    private val _hasTimetable = MutableStateFlow(true)
    val hasTimetable: StateFlow<Boolean> = _hasTimetable

    private val _lineColors = MutableStateFlow<Map<String, String>>(emptyMap())
    val lineColors: StateFlow<Map<String, String>> = _lineColors

    init {
        viewModelScope.launch {
            _hasTimetable.value = gtfsSyncRepository.hasLocalFeed()
            _lineColors.value = gtfsSyncRepository.lineColors()
        }
    }

    fun togglePinned(route: PreferredRoute) {
        viewModelScope.launch {
            routeRepository.setPinned(route.id, !route.pinned)
            onFavouritesChanged()
        }
    }

    fun deleteRoute(route: PreferredRoute) {
        viewModelScope.launch { routeRepository.deleteRoute(route) }
    }
}
