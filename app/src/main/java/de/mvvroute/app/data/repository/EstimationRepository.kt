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
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.MapStop
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.RouteEstimationEngine
import de.mvvroute.app.domain.model.RouteMapData
import de.mvvroute.app.domain.model.RouteMapSegment
import kotlinx.coroutines.async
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

/** Live-match tolerance: how far a live departure's planned time may differ from our scheduled guess and still count as "the same trip". */
private const val LIVE_MATCH_TOLERANCE_MINUTES = 6

/** A stop a leg passes through without the rider boarding or alighting there, for the expandable stop list. */
data class LegIntermediateStop(val name: String, val time: LocalDateTime)

/** What a leg's chosen trip actually calls at between board and alight. */
data class LegStopDetail(
    /** Stops travelled - the boarding stop doesn't count, so a direct hop is 1. */
    val stopsTravelled: Int,
    val intermediateStops: List<LegIntermediateStop>,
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
    private val extractedDir: File get() = File(gtfsRootDir, "extracted")

    suspend fun estimateNow(route: PreferredRoute, useLiveData: Boolean): RouteEstimateResult {
        val (engine, candidatesByLeg) = prepare(route)
        return engine.estimate(route, candidatesByLeg, LocalDateTime.now(MUNICH_ZONE), lookupFor(useLiveData))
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
        return engine.estimate(route, candidatesByLeg, anchor, lookupFor(useLiveData))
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
        return engine.estimate(
            route,
            candidatesByLeg,
            engine.anchorFor(route, previousDeparture),
            lookupFor(useLiveData),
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

    private fun lookupFor(useLiveData: Boolean): LiveDelayLookup =
        if (useLiveData) liveLookup() else LiveDelayLookup { _, _, _ -> null }

    private fun liveLookup(): LiveDelayLookup = LiveDelayLookup { leg, headsign, scheduledDeparture ->
        fetchLiveDelay(leg, headsign, scheduledDeparture)
    }

    private suspend fun fetchLiveDelay(leg: Leg, headsign: String, scheduledDeparture: LocalDateTime): Int? {
        val targetEpochMillis = scheduledDeparture.atZone(MUNICH_ZONE).toInstant().toEpochMilli()
        return try {
            mvgApiClient.departures(globalId = leg.boardStopId, limit = 40, offsetMinutes = -5)
                .asSequence()
                .filter { it.label == leg.lineShortName }
                .filter { headsign.isBlank() || it.destination == headsign || it.destination.contains(headsign) || headsign.contains(it.destination) }
                .map { it to abs(it.plannedDepartureTime - targetEpochMillis) }
                .filter { (_, diffMillis) -> diffMillis <= LIVE_MATCH_TOLERANCE_MINUTES * 60_000L }
                .minByOrNull { (_, diffMillis) -> diffMillis }
                ?.first?.delayInMinutes
        } catch (e: Exception) {
            // Any failure here (network, parsing, unexpected API shape) just means "no live
            // data" - the caller always has a schedule-only fallback.
            null
        }
    }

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
    suspend fun mapDataFor(estimate: RouteEstimate): RouteMapResult {
        val tripIds = estimate.legEstimates.map { it.tripId }.toSet()
        val queries = estimate.legEstimates.map { TripStopQuery(it.tripId, it.leg.boardStopId, it.leg.alightStopId) }
        val stationSequenceByQuery: Map<TripStopQuery, List<TripStopCall>>
        val routeTypeByTrip: Map<String, Int>
        if (extractedDir.isDirectory) {
            stationSequenceByQuery = importer.readTripStopSequence(extractedDir, queries)
            routeTypeByTrip = importer.readRouteTypes(extractedDir, tripIds)
        } else {
            stationSequenceByQuery = emptyMap()
            routeTypeByTrip = emptyMap()
        }

        val stopCache = HashMap<String, MapStop?>()
        suspend fun stopFor(stationId: String): MapStop? =
            stopCache.getOrPut(stationId) {
                cacheDao.station(stationId)?.let { MapStop(it.name, MapPoint(it.lat, it.lon)) }
            }

        val pendingSegments = mutableListOf<PendingSegment>()
        val stopDetails = mutableListOf<LegStopDetail?>()
        for (legEstimate in estimate.legEstimates) {
            val leg = legEstimate.leg
            val query = TripStopQuery(legEstimate.tripId, leg.boardStopId, leg.alightStopId)
            val calls = stationSequenceByQuery[query]?.takeIf { it.size >= 2 }

            stopDetails += calls?.let { resolved ->
                // GTFS call times are seconds since the service day's start, and the engine already
                // placed this leg's boarding on a real date - so anchoring on the boarding call
                // turns every other call into a real timestamp, past-midnight ones included.
                val serviceDayStart = legEstimate.scheduledDeparture
                    .minusSeconds(resolved.first().departureSeconds.toLong())
                val delayMinutes = legEstimate.liveDelayMinutes?.toLong() ?: 0L
                LegStopDetail(
                    stopsTravelled = resolved.size - 1,
                    intermediateStops = resolved.drop(1).dropLast(1).mapNotNull { call ->
                        stopFor(call.stationId)?.let { stop ->
                            LegIntermediateStop(
                                name = stop.name,
                                time = serviceDayStart
                                    .plusSeconds(call.arrivalSeconds.toLong())
                                    .plusMinutes(delayMinutes),
                            )
                        }
                    },
                )
            }

            val stationIds = calls?.map { it.stationId } ?: listOf(leg.boardStopId, leg.alightStopId)
            val stopPoints = stationIds.mapNotNull { stopFor(it)?.point }
            if (stopPoints.size < 2) continue

            pendingSegments += PendingSegment(leg.lineShortName, stopPoints, routeTypeByTrip[legEstimate.tripId])
        }

        // Each leg's geometry is an independent network lookup, so they go out together rather
        // than one after another - a four-leg journey otherwise waits through four round trips.
        // Station coordinates were all resolved above, so nothing here touches the shared cache.
        val segments = coroutineScope {
            pendingSegments
                .map { pending ->
                    async { RouteMapSegment(pending.lineShortName, alignmentFor(pending)) }
                }
                .awaitAll()
        }

        return RouteMapResult(
            mapData = if (segments.isEmpty()) null else RouteMapData(segments, stopCache.values.filterNotNull()),
            stopDetailsPerLeg = stopDetails,
        )
    }

    /** A leg's stops resolved and waiting for its line geometry to be looked up. */
    private data class PendingSegment(val lineShortName: String, val stopPoints: List<MapPoint>, val routeType: Int?)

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
        val (lineShortName, stopPoints, routeType) = pending
        val cacheKey = lineShortName to stopPoints
        alignmentCache[cacheKey]?.let { return it }

        val alignment = overpassRouteClient.alignmentFor(lineShortName, stopPoints)
            ?: if (routeType in ROAD_BASED_GTFS_ROUTE_TYPES) roadRoutingClient.roadRoute(stopPoints) else null

        val resolved = alignment ?: stopPoints
        // Only worth remembering a real alignment - caching the straight-line fallback would pin
        // a transient Overpass outage for the rest of the session.
        if (alignment != null) alignmentCache[cacheKey] = resolved
        return resolved
    }
}
