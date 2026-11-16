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
    /** Start and finish addresses, added in schema 6 (MIGRATION_5_6). All null without one. */
    val startLabel: String? = null,
    val startLat: Double? = null,
    val startLon: Double? = null,
    val startWalkMinutes: Int? = null,
    val startWalkMetres: Int? = null,
    val startWalkRouted: Boolean? = null,
    val startWalkStopId: String? = null,
    val finishLabel: String? = null,
    val finishLat: Double? = null,
    val finishLon: Double? = null,
    val finishWalkMinutes: Int? = null,
    val finishWalkMetres: Int? = null,
    val finishWalkRouted: Boolean? = null,
    val finishWalkStopId: String? = null,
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
    /**
     * The leg's further acceptable lines, added in schema 8 (MIGRATION_7_8). Stored as one
     * comma-separated string rather than a child table: it is a short list read and written
     * only with its leg, so a join would buy nothing. Empty for a normal single-line leg.
     */
    @ColumnInfo(defaultValue = "") val extraLines: String = "",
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
    /**
     * Which of the leg's lines this trip actually runs, added in schema 8 (MIGRATION_7_8). A
     * leg that accepts both bus 50 and 150 has candidates from each, and the estimate has to be
     * able to say which one it picked. Empty for rows imported before schema 8.
     */
    @ColumnInfo(defaultValue = "") val lineShortName: String = "",
)
