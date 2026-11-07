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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay

class RouteListViewModel(
    private val routeRepository: PreferredRouteRepository,
    private val gtfsSyncRepository: GtfsSyncRepository,
    private val recentRoutePreferences: RecentRoutePreferences,
    /** Called after a pin changes, so the home-screen widget can follow the new favourite. */
    private val onFavouritesChanged: () -> Unit = {},
) : ViewModel() {

    /** A route swiped away that can still be brought back with "Undo"; hidden from the lists. */
    private val _pendingDeletion = MutableStateFlow<PreferredRoute?>(null)
    val pendingDeletion: StateFlow<PreferredRoute?> = _pendingDeletion
    private var deletionJob: Job? = null
    /** Routes hidden until their deletion has gone through - the pending one and any committing. */
    private val hiddenIds = MutableStateFlow<Set<Long>>(emptySet())

    val routes: StateFlow<List<PreferredRoute>> =
        combine(routeRepository.observeRoutes(), hiddenIds) { routes, hidden -> routes.filter { it.id !in hidden } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * The routes opened most recently, in that order. Ids of routes that have since been deleted
     * simply drop out, so a stale id never shows up as a missing row.
     */
    val recentRoutes: StateFlow<List<PreferredRoute>> =
        combine(routes, recentRoutePreferences.recentRouteIds) { routes, recentIds ->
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

    /** Saves a new order from dragging; the widget's first favourite and shortcuts follow it. */
    fun saveOrder(routes: List<PreferredRoute>) {
        viewModelScope.launch {
            routeRepository.setOrder(routes.map { it.id })
            onFavouritesChanged()
        }
    }

    fun togglePinned(route: PreferredRoute) {
        viewModelScope.launch {
            routeRepository.setPinned(route.id, !route.pinned)
            onFavouritesChanged()
        }
    }

    /**
     * Swiped away: the route disappears at once but is only really deleted after
     * [UNDO_WINDOW_MILLIS], so "Undo" can bring it back with everything attached (favourite,
     * alerts, widget). A second deletion commits the first straight away.
     */
    fun requestDelete(route: PreferredRoute) {
        commitPendingDeletion()
        hiddenIds.value = hiddenIds.value + route.id
        _pendingDeletion.value = route
        deletionJob = viewModelScope.launch {
            delay(UNDO_WINDOW_MILLIS)
            commitPendingDeletion()
        }
    }

    fun undoDelete() {
        deletionJob?.cancel()
        deletionJob = null
        val route = _pendingDeletion.value ?: return
        _pendingDeletion.value = null
        hiddenIds.value = hiddenIds.value - route.id
    }

    private fun commitPendingDeletion() {
        deletionJob?.cancel()
        deletionJob = null
        val route = _pendingDeletion.value ?: return
        _pendingDeletion.value = null
        // Outlives the screen: leaving the list during the undo window still deletes it.
        deletionScope.launch {
            routeRepository.deleteRoute(route)
            onFavouritesChanged()
            hiddenIds.value = hiddenIds.value - route.id
        }
    }

    override fun onCleared() {
        commitPendingDeletion()
    }

    companion object {
        const val UNDO_WINDOW_MILLIS = 5_000L
        private val deletionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
