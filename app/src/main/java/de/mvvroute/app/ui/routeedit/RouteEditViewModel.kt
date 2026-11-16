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
import de.mvvroute.app.data.repository.PlanPlace
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.data.repository.RoutePlanResult
import de.mvvroute.app.data.repository.RoutePlanningRepository
import de.mvvroute.app.data.repository.StopSearchRepository
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.AddressSuggestion
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.SavedPlace
import de.mvvroute.app.data.repository.SavedPlaceRepository
import java.time.LocalDateTime
import kotlinx.coroutines.Job
import de.mvvroute.app.R
import de.mvvroute.app.ui.Strings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val EARLIER_WINDOW_MINUTES = 120L

/** Address search asks MVG over the network, so wait for a pause in typing first. */
private const val ADDRESS_SEARCH_DEBOUNCE_MILLIS = 350L

/** Stations kept above the addresses, so both fit in the suggestion list. */
private const val MAX_STATIONS_WITH_ADDRESSES = 4

class RouteEditViewModel(
    private val routeId: Long?,
    private val routeRepository: PreferredRouteRepository,
    private val stopSearchRepository: StopSearchRepository,
    private val gtfsSyncRepository: GtfsSyncRepository,
    private val routePlanningRepository: RoutePlanningRepository,
    /** Works out the walks to and from the route's addresses before it's saved. */
    private val endpointWalks: suspend (PreferredRoute) -> PreferredRoute = { it },
    private val savedPlaceRepository: SavedPlaceRepository? = null,
    /** Opened from "Plan again": fill the planner with this route's ends and search at once. */
    private val replanOnOpen: Boolean = false,
    private val strings: Strings = Strings { id, _ -> "#$id" },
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
    // Either end can be a station (searched in the timetable) or a street address (searched at MVG).
    var planOriginQuery by mutableStateOf("")
    var planOrigin by mutableStateOf<PlanPlace?>(null)
    var planOriginResults by mutableStateOf<List<PlanPlace>>(emptyList())
    var planDestinationQuery by mutableStateOf("")
    var planDestination by mutableStateOf<PlanPlace?>(null)
    var planDestinationResults by mutableStateOf<List<PlanPlace>>(emptyList())
    private var planOriginSearch: Job? = null
    private var planDestinationSearch: Job? = null

    // Optional street addresses the route starts and finishes at, walked to/from the end stops.
    var startQuery by mutableStateOf("")
    var startEndpoint by mutableStateOf<RouteEndpoint?>(null)
    var startResults by mutableStateOf<List<AddressSuggestion>>(emptyList())
    var finishQuery by mutableStateOf("")
    var finishEndpoint by mutableStateOf<RouteEndpoint?>(null)
    var finishResults by mutableStateOf<List<AddressSuggestion>>(emptyList())
    private var startSearch: Job? = null
    private var finishSearch: Job? = null
    var isPlanning by mutableStateOf(false)
    var planError by mutableStateOf<String?>(null)
    /** Journey options from the last search, earliest departure first. */
    var planOptions by mutableStateOf<List<JourneyOption>>(emptyList())
    /** Which option's legs are currently filled in below, so the list can show which one is active. */
    var selectedPlanOption by mutableStateOf<Int?>(null)
    var lineColors by mutableStateOf<Map<String, String>>(emptyMap())

    /**
     * The saved places, to tell whether a chosen address is one already. Declared before `init`:
     * the collector started there can deliver at once (Main.immediate), and a state declared
     * further down wouldn't exist yet - a crash when opening the editor.
     */
    var savedPlaces by mutableStateOf<List<SavedPlace>>(emptyList())
        private set

    init {
        savedPlaceRepository?.let { repository ->
            viewModelScope.launch { repository.observe().collect { savedPlaces = it } }
        }
        recheckTimetable()
        viewModelScope.launch { lineColors = gtfsSyncRepository.lineColors() }
        if (routeId != null) {
            viewModelScope.launch {
                val route = routeRepository.getRoute(routeId)
                if (route != null) {
                    routeName = route.name
                    startEndpoint = route.start
                    startQuery = route.start?.label.orEmpty()
                    finishEndpoint = route.finish
                    finishQuery = route.finish?.label.orEmpty()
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
                                extraLines = leg.extraLines,
                            )
                        },
                    )
                    for (leg in legs) loadAvailableLines(leg)
                    if (replanOnOpen) planAgain(route)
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

    /**
     * Opens the "also take" field. Lines already on the leg are left out of the suggestions, so
     * the list only ever offers something that would actually change the leg.
     */
    fun startAddingExtraLine(leg: LegDraft) {
        leg.extraLineQuery = ""
        leg.extraLineResults = extraLineSuggestions(leg, "")
    }

    fun onExtraLineQueryChanged(leg: LegDraft, text: String) {
        leg.extraLineQuery = text
        leg.extraLineResults = extraLineSuggestions(leg, text)
    }

    /** Takes the typed or tapped line, unless it is blank or the leg already has it. */
    fun commitExtraLine(leg: LegDraft, line: String) {
        val trimmed = line.trim()
        if (trimmed.isNotEmpty() && leg.allLines.none { it.equals(trimmed, ignoreCase = true) }) {
            leg.extraLines.add(trimmed)
        }
        cancelAddingExtraLine(leg)
    }

    fun cancelAddingExtraLine(leg: LegDraft) {
        leg.extraLineQuery = null
        leg.extraLineResults = emptyList()
    }

    fun removeExtraLine(leg: LegDraft, line: String) {
        leg.extraLines.remove(line)
    }

    private fun extraLineSuggestions(leg: LegDraft, text: String): List<String> =
        leg.availableLines
            .filter { candidate -> leg.allLines.none { it.equals(candidate, ignoreCase = true) } }
            .filter { text.isBlank() || it.contains(text.trim(), ignoreCase = true) }

    fun selectAlightStop(leg: LegDraft, stop: StationStop) {
        leg.alightStopId = stop.stationId
        leg.alightStopName = stop.name
        leg.alightQuery = stop.name
        leg.alightResults = emptyList()
    }

    fun save() {
        if (routeName.isBlank()) {
            errorMessage = strings.get(R.string.route_edit_error_name)
            return
        }
        if (legs.isEmpty()) {
            errorMessage = strings.get(R.string.route_edit_error_no_legs)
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

            if (startQuery.isNotBlank() && startEndpoint == null) {
                isSaving = false
                errorMessage = strings.get(R.string.route_edit_error_start_address)
                return@launch
            }
            if (finishQuery.isNotBlank() && finishEndpoint == null) {
                isSaving = false
                errorMessage = strings.get(R.string.route_edit_error_finish_address)
                return@launch
            }

            val firstIncomplete = legs.indexOfFirst { !it.isComplete }
            if (firstIncomplete != -1) {
                isSaving = false
                errorMessage = strings.get(R.string.route_edit_error_leg_incomplete, firstIncomplete + 1)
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
                        // Drop a repeat of the main line, and anything left half-typed.
                        extraLines = d.allLines.drop(1),
                    )
                },
                start = startEndpoint,
                finish = finishEndpoint,
            )
            // Walks to and from the addresses are measured now and stored with the route, so
            // estimates are door-to-door even without a connection later.
            val withWalks = endpointWalks(route)
            val persisted = routeRepository.saveRoute(withWalks)
            val unmatchedLines = gtfsSyncRepository.importCandidatesFor(persisted.legs)
            isSaving = false
            if (unmatchedLines.isNotEmpty()) {
                // The route is saved (names/stops are valid), but these line names don't match
                // any line in the downloaded timetable, so those legs will never find a trip.
                errorMessage = strings.get(R.string.route_edit_error_unmatched_lines, unmatchedLines.joinToString(", ") { "\"$it\"" })
            } else {
                saved = true
            }
        }
    }

    /** The chosen addresses in full ("..., 80687 München"), for saving them as places. */
    private var startFullAddress: String? = null
    private var finishFullAddress: String? = null

    /** What a chosen [endpoint] would be saved as: its full address with postcode where known. */
    fun fullAddressOf(endpoint: RouteEndpoint): String = when (endpoint) {
        startEndpoint -> startFullAddress
        finishEndpoint -> finishFullAddress
        else -> null
    } ?: endpoint.label

    fun onStartQueryChanged(query: String) {
        startQuery = query
        startEndpoint = null
        startFullAddress = null
        startSearch?.cancel()
        startSearch = searchAddresses(query) { startResults = it }
    }

    /** Saved places at once, then MVG's addresses after a pause in typing. */
    private fun searchAddresses(query: String, publish: (List<AddressSuggestion>) -> Unit): Job =
        viewModelScope.launch {
            publish(stopSearchRepository.searchSavedPlaces(query))
            delay(ADDRESS_SEARCH_DEBOUNCE_MILLIS)
            publish(stopSearchRepository.searchAddressSuggestions(query))
        }

    /** Saves [endpoint] (an address picked from MVG) as a place called [name]. */
    fun saveAsPlace(endpoint: RouteEndpoint, name: String) {
        val repository = savedPlaceRepository ?: return
        if (name.isBlank()) return
        val address = fullAddressOf(endpoint)
        viewModelScope.launch { repository.add(name, address, endpoint.lat, endpoint.lon) }
    }

    /** True when [endpoint] is already a saved place (same spot). */
    fun isSavedPlace(endpoint: RouteEndpoint?): Boolean =
        endpoint != null && savedPlaces.any { it.lat == endpoint.lat && it.lon == endpoint.lon }

    fun selectStart(endpoint: RouteEndpoint, fullAddress: String? = null) {
        startSearch?.cancel()
        startEndpoint = endpoint
        startFullAddress = fullAddress
        startQuery = endpoint.label
        startResults = emptyList()
    }

    fun clearStart() {
        startSearch?.cancel()
        startEndpoint = null
        startQuery = ""
        startResults = emptyList()
    }

    fun onFinishQueryChanged(query: String) {
        finishQuery = query
        finishEndpoint = null
        finishFullAddress = null
        finishSearch?.cancel()
        finishSearch = searchAddresses(query) { finishResults = it }
    }

    fun selectFinish(endpoint: RouteEndpoint, fullAddress: String? = null) {
        finishSearch?.cancel()
        finishEndpoint = endpoint
        finishFullAddress = fullAddress
        finishQuery = endpoint.label
        finishResults = emptyList()
    }

    fun clearFinish() {
        finishSearch?.cancel()
        finishEndpoint = null
        finishQuery = ""
        finishResults = emptyList()
    }

    /**
     * Stations straight from the timetable, then - after a short pause in typing - street
     * addresses from MVG after them.
     */
    private fun searchPlaces(query: String, previous: Job?, publish: (List<PlanPlace>) -> Unit): Job {
        previous?.cancel()
        return viewModelScope.launch {
            val saved = stopSearchRepository.searchSavedPlaces(query).map { PlanPlace.Address(it.endpoint, isSavedPlace = true, detail = it.detail) }
            val stations = stopSearchRepository.search(query).map { PlanPlace.Station(it.stationId, it.name) }
            // Saved places first: typing "Home" should offer home before any station.
            publish(saved + stations)
            delay(ADDRESS_SEARCH_DEBOUNCE_MILLIS)
            val addresses = stopSearchRepository.searchAddressSuggestions(query)
                .filter { it.savedPlace == null }
                .map { PlanPlace.Address(it.endpoint, detail = it.area, fullAddress = it.fullAddress) }
            if (addresses.isNotEmpty()) publish(saved + stations.take(MAX_STATIONS_WITH_ADDRESSES) + addresses)
        }
    }

    fun onPlanOriginQueryChanged(query: String) {
        planOriginQuery = query
        planOrigin = null
        planOriginSearch = searchPlaces(query, planOriginSearch) { planOriginResults = it }
    }

    fun selectPlanOrigin(place: PlanPlace) {
        planOriginSearch?.cancel()
        planOrigin = place
        planOriginQuery = place.name
        planOriginResults = emptyList()
    }

    fun onPlanDestinationQueryChanged(query: String) {
        planDestinationQuery = query
        planDestination = null
        planDestinationSearch = searchPlaces(query, planDestinationSearch) { planDestinationResults = it }
    }

    fun selectPlanDestination(place: PlanPlace) {
        planDestinationSearch?.cancel()
        planDestination = place
        planDestinationQuery = place.name
        planDestinationResults = emptyList()
    }

    fun swapPlanStops() {
        planOriginSearch?.cancel()
        planDestinationSearch?.cancel()
        val originQuery = planOriginQuery
        val origin = planOrigin
        planOriginQuery = planDestinationQuery
        planOrigin = planDestination
        planDestinationQuery = originQuery
        planDestination = origin
        // Either side's suggestion dropdown only makes sense for whatever was just typed there -
        // after a swap neither field is mid-edit, so both should be closed.
        planOriginResults = emptyList()
        planDestinationResults = emptyList()
    }

    fun findFastestRoute() {
        val origin = planOrigin
        val destination = planDestination
        if (origin == null || destination == null) {
            planError = strings.get(R.string.route_edit_plan_error_pick_both)
            return
        }
        if (origin == destination) {
            planError = strings.get(R.string.route_edit_plan_error_same_place)
            return
        }
        planError = null
        isPlanning = true
        planOptions = emptyList()
        selectedPlanOption = null
        viewModelScope.launch {
            val result = routePlanningRepository.planBetween(origin, destination, LocalDateTime.now(MUNICH_ZONE))
            isPlanning = false
            when (result) {
                is RoutePlanResult.Success -> {
                    planOptions = result.options
                    // Fill in the earliest option straight away so the legs below aren't empty,
                    // while the list stays on screen to switch to a later departure.
                    applyPlanOption(0)
                }
                RoutePlanResult.NotFound ->
                    planError = strings.get(R.string.route_edit_plan_error_not_found)
                RoutePlanResult.NoTimetable ->
                    planError = strings.get(R.string.route_edit_plan_error_no_timetable)
                RoutePlanResult.Offline ->
                    planError = strings.get(R.string.route_edit_plan_error_offline)
            }
        }
    }

    /**
     * Plans [route]'s trip afresh: from its start address (or first stop) to its finish address
     * (or last stop). The found legs replace the old ones once one is picked; saving keeps the
     * route's name, favourite and alerts.
     */
    private fun planAgain(route: PreferredRoute) {
        val first = route.legs.firstOrNull() ?: return
        val last = route.legs.last()
        val origin = route.start?.let { PlanPlace.Address(it) } ?: PlanPlace.Station(first.boardStopId, first.boardStopName)
        val destination = route.finish?.let { PlanPlace.Address(it) } ?: PlanPlace.Station(last.alightStopId, last.alightStopName)
        selectPlanOrigin(origin)
        selectPlanDestination(destination)
        findFastestRoute()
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
            val origin = planOrigin
            val destination = planDestination
            if (origin == null || destination == null) {
                isPagingPlan = false
                return@launch
            }
            val result = routePlanningRepository.planBetween(origin, destination, now = from, maxOptions = maxOptions)
            isPagingPlan = false
            val found = (result as? RoutePlanResult.Success)?.options.orEmpty()
            if (!merge(found)) planError = strings.get(R.string.route_edit_plan_error_no_more)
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
                    extraLines = leg.extraLines.toList(),
                    alightStopId = leg.alightStopId,
                    alightStopName = leg.alightStopName,
                )
            },
        )
        for (leg in legs) loadAvailableLines(leg)
        generaliseSharedSBahnLegs()
        // A planned address becomes the route's start or finish. Planning between stations
        // leaves any address already set alone: its walk is re-measured for the new end stop.
        (planOrigin as? PlanPlace.Address)?.let { selectStart(it.endpoint, it.fullAddress) }
        (planDestination as? PlanPlace.Address)?.let { selectFinish(it.endpoint, it.fullAddress) }
        if (routeName.isBlank()) {
            routeName = strings.get(R.string.route_edit_default_name, planOrigin?.name.orEmpty(), planDestination?.name.orEmpty())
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
