package de.mvvroute.app.data.backup

import de.mvvroute.app.data.backup.RouteBackup.toDomain
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.MUNICH_ZONE
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.data.repository.SavedPlaceRepository
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.first

/** What an import did, for the message on screen. */
data class ImportSummary(
    val routesAdded: Int,
    val routesSkipped: Int,
    val placesAdded: Int,
    /** Line names no longer in the timetable; those legs won't find a trip. */
    val unmatchedLines: Set<String>,
)

class BackupRepository(
    private val routes: PreferredRouteRepository,
    private val places: SavedPlaceRepository,
    private val gtfsSync: GtfsSyncRepository,
) {
    suspend fun exportJson(): String = RouteBackup.encode(
        routes = routes.observeRoutes().first(),
        places = places.all(),
        exportedAt = ZonedDateTime.now(MUNICH_ZONE).toString(),
    )

    /**
     * Adds the backup's routes and places to what's already there, skipping exact duplicates,
     * and matches the new routes against the downloaded timetable (or, without one yet, the
     * next "Update timetable" does).
     */
    suspend fun importJson(text: String): ImportSummary {
        val backup = RouteBackup.decode(text)
        val existing = routes.observeRoutes().first()
        var added = 0
        var skipped = 0
        val unmatched = mutableSetOf<String>()
        for (backupRoute in backup.routes) {
            val route = backupRoute.toDomain()
            if (route.legs.isEmpty() || existing.any { RouteBackup.sameRoute(it, route) }) {
                skipped++
                continue
            }
            val saved = routes.saveRoute(route)
            if (route.pinned) routes.setPinned(saved.id, true)
            unmatched += gtfsSync.importCandidatesFor(saved.legs)
            added++
        }
        val knownPlaces = places.all()
        var placesAdded = 0
        for (place in backup.places) {
            if (knownPlaces.any { it.name == place.name && it.lat == place.lat && it.lon == place.lon }) continue
            places.add(place.name, place.address, place.lat, place.lon)
            placesAdded++
        }
        return ImportSummary(added, skipped, placesAdded, unmatched)
    }
}
