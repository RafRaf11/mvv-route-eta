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
import java.time.LocalDate

/** Coarse-grained steps of [GtfsSyncRepository.refreshFeed], for a UI status message - this operation takes several seconds, so a single static spinner isn't informative. */
enum class GtfsRefreshProgress {
    CHECKING,
    DOWNLOADING,
    IMPORTING_STATIONS,
    MATCHING_ROUTES,
}

/** Result of [GtfsSyncRepository.refreshFeed]: whether a new feed was actually downloaded, or the existing one confirmed current. */
sealed interface GtfsRefreshResult {
    val feedInfo: GtfsFeedInfo

    data class Updated(override val feedInfo: GtfsFeedInfo) : GtfsRefreshResult
    data class UpToDate(override val feedInfo: GtfsFeedInfo) : GtfsRefreshResult
}

private fun FeedMetaEntity.toFeedInfo() = GtfsFeedInfo(
    publisherName = publisherName,
    version = version,
    startDate = LocalDate.ofEpochDay(startDateEpochDay),
    endDate = LocalDate.ofEpochDay(endDateEpochDay),
)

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

    /** How old the local timetable is and how long it stays valid; null without one. */
    suspend fun timetableAge(today: java.time.LocalDate = java.time.LocalDate.now(MUNICH_ZONE)): de.mvvroute.app.domain.model.TimetableAge? =
        cacheDao.getFeedMeta()?.let { meta ->
            de.mvvroute.app.domain.model.TimetableAge.of(
                downloadedOn = Instant.ofEpochMilli(meta.importedAtEpochMillis).atZone(MUNICH_ZONE).toLocalDate(),
                endDate = java.time.LocalDate.ofEpochDay(meta.endDateEpochDay),
                today = today,
            )
        }

    /** Real per-line colors pulled from the GTFS feed (see [GtfsImporter.readLineColors]). */
    suspend fun lineColors(): Map<String, String> = cacheDao.allLineColors().associate { it.lineShortName to it.colorHex }

    /**
     * Downloads the latest MVV feed, re-indexes stations/calendar, and re-matches every saved leg -
     * unless a cheap HEAD check confirms the feed hasn't changed since last time, in which case the
     * ~260MB download+parse is skipped entirely and the existing data is reported as already current.
     */
    suspend fun refreshFeed(onProgress: (GtfsRefreshProgress) -> Unit = {}): GtfsRefreshResult {
        onProgress(GtfsRefreshProgress.CHECKING)
        val previousMeta = cacheDao.getFeedMeta()
        val check = downloader.checkForUpdate(previousMeta?.sourceLastModified)
        if (!check.changed && previousMeta != null) {
            return GtfsRefreshResult.UpToDate(previousMeta.toFeedInfo())
        }

        onProgress(GtfsRefreshProgress.DOWNLOADING)
        val downloadResult = downloader.downloadAndExtract(gtfsRootDir)
        val feedInfo = importer.readFeedInfo(extractedDir)

        onProgress(GtfsRefreshProgress.IMPORTING_STATIONS)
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
                sourceLastModified = downloadResult.lastModified,
            ),
        )

        onProgress(GtfsRefreshProgress.MATCHING_ROUTES)
        reimportCandidatesForAllRoutes()
        return GtfsRefreshResult.Updated(feedInfo)
    }

    /**
     * Re-runs the targeted trip match for exactly these legs and persists the result.
     * @return line short names among [legs] that matched no GTFS route at all - e.g. a typo.
     *   A leg whose line *does* exist but simply has no matching trip (board/alight stop pair
     *   never on the same trip, or no service active soon) is not reported here; that only
     *   shows up as an empty estimate later.
     */
    /** Prepares the stop_times index in the background so the first save or stop list doesn't wait for it. */
    suspend fun warmUp() {
        if (extractedDir.isDirectory) importer.warmStopTimesIndex(extractedDir)
    }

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
                        lineShortName = it.lineShortName,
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
                extraLines = decodeExtraLines(entity.extraLines),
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
