package de.mvvroute.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import de.mvvroute.app.data.db.entities.SavedPlaceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedPlaceDao {
    @Query("SELECT * FROM saved_places ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<SavedPlaceEntity>>

    @Query("SELECT * FROM saved_places ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<SavedPlaceEntity>

    @Insert
    suspend fun insert(place: SavedPlaceEntity): Long

    @Query("DELETE FROM saved_places WHERE id = :id")
    suspend fun delete(id: Long)
}
