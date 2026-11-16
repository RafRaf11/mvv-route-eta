package de.mvvroute.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import de.mvvroute.app.data.db.entities.LegDelayObservationEntity

@Dao
interface LegDelayObservationDao {

    /** Replaces an existing row for the same departure rather than recording it twice. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(observations: List<LegDelayObservationEntity>)

    @Query(
        "SELECT * FROM leg_delay_observations WHERE legId IN (:legIds) " +
            "ORDER BY scheduledDepartureEpochMillis DESC",
    )
    suspend fun forLegs(legIds: List<Long>): List<LegDelayObservationEntity>

    /** Drops observations older than [cutoff]; what a line did last spring says little about today. */
    @Query("DELETE FROM leg_delay_observations WHERE observedAtEpochMillis < :cutoff")
    suspend fun deleteObservedBefore(cutoff: Long)

    @Query("DELETE FROM leg_delay_observations")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM leg_delay_observations")
    suspend fun count(): Int
}
