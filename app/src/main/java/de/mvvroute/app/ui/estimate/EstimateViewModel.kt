package de.mvvroute.app.ui.estimate

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mvvroute.app.data.repository.EstimationRepository
import de.mvvroute.app.data.repository.LegStopDetail
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.domain.model.LegTransfer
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
    /** What each leg's trip calls at, aligned by index with the current result's leg estimates. */
    var legStopDetails by mutableStateOf<List<LegStopDetail?>>(emptyList())
    /** The gaps between consecutive legs - one fewer than there are legs. */
    var legTransfers by mutableStateOf<List<LegTransfer>>(emptyList())

    init {
        viewModelScope.launch {
            route = routeRepository.getRoute(routeId)
            lineColors = gtfsSyncRepository.lineColors()
            estimateNow()
        }
    }

    fun estimateNow() {
        val currentRoute = route ?: return
        viewModelScope.launch {
            isLoading = true
            val estimateResult = estimationRepository.estimateNow(currentRoute, useLiveData)
            result = estimateResult
            // The map follows whichever trips were actually picked for this estimate (schedule
            // can differ by time of day), not just the route's fixed board/alight stops.
            val mapResult = (estimateResult as? RouteEstimateResult.Success)
                ?.let { estimationRepository.mapDataFor(it.estimate) }
            mapData = mapResult?.mapData
            legStopDetails = mapResult?.stopDetailsPerLeg.orEmpty()
            legTransfers = (estimateResult as? RouteEstimateResult.Success)
                ?.let { estimationRepository.transfersFor(it.estimate) }
                .orEmpty()
            isLoading = false
        }
    }

    fun toggleLiveData(enabled: Boolean) {
        useLiveData = enabled
        estimateNow()
    }
}
