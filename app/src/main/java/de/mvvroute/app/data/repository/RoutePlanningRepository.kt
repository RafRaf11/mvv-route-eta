package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.gtfs.GtfsImporter
import de.mvvroute.app.domain.model.ConnectionScanRouter
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PlannedLeg
import java.io.File
import java.time.LocalDateTime

sealed interface RoutePlanResult {
    data class Success(val legs: List<Leg>) : RoutePlanResult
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

    suspend fun planFastestRoute(
        originStationId: String,
        originStationName: String,
        destinationStationId: String,
        destinationStationName: String,
        now: LocalDateTime,
    ): RoutePlanResult {
        if (!extractedDir.isDirectory) return RoutePlanResult.NoTimetable

        val calendar = loadServiceCalendar(cacheDao)
        val today = now.toLocalDate()
        val connections = importer.buildConnectionsForPlanning(extractedDir, today, calendar)

        val startSeconds = now.toLocalTime().toSecondOfDay()
        val plannedLegs = ConnectionScanRouter.findFastestRoute(
            connections,
            originStationId,
            destinationStationId,
            startSeconds,
        ) ?: return RoutePlanResult.NotFound

        if (plannedLegs.isEmpty()) return RoutePlanResult.NotFound

        val names = resolveStationNames(plannedLegs, originStationId, originStationName, destinationStationId, destinationStationName)
        val legs = plannedLegs.map { planned ->
            Leg(
                boardStopId = planned.boardStationId,
                boardStopName = names[planned.boardStationId] ?: planned.boardStationId,
                lineShortName = planned.lineShortName,
                alightStopId = planned.alightStationId,
                alightStopName = names[planned.alightStationId] ?: planned.alightStationId,
            )
        }
        return RoutePlanResult.Success(legs)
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
