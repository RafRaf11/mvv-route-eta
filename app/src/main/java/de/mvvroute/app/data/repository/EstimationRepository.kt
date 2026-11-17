package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.db.dao.LegTripCandidateDao
import de.mvvroute.app.data.gtfs.GtfsImporter
import de.mvvroute.app.data.mvg.MvgApiClient
import de.mvvroute.app.data.routing.OsrmRoutingClient
import de.mvvroute.app.data.routing.OverpassRouteClient
import de.mvvroute.app.domain.model.GtfsTime
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegTransfer
import de.mvvroute.app.domain.model.LegTripCandidate
import de.mvvroute.app.domain.model.legTransfer
import de.mvvroute.app.domain.model.LiveDelayLookup
import de.mvvroute.app.domain.model.LiveStatus
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.RouteEstimationEngine
import de.mvvroute.app.domain.model.RouteMapData
import de.mvvroute.app.data.mvg.MvgDeparture
import de.mvvroute.app.domain.model.DoorToDoor
import de.mvvroute.app.domain.model.RouteMapWalk
import de.mvvroute.app.data.mvg.MvgMatching
import de.mvvroute.app.data.mvg.mvgNoticeText
import de.mvvroute.app.data.mvg.mvgPlatformText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** Everything in this app that isn't explicitly UTC is assumed to be this zone - matching both the GTFS feed and the MVG API. */
val MUNICH_ZONE: ZoneId = ZoneId.of("Europe/Berlin")

/** Walks shorter than this (a cross-platform change) aren't worth a dotted line. */
internal const val MIN_DRAWN_WALK_METRES = 25.0

/** How long fetched live departures are reused before asking MVG again. */
internal const val DEPARTURES_CACHE_MILLIS = 30_000L

/** Live departure fetches outlive any one estimate, so a superseded search still warms the cache. */
internal val fetchScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)


/** A stop a leg passes through without the rider boarding or alighting there, for the expandable stop list. */
data class LegIntermediateStop(
    val name: String,
    /** Timetable time; the live difference is [delayMinutes]. */
    val time: LocalDateTime,
    val stationId: String = "",
    /** Live minutes late (negative: early); null without live data. */
    val delayMinutes: Int? = null,
)

/** What a leg's chosen trip actually calls at between board and alight. */
data class LegStopDetail(
    /** Stops travelled - the boarding stop doesn't count, so a direct hop is 1. */
    val stopsTravelled: Int,
    /** Scheduled times; see [withDelay] for the live-adjusted ones. */
    val intermediateStops: List<LegIntermediateStop>,
) {
    /** The same stops carrying a leg's live delay. */
    fun withDelay(delayMinutes: Int?): LegStopDetail = withDelays(delayMinutes, null)

    /**
     * Stops with their live delay: each stop's own from [perStop] (by station id) where MVG
     * reported one, otherwise the leg's boarding delay. Times stay as timetabled.
     */
    fun withDelays(legDelayMinutes: Int?, perStop: Map<String, Int>?): LegStopDetail {
        if (perStop == null && legDelayMinutes == null) return this
        return copy(
            intermediateStops = intermediateStops.map { stop ->
                stop.copy(delayMinutes = perStop?.get(stop.stationId) ?: legDelayMinutes)
            },
        )
    }
}

/** Another way on from a change point, from MVG's journey planner. */
data class AlternativeConnection(
    val departure: LocalDateTime,
    val departureDelayMinutes: Int?,
    val arrival: LocalDateTime,
    val arrivalDelayMinutes: Int?,
    /** Line labels in riding order, e.g. ["U6", "S3"]. */
    val lines: List<String>,
    val cancelled: Boolean,
    /** Each ride, so the alternative can stand in for the rest of the trip. */
    val rides: List<AlternativeRide> = emptyList(),
) {
    val effectiveArrival: LocalDateTime get() = arrival.plusMinutes((arrivalDelayMinutes ?: 0).toLong())
}

/** One ride of an [AlternativeConnection], from MVG's journey planner. */
data class AlternativeRide(
    val boardStopId: String,
    val boardStopName: String,
    val line: String,
    val headsign: String,
    val alightStopId: String,
    val alightStopName: String,
    val departure: LocalDateTime,
    val arrival: LocalDateTime,
    /** Live minutes late, or null without live data. */
    val departureDelayMinutes: Int?,
    val arrivalDelayMinutes: Int?,
    val intermediateStops: List<LegIntermediateStop> = emptyList(),
)

/** The address walks as drawn, and their (minutes, metres) when measured from the platform. */
data class EndpointWalkPaths(
    val walks: List<de.mvvroute.app.domain.model.RouteMapWalk>,
    val startMeasured: Pair<Int, Int>? = null,
    val finishMeasured: Pair<Int, Int>? = null,
)

/** A walk between a point (the user's position, or a saved address) and a stop. */
data class WalkFromHere(
    val minutes: Int,
    val metres: Int,
    /** Where MVG says the walk starts - usually a street address. Null when it gave none. */
    val fromLabel: String?,
    /** The walking path, or a straight line when MVG couldn't route it. */
    val path: List<MapPoint>,
    /** False when this is only a straight-line estimate. */
    val routed: Boolean,
)

/** What MVG knows live about one leg's exact trip. */
data class LegLiveDetail(
    /** The line actually running - e.g. "S3" for an "any S-Bahn" leg. */
    val lineLabel: String?,
    /** Live delay in minutes per intermediate station id; empty when the trip has no live data. */
    val stopDelays: Map<String, Int>,
    /** Disruption notes for this trip, e.g. "Delay of a preceding train". */
    val notices: List<String> = emptyList(),
    /** Platforms at the board and alight stops, where MVG has them. */
    val boardPlatform: String? = null,
    val alightPlatform: String? = null,
    val boardPlatformChanged: Boolean = false,
    /** Live delay at the alight stop itself - can differ from the boarding delay. */
    val arrivalDelayMinutes: Int? = null,
)

/**
 * Everything the estimate screen needs that comes from resolving each leg's actual trip against
 * the GTFS files - all produced by the same single pass over stop_times.txt, since that file is
 * ~260MB and scanning it twice per estimate would be pure waste.
 */
data class RouteMapResult(
    val mapData: RouteMapData?,
    /** Aligned by index with [RouteEstimate.legEstimates]; null for a leg whose stop sequence couldn't be resolved. */
    val stopDetailsPerLeg: List<LegStopDetail?>,
    /** The timetable's own line for each leg's chosen trip - e.g. "S3" where the leg says "S-Bahn". */
    val linePerLeg: List<String?> = emptyList(),
)

/** How far ahead "arrive by" will look before giving up - about a day of a frequent line. */
private const val MAX_ARRIVE_BY_SCANS = 120

/** The connection picked for an arrival deadline, and how it does against it. */
data class ArriveByResult(
    val result: RouteEstimateResult,
    /** True when the connection arrives at or before the deadline. */
    val makesIt: Boolean,
    /** Minutes between arriving and the deadline; negative when it arrives late. */
    val slackMinutes: Long,
)

class EstimationRepository(
    private val candidateDao: LegTripCandidateDao,
    private val cacheDao: GtfsCacheDao,
    private val gtfsRootDir: File,
    private val mvgApiClient: MvgApiClient = MvgApiClient(),
    private val importer: GtfsImporter = GtfsImporter(),
    private val roadRoutingClient: OsrmRoutingClient = OsrmRoutingClient(),
    private val overpassRouteClient: OverpassRouteClient = OverpassRouteClient(),
    /**
     * Where observed delays are recorded, when the app has a database for them. Null in tests
     * and in any caller that only wants estimates, and then nothing is recorded.
     */
    private val delayHistory: DelayHistoryRepository? = null,
) {
    /**
     * Line alignments never change, so one lookup per line/stop-span is enough for the session.
     * Concurrent because the per-leg lookups are issued in parallel.
     */
    private val alignmentCache = ConcurrentHashMap<Pair<String, List<MapPoint>>, List<MapPoint>>()
    /** Real alignments survive app restarts here, so Overpass is asked once per line stretch, not once per session. */
    private val alignmentDir: File get() = File(gtfsRootDir, "alignments")

    /** Live departures per board stop, kept briefly so Earlier/Later and the live re-run don't refetch them. */
    private val departuresCache = ConcurrentHashMap<String, Pair<Long, Deferred<List<MvgDeparture>?>>>()
    private val extractedDir: File get() = File(gtfsRootDir, "extracted")

    /**
     * The next connection that can be caught from now - setting off from the start address when
     * the route has one, so a train that leaves before you could walk there isn't offered. With
     * [walkFromHereMinutes] (the walk from the user's position), from there instead.
     */
    suspend fun estimateNow(route: PreferredRoute, useLiveData: Boolean, walkFromHereMinutes: Int? = null): RouteEstimateResult {
        val (engine, candidatesByLeg) = prepare(route)
        val now = LocalDateTime.now(MUNICH_ZONE)
        // A walk from where the user actually is beats the saved start address's walk.
        val earliest = walkFromHereMinutes?.let { now.plusMinutes(it.toLong()) } ?: DoorToDoor.earliestAtFirstStop(route, now)
        return estimateWithLive(engine, route, candidatesByLeg, earliest, useLiveData)
    }

    /**
     * Drops the short-lived live caches, so the next estimate really asks MVG again.
     *
     * Live departures are normally reused for [DEPARTURES_CACHE_MILLIS] so that Earlier/Later
     * and the automatic live pass don't refetch the same board several times. An explicit
     * refresh is the one case where that is wrong: the rider is asking precisely because they
     * think the times have moved since, and handing back the cached answer would look like the
     * button did nothing.
     */
    fun invalidateLiveCaches() {
        departuresCache.clear()
        maps.invalidateLiveCaches()
    }

    /**
     * The connection whose first leg leaves at [departure] (or the next one after it), with live
     * data - used to re-check a connection an alert was set for.
     */
    suspend fun estimateFor(route: PreferredRoute, useLiveData: Boolean, departure: LocalDateTime): RouteEstimateResult {
        val (engine, candidatesByLeg) = prepare(route)
        return estimateWithLive(engine, route, candidatesByLeg, engine.anchorFor(route, departure), useLiveData)
    }

    /** The next connection departing after [reference] - the one after whatever is on screen. */
    suspend fun estimateLaterThan(
        route: PreferredRoute,
        useLiveData: Boolean,
        reference: LocalDateTime,
    ): RouteEstimateResult {
        val (engine, candidatesByLeg) = prepare(route)
        // A minute past the current departure, so the same connection can't match again.
        val anchor = engine.anchorFor(route, reference.plusMinutes(1))
        return estimateWithLive(engine, route, candidatesByLeg, anchor, useLiveData)
    }

    /**
     * The connection before [reference], or null when the timetable has nothing earlier - which
     * the caller should surface rather than silently leaving the current result on screen.
     */
    suspend fun estimateEarlierThan(
        route: PreferredRoute,
        useLiveData: Boolean,
        reference: LocalDateTime,
    ): RouteEstimateResult? {
        val (engine, candidatesByLeg) = prepare(route)
        val previousDeparture = engine.previousFirstDeparture(route, candidatesByLeg, reference) ?: return null
        return estimateWithLive(engine, route, candidatesByLeg, engine.anchorFor(route, previousDeparture), useLiveData)
    }

    /**
     * The latest connection that still gets the rider to the destination by [arriveBy] - at the
     * finish address when the route has one, otherwise at the last stop.
     *
     * The timetable is scanned forwards from the first connection that can be caught, and the
     * last one that still arrives in time is taken. Each leg's chosen trip only ever moves later
     * as the start moves later, so the first connection that overshoots the deadline ends the
     * scan. When nothing arrives in time the earliest connection is returned instead, with
     * [ArriveByResult.makesIt] false, so the screen can show how late it would be rather than
     * nothing at all.
     */
    suspend fun estimateArrivingBy(
        route: PreferredRoute,
        useLiveData: Boolean,
        arriveBy: LocalDateTime,
        /** The moment to count as "now"; only passed by tests. */
        now: LocalDateTime = LocalDateTime.now(MUNICH_ZONE),
    ): ArriveByResult {
        val (engine, candidatesByLeg) = prepare(route)
        val earliest = DoorToDoor.earliestAtFirstStop(route, now)
        val noLive = LiveDelayLookup { _, _, _ -> null }

        var anchor = earliest
        var latestInTime: RouteEstimate? = null
        var firstPossible: RouteEstimate? = null
        var scans = 0
        while (scans < MAX_ARRIVE_BY_SCANS) {
            scans++
            val estimate = (engine.estimate(route, candidatesByLeg, anchor, noLive) as? RouteEstimateResult.Success)
                ?.estimate ?: break
            if (firstPossible == null) firstPossible = estimate
            if (DoorToDoor.arrivalAtDestination(estimate).isAfter(arriveBy)) break
            latestInTime = estimate
            // A minute past this departure, so the same connection can't be found again.
            anchor = engine.anchorFor(route, estimate.scheduledDeparture.plusMinutes(1))
        }

        val chosen = latestInTime ?: firstPossible
        val finalAnchor = chosen?.let { engine.anchorFor(route, it.scheduledDeparture) } ?: earliest
        val result = estimateWithLive(engine, route, candidatesByLeg, finalAnchor, useLiveData)
        val arrival = (result as? RouteEstimateResult.Success)?.estimate?.let(DoorToDoor::arrivalAtDestination)
        return ArriveByResult(
            result = result,
            makesIt = arrival != null && !arrival.isAfter(arriveBy),
            slackMinutes = arrival?.let { Duration.between(it, arriveBy).toMinutes() } ?: 0L,
        )
    }

    /** Legs of [route] whose line stops running soon, or hardly runs on some days this week. */
    suspend fun serviceNotices(route: PreferredRoute): List<de.mvvroute.app.domain.model.LegServiceNotice> {
        val (engine, candidatesByLeg) = prepare(route)
        return de.mvvroute.app.domain.model.RouteHealth.check(
            route.legs,
            candidatesByLeg,
            engine.calendar,
            LocalDateTime.now(MUNICH_ZONE).toLocalDate(),
        )
    }

    private suspend fun prepare(route: PreferredRoute): Pair<RouteEstimationEngine, Map<Leg, List<LegTripCandidate>>> {
        val calendar = loadServiceCalendar(cacheDao)
        val candidatesByLeg = route.legs.associateWith { leg ->
            candidateDao.forLeg(leg.id).map {
                LegTripCandidate(
                    tripId = it.tripId,
                    serviceId = it.serviceId,
                    headsign = it.headsign,
                    boardDeparture = GtfsTime(it.boardDepartureSeconds),
                    alightArrival = GtfsTime(it.alightArrivalSeconds),
                    lineShortName = it.lineShortName,
                )
            }
        }
        return RouteEstimationEngine(calendar) to candidatesByLeg
    }

    /**
     * Live lookups for [route]. Every leg's board stop is requested at once, up front: the engine
     * walks the legs one after another, and fetching each stop only when it got there used to
     * add one full round trip per leg - most of a 30-second wait on a four-leg route.
     */
    /**
     * Runs the estimate with live data gathered as thoroughly as the sources allow.
     *
     * A timetable-only pass first tells us which departure each leg will most likely take, so
     * every leg's live sources can be requested at once, each aimed at that leg's own time - MVG
     * returns only about 30 departures (half an hour at a busy station), so one "from now" request
     * misses every later leg. The engine then walks the legs with the live lookups; a leg whose
     * departure moved because of an earlier delay is fetched on demand.
     */
    private suspend fun estimateWithLive(
        engine: RouteEstimationEngine,
        route: PreferredRoute,
        candidatesByLeg: Map<Leg, List<LegTripCandidate>>,
        anchor: LocalDateTime,
        useLiveData: Boolean,
    ): RouteEstimateResult {
        val noLive = LiveDelayLookup { _, _, _ -> null }
        if (!useLiveData) return engine.estimate(route, candidatesByLeg, anchor, noLive)

        val planned = engine.estimate(route, candidatesByLeg, anchor, noLive)
        (planned as? RouteEstimateResult.Success)?.estimate?.legEstimates?.forEach { legEstimate ->
            departuresFor(legEstimate.leg.boardStopId, legEstimate.scheduledDeparture)
            fetchScope.launch {
                maps.mvgPartFor(
                    lines = legEstimate.leg.lines,
                    routeType = null,
                    boardStopId = legEstimate.leg.boardStopId,
                    alightStopId = legEstimate.leg.alightStopId,
                    scheduledDeparture = legEstimate.scheduledDeparture,
                    requireSameDeparture = true,
                )
            }
        }
        val live = engine.estimate(route, candidatesByLeg, anchor, LiveDelayLookup(::liveDelayFor))
        (live as? RouteEstimateResult.Success)?.estimate?.let { estimate ->
            // A by-product of data already fetched; a failure here must never fail the estimate.
            runCatching { delayHistory?.record(estimate, LocalDateTime.now(MUNICH_ZONE)) }
        }
        return live
    }

    /**
     * A leg's live delay, from the first source that has one for this exact departure:
     * 1. the stop's live departure board, aimed at the scheduled time;
     * 2. MVG's journey planner for the same departure (often live when the board isn't).
     * Null only when neither has live data for it.
     */
    private suspend fun liveDelayFor(leg: Leg, headsign: String, scheduledDeparture: LocalDateTime): LiveStatus? {
        val board = departuresFor(leg.boardStopId, scheduledDeparture).await()
        val match = board?.let { matchDeparture(it, leg, headsign, scheduledDeparture) }
        if (match != null && match.cancelled) return LiveStatus(null, cancelled = true)
        if (match != null && match.realtime) return LiveStatus(match.delayInMinutes ?: 0)

        val part = maps.mvgPartFor(
            lines = leg.lines,
            routeType = null,
            boardStopId = leg.boardStopId,
            alightStopId = leg.alightStopId,
            scheduledDeparture = scheduledDeparture,
            requireSameDeparture = true,
        )
        if (part != null && part.isCancelled) return LiveStatus(null, cancelled = true)
        if (part != null && part.realTime) return LiveStatus(part.from?.departureDelayInMinutes ?: 0)
        return null
    }

    /**
     * Live departures from [stopId] around [around]. Requests are bucketed to 10-minute offsets
     * so legs at the same stop share one, and kept for 30 seconds.
     */
    private fun departuresFor(stopId: String, around: LocalDateTime): Deferred<List<MvgDeparture>?> {
        val minutesAhead = Duration.between(LocalDateTime.now(MUNICH_ZONE), around).toMinutes()
        val offset = (Math.floorDiv(minutesAhead, 10L) * 10 - 5).coerceIn(-30L, 24 * 60L).toInt()
        val key = "$stopId|$offset"
        val now = System.currentTimeMillis()
        departuresCache[key]?.let { (fetchedAt, deferred) ->
            if (now - fetchedAt < DEPARTURES_CACHE_MILLIS) return deferred
        }
        val deferred = fetchScope.async {
            // Any failure (network, parsing, unexpected API shape) just means "no live data";
            // the caller always has the timetable to fall back on.
            runCatching { mvgApiClient.departures(globalId = stopId, limit = 80, offsetMinutes = offset) }.getOrNull()
        }
        departuresCache[key] = now to deferred
        return deferred
    }

    private fun matchDeparture(
        departures: List<MvgDeparture>,
        leg: Leg,
        headsign: String,
        scheduledDeparture: LocalDateTime,
    ): MvgDeparture? = MvgMatching.matchDeparture(departures, leg.lines, headsign, scheduledDeparture, MUNICH_ZONE)

    /**
     * The gaps between consecutive legs - where you change, and whether there's time to do it.
     * One entry per gap, so a two-leg route has one. Cheap: station coordinates come from the
     * cached station table, not from another pass over the GTFS files.
     */
    suspend fun transfersFor(estimate: RouteEstimate): List<LegTransfer> {
        val legs = estimate.legEstimates
        if (legs.size < 2) return emptyList()

        val pointCache = HashMap<String, MapPoint?>()
        suspend fun pointFor(stationId: String): MapPoint? =
            pointCache.getOrPut(stationId) {
                cacheDao.station(stationId)?.let { MapPoint(it.lat, it.lon) }
            }

        return legs.zipWithNext { arriving, departing ->
            val fromStopId = arriving.leg.alightStopId
            val toStopId = departing.leg.boardStopId
            legTransfer(
                toStopName = departing.leg.boardStopName,
                samePlace = fromStopId == toStopId,
                from = pointFor(fromStopId),
                to = pointFor(toStopId),
                gapMinutes = Duration.between(arriving.effectiveArrival, departing.effectiveDeparture).toMinutes(),
            )
        }
    }

    /** The map and walking paths moved to [RouteMapRepository]; these keep existing callers working. */
    val maps = RouteMapRepository(cacheDao, gtfsRootDir, mvgApiClient, importer, roadRoutingClient, overpassRouteClient)

    suspend fun mapDataFor(estimate: RouteEstimate): RouteMapResult = maps.mapDataFor(estimate)
    suspend fun quickMapDataFor(estimate: RouteEstimate): RouteMapResult = maps.quickMapDataFor(estimate)
    suspend fun walkFromHere(from: MapPoint, stopId: String): WalkFromHere? = maps.walkFromHere(from, stopId)
    suspend fun walkBetweenPointAndStop(point: MapPoint, stopId: String, towardsStop: Boolean): WalkFromHere? =
        maps.walkBetweenPointAndStop(point, stopId, towardsStop)
    suspend fun withEndpointWalks(route: PreferredRoute, force: Boolean = false): PreferredRoute = maps.withEndpointWalks(route, force)
    suspend fun endpointWalkPaths(route: PreferredRoute, mapData: RouteMapData?): EndpointWalkPaths = maps.endpointWalkPaths(route, mapData)

    /**
     * [estimate]'s legs with their live times refreshed from MVG's journey planner alone.
     *
     * The normal path re-plans from the stored timetable, which needs legs that exist in the
     * database. A trip taken from the alternatives sheet has none - its legs are MVG's rides,
     * carrying negative ids precisely so nothing mistakes them for saved ones - so the only way
     * to keep it up to date is to ask MVG about each ride again. A leg MVG can't match, or has
     * no live data for, keeps the times it already had.
     */
    suspend fun refreshLiveTimes(estimate: RouteEstimate): RouteEstimate = coroutineScope {
        val legs = estimate.legEstimates.map { legEstimate ->
            async {
                val leg = legEstimate.leg
                val part = maps.mvgPartFor(
                    lines = leg.lines,
                    routeType = null,
                    boardStopId = leg.boardStopId,
                    alightStopId = leg.alightStopId,
                    scheduledDeparture = legEstimate.scheduledDeparture,
                    requireSameDeparture = true,
                ) ?: return@async legEstimate
                if (!part.realTime) return@async legEstimate
                val departureDelay = part.from?.departureDelayInMinutes ?: 0
                // The delay at the far end can differ from the one at boarding - time is made up
                // and lost along a line - so the arrival is adjusted by its own.
                val arrivalDelay = part.to?.arrivalDelayInMinutes ?: part.to?.departureDelayInMinutes ?: departureDelay
                legEstimate.copy(
                    liveDelayMinutes = departureDelay,
                    liveDeparture = legEstimate.scheduledDeparture.plusMinutes(departureDelay.toLong()),
                    liveArrival = legEstimate.scheduledArrival.plusMinutes(arrivalDelay.toLong()),
                )
            }
        }.awaitAll()
        estimate.copy(legEstimates = legs)
    }

    /**
     * Live detail for each leg's exact trip from MVG's journey planner: the real line label and a
     * live delay per stop. Null for a leg MVG couldn't match to the same departure.
     */
    suspend fun liveLegDetails(estimate: RouteEstimate): List<LegLiveDetail?> = coroutineScope {
        estimate.legEstimates.map { legEstimate ->
            async {
                val leg = legEstimate.leg
                val part = maps.mvgPartFor(
                    lines = leg.lines,
                    routeType = null,
                    boardStopId = leg.boardStopId,
                    alightStopId = leg.alightStopId,
                    scheduledDeparture = legEstimate.scheduledDeparture,
                    requireSameDeparture = true,
                ) ?: return@async null
                val delays = MvgMatching.stopDelays(part)
                LegLiveDetail(
                    lineLabel = part.line?.label?.takeIf { it.isNotBlank() },
                    stopDelays = delays,
                    notices = (part.infos + part.messages).mapNotNull(::mvgNoticeText).distinct(),
                    boardPlatform = mvgPlatformText(part.from?.platform),
                    alightPlatform = mvgPlatformText(part.to?.platform),
                    boardPlatformChanged = part.from?.platformChanged == true,
                    arrivalDelayMinutes = if (part.realTime) part.to?.arrivalDelayInMinutes ?: part.to?.departureDelayInMinutes ?: 0 else null,
                )
            }
        }.awaitAll()
    }

    /**
     * Ways to reach [destinationStopId] from [fromStopId] leaving from [after] - for when a
     * change looks tight or a train is cancelled. Earliest arrival first.
     */
    suspend fun alternativesFrom(fromStopId: String, destinationStopId: String, after: LocalDateTime): List<AlternativeConnection>? {
        val utc = after.atZone(MUNICH_ZONE).toInstant().toString()
        val connections = runCatching { mvgApiClient.routes(fromStopId, destinationStopId, utc) }.getOrNull() ?: return null
        fun parse(text: String?) = text?.let {
            runCatching { java.time.OffsetDateTime.parse(it).atZoneSameInstant(MUNICH_ZONE).toLocalDateTime() }.getOrNull()
        }
        return connections.mapNotNull { connection ->
            val rides = connection.parts.filter { it.line?.transportType != "PEDESTRIAN" }
            val first = connection.parts.firstOrNull() ?: return@mapNotNull null
            val last = connection.parts.last()
            val firstRide = rides.firstOrNull()
            AlternativeConnection(
                departure = parse(firstRide?.from?.plannedDeparture ?: first.from?.plannedDeparture) ?: return@mapNotNull null,
                departureDelayMinutes = firstRide?.takeIf { it.realTime }?.let { it.from?.departureDelayInMinutes ?: 0 },
                arrival = parse(last.to?.plannedDeparture) ?: return@mapNotNull null,
                arrivalDelayMinutes = last.takeIf { it.realTime }?.let { it.to?.arrivalDelayInMinutes ?: 0 },
                lines = rides.mapNotNull { it.line?.label?.takeIf { label -> label.isNotBlank() } },
                cancelled = rides.any { it.isCancelled },
                rides = rides.mapNotNull { part -> alternativeRide(part, ::parse) }.takeIf { it.size == rides.size }.orEmpty(),
            )
        }.sortedBy { it.effectiveArrival }
    }

    private fun alternativeRide(
        part: de.mvvroute.app.data.mvg.MvgConnectionPart,
        parse: (String?) -> LocalDateTime?,
    ): AlternativeRide? {
        val from = part.from ?: return null
        val to = part.to ?: return null
        val board = from.stationGlobalId?.takeIf { it.isNotBlank() } ?: return null
        val alight = to.stationGlobalId?.takeIf { it.isNotBlank() } ?: return null
        val label = part.line?.label?.takeIf { it.isNotBlank() } ?: return null
        return AlternativeRide(
            boardStopId = board,
            boardStopName = from.name.orEmpty().ifBlank { board },
            line = label,
            headsign = part.line.destination.orEmpty(),
            alightStopId = alight,
            alightStopName = to.name.orEmpty().ifBlank { alight },
            departure = parse(from.plannedDeparture) ?: return null,
            arrival = parse(to.plannedDeparture) ?: return null,
            departureDelayMinutes = if (part.realTime) from.departureDelayInMinutes ?: 0 else null,
            arrivalDelayMinutes = if (part.realTime) to.arrivalDelayInMinutes ?: to.departureDelayInMinutes ?: 0 else null,
            intermediateStops = part.intermediateStops.mapNotNull { stop ->
                LegIntermediateStop(
                    name = stop.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                    time = parse(stop.plannedDeparture) ?: return@mapNotNull null,
                    stationId = stop.stationGlobalId.orEmpty(),
                    delayMinutes = if (part.realTime) stop.arrivalDelayInMinutes ?: stop.departureDelayInMinutes else null,
                )
            },
        )
    }

}
