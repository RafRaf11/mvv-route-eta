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
import de.mvvroute.app.R
import de.mvvroute.app.ui.Strings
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
    private val strings: Strings = Strings { id, _ -> "#$id" },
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
            strings.get(R.string.settings_backup_exported)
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
            listOfNotNull(
                strings.get(
                    R.string.settings_backup_imported,
                    strings.quantity(R.plurals.settings_backup_routes, summary.routesAdded),
                    strings.quantity(R.plurals.settings_backup_places, summary.placesAdded),
                ),
                summary.routesSkipped.takeIf { it > 0 }?.let { strings.get(R.string.settings_backup_skipped, it) },
                summary.unmatchedLines.takeIf { it.isNotEmpty() }
                    ?.let { strings.get(R.string.settings_backup_unmatched, it.joinToString(", ")) },
            ).joinToString(" ")
        }
    }

    private fun runBackup(work: suspend () -> String) {
        isBackupBusy = true
        backupMessage = null
        viewModelScope.launch {
            backupMessage = try {
                work()
            } catch (e: BackupFormatException) {
                strings.get(if (e.newerVersion) R.string.settings_backup_newer else R.string.settings_backup_not_a_backup)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                strings.get(R.string.settings_backup_failed, e.message ?: e::class.simpleName.orEmpty())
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

    val darkMap: StateFlow<Boolean> = themePreferences.darkMap

    fun setDarkMap(enabled: Boolean) = themePreferences.setDarkMap(enabled)

    var isRefreshing by mutableStateOf(false)
    var statusText by mutableStateOf(strings.get(R.string.settings_timetable_checking))
    /** Live step description while [isRefreshing] is true; irrelevant once it's false. */
    var progressText by mutableStateOf("")
    var errorMessage by mutableStateOf<String?>(null)
    /** "Downloaded 12 days ago", plus a warning when it is running out. */
    var ageText by mutableStateOf<String?>(null)

    init {
        savedPlaceRepository?.let { repository ->
            viewModelScope.launch { repository.observe().collect { savedPlaces = it } }
        }
        viewModelScope.launch {
            val meta = gtfsSyncRepository.feedMeta()
            statusText = meta?.let(::describe) ?: strings.get(R.string.settings_timetable_none)
            ageText = gtfsSyncRepository.timetableAge()?.let(::describeAge)
        }
    }

    fun refresh() {
        isRefreshing = true
        errorMessage = null
        viewModelScope.launch {
            try {
                val result = gtfsSyncRepository.refreshFeed { progress -> progressText = describe(progress) }
                statusText = when (result) {
                    is GtfsRefreshResult.Updated -> strings.get(
                        R.string.settings_timetable_imported,
                        result.feedInfo.version,
                        result.feedInfo.startDate.toString(),
                        result.feedInfo.endDate.toString(),
                    )
                    is GtfsRefreshResult.UpToDate -> strings.get(
                        R.string.settings_timetable_up_to_date,
                        result.feedInfo.version,
                        result.feedInfo.startDate.toString(),
                        result.feedInfo.endDate.toString(),
                    )
                }
                ageText = gtfsSyncRepository.timetableAge()?.let(::describeAge)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = strings.get(R.string.settings_timetable_failed, e.message ?: e::class.simpleName.orEmpty())
            } finally {
                isRefreshing = false
            }
        }
    }

    private fun describe(meta: de.mvvroute.app.data.db.entities.FeedMetaEntity): String {
        val start = LocalDate.ofEpochDay(meta.startDateEpochDay)
        val end = LocalDate.ofEpochDay(meta.endDateEpochDay)
        return strings.get(R.string.settings_timetable_status, meta.version, start.toString(), end.toString())
    }

    private fun describeAge(age: de.mvvroute.app.domain.model.TimetableAge): String {
        val downloaded = if (age.daysSinceDownload == 0L) {
            strings.get(R.string.settings_timetable_downloaded_today)
        } else {
            strings.quantity(R.plurals.settings_timetable_downloaded_days, age.daysSinceDownload.toInt())
        }
        val warning = when (age.status) {
            de.mvvroute.app.domain.model.TimetableAge.Status.EXPIRED ->
                strings.get(R.string.timetable_expired, age.endDate.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.")))
            de.mvvroute.app.domain.model.TimetableAge.Status.ENDING_SOON ->
                strings.quantity(R.plurals.timetable_ending, age.daysLeft.toInt() + 1)
            de.mvvroute.app.domain.model.TimetableAge.Status.CURRENT -> null
        }
        return listOfNotNull(downloaded, warning).joinToString(" ")
    }

    private fun describe(progress: GtfsRefreshProgress): String = when (progress) {
        GtfsRefreshProgress.CHECKING -> strings.get(R.string.settings_progress_checking)
        GtfsRefreshProgress.DOWNLOADING -> strings.get(R.string.settings_progress_downloading)
        GtfsRefreshProgress.IMPORTING_STATIONS -> strings.get(R.string.settings_progress_importing)
        GtfsRefreshProgress.MATCHING_ROUTES -> strings.get(R.string.settings_progress_matching)
    }
}
