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
import java.time.LocalDateTime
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
    /** Set when "earlier" found nothing, so the screen can say so instead of appearing to ignore the tap. */
    var noEarlierConnection by mutableStateOf(false)

    init {
        viewModelScope.launch {
            route = routeRepository.getRoute(routeId)
            lineColors = gtfsSyncRepository.lineColors()
            estimateNow()
        }
    }

    fun estimateNow() = runEstimate { route -> estimationRepository.estimateNow(route, useLiveData) }

    /** The next connection after the one on screen. */
    fun showLater() {
        val reference = currentDeparture() ?: return
        runEstimate { route -> estimationRepository.estimateLaterThan(route, useLiveData, reference) }
    }

    /** The connection before the one on screen, if the timetable has one. */
    fun showEarlier() {
        val reference = currentDeparture() ?: return
        runEstimate { route -> estimationRepository.estimateEarlierThan(route, useLiveData, reference) }
    }

    /**
     * Anchored on the *scheduled* departure rather than the live one: stepping from a delayed
     * time would skip over connections that leave in between.
     */
    private fun currentDeparture(): LocalDateTime? =
        (result as? RouteEstimateResult.Success)?.estimate?.scheduledDeparture

    private fun runEstimate(estimate: suspend (PreferredRoute) -> RouteEstimateResult?) {
        val currentRoute = route ?: return
        viewModelScope.launch {
            isLoading = true
            noEarlierConnection = false
            val estimateResult = estimate(currentRoute)
            if (estimateResult == null) {
                // Only "nothing earlier exists" returns null; keep what's on screen and say so.
                noEarlierConnection = true
                isLoading = false
                return@launch
            }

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
