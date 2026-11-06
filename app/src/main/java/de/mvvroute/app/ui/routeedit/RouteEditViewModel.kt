package de.mvvroute.app.ui.routeedit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mvvroute.app.data.gtfs.ANY_SBAHN
import de.mvvroute.app.data.gtfs.StationStop
import de.mvvroute.app.data.gtfs.isNumberedSBahn
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.JourneyOption
import de.mvvroute.app.data.repository.MUNICH_ZONE
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.data.repository.RoutePlanResult
import de.mvvroute.app.data.repository.RoutePlanningRepository
import de.mvvroute.app.data.repository.StopSearchRepository
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import java.time.LocalDateTime
import kotlinx.coroutines.launch

private const val EARLIER_WINDOW_MINUTES = 120L

class RouteEditViewModel(
    private val routeId: Long?,
    private val routeRepository: PreferredRouteRepository,
    private val stopSearchRepository: StopSearchRepository,
    private val gtfsSyncRepository: GtfsSyncRepository,
    private val routePlanningRepository: RoutePlanningRepository,
) : ViewModel() {

    var routeName by mutableStateOf("")
    val legs = mutableStateListOf<LegDraft>()
    var isLoading by mutableStateOf(routeId != null)
    var isSaving by mutableStateOf(false)
    var saved by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)
    var hasTimetable by mutableStateOf(true)

    // "Find the fastest route" - an alternative to manually building legs: pick just an origin
    // and destination and let the Connection Scan Algorithm fill the legs in for review.
    var planOriginQuery by mutableStateOf("")
    var planOriginStopId by mutableStateOf("")
    var planOriginStopName by mutableStateOf("")
    var planOriginResults by mutableStateOf<List<StationStop>>(emptyList())
    var planDestinationQuery by mutableStateOf("")
    var planDestinationStopId by mutableStateOf("")
    var planDestinationStopName by mutableStateOf("")
    var planDestinationResults by mutableStateOf<List<StationStop>>(emptyList())
    var isPlanning by mutableStateOf(false)
    var planError by mutableStateOf<String?>(null)
    /** Journey options from the last search, earliest departure first. */
    var planOptions by mutableStateOf<List<JourneyOption>>(emptyList())
    /** Which option's legs are currently filled in below, so the list can show which one is active. */
    var selectedPlanOption by mutableStateOf<Int?>(null)
    var lineColors by mutableStateOf<Map<String, String>>(emptyMap())

    init {
        recheckTimetable()
        viewModelScope.launch { lineColors = gtfsSyncRepository.lineColors() }
        if (routeId != null) {
            viewModelScope.launch {
                val route = routeRepository.getRoute(routeId)
                if (route != null) {
                    routeName = route.name
                    legs.clear()
                    legs.addAll(
                        route.legs.map { leg ->
                            LegDraft(
                                boardStopId = leg.boardStopId,
                                boardStopName = leg.boardStopName,
                                lineShortName = leg.lineShortName,
                                alightStopId = leg.alightStopId,
                                alightStopName = leg.alightStopName,
                                minTransferMinutes = leg.minTransferMinutes,
                            )
                        },
                    )
                    for (leg in legs) loadAvailableLines(leg)
                }
                isLoading = false
            }
        } else {
            legs.add(LegDraft())
        }
    }

    fun recheckTimetable() {
        viewModelScope.launch {
            hasTimetable = gtfsSyncRepository.hasLocalFeed()
        }
    }

    fun addLeg() {
        val previous = legs.lastOrNull()
        val draft = LegDraft(
            boardStopId = previous?.alightStopId.orEmpty(),
            boardStopName = previous?.alightStopName.orEmpty(),
        )
        legs.add(draft)
        loadAvailableLines(draft)
    }

    fun removeLeg(leg: LegDraft) {
        legs.remove(leg)
    }

    fun onBoardQueryChanged(leg: LegDraft, query: String) {
        leg.boardQuery = query
        leg.boardStopId = ""
        // The old board stop's line list no longer applies once the stop itself is being re-typed.
        leg.availableLines = emptyList()
        viewModelScope.launch {
            leg.boardResults = stopSearchRepository.search(query)
        }
    }

    fun onAlightQueryChanged(leg: LegDraft, query: String) {
        leg.alightQuery = query
        leg.alightStopId = ""
        viewModelScope.launch {
            leg.alightResults = stopSearchRepository.search(query)
        }
    }

    fun selectBoardStop(leg: LegDraft, stop: StationStop) {
        leg.boardStopId = stop.stationId
        leg.boardStopName = stop.name
        leg.boardQuery = stop.name
        leg.boardResults = emptyList()
        loadAvailableLines(leg)
    }

    private fun loadAvailableLines(leg: LegDraft) {
        if (leg.boardStopId.isBlank()) return
        viewModelScope.launch {
            val lines = stopSearchRepository.linesForStation(leg.boardStopId)
            // Where several S lines call (the Stammstrecke and its approaches), offer "any S-Bahn"
            // first: the rider takes whichever comes, and the estimate should too.
            leg.availableLines = if (lines.count { isNumberedSBahn(it) } >= 2) listOf(ANY_SBAHN) + lines else lines
            // Offer every line straight away if nothing's been typed yet, rather than making the
            // user guess a number before suggestions appear.
            if (leg.lineShortName.isBlank()) {
                leg.lineResults = leg.availableLines
            }
        }
    }

    fun onLineQueryChanged(leg: LegDraft, text: String) {
        leg.lineShortName = text
        leg.lineResults = if (text.isBlank()) {
            leg.availableLines
        } else {
            leg.availableLines.filter { it.contains(text, ignoreCase = true) }
        }
    }

    fun selectLine(leg: LegDraft, line: String) {
        leg.lineShortName = line
        leg.lineResults = emptyList()
    }

    fun selectAlightStop(leg: LegDraft, stop: StationStop) {
        leg.alightStopId = stop.stationId
        leg.alightStopName = stop.name
        leg.alightQuery = stop.name
        leg.alightResults = emptyList()
    }

    fun save() {
        if (routeName.isBlank()) {
            errorMessage = "Give the route a name."
            return
        }
        if (legs.isEmpty()) {
            errorMessage = "Add at least one leg."
            return
        }
        errorMessage = null
        isSaving = true
        viewModelScope.launch {
            // A tapped suggestion sets the stop id directly, but typing the exact stop name and
            // never tapping a suggestion (or a keyboard autocorrect re-editing the field right
            // after a tap) leaves the id blank even though the text looks right. Resolve those
            // against the known stop list before failing validation.
            for (leg in legs) {
                resolveStopIfNeeded(leg, isBoard = true)
                resolveStopIfNeeded(leg, isBoard = false)
            }

            val firstIncomplete = legs.indexOfFirst { !it.isComplete }
            if (firstIncomplete != -1) {
                isSaving = false
                errorMessage = "Leg ${firstIncomplete + 1}: couldn't match a stop name to a known MVV stop, " +
                    "or the line is empty. Pick a stop from the suggestions, or check the spelling."
                return@launch
            }

            val route = PreferredRoute(
                id = routeId ?: 0,
                name = routeName.trim(),
                legs = legs.map { d ->
                    Leg(
                        boardStopId = d.boardStopId,
                        boardStopName = d.boardStopName,
                        lineShortName = d.lineShortName.trim(),
                        alightStopId = d.alightStopId,
                        alightStopName = d.alightStopName,
                        minTransferMinutes = d.minTransferMinutes,
                    )
                },
            )
            val persisted = routeRepository.saveRoute(route)
            val unmatchedLines = gtfsSyncRepository.importCandidatesFor(persisted.legs)
            isSaving = false
            if (unmatchedLines.isNotEmpty()) {
                // The route is saved (names/stops are valid), but these line names don't match
                // any line in the downloaded timetable, so those legs will never find a trip.
                errorMessage = "Saved, but this line name wasn't found in the timetable: " +
                    unmatchedLines.joinToString(", ") { "\"$it\"" } +
                    ". Check the spelling/case (e.g. \"U3\", \"S1\", \"19\", \"100\") and save again."
            } else {
                saved = true
            }
        }
    }

    fun onPlanOriginQueryChanged(query: String) {
        planOriginQuery = query
        planOriginStopId = ""
        viewModelScope.launch { planOriginResults = stopSearchRepository.search(query) }
    }

    fun selectPlanOrigin(stop: StationStop) {
        planOriginStopId = stop.stationId
        planOriginStopName = stop.name
        planOriginQuery = stop.name
        planOriginResults = emptyList()
    }

    fun onPlanDestinationQueryChanged(query: String) {
        planDestinationQuery = query
        planDestinationStopId = ""
        viewModelScope.launch { planDestinationResults = stopSearchRepository.search(query) }
    }

    fun selectPlanDestination(stop: StationStop) {
        planDestinationStopId = stop.stationId
        planDestinationStopName = stop.name
        planDestinationQuery = stop.name
        planDestinationResults = emptyList()
    }

    fun swapPlanStops() {
        val originQuery = planOriginQuery
        val originStopId = planOriginStopId
        val originStopName = planOriginStopName
        planOriginQuery = planDestinationQuery
        planOriginStopId = planDestinationStopId
        planOriginStopName = planDestinationStopName
        planDestinationQuery = originQuery
        planDestinationStopId = originStopId
        planDestinationStopName = originStopName
        // Either side's suggestion dropdown only makes sense for whatever was just typed there -
        // after a swap neither field is mid-edit, so both should be closed.
        planOriginResults = emptyList()
        planDestinationResults = emptyList()
    }

    fun findFastestRoute() {
        if (planOriginStopId.isBlank() || planDestinationStopId.isBlank()) {
            planError = "Pick both a start and an end stop from the suggestions."
            return
        }
        if (planOriginStopId == planDestinationStopId) {
            planError = "Start and end are the same stop."
            return
        }
        planError = null
        isPlanning = true
        planOptions = emptyList()
        selectedPlanOption = null
        viewModelScope.launch {
            val result = routePlanningRepository.planJourneys(
                originStationId = planOriginStopId,
                originStationName = planOriginStopName,
                destinationStationId = planDestinationStopId,
                destinationStationName = planDestinationStopName,
                now = LocalDateTime.now(MUNICH_ZONE),
            )
            isPlanning = false
            when (result) {
                is RoutePlanResult.Success -> {
                    planOptions = result.options
                    // Fill in the earliest option straight away so the legs below aren't empty,
                    // while the list stays on screen to switch to a later departure.
                    applyPlanOption(0)
                }
                RoutePlanResult.NotFound ->
                    planError = "No route found today between these stops within the next 30 hours. " +
                        "Try again closer to when you'd actually travel."
                RoutePlanResult.NoTimetable ->
                    planError = "No timetable downloaded yet - go to Settings and tap \"Update timetable\" first."
            }
        }
    }

    /** True while Earlier/Later is fetching more options. */
    var isPagingPlan by mutableStateOf(false)

    /** More options leaving after the last one shown. */
    fun showLaterPlanOptions() {
        val last = planOptions.lastOrNull() ?: return
        pagePlan(from = last.departure.plusMinutes(1)) { found ->
            val known = planOptions.map { it.departure to it.legs }.toSet()
            val added = found.filter { (it.departure to it.legs) !in known }
            planOptions = planOptions + added
            added.isNotEmpty()
        }
    }

    /** Options leaving before the first one shown, searched in a window up to two hours back. */
    fun showEarlierPlanOptions() {
        val first = planOptions.firstOrNull() ?: return
        pagePlan(from = first.departure.minusMinutes(EARLIER_WINDOW_MINUTES), maxOptions = 10) { found ->
            val earlier = found.filter { it.departure.isBefore(first.departure) }.takeLast(5)
            val selected = selectedPlanOption
            planOptions = earlier + planOptions
            // Keep the highlighted option pointing at the same journey.
            if (selected != null) selectedPlanOption = selected + earlier.size
            earlier.isNotEmpty()
        }
    }

    private fun pagePlan(from: LocalDateTime, maxOptions: Int = 5, merge: (List<JourneyOption>) -> Boolean) {
        if (isPagingPlan) return
        isPagingPlan = true
        planError = null
        viewModelScope.launch {
            val result = routePlanningRepository.planJourneys(
                originStationId = planOriginStopId,
                originStationName = planOriginStopName,
                destinationStationId = planDestinationStopId,
                destinationStationName = planDestinationStopName,
                now = from,
                maxOptions = maxOptions,
            )
            isPagingPlan = false
            val found = (result as? RoutePlanResult.Success)?.options.orEmpty()
            if (!merge(found)) planError = "No further connections found in that direction."
        }
    }

    fun applyPlanOption(index: Int) {
        val option = planOptions.getOrNull(index) ?: return
        selectedPlanOption = index
        legs.clear()
        legs.addAll(
            option.legs.map { leg ->
                LegDraft(
                    boardStopId = leg.boardStopId,
                    boardStopName = leg.boardStopName,
                    lineShortName = leg.lineShortName,
                    alightStopId = leg.alightStopId,
                    alightStopName = leg.alightStopName,
                )
            },
        )
        for (leg in legs) loadAvailableLines(leg)
        generaliseSharedSBahnLegs()
        if (routeName.isBlank()) {
            routeName = "$planOriginStopName to $planDestinationStopName"
        }
    }

    /**
     * A planned S-Bahn leg between two stations that several S lines serve in common (the
     * Stammstrecke) becomes "any S-Bahn": the planner picked one number, but every one of them
     * makes the same trip, so pinning the route to it would only ever show that line's trains.
     */
    private fun generaliseSharedSBahnLegs() {
        val drafts = legs.toList()
        viewModelScope.launch {
            for (leg in drafts) {
                if (!isNumberedSBahn(leg.lineShortName)) continue
                val atBoard = stopSearchRepository.linesForStation(leg.boardStopId).filter { isNumberedSBahn(it) }.toSet()
                val atAlight = stopSearchRepository.linesForStation(leg.alightStopId).filter { isNumberedSBahn(it) }.toSet()
                if ((atBoard intersect atAlight).size >= 2) leg.lineShortName = ANY_SBAHN
            }
        }
    }

    private suspend fun resolveStopIfNeeded(leg: LegDraft, isBoard: Boolean) {
        val currentId = if (isBoard) leg.boardStopId else leg.alightStopId
        val query = if (isBoard) leg.boardQuery else leg.alightQuery
        if (currentId.isNotBlank() || query.isBlank()) return

        val results = stopSearchRepository.search(query)
        val match = results.firstOrNull { it.name.equals(query.trim(), ignoreCase = true) }
            ?: results.singleOrNull()
        if (match != null) {
            if (isBoard) selectBoardStop(leg, match) else selectAlightStop(leg, match)
        }
    }
}
