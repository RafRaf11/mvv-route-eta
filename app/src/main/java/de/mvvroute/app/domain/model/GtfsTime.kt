package de.mvvroute.app.domain.model

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * A GTFS "seconds since noon minus 12h of the service day" time, stored as total seconds
 * from midnight of the *service day*. GTFS allows values >= 24:00:00 for trips that run past
 * midnight (e.g. "25:13:00" means 01:13 the next calendar day), so this is NOT a wall-clock time
 * on its own - it must always be combined with the service date it belongs to.
 */
@JvmInline
value class GtfsTime(val secondsSinceServiceDayStart: Int) : Comparable<GtfsTime> {

    override fun compareTo(other: GtfsTime): Int = secondsSinceServiceDayStart.compareTo(other.secondsSinceServiceDayStart)

    /** Resolves this time against the calendar date the *service* (not the clock) started on. */
    fun toLocalDateTime(serviceDate: LocalDate): LocalDateTime =
        LocalDateTime.of(serviceDate, java.time.LocalTime.MIDNIGHT).plusSeconds(secondsSinceServiceDayStart.toLong())

    operator fun plus(deltaSeconds: Int): GtfsTime = GtfsTime(secondsSinceServiceDayStart + deltaSeconds)

    companion object {
        /** Parses GTFS "H:MM:SS" / "HH:MM:SS", allowing hours >= 24. */
        fun parse(raw: String): GtfsTime {
            val parts = raw.trim().split(":")
            require(parts.size == 3) { "Invalid GTFS time: $raw" }
            val h = parts[0].toInt()
            val m = parts[1].toInt()
            val s = parts[2].toInt()
            require(m in 0..59 && s in 0..59) { "Invalid GTFS time: $raw" }
            return GtfsTime(h * 3600 + m * 60 + s)
        }

        fun fromLocalTimeSeconds(secondsSinceMidnight: Int): GtfsTime = GtfsTime(secondsSinceMidnight)
    }
}
