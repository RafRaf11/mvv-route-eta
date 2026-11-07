package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.db.dao.LegTripCandidateDao
import de.mvvroute.app.data.gtfs.GtfsImporter
import de.mvvroute.app.data.gtfs.ROAD_BASED_GTFS_ROUTE_TYPES
import de.mvvroute.app.data.gtfs.TripStopCall
import de.mvvroute.app.data.gtfs.TripStopQuery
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
import de.mvvroute.app.domain.model.MapStop
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.RouteEstimationEngine
import de.mvvroute.app.domain.model.RouteMapData
import de.mvvroute.app.domain.model.RouteMapSegment
import de.mvvroute.app.data.gtfs.isAnySBahn
import de.mvvroute.app.data.gtfs.isNumberedSBahn
import de.mvvroute.app.data.mvg.MvgDeparture
import de.mvvroute.app.data.mvg.MvgJourneys
import de.mvvroute.app.data.mvg.MvgPlace
import de.mvvroute.app.domain.model.DoorToDoor
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.RouteMapWalk
import de.mvvroute.app.data.mvg.MvgMatching
import de.mvvroute.app.data.mvg.mvgNoticeText
import de.mvvroute.app.data.mvg.mvgPlatformText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** Everything in this app that isn't explicitly UTC is assumed to be this zone - matching both the GTFS feed and the MVG API. */
val MUNICH_ZONE: ZoneId = ZoneId.of("Europe/Berlin")

/** Walks shorter than this (a cross-platform change) aren't worth a dotted line. */
private const val MIN_DRAWN_WALK_METRES = 25.0

/** How long fetched live departures are reused before asking MVG again. */
private const val DEPARTURES_CACHE_MILLIS = 30_000L

/** Live departure fetches outlive any one estimate, so a superseded search still warms the cache. */
private val fetchScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)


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

class EstimationRepository(
    private val candidateDao: LegTripCandidateDao,
    private val cacheDao: GtfsCacheDao,
    private val gtfsRootDir: File,
    private val mvgApiClient: MvgApiClient = MvgApiClient(),
    private val importer: GtfsImporter = GtfsImporter(),
    private val roadRoutingClient: OsrmRoutingClient = OsrmRoutingClient(),
    private val overpassRouteClient: OverpassRouteClient = OverpassRouteClient(),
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
                mvgPartFor(
                    line = legEstimate.leg.lineShortName,
                    routeType = null,
                    boardStopId = legEstimate.leg.boardStopId,
                    alightStopId = legEstimate.leg.alightStopId,
                    scheduledDeparture = legEstimate.scheduledDeparture,
                    requireSameDeparture = true,
                )
            }
        }
        return engine.estimate(route, candidatesByLeg, anchor, LiveDelayLookup(::liveDelayFor))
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

        val part = mvgPartFor(
            line = leg.lineShortName,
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
    ): MvgDeparture? = MvgMatching.matchDeparture(departures, leg.lineShortName, headsign, scheduledDeparture, MUNICH_ZONE)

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

    /**
     * Resolves a resolved estimate's legs into map-ready geometry: for each leg, every real
     * station its *actual chosen trip* calls at between board and alight (see
     * [RouteMapSegment]'s kdoc for why this still isn't the real street/rail curve - except for a
     * bus leg, where [roadRoutingClient] snaps those same stop coordinates onto the real road
     * network; see its kdoc for the trade-offs of that). Falls back to a plain two-point
     * board-to-alight segment for a leg if the detailed stop sequence can't be resolved (feed not
     * on disk, trip not found) - degraded, not missing. Legs whose stop coordinates aren't in the
     * cached station table (e.g. a stale/partial timetable) are skipped entirely rather than
     * failing the whole map. Returns null only if nothing could be resolved.
     */
    suspend fun mapDataFor(estimate: RouteEstimate): RouteMapResult = withContext(Dispatchers.IO) {
        val (stopDetails, linePerLeg, pendingSegments, stops) = stopsFor(estimate)
        // Each leg's geometry is an independent lookup, so they go out together; the Overpass
        // client itself queues its requests to stay inside the public servers' limits.
        val segments = coroutineScope {
            pendingSegments
                .map { pending -> async { RouteMapSegment(pending.lineShortName, alignmentFor(pending), pending.legIndex) } }
                .awaitAll()
        }
        val walks = coroutineScope {
            pendingSegments.zipWithNext()
                .filter { (a, b) -> b.legIndex == a.legIndex + 1 }
                .map { (a, b) ->
                    val from = segments[pendingSegments.indexOf(a)].points.last()
                    val to = segments[pendingSegments.indexOf(b)].points.first()
                    async { walkBetween(a, b, from, to, allowNetwork = true) }
                }
                .awaitAll()
                .filterNotNull()
        }
        RouteMapResult(
            mapData = if (segments.isEmpty()) null else RouteMapData(segments, snapStopsToLines(stops, segments), walks),
            stopDetailsPerLeg = stopDetails,
            linePerLeg = linePerLeg,
        )
    }

    /**
     * Moves each stop's dot onto the nearest drawn line through it. Only real paths are snapped
     * to: a straight-hop fallback runs through the station coordinates already.
     */
    private fun snapStopsToLines(stops: List<MapStop>, segments: List<RouteMapSegment>): List<MapStop> =
        stops.map { stop ->
            val snapped = segments.asSequence()
                .mapNotNull { de.mvvroute.app.domain.model.RouteGeometry.snapToPath(stop.point, it.points) }
                .minByOrNull { de.mvvroute.app.domain.model.metresBetween(it, stop.point) }
            if (snapped != null) stop.copy(point = snapped) else stop
        }

    /**
     * The fast half of [mapDataFor]: each leg's stop list plus whatever line geometry is already
     * cached (straight lines otherwise), with no network. Lets the screen show the stops while
     * the real line geometry is still being fetched.
     */
    suspend fun quickMapDataFor(estimate: RouteEstimate): RouteMapResult = withContext(Dispatchers.IO) {
        val (stopDetails, linePerLeg, pendingSegments, stops) = stopsFor(estimate)
        val segments = pendingSegments.map { pending ->
            val cached = alignmentCache[pending.lineShortName to pending.stopPoints] ?: readStoredAlignment(pending)
            RouteMapSegment(pending.lineShortName, cached ?: pending.stopPoints, pending.legIndex)
        }
        val walks = pendingSegments.zipWithNext()
            .filter { (a, b) -> b.legIndex == a.legIndex + 1 }
            .mapNotNull { (a, b) ->
                walkBetween(
                    a, b,
                    segments[pendingSegments.indexOf(a)].points.last(),
                    segments[pendingSegments.indexOf(b)].points.first(),
                    allowNetwork = false,
                )
            }
        RouteMapResult(
            mapData = if (segments.isEmpty()) null else RouteMapData(segments, snapStopsToLines(stops, segments), walks),
            stopDetailsPerLeg = stopDetails,
            linePerLeg = linePerLeg,
        )
    }

    /**
     * Live detail for each leg's exact trip from MVG's journey planner: the real line label and a
     * live delay per stop. Null for a leg MVG couldn't match to the same departure.
     */
    suspend fun liveLegDetails(estimate: RouteEstimate): List<LegLiveDetail?> = coroutineScope {
        estimate.legEstimates.map { legEstimate ->
            async {
                val leg = legEstimate.leg
                val part = mvgPartFor(
                    line = leg.lineShortName,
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
            headsign = part.line?.destination.orEmpty(),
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

    /**
     * The walk from [from] to [stopId]: MVG's walking route where it has one, otherwise a
     * straight-line estimate at walking pace (the same 1.1 m/s used for transfers).
     */
    suspend fun walkFromHere(from: MapPoint, stopId: String): WalkFromHere? =
        walkBetweenPointAndStop(from, stopId, towardsStop = true)
            ?.let { it.copy(minutes = de.mvvroute.app.domain.model.WalkingPace.current.scale(it.minutes)) }

    /**
     * On foot between an address [point] and the station [stopId] - to it when [towardsStop],
     * else from it. MVG's walking router first, then a straight line at walking pace. Null only
     * when the station isn't in the timetable cache and MVG couldn't route it either.
     */
    suspend fun walkBetweenPointAndStop(point: MapPoint, stopId: String, towardsStop: Boolean): WalkFromHere? {
        val nowUtc = java.time.Instant.now().toString()
        val address = MvgPlace.Coordinate(point.lat, point.lon)
        val station = MvgPlace.Station(stopId)
        val connections = runCatching {
            if (towardsStop) {
                mvgApiClient.routesBetween(address, station, nowUtc, listOf("PEDESTRIAN"))
            } else {
                mvgApiClient.routesBetween(station, address, nowUtc, listOf("PEDESTRIAN"))
            }
        }.getOrNull().orEmpty()
        MvgJourneys.walkFrom(connections)?.let { walk ->
            writePoints(endpointWalkFile(point, stopId, towardsStop), walk.path)
            return WalkFromHere(walk.minutes, walk.metres, walk.fromLabel, walk.path, routed = true)
        }

        // Fallback: straight line to the station's coordinates.
        val stationRow = cacheDao.station(stopId) ?: return null
        val target = MapPoint(stationRow.lat, stationRow.lon)
        val metres = de.mvvroute.app.domain.model.metresBetween(point, target)
        return WalkFromHere(
            minutes = de.mvvroute.app.domain.model.straightLineWalkMinutes(metres),
            metres = metres.toInt(),
            fromLabel = null,
            path = if (towardsStop) listOf(point, target) else listOf(target, point),
            routed = false,
        )
    }

    /**
     * [route] with its start/finish walks worked out for its current first and last stops.
     * A stored walk is kept if it was routed by MVG for the same stop, unless [force]; a walk
     * that can't be worked out at all keeps whatever was stored.
     */
    suspend fun withEndpointWalks(route: PreferredRoute, force: Boolean = false): PreferredRoute {
        val firstStop = route.legs.firstOrNull()?.boardStopId
        val lastStop = route.legs.lastOrNull()?.alightStopId
        suspend fun refreshed(endpoint: RouteEndpoint?, stopId: String?, towardsStop: Boolean): RouteEndpoint? {
            if (endpoint == null || stopId.isNullOrBlank()) return endpoint
            if (!force && endpoint.walkRouted && endpoint.walkStopId == stopId && endpoint.walkMinutes != null) return endpoint
            val walk = walkBetweenPointAndStop(endpoint.point, stopId, towardsStop) ?: return endpoint
            // Don't replace a routed walk for this stop with a straight-line guess from a bad connection.
            if (!walk.routed && endpoint.walkRouted && endpoint.walkStopId == stopId) return endpoint
            return endpoint.copy(
                walkMinutes = walk.minutes,
                walkMetres = walk.metres,
                walkRouted = walk.routed,
                walkStopId = stopId,
            )
        }
        return coroutineScope {
            val start = async { refreshed(route.start, firstStop, towardsStop = true) }
            val finish = async { refreshed(route.finish, lastStop, towardsStop = false) }
            route.copy(start = start.await(), finish = finish.await())
        }
    }

    /**
     * The walking paths from the start address to where the first leg's line starts, and from
     * where the last leg's line ends to the finish address, for the map. Routed from that drawn
     * point - the real platform once the line geometry is MVG's - rather than from the station's
     * centre, which can be out in the road and leave the walk hanging off the line. Without
     * [mapData] (or a segment for that leg), the station is used. Routed paths are cached on
     * disk; a failure draws a straight line.
     */
    suspend fun endpointWalkPaths(route: PreferredRoute, mapData: RouteMapData?): EndpointWalkPaths = coroutineScope {
        val lastLeg = route.legs.lastIndex
        val startAnchor = mapData?.segments?.firstOrNull { it.legIndex == 0 }?.points?.firstOrNull()
        val finishAnchor = mapData?.segments?.lastOrNull { it.legIndex == lastLeg }?.points?.lastOrNull()
        val start = route.start?.let { endpoint ->
            val stopId = route.legs.firstOrNull()?.boardStopId ?: return@let null
            async { anchoredWalk(endpoint.point, stopId, startAnchor, towardsStop = true) }
        }
        val finish = route.finish?.let { endpoint ->
            val stopId = route.legs.lastOrNull()?.alightStopId ?: return@let null
            async { anchoredWalk(endpoint.point, stopId, finishAnchor, towardsStop = false) }
        }
        val startWalk = start?.await()
        val finishWalk = finish?.await()
        EndpointWalkPaths(
            walks = listOfNotNull(startWalk?.first, finishWalk?.first),
            startMeasured = startWalk?.second,
            finishMeasured = finishWalk?.second,
        )
    }

    /**
     * The drawn walk, plus its MVG-measured minutes and metres when it was routed from the
     * platform (null otherwise) - kept beside the cached path, so a cached walk still has them.
     */
    private suspend fun anchoredWalk(
        address: MapPoint,
        stopId: String,
        anchor: MapPoint?,
        towardsStop: Boolean,
    ): Pair<RouteMapWalk, Pair<Int, Int>?>? {
        var measured: Pair<Int, Int>? = null
        val stopPoint = anchor ?: cacheDao.station(stopId)?.let { MapPoint(it.lat, it.lon) } ?: return null
        val raw = if (anchor != null) {
            val file = cacheFile(
                "walk-anchored|" + "%.6f,%.6f|%.6f,%.6f|$towardsStop".format(
                    java.util.Locale.ROOT, address.lat, address.lon, anchor.lat, anchor.lon,
                ),
            )
            val metaFile = File(file.path + ".meta")
            measured = runCatching {
                metaFile.readText().split(',').let { it[0].trim().toInt() to it[1].trim().toInt() }
            }.getOrNull()
            readPoints(file)?.takeIf { measured != null } ?: run {
                val nowUtc = java.time.Instant.now().toString()
                val addressPlace = MvgPlace.Coordinate(address.lat, address.lon)
                val anchorPlace = MvgPlace.Coordinate(anchor.lat, anchor.lon)
                val connections = runCatching {
                    if (towardsStop) {
                        mvgApiClient.routesBetween(addressPlace, anchorPlace, nowUtc, listOf("PEDESTRIAN"))
                    } else {
                        mvgApiClient.routesBetween(anchorPlace, addressPlace, nowUtc, listOf("PEDESTRIAN"))
                    }
                }.getOrNull().orEmpty()
                MvgJourneys.walkFrom(connections)?.let { walk ->
                    writePoints(file, walk.path)
                    runCatching { metaFile.writeText("${walk.minutes},${walk.metres}") }
                    measured = walk.minutes to walk.metres
                    walk.path
                }
            }
        } else {
            readPoints(endpointWalkFile(address, stopId, towardsStop))
                ?: walkBetweenPointAndStop(address, stopId, towardsStop)?.path
        }
        val from = if (towardsStop) address else stopPoint
        val to = if (towardsStop) stopPoint else address
        return RouteMapWalk(de.mvvroute.app.domain.model.RouteGeometry.connectWalk(raw.orEmpty(), from, to)) to measured
    }

    private fun endpointWalkFile(point: MapPoint, stopId: String, towardsStop: Boolean): File =
        cacheFile("walk|" + "%.6f,%.6f".format(java.util.Locale.ROOT, point.lat, point.lon) + "|$stopId|$towardsStop")

    /** MVG journeys per (from, to, time, modes), briefly shared by the map, walks and live stop times. */
    private val mvgRoutesCache = ConcurrentHashMap<String, Pair<Long, Deferred<List<de.mvvroute.app.data.mvg.MvgConnection>?>>>()

    private suspend fun mvgRoutes(
        from: String,
        to: String,
        departureUtc: String,
        transportTypes: List<String>,
    ): List<de.mvvroute.app.data.mvg.MvgConnection>? {
        val key = "$from|$to|$departureUtc|${transportTypes.joinToString(",")}"
        val now = System.currentTimeMillis()
        val cached = mvgRoutesCache[key]?.takeIf { now - it.first < DEPARTURES_CACHE_MILLIS }?.second
        val deferred = cached ?: fetchScope.async {
            runCatching { mvgApiClient.routes(from, to, departureUtc, transportTypes) }.getOrNull()
        }.also { mvgRoutesCache[key] = now to it }
        return deferred.await()
    }

    /**
     * The part of an MVG journey that rides [line] from [boardStopId] to [alightStopId],
     * preferring the one leaving at [scheduledDeparture] - i.e. the same trip the estimate chose.
     * With [requireSameDeparture], only that exact departure counts.
     */
    private suspend fun mvgPartFor(
        line: String,
        routeType: Int?,
        boardStopId: String,
        alightStopId: String,
        scheduledDeparture: LocalDateTime,
        requireSameDeparture: Boolean,
    ): de.mvvroute.app.data.mvg.MvgConnectionPart? {
        val departureUtc = scheduledDeparture.minusMinutes(2).atZone(MUNICH_ZONE).toInstant().toString()
        val transportTypes = listOfNotNull(MvgMatching.transportTypeFor(line, routeType))
        val connections = mvgRoutes(boardStopId, alightStopId, departureUtc, transportTypes) ?: return null
        return MvgMatching.matchPart(connections, line, boardStopId, alightStopId, scheduledDeparture, MUNICH_ZONE, requireSameDeparture)
    }

    private data class ResolvedStops(
        val stopDetails: List<LegStopDetail?>,
        val linePerLeg: List<String?>,
        val pendingSegments: List<PendingSegment>,
        val stops: List<MapStop>,
    )

    /** The last resolved stops, so the quick and full map passes don't each re-read trips.txt. */
    @Volatile private var lastResolvedStops: Pair<List<LegEstimateKey>, ResolvedStops>? = null

    private data class LegEstimateKey(val tripId: String, val board: String, val alight: String, val departure: LocalDateTime)

    private suspend fun stopsFor(estimate: RouteEstimate): ResolvedStops {
        val key = estimate.legEstimates.map { LegEstimateKey(it.tripId, it.leg.boardStopId, it.leg.alightStopId, it.scheduledDeparture) }
        lastResolvedStops?.takeIf { it.first == key }?.let { return it.second }
        return resolveStops(estimate).also { lastResolvedStops = key to it }
    }

    private suspend fun resolveStops(estimate: RouteEstimate): ResolvedStops {
        val tripIds = estimate.legEstimates.map { it.tripId }.toSet()
        val queries = estimate.legEstimates.map { TripStopQuery(it.tripId, it.leg.boardStopId, it.leg.alightStopId) }
        val stationSequenceByQuery: Map<TripStopQuery, List<TripStopCall>>
        val routeInfoByTrip: Map<String, de.mvvroute.app.data.gtfs.TripRouteInfo>
        if (extractedDir.isDirectory) {
            stationSequenceByQuery = importer.readTripStopSequence(extractedDir, queries)
            routeInfoByTrip = importer.readRouteInfo(extractedDir, tripIds)
        } else {
            stationSequenceByQuery = emptyMap()
            routeInfoByTrip = emptyMap()
        }

        val stopCache = HashMap<String, MapStop?>()
        suspend fun stopFor(stationId: String): MapStop? =
            stopCache.getOrPut(stationId) {
                cacheDao.station(stationId)?.let { MapStop(it.name, MapPoint(it.lat, it.lon)) }
            }

        val pendingSegments = mutableListOf<PendingSegment>()
        val stopDetails = mutableListOf<LegStopDetail?>()
        for ((legIndex, legEstimate) in estimate.legEstimates.withIndex()) {
            val leg = legEstimate.leg
            val query = TripStopQuery(legEstimate.tripId, leg.boardStopId, leg.alightStopId)
            val calls = stationSequenceByQuery[query]?.takeIf { it.size >= 2 }

            stopDetails += calls?.let { resolved ->
                // GTFS call times are seconds since the service day's start, and the engine already
                // placed this leg's boarding on a real date - so anchoring on the boarding call
                // turns every other call into a real timestamp, past-midnight ones included.
                val serviceDayStart = legEstimate.scheduledDeparture
                    .minusSeconds(resolved.first().departureSeconds.toLong())
                LegStopDetail(
                    stopsTravelled = resolved.size - 1,
                    intermediateStops = resolved.drop(1).dropLast(1).mapNotNull { call ->
                        stopFor(call.stationId)?.let { stop ->
                            LegIntermediateStop(
                                stationId = call.stationId,
                                name = stop.name,
                                time = serviceDayStart
                                    .plusSeconds(call.arrivalSeconds.toLong()),
                            )
                        }
                    },
                )
            }

            val stationIds = calls?.map { it.stationId } ?: listOf(leg.boardStopId, leg.alightStopId)
            val stopPoints = stationIds.mapNotNull { stopFor(it)?.point }
            if (stopPoints.size < 2) continue

            val info = routeInfoByTrip[legEstimate.tripId]
            // An "any S-Bahn" leg is drawn with the line the chosen train actually is.
            val drawnLine = info?.lineShortName?.takeIf { it.isNotBlank() && isAnySBahn(leg.lineShortName) }
                ?: leg.lineShortName
            pendingSegments += PendingSegment(
                legIndex = legIndex,
                lineShortName = drawnLine,
                stopPoints = stopPoints,
                routeType = info?.routeType,
                boardStopId = leg.boardStopId,
                alightStopId = leg.alightStopId,
                departure = legEstimate.scheduledDeparture,
            )
        }

        val linePerLeg = estimate.legEstimates.map { routeInfoByTrip[it.tripId]?.lineShortName?.takeIf { name -> name.isNotBlank() } }
        return ResolvedStops(stopDetails, linePerLeg, pendingSegments, stopCache.values.filterNotNull())
    }

    /** A leg's stops resolved and waiting for its line geometry to be looked up. */
    private data class PendingSegment(
        val legIndex: Int,
        val lineShortName: String,
        val stopPoints: List<MapPoint>,
        val routeType: Int?,
        val boardStopId: String,
        val alightStopId: String,
        val departure: LocalDateTime,
    )

    /**
     * The path MVG's own journey planner draws for this ride: ask it for connections between the
     * leg's two stations around the leg's departure and take the part on the same line that
     * runs exactly board-to-alight. Same servers as the live delays, so it works wherever those
     * do - unlike the public Overpass servers, which are often overloaded or unreachable.
     */
    private suspend fun mvgPathFor(pending: PendingSegment): List<MapPoint>? =
        mvgPartFor(
            line = pending.lineShortName,
            routeType = pending.routeType,
            boardStopId = pending.boardStopId,
            alightStopId = pending.alightStopId,
            scheduledDeparture = pending.departure,
            requireSameDeparture = false,
        )?.pathPolyline
            ?.takeIf { it.isNotBlank() }
            ?.let { de.mvvroute.app.domain.model.RouteGeometry.decodePolyline(it) }
            ?.takeIf { it.size >= 2 }

    /**
     * The walk between two consecutive legs, as MVG's planner draws it: the in-station path from
     * one platform to the next, or a footpath between two stations. Falls back to a straight
     * dotted hop between the two lines' ends. Null when the change needs no visible walk.
     */
    private suspend fun walkBetween(
        arriving: PendingSegment,
        departing: PendingSegment,
        from: MapPoint,
        to: MapPoint,
        allowNetwork: Boolean,
    ): de.mvvroute.app.domain.model.RouteMapWalk? {
        val key = "walk|${arriving.lineShortName}|${arriving.boardStopId}|${arriving.alightStopId}|" +
            "${departing.lineShortName}|${departing.boardStopId}|${departing.alightStopId}"
        val file = cacheFile(key)
        val stored = readPoints(file)
        val path = stored
            ?: if (allowNetwork) mvgWalkFor(arriving, departing)?.also { writePoints(file, it) } else null

        // Join the walk onto both lines so the dotted path reads as one continuous route.
        val points = buildList {
            add(from)
            path?.let { addAll(it) }
            add(to)
        }.fold(mutableListOf<MapPoint>()) { acc, p ->
            if (acc.isEmpty() || de.mvvroute.app.domain.model.metresBetween(acc.last(), p) > 1.0) acc += p
            acc
        }
        val length = points.zipWithNext().sumOf { (a, b) -> de.mvvroute.app.domain.model.metresBetween(a, b) }
        return if (points.size >= 2 && length >= MIN_DRAWN_WALK_METRES) de.mvvroute.app.domain.model.RouteMapWalk(points) else null
    }

    private suspend fun mvgWalkFor(arriving: PendingSegment, departing: PendingSegment): List<MapPoint>? {
        fun matches(part: de.mvvroute.app.data.mvg.MvgConnectionPart, pending: PendingSegment): Boolean {
            val label = part.line?.label.orEmpty()
            val sameLine = label == pending.lineShortName ||
                (isAnySBahn(pending.lineShortName) && isNumberedSBahn(label))
            return sameLine && part.from?.stationGlobalId == pending.boardStopId &&
                part.to?.stationGlobalId == pending.alightStopId
        }
        fun decode(polyline: String?) =
            polyline?.takeIf { it.isNotBlank() }?.let { de.mvvroute.app.domain.model.RouteGeometry.decodePolyline(it) }.orEmpty()

        // 1) A planner journey that rides both legs: its interchange path is the real walk.
        val departureUtc = arriving.departure.minusMinutes(2).atZone(MUNICH_ZONE).toInstant().toString()
        val bothLegs = runCatching {
            mvgApiClient.routes(arriving.boardStopId, departing.alightStopId, departureUtc)
        }.getOrNull().orEmpty()
        for (connection in bothLegs) {
            val parts = connection.parts
            val first = parts.indexOfFirst { matches(it, arriving) }
            if (first < 0) continue
            val next = (first + 1 until parts.size).firstOrNull { parts[it].line?.transportType != "PEDESTRIAN" } ?: continue
            if (!matches(parts[next], departing)) continue
            val walk = decode(parts[first].interchangePathPolyline) +
                (first + 1 until next).flatMap { decode(parts[it].pathPolyline) }
            if (walk.size >= 2) return walk
        }

        // 2) Between two different stations: a walking-only journey between them.
        if (arriving.alightStopId != departing.boardStopId) {
            val arrivalUtc = arriving.departure.atZone(MUNICH_ZONE).toInstant().toString()
            val footOnly = runCatching {
                mvgApiClient.routes(arriving.alightStopId, departing.boardStopId, arrivalUtc)
            }.getOrNull().orEmpty()
                .firstOrNull { c -> c.parts.isNotEmpty() && c.parts.all { it.line?.transportType == "PEDESTRIAN" } }
            val walk = footOnly?.parts?.flatMap { decode(it.pathPolyline) }.orEmpty()
            if (walk.size >= 2) return walk
        }
        return null
    }

    private fun cacheFile(key: String): File {
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        return File(alignmentDir, digest.joinToString("") { "%02x".format(it) } + ".txt")
    }

    private fun readPoints(file: File): List<MapPoint>? = runCatching {
        if (!file.isFile) return null
        file.readLines().mapNotNull { line ->
            val parts = line.split(',')
            if (parts.size == 2) MapPoint(parts[0].toDouble(), parts[1].toDouble()) else null
        }.takeIf { it.size >= 2 }
    }.getOrNull()

    private fun writePoints(file: File, points: List<MapPoint>) {
        runCatching {
            alignmentDir.mkdirs()
            file.writeText(points.joinToString("\n") { "${it.lat},${it.lon}" })
        }
    }

    private fun alignmentFile(pending: PendingSegment): File {
        val key = pending.lineShortName + "|" + pending.stopPoints.joinToString(";") {
            "%.5f,%.5f".format(java.util.Locale.ROOT, it.lat, it.lon)
        }
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        return File(alignmentDir, digest.joinToString("") { "%02x".format(it) } + ".txt")
    }

    private fun readStoredAlignment(pending: PendingSegment): List<MapPoint>? = runCatching {
        val file = alignmentFile(pending)
        if (!file.isFile) return null
        file.readLines().mapNotNull { line ->
            val parts = line.split(',')
            if (parts.size == 2) MapPoint(parts[0].toDouble(), parts[1].toDouble()) else null
        }.takeIf { it.size >= 2 }
    }.getOrNull()

    private fun storeAlignment(pending: PendingSegment, points: List<MapPoint>) {
        runCatching {
            alignmentDir.mkdirs()
            alignmentFile(pending).writeText(points.joinToString("\n") { "${it.lat},${it.lon}" })
        }
    }

    /**
     * The best line geometry available for a leg, in descending order of truthfulness:
     *
     * 1. OpenStreetMap's own route relation for this line - the real alignment, and the only
     *    option that works for rail and tram as well as road modes.
     * 2. For a road-based mode only, the road network via OSRM. A fair approximation of a bus's
     *    path; meaningless for a train, which is why it's gated on the GTFS route_type.
     * 3. Straight hops between the real stops.
     *
     * Both services are free, shared and rate-limited, so results are cached for the process's
     * lifetime and every failure simply falls through to the next option.
     */
    private suspend fun alignmentFor(pending: PendingSegment): List<MapPoint> {
        val lineShortName = pending.lineShortName
        val stopPoints = pending.stopPoints
        val routeType = pending.routeType
        val cacheKey = lineShortName to stopPoints
        alignmentCache[cacheKey]?.let { return it }
        readStoredAlignment(pending)?.let { stored ->
            alignmentCache[cacheKey] = stored
            return stored
        }

        val alignment = mvgPathFor(pending)
            ?: overpassRouteClient.alignmentFor(lineShortName, stopPoints)
            ?: if (routeType in ROAD_BASED_GTFS_ROUTE_TYPES) roadRoutingClient.roadRoute(stopPoints) else null

        val resolved = alignment ?: stopPoints
        // Only worth remembering a real alignment - caching the straight-line fallback would pin
        // a transient Overpass outage for the rest of the session.
        if (alignment != null) {
            alignmentCache[cacheKey] = resolved
            storeAlignment(pending, resolved)
        }
        return resolved
    }
}
