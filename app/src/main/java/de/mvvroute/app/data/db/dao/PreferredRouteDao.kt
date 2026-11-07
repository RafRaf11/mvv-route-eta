package de.mvvroute.app.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import de.mvvroute.app.data.db.entities.LegEntity
import de.mvvroute.app.data.db.entities.PreferredRouteEntity
import kotlinx.coroutines.flow.Flow

data class RouteWithLegs(
    @Embedded val route: PreferredRouteEntity,
    @Relation(parentColumn = "id", entityColumn = "routeId")
    val legs: List<LegEntity>,
)

@Dao
interface PreferredRouteDao {

    @Transaction
    @Query("SELECT * FROM preferred_routes ORDER BY pinned DESC, position ASC")
    fun observeAllWithLegs(): Flow<List<RouteWithLegs>>

    @Transaction
    @Query("SELECT * FROM preferred_routes ORDER BY pinned DESC, position ASC")
    suspend fun getAllWithLegsOnce(): List<RouteWithLegs>

    /** The favourite the widget shows: the first pinned route in list order. */
    @Transaction
    @Query("SELECT * FROM preferred_routes WHERE pinned = 1 ORDER BY position ASC LIMIT 1")
    suspend fun getFirstPinnedWithLegs(): RouteWithLegs?

    @Query("UPDATE preferred_routes SET pinned = :pinned WHERE id = :routeId")
    suspend fun setPinned(routeId: Long, pinned: Boolean)

    @Query("SELECT * FROM preferred_routes WHERE id = :routeId")
    suspend fun getRouteEntity(routeId: Long): PreferredRouteEntity?

    @Transaction
    @Query("SELECT * FROM preferred_routes WHERE id = :routeId")
    suspend fun getWithLegs(routeId: Long): RouteWithLegs?

    @Insert
    suspend fun insertRoute(route: PreferredRouteEntity): Long

    @Update
    suspend fun updateRoute(route: PreferredRouteEntity)

    @Delete
    suspend fun deleteRoute(route: PreferredRouteEntity)

    @Insert
    suspend fun insertLegs(legs: List<LegEntity>): List<Long>

    @Query("DELETE FROM legs WHERE routeId = :routeId")
    suspend fun deleteLegsForRoute(routeId: Long)

    @Query("UPDATE preferred_routes SET position = :position WHERE id = :routeId")
    suspend fun setPosition(routeId: Long, position: Int)

    /** Stores [routeIds]' order as their positions, all at once. */
    @Transaction
    suspend fun setOrder(routeIds: List<Long>) {
        routeIds.forEachIndexed { index, id -> setPosition(id, index) }
    }

    @Query("SELECT COUNT(*) FROM preferred_routes")
    suspend fun countRoutes(): Int

    @Transaction
    suspend fun replaceLegs(routeId: Long, legs: List<LegEntity>): List<Long> {
        deleteLegsForRoute(routeId)
        return insertLegs(legs)
    }
}
