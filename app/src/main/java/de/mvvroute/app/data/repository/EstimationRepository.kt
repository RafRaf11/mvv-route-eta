package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.db.dao.LegTripCandidateDao
import de.mvvroute.app.data.gtfs.GtfsImporter
import de.mvvroute.app.data.gtfs.ROAD_BASED_GTFS_ROUTE_TYPES
import de.mvvroute.app.data.gtfs.TripStopQuery
import de.mvvroute.app.data.mvg.MvgApiClient
import de.mvvroute.app.data.routing.OsrmRoutingClient
import de.mvvroute.app.domain.model.GtfsTime
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegTripCandidate
import de.mvvroute.app.domain.model.LiveDelayLookup
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.MapStop
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.RouteEstimationEngine
import de.mvvroute.app.domain.model.RouteMapData
import de.mvvroute.app.domain.model.RouteMapSegment
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs

/** Everything in this app that isn't explicitly UTC is assumed to be this zone - matching both the GTFS feed and the MVG API. */
val MUNICH_ZONE: ZoneId = ZoneId.of("Europe/Berlin")

/** Live-match tolerance: how far a live departure's planned time may differ from our scheduled guess and still count as "the same trip". */
private const val LIVE_MATCH_TOLERANCE_MINUTES = 6

/**
 * Everything the estimate screen needs that comes from resolving each leg's actual trip against
 * the GTFS files - both produced by the same single pass over stop_times.txt, since that file is
 * ~260MB and scanning it twice per estimate would be pure waste.
 */
data class RouteMapResult(
    val mapData: RouteMapData?,
    /**
     * Stops travelled per leg ("5 stops"), aligned by index with [RouteEstimate.legEstimates].
     * Null for a leg whose trip stop sequence couldn't be resolved.
     */
    val stopCountsPerLeg: List<Int?>,
)

class EstimationRepository(
    private val candidateDao: LegTripCandidateDao,
    private val cacheDao: GtfsCacheDao,
    private val gtfsRootDir: File,
    private val mvgApiClient: MvgApiClient = MvgApiClient(),
    private val importer: GtfsImporter = GtfsImporter(),
    private val roadRoutingClient: OsrmRoutingClient = OsrmRoutingClient(),
) {
    private val extractedDir: File get() = File(gtfsRootDir, "extracted")

    suspend fun estimateNow(route: PreferredRoute, useLiveData: Boolean): RouteEstimateResult {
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

        val engine = RouteEstimationEngine(calendar)
        val lookup = if (useLiveData) liveLookup() else LiveDelayLookup { _, _, _ -> null }
        val now = LocalDateTime.now(MUNICH_ZONE)
        return engine.estimate(route, candidatesByLeg, now, lookup)
    }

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
        val stationSequenceByQuery: Map<TripStopQuery, List<String>>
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

        val segments = mutableListOf<RouteMapSegment>()
        val stopCounts = mutableListOf<Int?>()
        for (legEstimate in estimate.legEstimates) {
            val leg = legEstimate.leg
            val query = TripStopQuery(legEstimate.tripId, leg.boardStopId, leg.alightStopId)
            val resolvedStations = stationSequenceByQuery[query]?.takeIf { it.isNotEmpty() }
            // Stops *travelled*, so the boarding stop itself doesn't count - a direct two-station
            // hop reads "1 stop".
            stopCounts += resolvedStations?.takeIf { it.size >= 2 }?.let { it.size - 1 }

            val stationIds = resolvedStations ?: listOf(leg.boardStopId, leg.alightStopId)
            val stopPoints = stationIds.mapNotNull { stopFor(it)?.point }
            if (stopPoints.size < 2) continue

            val isRoadBased = routeTypeByTrip[legEstimate.tripId] in ROAD_BASED_GTFS_ROUTE_TYPES
            val points = if (isRoadBased) roadRoutingClient.roadRoute(stopPoints) ?: stopPoints else stopPoints
            segments += RouteMapSegment(leg.lineShortName, points)
        }

        return RouteMapResult(
            mapData = if (segments.isEmpty()) null else RouteMapData(segments, stopCache.values.filterNotNull()),
            stopCountsPerLeg = stopCounts,
        )
    }
}
