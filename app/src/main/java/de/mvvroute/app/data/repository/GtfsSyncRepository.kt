package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.db.dao.LegTripCandidateDao
import de.mvvroute.app.data.db.dao.PreferredRouteDao
import de.mvvroute.app.data.db.entities.CalendarExceptionEntity
import de.mvvroute.app.data.db.entities.CalendarRuleEntity
import de.mvvroute.app.data.db.entities.FeedMetaEntity
import de.mvvroute.app.data.db.entities.LegTripCandidateEntity
import de.mvvroute.app.data.db.entities.LineColorEntity
import de.mvvroute.app.data.db.entities.StationLineEntity
import de.mvvroute.app.data.db.entities.StationStopEntity
import de.mvvroute.app.data.gtfs.GtfsDownloader
import de.mvvroute.app.data.gtfs.GtfsFeedInfo
import de.mvvroute.app.data.gtfs.GtfsImporter
import de.mvvroute.app.domain.model.Leg
import java.io.File
import java.time.Instant

class GtfsSyncRepository(
    private val gtfsRootDir: File,
    private val routeDao: PreferredRouteDao,
    private val legTripCandidateDao: LegTripCandidateDao,
    private val cacheDao: GtfsCacheDao,
    private val downloader: GtfsDownloader = GtfsDownloader(),
    private val importer: GtfsImporter = GtfsImporter(),
) {
    private val extractedDir: File get() = File(gtfsRootDir, "extracted")

    suspend fun hasLocalFeed(): Boolean = extractedDir.isDirectory && cacheDao.getFeedMeta() != null

    suspend fun feedMeta(): FeedMetaEntity? = cacheDao.getFeedMeta()

    /** Real per-line colors pulled from the GTFS feed (see [GtfsImporter.readLineColors]). */
    suspend fun lineColors(): Map<String, String> = cacheDao.allLineColors().associate { it.lineShortName to it.colorHex }

    /** Downloads the latest MVV feed, re-indexes stations/calendar, and re-matches every saved leg. */
    suspend fun refreshFeed(): GtfsFeedInfo {
        downloader.downloadAndExtract(gtfsRootDir)
        val feedInfo = importer.readFeedInfo(extractedDir)

        val stations = importer.readAllStations(extractedDir)
        cacheDao.replaceStations(
            stations.map { StationStopEntity(it.stationId, it.name, it.lat, it.lon) },
        )

        val stationLines = importer.readStationLines(extractedDir)
        cacheDao.replaceStationLines(
            stationLines.flatMap { (stationId, lines) -> lines.map { StationLineEntity(stationId, it) } },
        )

        val lineColors = importer.readLineColors(extractedDir)
        cacheDao.replaceLineColors(lineColors.map { (line, color) -> LineColorEntity(line, color) })

        persistCalendar()

        cacheDao.replaceFeedMeta(
            FeedMetaEntity(
                publisherName = feedInfo.publisherName,
                version = feedInfo.version,
                startDateEpochDay = feedInfo.startDate.toEpochDay(),
                endDateEpochDay = feedInfo.endDate.toEpochDay(),
                importedAtEpochMillis = Instant.now().toEpochMilli(),
            ),
        )

        reimportCandidatesForAllRoutes()
        return feedInfo
    }

    /**
     * Re-runs the targeted trip match for exactly these legs and persists the result.
     * @return line short names among [legs] that matched no GTFS route at all - e.g. a typo.
     *   A leg whose line *does* exist but simply has no matching trip (board/alight stop pair
     *   never on the same trip, or no service active soon) is not reported here; that only
     *   shows up as an empty estimate later.
     */
    suspend fun importCandidatesFor(legs: List<Leg>): Set<String> {
        if (legs.isEmpty() || !extractedDir.isDirectory) return emptySet()
        val result = importer.importLegCandidates(extractedDir, legs)
        for ((leg, candidates) in result.candidatesByLeg) {
            legTripCandidateDao.replaceForLeg(
                leg.id,
                candidates.map {
                    LegTripCandidateEntity(
                        legId = leg.id,
                        tripId = it.tripId,
                        serviceId = it.serviceId,
                        headsign = it.headsign,
                        boardDepartureSeconds = it.boardDeparture.secondsSinceServiceDayStart,
                        alightArrivalSeconds = it.alightArrival.secondsSinceServiceDayStart,
                    )
                },
            )
        }
        return result.unmatchedLines
    }

    private suspend fun reimportCandidatesForAllRoutes() {
        val routes = routeDao.getAllWithLegsOnce()
        val legs = routes.flatMap { it.legs }.map { entity ->
            Leg(
                id = entity.id,
                boardStopId = entity.boardStopId,
                boardStopName = entity.boardStopName,
                lineShortName = entity.lineShortName,
                alightStopId = entity.alightStopId,
                alightStopName = entity.alightStopName,
                minTransferMinutes = entity.minTransferMinutes,
            )
        }
        importCandidatesFor(legs)
    }

    private suspend fun persistCalendar() {
        val calendar = importer.readCalendar(extractedDir)
        cacheDao.replaceCalendar(
            calendar.rules.map {
                CalendarRuleEntity(
                    serviceId = it.serviceId,
                    monday = it.weekdays.contains(java.time.DayOfWeek.MONDAY),
                    tuesday = it.weekdays.contains(java.time.DayOfWeek.TUESDAY),
                    wednesday = it.weekdays.contains(java.time.DayOfWeek.WEDNESDAY),
                    thursday = it.weekdays.contains(java.time.DayOfWeek.THURSDAY),
                    friday = it.weekdays.contains(java.time.DayOfWeek.FRIDAY),
                    saturday = it.weekdays.contains(java.time.DayOfWeek.SATURDAY),
                    sunday = it.weekdays.contains(java.time.DayOfWeek.SUNDAY),
                    startDateEpochDay = it.startDate.toEpochDay(),
                    endDateEpochDay = it.endDate.toEpochDay(),
                )
            },
            calendar.exceptions.map {
                CalendarExceptionEntity(
                    serviceId = it.serviceId,
                    dateEpochDay = it.date.toEpochDay(),
                    added = it.added,
                )
            },
        )
    }
}
