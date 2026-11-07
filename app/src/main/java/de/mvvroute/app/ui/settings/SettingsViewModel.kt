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
import android.content.ContentResolver
import android.net.Uri
import de.mvvroute.app.data.backup.BackupFormatException
import de.mvvroute.app.data.backup.BackupRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import de.mvvroute.app.data.repository.SavedPlaceRepository
import de.mvvroute.app.data.repository.StopSearchRepository
import de.mvvroute.app.domain.model.AddressSuggestion
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.SavedPlace

/** Address search asks MVG over the network, so wait for a pause in typing first. */
private const val ADDRESS_SEARCH_DEBOUNCE_MILLIS = 350L

class SettingsViewModel(
    private val gtfsSyncRepository: GtfsSyncRepository,
    private val themePreferences: ThemePreferences,
    private val savedPlaceRepository: SavedPlaceRepository? = null,
    private val stopSearchRepository: StopSearchRepository? = null,
    private val backupRepository: BackupRepository? = null,
    private val widgetUpdater: () -> Unit = {},
    private val walkingPreferences: de.mvvroute.app.data.preferences.WalkingPreferences? = null,
) : ViewModel() {

    val walkingPace: StateFlow<de.mvvroute.app.domain.model.WalkingPace>? = walkingPreferences?.pace

    fun setWalkingPace(pace: de.mvvroute.app.domain.model.WalkingPace) {
        walkingPreferences?.setPace(pace)
        // The widgets' "leave by" times depend on it.
        widgetUpdater()
    }

    /** The outcome of the last export or import, shown under the buttons. */
    var backupMessage by mutableStateOf<String?>(null)
        private set
    var isBackupBusy by mutableStateOf(false)
        private set

    /** The name offered when saving a backup, e.g. "mvv-routes-2026-11-07.json". */
    val backupFileName: String get() = "mvv-routes-${LocalDate.now()}.json"

    fun exportTo(resolver: ContentResolver, uri: Uri) {
        val repository = backupRepository ?: return
        runBackup {
            val text = repository.exportJson()
            withContext(Dispatchers.IO) {
                resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: error("Couldn't open the file")
            }
            "Saved your routes and places to the backup file."
        }
    }

    fun importFrom(resolver: ContentResolver, uri: Uri) {
        val repository = backupRepository ?: return
        runBackup {
            val text = withContext(Dispatchers.IO) {
                resolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: error("Couldn't open the file")
            }
            val summary = repository.importJson(text)
            widgetUpdater()
            buildString {
                append("Imported ${summary.routesAdded} route(s)")
                if (summary.routesSkipped > 0) append(", skipped ${summary.routesSkipped} you already have")
                append(" and ${summary.placesAdded} place(s).")
                if (summary.unmatchedLines.isNotEmpty()) {
                    append(" Not in the current timetable: ${summary.unmatchedLines.joinToString(", ")}.")
                }
            }
        }
    }

    private fun runBackup(work: suspend () -> String) {
        isBackupBusy = true
        backupMessage = null
        viewModelScope.launch {
            backupMessage = try {
                work()
            } catch (e: BackupFormatException) {
                "That file isn't a backup from this app (${e.message})."
            } catch (e: Exception) {
                "Backup failed: ${e.message ?: e::class.simpleName}"
            } finally {
                isBackupBusy = false
            }
        }
    }

    // Saved places: the list, and the "add a place" form.
    var savedPlaces by mutableStateOf<List<SavedPlace>>(emptyList())
        private set
    var newPlaceName by mutableStateOf("")
    var newPlaceQuery by mutableStateOf("")
    var newPlaceAddress by mutableStateOf<RouteEndpoint?>(null)
        private set
    var newPlaceResults by mutableStateOf<List<AddressSuggestion>>(emptyList())
        private set
    /** The chosen address in full, with postcode: "Musterstraße 12, 80687 München". */
    private var newPlaceFullAddress: String? = null
    private var placeSearch: Job? = null

    fun onNewPlaceQueryChanged(query: String) {
        newPlaceQuery = query
        newPlaceAddress = null
        newPlaceFullAddress = null
        placeSearch?.cancel()
        placeSearch = viewModelScope.launch {
            delay(ADDRESS_SEARCH_DEBOUNCE_MILLIS)
            newPlaceResults = stopSearchRepository?.searchAddresses(query).orEmpty()
        }
    }

    fun selectNewPlaceAddress(suggestion: AddressSuggestion) {
        placeSearch?.cancel()
        newPlaceAddress = suggestion.endpoint
        newPlaceFullAddress = suggestion.fullAddress
        newPlaceQuery = suggestion.fullAddress ?: suggestion.endpoint.label
        newPlaceResults = emptyList()
    }

    val canAddPlace: Boolean get() = newPlaceName.isNotBlank() && newPlaceAddress != null

    fun addPlace() {
        val address = newPlaceAddress ?: return
        val repository = savedPlaceRepository ?: return
        if (newPlaceName.isBlank()) return
        val name = newPlaceName
        val fullAddress = newPlaceFullAddress ?: address.label
        viewModelScope.launch { repository.add(name, fullAddress, address.lat, address.lon) }
        newPlaceName = ""
        newPlaceQuery = ""
        newPlaceAddress = null
        newPlaceFullAddress = null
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
