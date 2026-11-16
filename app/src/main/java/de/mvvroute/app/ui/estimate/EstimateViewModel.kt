package de.mvvroute.app.ui.estimate

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mvvroute.app.data.repository.EstimationRepository
import de.mvvroute.app.data.repository.LegStopDetail
import de.mvvroute.app.alerts.DepartureAlert
import de.mvvroute.app.alerts.DepartureAlertStore
import de.mvvroute.app.R
import de.mvvroute.app.alerts.RecurringAlerts
import de.mvvroute.app.data.repository.MUNICH_ZONE
import de.mvvroute.app.data.repository.LegLiveDetail
import de.mvvroute.app.data.gtfs.isAnySBahn
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.domain.model.DoorToDoor
import de.mvvroute.app.domain.model.DoorToDoorTimes
import de.mvvroute.app.domain.model.LegTransfer
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.MapStop
import de.mvvroute.app.domain.model.RouteMapWalk
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.RouteMapData
import java.time.LocalDateTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val HH_MM: java.time.format.DateTimeFormatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm")

/** How many onward connections one page of the alternatives sheet shows. */
private const val ALTERNATIVES_PAGE_SIZE = 6

/**
 * The least "earlier" steps back, for when the page on screen spans almost nothing - a handful
 * of connections within a couple of minutes of each other, which one tap should still get past.
 */
private const val ALTERNATIVES_MIN_STEP_MINUTES = 20L

class EstimateViewModel(
    private val routeId: Long,
    private val routeRepository: PreferredRouteRepository,
    private val estimationRepository: EstimationRepository,
    private val gtfsSyncRepository: GtfsSyncRepository,
    private val alertStore: DepartureAlertStore? = null,
    private val liveTripTracker: de.mvvroute.app.alerts.LiveTripTracker? = null,
    private val widgetUpdater: () -> Unit = {},
    private val strings: de.mvvroute.app.ui.Strings = de.mvvroute.app.ui.Strings { id, _ -> "#$id" },
) : ViewModel() {

    /** The pending departure alert for this route, if any. */
    val alert: DepartureAlert?
        get() = alertStore?.alerts?.value?.firstOrNull { it.routeId == routeId }
    private var alertVersion by mutableStateOf(0)

    /** Re-reads [alert] for the screen after it changes. */
    val currentAlert: DepartureAlert?
        get() { alertVersion; return alert }

    val lastLeadMinutes: Int get() = alertStore?.lastLeadMinutes ?: 10

    /** Alternatives from a change point, while that sheet is open. */
    data class AlternativesState(
        val fromStopName: String,
        val legIndex: Int = 0,
        val isLoading: Boolean = true,
        val options: List<de.mvvroute.app.data.repository.AlternativeConnection> = emptyList(),
        val failed: Boolean = false,
        val fromStopId: String = "",
        val destinationStopId: String = "",
        /** The departure time this page was asked for. */
        val after: LocalDateTime = LocalDateTime.MIN,
    )

    var alternatives by mutableStateOf<AlternativesState?>(null)
        private set

    /** Pages in flight; a slow one that has been superseded must not overwrite the new page. */
    private var alternativesRequest = 0

    /**
     * Other ways on to the destination from where leg [legIndex] boards, leaving once the rider
     * gets there (or now, if that's later).
     */
    fun showAlternatives(legIndex: Int) {
        val estimate = (result as? RouteEstimateResult.Success)?.estimate ?: return
        val leg = estimate.legEstimates.getOrNull(legIndex) ?: return
        val destination = estimate.legEstimates.last().leg.alightStopId
        val arrivedAt = estimate.legEstimates.getOrNull(legIndex - 1)?.effectiveArrival
        val now = LocalDateTime.now(MUNICH_ZONE)
        val after = listOfNotNull(arrivedAt, now).max()
        alternatives = AlternativesState(
            fromStopName = leg.leg.boardStopName,
            legIndex = legIndex,
            fromStopId = leg.leg.boardStopId,
            destinationStopId = destination,
            after = after,
        )
        loadAlternatives(after)
    }

    /**
     * The next page of onward connections, starting just after the latest one on screen.
     *
     * Paged by departure rather than by a count, because that is what MVG's planner takes: it
     * answers "ways on from this moment", so stepping means moving the moment.
     */
    fun showLaterAlternatives() {
        val state = alternatives ?: return
        val latest = state.options.maxOfOrNull { it.departure } ?: return
        loadAlternatives(latest.plusMinutes(1))
    }

    /**
     * The page before the one on screen, including connections that have already left.
     *
     * Deliberately not floored at "the earliest the rider could be at this stop". The sheet is
     * also opened from a train you are sitting on, to see what you are actually riding and what
     * went just before it, and a page that starts at the present can't show either.
     *
     * The step back is the page's own span, so pages join up instead of being a fixed half hour
     * that skips connections on a frequent line and repeats them on a sparse one.
     */
    fun showEarlierAlternatives() {
        val state = alternatives ?: return
        val earliest = state.options.minOfOrNull { it.departure } ?: state.after
        val latest = state.options.maxOfOrNull { it.departure } ?: state.after
        val span = java.time.Duration.between(earliest, latest).toMinutes()
        loadAlternatives(earliest.minusMinutes(span.coerceAtLeast(ALTERNATIVES_MIN_STEP_MINUTES)))
    }

    private fun loadAlternatives(after: LocalDateTime) {
        val state = alternatives ?: return
        val token = ++alternativesRequest
        alternatives = state.copy(isLoading = true, failed = false, after = after)
        viewModelScope.launch {
            val options = estimationRepository.alternativesFrom(state.fromStopId, state.destinationStopId, after)
            // Only the newest page may write; an older one landing late would replace it.
            if (token != alternativesRequest) return@launch
            alternatives = alternatives?.copy(
                isLoading = false,
                options = options.orEmpty().take(ALTERNATIVES_PAGE_SIZE),
                failed = options == null,
            )
        }
    }

    fun dismissAlternatives() {
        alternativesRequest++
        alternatives = null
    }

    /** Set while the trip on screen follows a picked alternative instead of the saved route. */
    var alternativeInUseFrom by mutableStateOf<String?>(null)
        private set
    /** MVG's stop lists for the alternative's legs, aligned with the legs on screen. */
    private var alternativeStopDetails by mutableStateOf<List<LegStopDetail?>?>(null)

    /**
     * Follows [option] from the change the alternatives sheet was opened for, for this trip only:
     * the legs before it stay, the rest are the alternative's rides. Refresh, Earlier and Later
     * go back to the saved route.
     */
    fun useAlternative(option: de.mvvroute.app.data.repository.AlternativeConnection) {
        val state = alternatives ?: return
        val current = (result as? RouteEstimateResult.Success)?.estimate ?: return
        val applied = de.mvvroute.app.data.repository.AlternativePlan.apply(current, state.legIndex, option) ?: return
        estimateJob?.cancel()
        alternatives = null
        // The alternative is a different trip, so any arrival deadline no longer describes it.
        arriveBy = null
        arriveByOutcome = null
        estimateJob = viewModelScope.launch {
            val success = RouteEstimateResult.Success(applied)
            showResult(success)
            alternativeInUseFrom = state.fromStopName
            alternativeStopDetails = de.mvvroute.app.data.repository.AlternativePlan.stopDetails(applied, option, state.legIndex)
            launch {
                val details = estimationRepository.liveLegDetails(applied)
                if (tripIdsOf(result) == tripIdsOf(success)) liveLegDetails = details
            }
            loadDetails(success)
        }
    }

    /** The outcome of "Save as route", shown in the banner. */
    var savedAlternativeMessage by mutableStateOf<String?>(null)
        private set
    var isSavingAlternative by mutableStateOf(false)
        private set

    /** A name to offer for the alternative as a route, e.g. "Home to Work via Marienplatz". */
    val suggestedAlternativeName: String
        get() = listOfNotNull(route?.name, alternativeInUseFrom?.let { strings.get(R.string.alternatives_name_via, it) }).joinToString(" ")

    /**
     * Saves the trip on screen - the saved legs up to the change, then the alternative's rides -
     * as a new route called [name], with the same start and finish addresses. The route on
     * screen stays as it is.
     */
    fun saveAlternativeAsRoute(name: String) {
        val current = route ?: return
        val estimate = (result as? RouteEstimateResult.Success)?.estimate ?: return
        if (alternativeInUseFrom == null || name.isBlank()) return
        isSavingAlternative = true
        viewModelScope.launch {
            try {
                val draft = PreferredRoute(
                    name = name.trim(),
                    legs = estimate.legEstimates.map { it.leg.copy(id = 0) },
                    start = current.start,
                    finish = current.finish,
                )
                // The ends may have moved (another last stop), so the walks are measured again.
                val saved = routeRepository.saveRoute(estimationRepository.withEndpointWalks(draft))
                val unmatched = gtfsSyncRepository.importCandidatesFor(saved.legs)
                savedAlternativeMessage = if (unmatched.isEmpty()) {
                    strings.get(R.string.alternatives_saved, saved.name)
                } else {
                    strings.get(R.string.alternatives_saved_unmatched, saved.name, unmatched.joinToString(", "))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                savedAlternativeMessage = strings.get(R.string.alternatives_save_failed, e.message ?: e::class.simpleName.orEmpty())
            } finally {
                isSavingAlternative = false
            }
        }
    }

    /** Back from a picked alternative to the saved route's next connection. */
    fun backToSavedRoute() = estimateNow()

    /** The walk from the user's position to the first stop, once they've asked for it. */
    var walkFromHere by mutableStateOf<de.mvvroute.app.data.repository.WalkFromHere?>(null)
        private set
    var isLoadingWalk by mutableStateOf(false)
        private set
    /** Set when no position could be found, so the screen can say so. */
    var walkLocationUnavailable by mutableStateOf(false)
        private set

    /** Works out the walk from [location] to the route's first stop. */
    fun loadWalkFromHere(location: de.mvvroute.app.domain.model.MapPoint?) {
        val firstStop = route?.legs?.firstOrNull()?.boardStopId ?: return
        if (location == null) {
            walkLocationUnavailable = true
            return
        }
        walkLocationUnavailable = false
        isLoadingWalk = true
        viewModelScope.launch {
            try {
                walkFromHere = estimationRepository.walkFromHere(location, firstStop)
            } finally {
                isLoadingWalk = false
            }
            // Only offer trains that can still be reached on foot from here.
            if (walkFromHere != null) estimateNow()
        }
    }

    /** Walking paths from the start address and to the finish address, once resolved. */
    private var endpointWalkPaths by mutableStateOf<List<RouteMapWalk>>(emptyList())

    /**
     * The map, plus the walks to and from the route's addresses (each marked with its label) and
     * the walk from the user's position when there is one.
     */
    val mapDataWithWalk: RouteMapData?
        get() {
            val base = mapData ?: return null
            val addressMarkers = listOfNotNull(route?.start, route?.finish).map { MapStop(it.label, it.point) }
            val here = walkFromHere?.let { RouteMapWalk(it.path) }
            return base.copy(
                stops = base.stops + addressMarkers,
                walks = base.walks + endpointWalkPaths + listOfNotNull(here),
            )
        }

    /** Leave-by and at-the-door times for the result on screen; all null without addresses. */
    val doorToDoor: DoorToDoorTimes?
        get() = (result as? RouteEstimateResult.Success)?.estimate?.let(DoorToDoor::times)

    /**
     * Re-measures the address walks if they were only straight-line guesses, or the end stops
     * changed - then stores them, and re-estimates if the walk to the first stop changed.
     */
    private suspend fun refreshEndpointWalks(current: PreferredRoute) {
        if (current.start == null && current.finish == null) return
        val refreshed = estimationRepository.withEndpointWalks(current)
        if (refreshed != current) {
            routeRepository.updateEndpoints(current.id, refreshed.start, refreshed.finish)
            route = refreshed
            if (refreshed.start?.walkMinutes != current.start?.walkMinutes) estimateNow()
            // Re-apply the platform-measured walks (cached), which this may have overwritten.
            endpointWalkAnchors = null
        }
        loadEndpointWalkPaths()
    }

    /** The map line ends the address walks were last drawn to, so each is only routed once. */
    private var endpointWalkAnchors: List<MapPoint?>? = null

    /**
     * (Re)draws the address walks to meet the map's lines - called again whenever the line
     * geometry changes, e.g. from straight hops to MVG's real path, which moves where it ends.
     */
    private fun loadEndpointWalkPaths() {
        val current = route ?: return
        if (current.start == null && current.finish == null) return
        val map = mapData
        val anchors = listOf(
            map?.segments?.firstOrNull { it.legIndex == 0 }?.points?.firstOrNull(),
            map?.segments?.lastOrNull { it.legIndex == current.legs.lastIndex }?.points?.lastOrNull(),
        )
        if (anchors == endpointWalkAnchors) return
        endpointWalkAnchors = anchors
        viewModelScope.launch {
            val paths = estimationRepository.endpointWalkPaths(current, map)
            if (endpointWalkAnchors != anchors) return@launch
            endpointWalkPaths = paths.walks
            storePlatformWalks(current, paths)
        }
    }

    /**
     * A walk measured from where the train or bus really stops beats the one measured at save
     * time from the station's centre: store it, and re-estimate if the walk to the first stop
     * changed, since that moves "leave by" and which train can be caught.
     */
    private suspend fun storePlatformWalks(current: PreferredRoute, paths: de.mvvroute.app.data.repository.EndpointWalkPaths) {
        fun RouteEndpoint.with(measured: Pair<Int, Int>?, stopId: String?): RouteEndpoint {
            if (measured == null || stopId == null) return this
            return copy(walkMinutes = measured.first, walkMetres = measured.second, walkRouted = true, walkStopId = stopId)
        }
        val start = current.start?.with(paths.startMeasured, current.legs.firstOrNull()?.boardStopId)
        val finish = current.finish?.with(paths.finishMeasured, current.legs.lastOrNull()?.alightStopId)
        if (start == current.start && finish == current.finish) return
        routeRepository.updateEndpoints(current.id, start, finish)
        route = current.copy(start = start, finish = finish)
        if (start?.walkMinutes != current.start?.walkMinutes) estimateNow()
    }

    fun togglePinned() {
        val current = route ?: return
        viewModelScope.launch {
            routeRepository.setPinned(current.id, !current.pinned)
            route = current.copy(pinned = !current.pinned)
            widgetUpdater()
        }
    }

    /**
     * A reminder [leadMinutes] before the connection on screen leaves - timed off the live
     * departure when there is one. Returns the reminder time, or null without a connection.
     */
    fun setAlert(leadMinutes: Int, repeatDays: Set<java.time.DayOfWeek> = emptySet()): LocalDateTime? {
        val store = alertStore ?: return null
        val currentRoute = route ?: return null
        val estimate = (result as? RouteEstimateResult.Success)?.estimate ?: return null
        val first = estimate.legEstimates.first()
        // With a start address the reminder is about leaving home, not about the train leaving.
        val notifyAt = DoorToDoor.setOffTime(estimate).minusMinutes(leadMinutes.toLong())
        store.lastLeadMinutes = leadMinutes
        val alert = DepartureAlert(
            routeId = currentRoute.id,
            routeName = currentRoute.name,
            departureEpochMillis = first.scheduledDeparture.atZone(MUNICH_ZONE).toInstant().toEpochMilli(),
            leadMinutes = leadMinutes,
            // An alternative's legs aren't timetable trips, so there's nothing to compare against.
            tripIds = if (alternativeInUseFrom != null) emptyList() else estimate.legEstimates.map { it.tripId },
            notifyAtEpochMillis = notifyAt.atZone(MUNICH_ZONE).toInstant().toEpochMilli(),
            // Repeating: every chosen day, for the first connection at or after this one's time.
            repeatDays = repeatDays.map { it.value }.sorted(),
            repeatAt = if (repeatDays.isEmpty()) null else first.scheduledDeparture.toLocalTime().format(HH_MM),
        )
        val now = LocalDateTime.now(MUNICH_ZONE)
        // The connection on screen is the first occurrence when it's on a chosen day and the
        // reminder for it is still ahead; otherwise the next chosen day.
        val armed = if (alert.isRepeating && (first.scheduledDeparture.dayOfWeek !in repeatDays || !notifyAt.isAfter(now))) {
            RecurringAlerts.nextOf(alert, currentRoute, now) ?: return null
        } else {
            alert
        }
        store.set(armed)
        alertVersion++
        return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(armed.notifyAtEpochMillis), MUNICH_ZONE)
    }

    fun cancelAlert() {
        alertStore?.cancel(routeId)
        alertVersion++
    }

    var route by mutableStateOf<PreferredRoute?>(null)
    var result by mutableStateOf<RouteEstimateResult?>(null)
    var isLoading by mutableStateOf(false)
    var useLiveData by mutableStateOf(true)
    var lineColors by mutableStateOf<Map<String, String>>(emptyMap())
    var mapData by mutableStateOf<RouteMapData?>(null)
    /** Scheduled stop lists for [stopDetailsTripIds]' trips; [legStopDetails] adds live delays. */
    private var scheduledStopDetails by mutableStateOf<List<LegStopDetail?>>(emptyList())
    private var stopDetailsTripIds: List<String> = emptyList()

    /** What each leg's trip calls at, aligned by index with the current result's leg estimates. */
    val legStopDetails: List<LegStopDetail?>
        get() {
            val legs = (result as? RouteEstimateResult.Success)?.estimate?.legEstimates.orEmpty()
            val alternative = alternativeStopDetails
            return scheduledStopDetails.mapIndexed { index, scheduled ->
                val detail = alternative?.getOrNull(index) ?: scheduled
                detail?.withDelays(legs.getOrNull(index)?.liveDelayMinutes, liveLegDetails.getOrNull(index)?.stopDelays?.takeIf { it.isNotEmpty() })
            }
        }

    /** Live line and per-stop delays from MVG, aligned with the current result's legs. */
    var liveLegDetails by mutableStateOf<List<LegLiveDetail?>>(emptyList())
        private set
    /** The timetable's own line per leg, for "any S-Bahn" legs before live data arrives. */
    private var timetableLines by mutableStateOf<List<String?>>(emptyList())

    /**
     * [result] as the screen should show it: an "S-Bahn" leg carries the line that's actually
     * running ("S3"), live where MVG knows it, else from the timetable. Lookups keep using
     * [result], whose legs are the saved ones.
     */
    val displayResult: RouteEstimateResult?
        get() {
            val success = result as? RouteEstimateResult.Success ?: return result
            val legs = success.estimate.legEstimates.mapIndexed { index, legEstimate ->
                if (!isAnySBahn(legEstimate.leg.lineShortName)) return@mapIndexed legEstimate
                val actual = liveLegDetails.getOrNull(index)?.lineLabel ?: timetableLines.getOrNull(index)
                if (actual.isNullOrBlank()) legEstimate else legEstimate.copy(leg = legEstimate.leg.copy(lineShortName = actual))
            }
            return RouteEstimateResult.Success(success.estimate.copy(legEstimates = legs))
        }
    /** True while live delays are still being fetched for the times on screen. */
    var isLoadingLive by mutableStateOf(false)
    /** The gaps between consecutive legs - one fewer than there are legs. */
    var legTransfers by mutableStateOf<List<LegTransfer>>(emptyList())
    /** Set when "earlier" found nothing, so the screen can say so instead of appearing to ignore the tap. */
    var noEarlierConnection by mutableStateOf(false)
    /** True while the map and per-leg stop lists are still being resolved, after the times are already on screen. */
    var isLoadingDetails by mutableStateOf(false)

    private var estimateJob: Job? = null

    /** Legs whose line ends soon or hardly runs on some days - shown with "Plan again". */
    var serviceNotices by mutableStateOf<List<de.mvvroute.app.domain.model.LegServiceNotice>>(emptyList())
        private set

    /** The timetable's age, shown as a warning when it is running out or has run out. */
    var timetableAge by mutableStateOf<de.mvvroute.app.domain.model.TimetableAge?>(null)
        private set

    init {
        viewModelScope.launch {
            route = routeRepository.getRoute(routeId)
            lineColors = gtfsSyncRepository.lineColors()
            timetableAge = runCatching { gtfsSyncRepository.timetableAge() }.getOrNull()
            estimateNow()
            route?.let { current -> launch { serviceNotices = runCatching { estimationRepository.serviceNotices(current) }.getOrDefault(emptyList()) } }
            route?.let { refreshEndpointWalks(it) }
        }
    }

    fun estimateNow() = runEstimate { route, live -> estimationRepository.estimateNow(route, live, walkFromHere?.minutes) }

    /** The arrival deadline in force, or null when the screen is showing "the next one". */
    var arriveBy by mutableStateOf<LocalDateTime?>(null)
        private set

    /** How the connection on screen does against [arriveBy]; null until it has been worked out. */
    var arriveByOutcome by mutableStateOf<ArriveByOutcome?>(null)
        private set

    /** Whether the connection on screen makes the deadline, and by how much. */
    data class ArriveByOutcome(val makesIt: Boolean, val slackMinutes: Long)

    /** The latest connection that still arrives by [target]. */
    fun planArrivingBy(target: LocalDateTime) = runEstimate(arriveByTarget = target) { route, live ->
        val outcome = estimationRepository.estimateArrivingBy(route, live, target)
        arriveByOutcome = ArriveByOutcome(outcome.makesIt, outcome.slackMinutes)
        outcome.result
    }

    /** Drops the deadline and goes back to the next connection from now. */
    fun clearArriveBy() = estimateNow()

    /**
     * The connection already on screen, re-estimated with fresh live data.
     *
     * Deliberately not the same as "Now": a delay that has grown since the screen was drawn
     * usually means the walk or the boarding buffer no longer fits, so "Now" moves on to a later
     * connection - correct when you are still deciding, useless when you are already on your way
     * to a train you intend to catch. This keeps the connection and only updates its times.
     *
     * Any arrival deadline is kept, since the trip it was chosen for hasn't changed.
     */
    fun refresh() {
        val reference = currentDeparture() ?: return estimateNow()
        val deadline = arriveBy
        // Asked for explicitly, so the cached live departures are exactly what we don't want.
        estimationRepository.invalidateLiveCaches()
        runEstimate(arriveByTarget = deadline) { route, live ->
            val refreshed = estimationRepository.estimateFor(route, live, reference)
            if (deadline != null) arriveByOutcome = outcomeAgainst(refreshed, deadline)
            refreshed
        }
    }

    /** How [result] does against [deadline], by the same yardstick the arrive-by search used. */
    private fun outcomeAgainst(result: RouteEstimateResult?, deadline: LocalDateTime): ArriveByOutcome {
        val estimate = (result as? RouteEstimateResult.Success)?.estimate
            ?: return ArriveByOutcome(makesIt = false, slackMinutes = 0)
        val arrival = DoorToDoor.arrivalAtDestination(estimate)
        return ArriveByOutcome(
            makesIt = !arrival.isAfter(deadline),
            slackMinutes = java.time.Duration.between(arrival, deadline).toMinutes(),
        )
    }

    /** The next connection after the one on screen. */
    fun showLater() {
        val reference = currentDeparture() ?: return
        runEstimate { route, live -> estimationRepository.estimateLaterThan(route, live, reference) }
    }

    /** The connection before the one on screen, if the timetable has one. */
    fun showEarlier() {
        val reference = currentDeparture() ?: return
        runEstimate { route, live -> estimationRepository.estimateEarlierThan(route, live, reference) }
    }

    /**
     * Anchored on the *scheduled* departure rather than the live one: stepping from a delayed
     * time would skip over connections that leave in between.
     */
    private fun currentDeparture(): LocalDateTime? =
        (result as? RouteEstimateResult.Success)?.estimate?.scheduledDeparture

    /**
     * Shows a result in three steps, each as soon as it's ready: the timetable times (local and
     * instant), then each leg's stops with a quick map, then live delays and the real line
     * geometry - the two slow, network-bound parts - side by side.
     */
    private fun runEstimate(
        arriveByTarget: LocalDateTime? = null,
        estimate: suspend (PreferredRoute, Boolean) -> RouteEstimateResult?,
    ) {
        val currentRoute = route ?: return
        // A new search supersedes whatever is still in flight, so a slow detail load from the
        // previous one can't land late and overwrite the new result's map and stops.
        estimateJob?.cancel()
        alternativeInUseFrom = null
        alternativeStopDetails = null
        savedAlternativeMessage = null
        // Every other way of changing the connection (Now, Earlier, Later, a picked alternative)
        // means the rider is no longer planning around a deadline, so it is dropped here.
        arriveBy = arriveByTarget
        arriveByOutcome = null
        estimateJob = viewModelScope.launch {
            isLoading = true
            noEarlierConnection = false
            val scheduled = estimate(currentRoute, false)
            if (scheduled == null) {
                // Only "nothing earlier exists" returns null; keep what's on screen and say so.
                noEarlierConnection = true
                isLoading = false
                return@launch
            }

            showResult(scheduled)
            isLoading = false
            val scheduledSuccess = scheduled as? RouteEstimateResult.Success

            if (useLiveData && scheduledSuccess != null) {
                isLoadingLive = true
                launch {
                    try {
                        // The live run may pick a different trip when a delay breaks a connection.
                        val live = estimate(currentRoute, true)
                        if (live != null) {
                            showResult(live)
                            val liveSuccess = live as? RouteEstimateResult.Success
                            if (liveSuccess != null) {
                                launch {
                                    val details = estimationRepository.liveLegDetails(liveSuccess.estimate)
                                    if (tripIdsOf(result) == tripIdsOf(liveSuccess)) liveLegDetails = details
                                }
                            }
                            if (liveSuccess != null && tripIdsOf(liveSuccess) != stopDetailsTripIds) {
                                loadDetails(liveSuccess)
                            }
                        }
                    } finally {
                        isLoadingLive = false
                    }
                }
            }

            if (scheduledSuccess != null) loadDetails(scheduledSuccess)
        }
    }

    private suspend fun showResult(estimateResult: RouteEstimateResult) {
        result = estimateResult
        val success = estimateResult as? RouteEstimateResult.Success
        // A trip being followed in the notification follows the screen: changing the connection
        // here used to leave the notification describing whichever one was showing when the
        // train button was pressed.
        success?.let { liveTripTracker?.retargetIfFollowing(it.estimate) }
        if (success == null || tripIdsOf(success) != stopDetailsTripIds) {
            // Drop the previous connection's map and stops rather than leaving them on screen
            // describing trips that are no longer shown.
            mapData = null
            scheduledStopDetails = emptyList()
            stopDetailsTripIds = emptyList()
            timetableLines = emptyList()
            liveLegDetails = emptyList()
        }
        // Cheap - cached station rows, no file or network work - so it comes with the times.
        legTransfers = success?.let { estimationRepository.transfersFor(it.estimate) }.orEmpty()
    }

    private suspend fun loadDetails(success: RouteEstimateResult.Success) {
        val tripIds = tripIdsOf(success)
        isLoadingDetails = true
        try {
            val quick = estimationRepository.quickMapDataFor(success.estimate)
            if (tripIdsOf(result) != tripIds) return
            scheduledStopDetails = quick.stopDetailsPerLeg
            timetableLines = quick.linePerLeg
            stopDetailsTripIds = tripIds
            mapData = quick.mapData
            loadEndpointWalkPaths()
            isLoadingDetails = false

            val full = estimationRepository.mapDataFor(success.estimate)
            if (tripIdsOf(result) == tripIds) {
                mapData = full.mapData ?: mapData
                loadEndpointWalkPaths()
            }
        } finally {
            if (tripIdsOf(result) == tripIds) isLoadingDetails = false
        }
    }

    private fun tripIdsOf(result: RouteEstimateResult?): List<String> =
        (result as? RouteEstimateResult.Success)?.estimate?.legEstimates?.map { it.tripId }.orEmpty()

    fun toggleLiveData(enabled: Boolean) {
        useLiveData = enabled
        estimateNow()
    }
}
