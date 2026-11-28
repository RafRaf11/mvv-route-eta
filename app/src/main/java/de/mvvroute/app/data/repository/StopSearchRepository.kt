package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.gtfs.StationStop
import de.mvvroute.app.data.mvg.MvgApiClient
import de.mvvroute.app.data.mvg.MvgLocation
import de.mvvroute.app.domain.model.AddressSuggestion
import de.mvvroute.app.domain.model.RouteEndpoint

class StopSearchRepository(
    private val dao: GtfsCacheDao,
    private val mvgApiClient: MvgApiClient? = null,
    private val savedPlaces: SavedPlaceRepository? = null,
) {

    /** The user's saved places matching [query] - local, so they can be shown at once. */
    suspend fun searchSavedPlaces(query: String): List<AddressSuggestion> =
        savedPlaces?.search(query).orEmpty().map { AddressSuggestion(it.toEndpoint(), it) }

    /** Saved places first, then MVG's addresses (which needs the network). */
    suspend fun searchAddressSuggestions(query: String): List<AddressSuggestion> {
        val saved = searchSavedPlaces(query)
        val savedSpots = saved.map { it.endpoint.lat to it.endpoint.lon }.toSet()
        val found = searchAddresses(query).filter { (it.endpoint.lat to it.endpoint.lon) !in savedSpots }
        return saved + found
    }

    /** Stations matching every typed word, best match and Munich first (see [SearchRanking]). */
    suspend fun search(query: String): List<StationStop> {
        if (query.isBlank()) return emptyList()
        val found = dao.searchStations(SearchRanking.databaseWord(query))
            .map { StationStop(it.stationId, it.name, it.lat, it.lon) }
        return SearchRanking.rankStations(found, query).take(MAX_STATION_RESULTS)
    }

    /**
     * Street addresses and places matching [query], from MVG (the timetable has no addresses),
     * each with its postcode and town. A postcode or town typed after the house number
     * ("Hauptstraße 1, 85748") narrows the results, which MVG itself can't do. Munich comes
     * first, and places outside the MVV area only once a town or postcode was typed. Empty when
     * MVG can't be reached or the query is too short to be useful.
     */
    suspend fun searchAddresses(query: String): List<AddressSuggestion> {
        val client = mvgApiClient ?: return emptyList()
        if (query.trim().length < MIN_ADDRESS_QUERY_LENGTH) return emptyList()
        val parsed = AddressQuery.parse(query)
        if (parsed.street.length < MIN_ADDRESS_QUERY_LENGTH) return emptyList()
        val found = runCatching { client.searchAddresses(parsed.street, addressesOnly = parsed.isNarrowed) }.getOrNull().orEmpty()
            .filter(parsed::accepts)
        return SearchRanking.rankAddresses(found, narrowed = parsed.isNarrowed)
            .mapNotNull { location ->
                val endpoint = location.toEndpoint() ?: return@mapNotNull null
                AddressSuggestion(endpoint, area = location.area(), fullAddress = location.fullAddress())
            }
            .distinctBy { it.fullAddress }
            .take(MAX_ADDRESS_RESULTS)
    }

    suspend fun linesForStation(stationId: String): List<String> {
        if (stationId.isBlank()) return emptyList()
        return dao.linesForStation(stationId)
    }

    private companion object {
        const val MIN_ADDRESS_QUERY_LENGTH = 3
        const val MAX_ADDRESS_RESULTS = 6
        const val MAX_STATION_RESULTS = 30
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
