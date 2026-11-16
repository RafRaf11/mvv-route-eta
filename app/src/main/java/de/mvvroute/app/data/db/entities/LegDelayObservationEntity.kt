package de.mvvroute.app.data.db.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One recorded observation of how late a leg's departure actually was, added in schema 9
 * (MIGRATION_8_9).
 *
 * Rows are written from live data the app has already fetched for an estimate, never from an
 * extra request, and only for departures close enough to the present that the reported delay is
 * effectively final. They are local to the device and are never sent anywhere.
 *
 * (legId, scheduledDepartureEpochMillis) is unique: seeing the same departure again replaces the
 * earlier row rather than counting it twice, so leaving the screen open doesn't inflate the
 * history.
 */
@Entity(
    tableName = "leg_delay_observations",
    foreignKeys = [
        ForeignKey(
            entity = LegEntity::class,
            parentColumns = ["id"],
            childColumns = ["legId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("legId"),
        Index(value = ["legId", "scheduledDepartureEpochMillis"], unique = true),
        Index("observedAtEpochMillis"),
    ],
)
data class LegDelayObservationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val legId: Long,
    /** The line actually running, so the history still makes sense on a multi-line leg. */
    val lineShortName: String,
    val scheduledDepartureEpochMillis: Long,
    /** Minutes late (negative: early). 0 for a cancelled departure, which [cancelled] marks. */
    val delayMinutes: Int,
    val cancelled: Boolean,
    val observedAtEpochMillis: Long,
)
