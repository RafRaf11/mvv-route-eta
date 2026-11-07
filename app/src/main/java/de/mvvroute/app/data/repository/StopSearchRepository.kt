package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.gtfs.StationStop
import de.mvvroute.app.data.mvg.MvgApiClient
import de.mvvroute.app.data.mvg.MvgLocation
import de.mvvroute.app.domain.model.RouteEndpoint

class StopSearchRepository(
    private val dao: GtfsCacheDao,
    private val mvgApiClient: MvgApiClient? = null,
) {

    suspend fun search(query: String): List<StationStop> {
        if (query.isBlank()) return emptyList()
        return dao.searchStations(query.trim()).map { StationStop(it.stationId, it.name, it.lat, it.lon) }
    }

    /**
     * Street addresses and places matching [query], from MVG (the timetable has no addresses).
     * Empty when MVG can't be reached or the query is too short to be useful.
     */
    suspend fun searchAddresses(query: String): List<RouteEndpoint> {
        val trimmed = query.trim()
        val client = mvgApiClient ?: return emptyList()
        if (trimmed.length < MIN_ADDRESS_QUERY_LENGTH) return emptyList()
        return runCatching { client.searchAddresses(trimmed) }.getOrNull().orEmpty()
            .mapNotNull { it.toEndpoint() }
            .distinctBy { it.label }
            .take(MAX_ADDRESS_RESULTS)
    }

    suspend fun linesForStation(stationId: String): List<String> {
        if (stationId.isBlank()) return emptyList()
        return dao.linesForStation(stationId)
    }

    private companion object {
        const val MIN_ADDRESS_QUERY_LENGTH = 3
        const val MAX_ADDRESS_RESULTS = 6
    }
}

/**
 * An MVG address result as a route endpoint. The label adds the district/town when MVG gives one
 * that isn't plain "München", so two streets of the same name can be told apart.
 */
internal fun MvgLocation.toEndpoint(): RouteEndpoint? {
    val lat = latitude ?: return null
    val lon = longitude ?: return null
    if (name.isBlank()) return null
    val town = place?.takeIf { it.isNotBlank() && !it.equals("München", ignoreCase = true) }
    return RouteEndpoint(label = if (town != null) "$name, $town" else name, lat = lat, lon = lon)
}
