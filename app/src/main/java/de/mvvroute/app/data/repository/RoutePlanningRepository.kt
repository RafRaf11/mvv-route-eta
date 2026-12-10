package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.gtfs.GtfsImporter
import de.mvvroute.app.data.mvg.MvgApiClient
import de.mvvroute.app.data.mvg.MvgJourneys
import de.mvvroute.app.data.mvg.MvgPlace
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.ConnectionScanRouter
import de.mvvroute.app.domain.model.Connection
import de.mvvroute.app.domain.model.Footpath
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PlannedLeg
import de.mvvroute.app.domain.model.ServiceCalendar
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/** One journey option the planner found: the legs to ride, and the clock window they span. */
data class JourneyOption(
    val legs: List<Leg>,
    val departure: LocalDateTime,
    val arrival: LocalDateTime,
) {
    val durationMinutes: Long get() = Duration.between(departure, arrival).toMinutes()
}

sealed interface RoutePlanResult {
    data class Success(val options: List<JourneyOption>) : RoutePlanResult
    data object NoTimetable : RoutePlanResult
    data object NotFound : RoutePlanResult
    /** Planning to or from an address needs MVG's planner, which couldn't be reached. */
    data object Offline : RoutePlanResult
}

/** Where a planned journey starts or ends: a timetable station, or a street address. */
sealed interface PlanPlace {
    val name: String

    data class Station(val stationId: String, override val name: String) : PlanPlace
    data class Address(
        val endpoint: RouteEndpoint,
        val isSavedPlace: Boolean = false,
        /** Shown under the suggestion: "80687 München", or a saved place's address. */
        val detail: String? = null,
        val fullAddress: String? = null,
    ) : PlanPlace {
        override val name: String get() = endpoint.label
    }
}

/**
 * Plans a journey across the whole network when the caller doesn't already know which lines to
 * take - the fallback for [GtfsSyncRepository.importCandidatesFor], which only matches legs the
 * user has already specified. Scoped to same-day journeys; transfers happen at the same station
 * or by a short walk to a nearby one ([GtfsImporter.buildFootpaths]). See
 * [de.mvvroute.app.domain.model.ConnectionScanRouter] for the search itself.
 */
class RoutePlanningRepository(
    private val gtfsRootDir: File,
    private val cacheDao: GtfsCacheDao,
    private val importer: GtfsImporter = GtfsImporter(),
    private val mvgApiClient: MvgApiClient? = null,
) {
    private val extractedDir: File get() = File(gtfsRootDir, "extracted")

    // The full network scan streams the ~260MB stop_times.txt, so cache its result per calendar
    // day: a user trying a few origin/destination pairs in one sitting shouldn't re-pay that cost
    // each time. Keyed on the feed's import timestamp too, so a fresh "Update timetable" (which
    // can change calendars/trips) never serves a stale cached result.
    private data class ConnectionsCacheKey(val date: LocalDate, val feedImportedAtEpochMillis: Long)
    private var cachedKey: ConnectionsCacheKey? = null
    private var cachedConnections: List<Connection>? = null
    private var cachedFootpaths: Pair<Long, Map<String, List<Footpath>>>? = null

    suspend fun planJourneys(
        originStationId: String,
        originStationName: String,
        destinationStationId: String,
        destinationStationName: String,
        now: LocalDateTime,
        maxOptions: Int = 5,
    ): RoutePlanResult {
        if (!extractedDir.isDirectory) return RoutePlanResult.NoTimetable

        val calendar = loadServiceCalendar(cacheDao)
        val today = now.toLocalDate()
        val connections = connectionsForDate(today, calendar)

        val journeys = ConnectionScanRouter.findJourneys(
            connections,
            originStationId,
            destinationStationId,
            startSeconds = now.toLocalTime().toSecondOfDay(),
            maxJourneys = maxOptions,
            footpaths = footpaths(),
        )
        if (journeys.isEmpty()) return RoutePlanResult.NotFound

        val names = resolveStationNames(
            journeys.flatMap { it.legs },
            originStationId,
            originStationName,
            destinationStationId,
            destinationStationName,
        )
        // GTFS seconds run from the service day's start and can exceed 24h for a past-midnight
        // trip, so adding them to midnight rolls into the next day on its own.
        val serviceDayStart = today.atStartOfDay()
        val options = journeys.map { journey ->
            JourneyOption(
                legs = journey.legs.map { planned ->
                    Leg(
                        boardStopId = planned.boardStationId,
                        boardStopName = names[planned.boardStationId] ?: planned.boardStationId,
                        lineShortName = planned.lineShortName,
                        alightStopId = planned.alightStationId,
                        alightStopName = names[planned.alightStationId] ?: planned.alightStationId,
                    )
                },
                departure = serviceDayStart.plusSeconds(journey.departureSeconds.toLong()),
                arrival = serviceDayStart.plusSeconds(journey.arrivalSeconds.toLong()),
            )
        }
        return RoutePlanResult.Success(options)
    }

    /**
     * Journeys between any two places, stations or addresses. Two stations use the timetable's
     * own search ([planJourneys]); an address needs MVG's planner, which walks to and from the
     * best stops itself. Each option's legs are the rides only - the walks at either end become
     * the route's start/finish addresses.
     */
    suspend fun planBetween(
        origin: PlanPlace,
        destination: PlanPlace,
        now: LocalDateTime,
        maxOptions: Int = 5,
    ): RoutePlanResult {
        if (origin is PlanPlace.Station && destination is PlanPlace.Station) {
            return planJourneys(origin.stationId, origin.name, destination.stationId, destination.name, now, maxOptions)
        }
        if (!extractedDir.isDirectory) return RoutePlanResult.NoTimetable
        val client = mvgApiClient ?: return RoutePlanResult.Offline
        val departureUtc = now.atZone(MUNICH_ZONE).toInstant().toString()
        val connections = runCatching {
            client.routesBetween(origin.toMvgPlace(), destination.toMvgPlace(), departureUtc)
        }.getOrNull() ?: return RoutePlanResult.Offline

        val journeys = MvgJourneys.journeysFrom(connections, MUNICH_ZONE).take(maxOptions)
        if (journeys.isEmpty()) return RoutePlanResult.NotFound
        val names = HashMap<String, String>()
        suspend fun nameFor(id: String, mvgName: String): String =
            names.getOrPut(id) { cacheDao.stationName(id) ?: mvgName }
        return RoutePlanResult.Success(
            journeys.map { journey ->
                JourneyOption(
                    legs = journey.rides.map { ride ->
                        Leg(
                            boardStopId = ride.boardStationId,
                            boardStopName = nameFor(ride.boardStationId, ride.boardStationName),
                            lineShortName = ride.lineLabel,
                            alightStopId = ride.alightStationId,
                            alightStopName = nameFor(ride.alightStationId, ride.alightStationName),
                        )
                    },
                    departure = journey.departure,
                    arrival = journey.arrival,
                )
            },
        )
    }

    private fun PlanPlace.toMvgPlace(): MvgPlace = when (this) {
        is PlanPlace.Station -> MvgPlace.Station(stationId)
        is PlanPlace.Address -> MvgPlace.Coordinate(endpoint.lat, endpoint.lon)
    }

    private suspend fun connectionsForDate(date: LocalDate, calendar: ServiceCalendar): List<Connection> {
        val feedImportedAt = cacheDao.getFeedMeta()?.importedAtEpochMillis ?: 0L
        val key = ConnectionsCacheKey(date, feedImportedAt)
        cachedConnections?.let { if (cachedKey == key) return it }

        val connections = importer.buildConnectionsForPlanning(extractedDir, date, calendar)
        cachedKey = key
        cachedConnections = connections
        return connections
    }

    /** Depends only on stops.txt, so it is kept until the next timetable update. */
    private suspend fun footpaths(): Map<String, List<Footpath>> {
        val feedImportedAt = cacheDao.getFeedMeta()?.importedAtEpochMillis ?: 0L
        cachedFootpaths?.let { (key, value) -> if (key == feedImportedAt) return value }
        val footpaths = importer.buildFootpaths(extractedDir)
        cachedFootpaths = feedImportedAt to footpaths
        return footpaths
    }

    private suspend fun resolveStationNames(
        plannedLegs: List<PlannedLeg>,
        originStationId: String,
        originStationName: String,
        destinationStationId: String,
        destinationStationName: String,
    ): Map<String, String> {
        val names = HashMap<String, String>()
        names[originStationId] = originStationName
        names[destinationStationId] = destinationStationName
        for (planned in plannedLegs) {
            for (id in listOf(planned.boardStationId, planned.alightStationId)) {
                if (!names.containsKey(id)) {
                    names[id] = cacheDao.stationName(id) ?: id
                }
            }
        }
        return names
    }
}
