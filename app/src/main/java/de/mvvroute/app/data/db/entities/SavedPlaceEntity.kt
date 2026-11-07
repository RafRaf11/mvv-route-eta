package de.mvvroute.app.data.db.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A named address, e.g. "Home" -> Musterstraße 12. Added in schema 7 (MIGRATION_6_7). */
@Entity(tableName = "saved_places")
data class SavedPlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** The address as MVG names it, e.g. "Musterstraße 12". */
    val address: String,
    val lat: Double,
    val lon: Double,
)
