package de.mvvroute.app.data.db.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "preferred_routes")
data class PreferredRouteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val position: Int,
    /** Added in schema 5 (MIGRATION_4_5). */
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
)

@Entity(
    tableName = "legs",
    foreignKeys = [
        ForeignKey(
            entity = PreferredRouteEntity::class,
            parentColumns = ["id"],
            childColumns = ["routeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("routeId")],
)
data class LegEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val routeId: Long,
    val position: Int,
    val boardStopId: String,
    val boardStopName: String,
    val lineShortName: String,
    val alightStopId: String,
    val alightStopName: String,
    val minTransferMinutes: Int,
)

/** The targeted GTFS import's result for one leg: every scheduled trip that serves it. */
@Entity(
    tableName = "leg_trip_candidates",
    foreignKeys = [
        ForeignKey(
            entity = LegEntity::class,
            parentColumns = ["id"],
            childColumns = ["legId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("legId")],
)
data class LegTripCandidateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val legId: Long,
    val tripId: String,
    val serviceId: String,
    val headsign: String,
    val boardDepartureSeconds: Int,
    val alightArrivalSeconds: Int,
)
