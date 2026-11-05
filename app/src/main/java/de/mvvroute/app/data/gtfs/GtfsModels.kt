package de.mvvroute.app.data.gtfs

import java.time.LocalDate

/** A GTFS stops.txt row. For location_type == 1 this is a station; stationId == stopId. */
data class GtfsStop(
    val stopId: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val locationType: Int,
    val parentStation: String?,
)

/** A searchable station-level stop, ready for the UI's stop picker. */
data class StationStop(
    val stationId: String,
    val name: String,
    val lat: Double,
    val lon: Double,
)

data class GtfsFeedInfo(
    val publisherName: String,
    val version: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
)

internal fun parseGtfsDate(raw: String): LocalDate =
    LocalDate.of(raw.substring(0, 4).toInt(), raw.substring(4, 6).toInt(), raw.substring(6, 8).toInt())
