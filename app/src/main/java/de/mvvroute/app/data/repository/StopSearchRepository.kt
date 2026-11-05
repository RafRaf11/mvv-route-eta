package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.gtfs.StationStop

class StopSearchRepository(private val dao: GtfsCacheDao) {

    suspend fun search(query: String): List<StationStop> {
        if (query.isBlank()) return emptyList()
        return dao.searchStations(query.trim()).map { StationStop(it.stationId, it.name, it.lat, it.lon) }
    }

    suspend fun linesForStation(stationId: String): List<String> {
        if (stationId.isBlank()) return emptyList()
        return dao.linesForStation(stationId)
    }
}
