package de.mvvroute.app.data.db.entities

import androidx.room.Entity

@Entity(tableName = "calendar_rules", primaryKeys = ["serviceId"])
data class CalendarRuleEntity(
    val serviceId: String,
    val monday: Boolean,
    val tuesday: Boolean,
    val wednesday: Boolean,
    val thursday: Boolean,
    val friday: Boolean,
    val saturday: Boolean,
    val sunday: Boolean,
    val startDateEpochDay: Long,
    val endDateEpochDay: Long,
)

@Entity(tableName = "calendar_exceptions", primaryKeys = ["serviceId", "dateEpochDay"])
data class CalendarExceptionEntity(
    val serviceId: String,
    val dateEpochDay: Long,
    val added: Boolean,
)

@Entity(tableName = "station_stops", primaryKeys = ["stationId"])
data class StationStopEntity(
    val stationId: String,
    val name: String,
    val lat: Double,
    val lon: Double,
)

/** Which line short names actually serve a given station, precomputed once per feed import. */
@Entity(tableName = "station_lines", primaryKeys = ["stationId", "lineShortName"])
data class StationLineEntity(
    val stationId: String,
    val lineShortName: String,
)

/**
 * Real GTFS route_color for a line, when the feed actually gives it a distinct, non-black value
 * (verified true for MVV regional buses - e.g. route 266's GTFS color matches its real on-screen
 * badge color exactly). Lines the feed only encodes generically (e.g. every U-Bahn line as plain
 * black) are absent here and fall back to [de.mvvroute.app.ui.components.LineColors]'s built-ins.
 */
@Entity(tableName = "line_colors", primaryKeys = ["lineShortName"])
data class LineColorEntity(
    val lineShortName: String,
    val colorHex: String,
)

@Entity(tableName = "feed_meta", primaryKeys = ["id"])
data class FeedMetaEntity(
    val id: Int = 0,
    val publisherName: String,
    val version: String,
    val startDateEpochDay: Long,
    val endDateEpochDay: Long,
    val importedAtEpochMillis: Long,
    /**
     * The upstream feed's HTTP `Last-Modified` header at the time this was imported, if the
     * server sent one. Lets the next "Update timetable" skip the ~260MB download+parse entirely
     * when the feed hasn't changed - see [de.mvvroute.app.data.gtfs.GtfsDownloader.checkForUpdate].
     */
    val sourceLastModified: String? = null,
)
