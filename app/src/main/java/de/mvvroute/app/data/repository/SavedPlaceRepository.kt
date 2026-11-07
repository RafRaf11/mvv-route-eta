package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.SavedPlaceDao
import de.mvvroute.app.data.db.entities.SavedPlaceEntity
import de.mvvroute.app.domain.model.SavedPlace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SavedPlaceRepository(private val dao: SavedPlaceDao) {

    fun observe(): Flow<List<SavedPlace>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun all(): List<SavedPlace> = dao.getAll().map { it.toDomain() }

    /** Saved places whose name or address contains [query]. */
    suspend fun search(query: String): List<SavedPlace> = all().filter { it.matches(query) }

    suspend fun add(name: String, address: String, lat: Double, lon: Double): Long =
        dao.insert(SavedPlaceEntity(name = name.trim(), address = address.trim(), lat = lat, lon = lon))

    suspend fun delete(id: Long) = dao.delete(id)
}

private fun SavedPlaceEntity.toDomain() = SavedPlace(id = id, name = name, address = address, lat = lat, lon = lon)
