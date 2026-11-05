package de.mvvroute.app.ui.routeedit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.mvvroute.app.data.gtfs.StationStop

/** Mutable Compose state for one leg being edited; each leg manages its own stop-search state. */
class LegDraft(
    boardStopId: String = "",
    boardStopName: String = "",
    lineShortName: String = "",
    alightStopId: String = "",
    alightStopName: String = "",
    minTransferMinutes: Int = 0,
) {
    var boardStopId by mutableStateOf(boardStopId)
    var boardStopName by mutableStateOf(boardStopName)
    var lineShortName by mutableStateOf(lineShortName)
    var alightStopId by mutableStateOf(alightStopId)
    var alightStopName by mutableStateOf(alightStopName)
    var minTransferMinutes by mutableStateOf(minTransferMinutes)

    var boardQuery by mutableStateOf(boardStopName)
    var alightQuery by mutableStateOf(alightStopName)
    var boardResults by mutableStateOf<List<StationStop>>(emptyList())
    var alightResults by mutableStateOf<List<StationStop>>(emptyList())

    /** Every line that serves [boardStopId], fetched once when the board stop is chosen. */
    var availableLines by mutableStateOf<List<String>>(emptyList())

    /** [availableLines] filtered by what's currently typed in the line field. */
    var lineResults by mutableStateOf<List<String>>(emptyList())

    val isComplete: Boolean
        get() = boardStopId.isNotBlank() && alightStopId.isNotBlank() && lineShortName.isNotBlank()
}
