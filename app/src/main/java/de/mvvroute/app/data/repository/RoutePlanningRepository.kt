package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.gtfs.GtfsImporter
import de.mvvroute.app.domain.model.ConnectionScanRouter
import de.mvvroute.app.domain.model.Connection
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
}

/**
 * Plans a journey across the whole network when the caller doesn't already know which lines to
 * take - the fallback for [GtfsSyncRepository.importCandidatesFor], which only matches legs the
 * user has already specified. Scoped to same-day, same-station transfers only; see
 * [de.mvvroute.app.domain.model.ConnectionScanRouter] for the search itself.
 */
class RoutePlanningRepository(
    private val gtfsRootDir: File,
    private val cacheDao: GtfsCacheDao,
    private val importer: GtfsImporter = GtfsImporter(),
) {
    private val extractedDir: File get() = File(gtfsRootDir, "extracted")

    // The full network scan streams the ~260MB stop_times.txt, so cache its result per calendar
    // day: a user trying a few origin/destination pairs in one sitting shouldn't re-pay that cost
    // each time. Keyed on the feed's import timestamp too, so a fresh "Update timetable" (which
    // can change calendars/trips) never serves a stale cached result.
    private data class ConnectionsCacheKey(val date: LocalDate, val feedImportedAtEpochMillis: Long)
    private var cachedKey: ConnectionsCacheKey? = null
    private var cachedConnections: List<Connection>? = null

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

    private suspend fun connectionsForDate(date: LocalDate, calendar: ServiceCalendar): List<Connection> {
        val feedImportedAt = cacheDao.getFeedMeta()?.importedAtEpochMillis ?: 0L
        val key = ConnectionsCacheKey(date, feedImportedAt)
        cachedConnections?.let { if (cachedKey == key) return it }

        val connections = importer.buildConnectionsForPlanning(extractedDir, date, calendar)
        cachedKey = key
        cachedConnections = connections
        return connections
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
