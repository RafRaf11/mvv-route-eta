package de.mvvroute.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import de.mvvroute.app.data.db.entities.LegTripCandidateEntity

@Dao
interface LegTripCandidateDao {

    @Query("SELECT * FROM leg_trip_candidates WHERE legId = :legId")
    suspend fun forLeg(legId: Long): List<LegTripCandidateEntity>

    @Query("DELETE FROM leg_trip_candidates WHERE legId = :legId")
    suspend fun deleteForLeg(legId: Long)

    @Insert
    suspend fun insertAll(candidates: List<LegTripCandidateEntity>)

    @Transaction
    suspend fun replaceForLeg(legId: Long, candidates: List<LegTripCandidateEntity>) {
        deleteForLeg(legId)
        insertAll(candidates)
    }
}
