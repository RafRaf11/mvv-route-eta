package de.mvvroute.app.ui.routelist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.domain.model.PreferredRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class RouteListViewModel(
    private val routeRepository: PreferredRouteRepository,
    private val gtfsSyncRepository: GtfsSyncRepository,
) : ViewModel() {

    val routes: StateFlow<List<PreferredRoute>> = routeRepository.observeRoutes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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

    fun deleteRoute(route: PreferredRoute) {
        viewModelScope.launch { routeRepository.deleteRoute(route) }
    }
}
