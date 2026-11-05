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

class SettingsViewModel(
    private val gtfsSyncRepository: GtfsSyncRepository,
    private val themePreferences: ThemePreferences,
) : ViewModel() {

    val themeMode: StateFlow<ThemeMode> = themePreferences.themeMode

    fun setThemeMode(mode: ThemeMode) = themePreferences.setThemeMode(mode)

    var isRefreshing by mutableStateOf(false)
    var statusText by mutableStateOf("Checking for local timetable data…")
    /** Live step description while [isRefreshing] is true; irrelevant once it's false. */
    var progressText by mutableStateOf("")
    var errorMessage by mutableStateOf<String?>(null)

    init {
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
