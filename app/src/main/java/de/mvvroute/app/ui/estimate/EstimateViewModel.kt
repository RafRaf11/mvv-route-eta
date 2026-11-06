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
import kotlinx.coroutines.Job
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
    /** True while the map and per-leg stop lists are still being resolved, after the times are already on screen. */
    var isLoadingDetails by mutableStateOf(false)

    private var estimateJob: Job? = null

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
        // A new search supersedes whatever is still in flight, so a slow detail load from the
        // previous one can't land late and overwrite the new result's map and stops.
        estimateJob?.cancel()
        estimateJob = viewModelScope.launch {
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
            val success = estimateResult as? RouteEstimateResult.Success
            // Drop the previous estimate's map and stops rather than leaving them on screen
            // describing a connection that is no longer shown.
            mapData = null
            legStopDetails = emptyList()
            // Cheap - cached station rows, no file or network work - so it comes with the times.
            legTransfers = success?.let { estimationRepository.transfersFor(it.estimate) }.orEmpty()
            // The times are what the screen is for, and they're ready now. Everything below needs
            // a pass over the ~260MB stop_times.txt plus network lookups for the line geometry,
            // which is far too slow to hold the whole screen on.
            isLoading = false

            if (success != null) {
                isLoadingDetails = true
                try {
                    val mapResult = estimationRepository.mapDataFor(success.estimate)
                    mapData = mapResult.mapData
                    legStopDetails = mapResult.stopDetailsPerLeg
                } finally {
                    isLoadingDetails = false
                }
            }
        }
    }

    fun toggleLiveData(enabled: Boolean) {
        useLiveData = enabled
        estimateNow()
    }
}
