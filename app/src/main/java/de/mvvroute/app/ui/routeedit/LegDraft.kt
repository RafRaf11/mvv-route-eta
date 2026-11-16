package de.mvvroute.app.ui.routeedit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
    extraLines: List<String> = emptyList(),
) {
    var boardStopId by mutableStateOf(boardStopId)
    var boardStopName by mutableStateOf(boardStopName)
    var lineShortName by mutableStateOf(lineShortName)
    var alightStopId by mutableStateOf(alightStopId)
    var alightStopName by mutableStateOf(alightStopName)
    var minTransferMinutes by mutableStateOf(minTransferMinutes)

    /**
     * Further lines that serve this leg's hop just as well, so whichever comes first can be
     * taken. A list of its own rather than a second text field: it is edited a line at a time,
     * and each one has to be removable without retyping the rest.
     */
    val extraLines = mutableStateListOf<String>().also { it.addAll(extraLines) }

    /** Non-null while a further line is being picked; the text typed into that field so far. */
    var extraLineQuery by mutableStateOf<String?>(null)
    var extraLineResults by mutableStateOf<List<String>>(emptyList())

    var boardQuery by mutableStateOf(boardStopName)
    var alightQuery by mutableStateOf(alightStopName)
    var boardResults by mutableStateOf<List<StationStop>>(emptyList())
    var alightResults by mutableStateOf<List<StationStop>>(emptyList())

    /** Every line that serves [boardStopId], fetched once when the board stop is chosen. */
    var availableLines by mutableStateOf<List<String>>(emptyList())

    /** [availableLines] filtered by what's currently typed in the line field. */
    var lineResults by mutableStateOf<List<String>>(emptyList())

    /** Every line this leg accepts, in order, blanks and repeats dropped - the draft's [de.mvvroute.app.domain.model.Leg.lines]. */
    val allLines: List<String>
        get() = (listOf(lineShortName) + extraLines).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    val isComplete: Boolean
        get() = boardStopId.isNotBlank() && alightStopId.isNotBlank() && lineShortName.isNotBlank()
}
