package de.mvvroute.app.ui.estimate

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mvvroute.app.data.repository.EstimationRepository
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.RouteMapData
import kotlinx.coroutines.launch

class EstimateViewModel(
    private val routeId: Long,
    private val routeRepository: PreferredRouteRepository,
    private val estimationRepository: EstimationRepository,
    private val gtfsSyncRepository: GtfsSyncRepository,
) : ViewModel() {

    var route by mutableStateOf<PreferredRoute?>(null)
    var result by mutableStateOf<RouteEstimateResult?>(null)
    var isLoading by mutableStateOf(false)
    var useLiveData by mutableStateOf(true)
    var lineColors by mutableStateOf<Map<String, String>>(emptyMap())
    var mapData by mutableStateOf<RouteMapData?>(null)

    init {
        viewModelScope.launch {
            val loadedRoute = routeRepository.getRoute(routeId)
            route = loadedRoute
            lineColors = gtfsSyncRepository.lineColors()
            if (loadedRoute != null) {
                mapData = estimationRepository.mapDataFor(loadedRoute)
            }
            estimateNow()
        }
    }

    fun estimateNow() {
        val currentRoute = route ?: return
        viewModelScope.launch {
            isLoading = true
            result = estimationRepository.estimateNow(currentRoute, useLiveData)
            isLoading = false
        }
    }

    fun toggleLiveData(enabled: Boolean) {
        useLiveData = enabled
        estimateNow()
    }
}
