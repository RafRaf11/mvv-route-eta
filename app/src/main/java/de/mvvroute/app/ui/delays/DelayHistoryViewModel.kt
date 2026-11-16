package de.mvvroute.app.ui.delays

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mvvroute.app.data.repository.DelayHistoryRepository
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.domain.model.DelayHistory
import de.mvvroute.app.domain.model.DelayStats
import de.mvvroute.app.domain.model.PreferredRoute
import kotlinx.coroutines.launch

class DelayHistoryViewModel(
    private val routeId: Long,
    private val routeRepository: PreferredRouteRepository,
    private val delayHistoryRepository: DelayHistoryRepository,
    private val gtfsSyncRepository: GtfsSyncRepository,
) : ViewModel() {

    var route by mutableStateOf<PreferredRoute?>(null)
        private set
    var routeStats by mutableStateOf(DelayStats.EMPTY)
        private set
    var legStats by mutableStateOf<Map<Long, DelayStats>>(emptyMap())
        private set
    var lineColors by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var isLoading by mutableStateOf(true)
        private set

    init {
        viewModelScope.launch {
            lineColors = gtfsSyncRepository.lineColors()
            load()
        }
    }

    private suspend fun load() {
        val current = routeRepository.getRoute(routeId)
        route = current
        val observations = current?.let { delayHistoryRepository.observationsFor(it) }.orEmpty()
        routeStats = DelayHistory.forRoute(observations)
        legStats = DelayHistory.byLeg(observations)
        isLoading = false
    }

    /** Forgets everything recorded. The next look at the route starts the history again. */
    fun clear() {
        viewModelScope.launch {
            delayHistoryRepository.clear()
            load()
        }
    }
}
