package de.mvvroute.app.data.mvg

import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.RouteGeometry
import java.time.Duration
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** A walk read from an MVG journey: duration, distance, and the path to draw. */
data class MvgWalk(
    val minutes: Int,
    val metres: Int,
    val path: List<MapPoint>,
    /** Where MVG says the walk starts - an address or station name. */
    val fromLabel: String?,
)

/** One ride in an MVG journey, between two stations (whose ids are the GTFS station ids). */
data class MvgRide(
    val boardStationId: String,
    val boardStationName: String,
    val lineLabel: String,
    val alightStationId: String,
    val alightStationName: String,
)

/** An MVG journey reduced to its rides, with the clock window it spans door to door. */
data class MvgJourney(
    val rides: List<MvgRide>,
    val departure: LocalDateTime,
    val arrival: LocalDateTime,
)

/**
 * Reads walks and journeys out of MVG's route-planner responses. Pure, so it can be tested
 * against recorded responses (see `app/src/test/resources/mvg/`).
 */
object MvgJourneys {
    private const val PEDESTRIAN = "PEDESTRIAN"

    /** Parts that aren't a public-transport ride: walking, and MVG's taxi/bike suggestions. */
    private val NON_RIDE_TYPES = setOf(PEDESTRIAN, "TAXI", "BIKE", "BICYCLE", "SCOOTER", "CAR")

    fun parseTime(text: String?, zone: ZoneId): LocalDateTime? = text?.let {
        runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).toLocalDateTime() }.getOrNull()
    }

    /**
     * The walk in a walking-only answer: the first journey made only of PEDESTRIAN parts (MVG
     * sometimes adds a taxi journey alongside). Null when there is none or it has no path.
     */
    fun walkFrom(connections: List<MvgConnection>): MvgWalk? {
        val walk = connections.firstOrNull { c ->
            c.parts.isNotEmpty() && c.parts.all { it.line?.transportType == PEDESTRIAN }
        } ?: return null
        val first = walk.parts.first()
        val last = walk.parts.last()
        val start = first.from?.plannedDeparture?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
        val end = last.to?.plannedDeparture?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
        if (start == null || end == null) return null
        val path = walk.parts.flatMap { part ->
            part.pathPolyline.takeIf { it.isNotBlank() }?.let(RouteGeometry::decodePolyline).orEmpty()
        }
        if (path.size < 2) return null
        return MvgWalk(
            // MVG rounds to the minute; a walk of a few metres still takes a moment.
            minutes = Duration.between(start, end).toMinutes().toInt().coerceAtLeast(1),
            metres = kotlin.math.round(walk.parts.sumOf { it.distance ?: 0.0 }).toInt(),
            path = path,
            fromLabel = first.from?.name?.takeIf { it.isNotBlank() },
        )
    }

    /**
     * A journey as rides between stations, or null when it can't become a route's legs: no ride
     * at all, or a ride that starts or ends somewhere without a station id.
     */
    fun journeyFrom(connection: MvgConnection, zone: ZoneId): MvgJourney? {
        val parts = connection.parts
        if (parts.isEmpty()) return null
        val rides = mutableListOf<MvgRide>()
        for (part in parts.filter { it.line?.transportType !in NON_RIDE_TYPES }) {
            val board = part.from?.stationGlobalId?.takeIf { it.isNotBlank() } ?: return null
            val alight = part.to?.stationGlobalId?.takeIf { it.isNotBlank() } ?: return null
            val label = part.line?.label?.takeIf { it.isNotBlank() } ?: return null
            val previous = rides.lastOrNull()
            // Staying on board: one leg from where the rider got on to where they get off. Only
            // for the same line - a leg has one line, and the timetable has no trip that changes
            // its number on the way.
            if (part.noChangeRequired && previous != null && previous.lineLabel == label && previous.alightStationId == board) {
                rides[rides.lastIndex] = previous.copy(
                    alightStationId = alight,
                    alightStationName = part.to?.name.orEmpty().ifBlank { alight },
                )
                continue
            }
            rides += MvgRide(
                boardStationId = board,
                boardStationName = part.from?.name.orEmpty().ifBlank { board },
                lineLabel = label,
                alightStationId = alight,
                alightStationName = part.to?.name.orEmpty().ifBlank { alight },
            )
        }
        if (rides.isEmpty()) return null
        if (parts.any { it.line?.transportType in NON_RIDE_TYPES && it.line?.transportType != PEDESTRIAN }) return null
        return MvgJourney(
            rides = rides,
            departure = parseTime(parts.first().from?.plannedDeparture, zone) ?: return null,
            arrival = parseTime(parts.last().to?.plannedDeparture, zone) ?: return null,
        )
    }

    /** Every usable journey in a response, earliest departure first, without duplicates. */
    fun journeysFrom(connections: List<MvgConnection>, zone: ZoneId): List<MvgJourney> =
        connections.mapNotNull { journeyFrom(it, zone) }
            .distinctBy { it.departure to it.rides }
            .sortedBy { it.departure }
}
