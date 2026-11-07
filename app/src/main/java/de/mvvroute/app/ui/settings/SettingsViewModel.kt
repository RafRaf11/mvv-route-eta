package de.mvvroute.app.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mvvroute.app.data.preferences.ThemeMode
import de.mvvroute.app.data.preferences.ThemePreferences
import de.mvvroute.app.data.repository.GtfsRefreshProgress
import de.mvvroute.app.data.repository.GtfsRefreshResult
import de.mvvroute.app.data.repository.GtfsSyncRepository
import java.time.LocalDate
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import de.mvvroute.app.data.repository.SavedPlaceRepository
import de.mvvroute.app.data.repository.StopSearchRepository
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.SavedPlace

/** Address search asks MVG over the network, so wait for a pause in typing first. */
private const val ADDRESS_SEARCH_DEBOUNCE_MILLIS = 350L

class SettingsViewModel(
    private val gtfsSyncRepository: GtfsSyncRepository,
    private val themePreferences: ThemePreferences,
    private val savedPlaceRepository: SavedPlaceRepository? = null,
    private val stopSearchRepository: StopSearchRepository? = null,
) : ViewModel() {

    // Saved places: the list, and the "add a place" form.
    var savedPlaces by mutableStateOf<List<SavedPlace>>(emptyList())
        private set
    var newPlaceName by mutableStateOf("")
    var newPlaceQuery by mutableStateOf("")
    var newPlaceAddress by mutableStateOf<RouteEndpoint?>(null)
        private set
    var newPlaceResults by mutableStateOf<List<RouteEndpoint>>(emptyList())
        private set
    private var placeSearch: Job? = null

    fun onNewPlaceQueryChanged(query: String) {
        newPlaceQuery = query
        newPlaceAddress = null
        placeSearch?.cancel()
        placeSearch = viewModelScope.launch {
            delay(ADDRESS_SEARCH_DEBOUNCE_MILLIS)
            newPlaceResults = stopSearchRepository?.searchAddresses(query).orEmpty()
        }
    }

    fun selectNewPlaceAddress(endpoint: RouteEndpoint) {
        placeSearch?.cancel()
        newPlaceAddress = endpoint
        newPlaceQuery = endpoint.label
        newPlaceResults = emptyList()
    }

    val canAddPlace: Boolean get() = newPlaceName.isNotBlank() && newPlaceAddress != null

    fun addPlace() {
        val address = newPlaceAddress ?: return
        val repository = savedPlaceRepository ?: return
        if (newPlaceName.isBlank()) return
        val name = newPlaceName
        viewModelScope.launch { repository.add(name, address.label, address.lat, address.lon) }
        newPlaceName = ""
        newPlaceQuery = ""
        newPlaceAddress = null
    }

    fun deletePlace(place: SavedPlace) {
        viewModelScope.launch { savedPlaceRepository?.delete(place.id) }
    }

    val themeMode: StateFlow<ThemeMode> = themePreferences.themeMode

    fun setThemeMode(mode: ThemeMode) = themePreferences.setThemeMode(mode)

    var isRefreshing by mutableStateOf(false)
    var statusText by mutableStateOf("Checking for local timetable data…")
    /** Live step description while [isRefreshing] is true; irrelevant once it's false. */
    var progressText by mutableStateOf("")
    var errorMessage by mutableStateOf<String?>(null)

    init {
        savedPlaceRepository?.let { repository ->
            viewModelScope.launch { repository.observe().collect { savedPlaces = it } }
        }
        viewModelScope.launch {
            val meta = gtfsSyncRepository.feedMeta()
            statusText = meta?.let(::describe) ?: "No timetable data yet."
        }
    }

    fun refresh() {
        isRefreshing = true
        errorMessage = null
        viewModelScope.launch {
            try {
                val result = gtfsSyncRepository.refreshFeed { progress -> progressText = describe(progress) }
                statusText = when (result) {
                    is GtfsRefreshResult.Updated ->
                        "MVV feed v${result.feedInfo.version}, valid ${result.feedInfo.startDate} to " +
                            "${result.feedInfo.endDate}. Imported just now."
                    is GtfsRefreshResult.UpToDate ->
                        "MVV feed v${result.feedInfo.version}, valid ${result.feedInfo.startDate} to " +
                            "${result.feedInfo.endDate}. Already up to date - nothing to download."
                }
            } catch (e: Exception) {
                errorMessage = "Update failed: ${e.message ?: e::class.simpleName}"
            } finally {
                isRefreshing = false
            }
        }
    }

    private fun describe(meta: de.mvvroute.app.data.db.entities.FeedMetaEntity): String {
        val start = LocalDate.ofEpochDay(meta.startDateEpochDay)
        val end = LocalDate.ofEpochDay(meta.endDateEpochDay)
        return "MVV feed v${meta.version}, valid $start to $end."
    }

    private fun describe(progress: GtfsRefreshProgress): String = when (progress) {
        GtfsRefreshProgress.CHECKING -> "Checking for a newer timetable…"
        GtfsRefreshProgress.DOWNLOADING -> "Downloading timetable (this can take a minute)…"
        GtfsRefreshProgress.IMPORTING_STATIONS -> "Importing stations and lines…"
        GtfsRefreshProgress.MATCHING_ROUTES -> "Matching your saved routes…"
    }
}
