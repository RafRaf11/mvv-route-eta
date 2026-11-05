package de.mvvroute.app.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mvvroute.app.data.repository.GtfsSyncRepository
import java.time.LocalDate
import kotlinx.coroutines.launch

class SettingsViewModel(private val gtfsSyncRepository: GtfsSyncRepository) : ViewModel() {

    var isRefreshing by mutableStateOf(false)
    var statusText by mutableStateOf("Checking for local timetable data…")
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
                val info = gtfsSyncRepository.refreshFeed()
                statusText = "MVV feed v${info.version}, valid ${info.startDate} to ${info.endDate}. Imported just now."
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
}
