package de.mvvroute.app.data.mvg

import de.mvvroute.app.data.gtfs.isAnySBahn
import de.mvvroute.app.data.gtfs.isNumberedSBahn
import java.time.Duration
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.abs

/**
 * Pairs MVG's live data with the timetable's view of a leg. Pure functions, kept apart from the
 * network code so the rules can be tested against recorded API responses - the API is
 * unofficial, so these are what would quietly break if its shape changed.
 */
object MvgMatching {

    /** Planned times from MVG and the timetable normally agree to the minute; this allows for rounding. */
    const val TIME_TOLERANCE_MINUTES = 2L

    /** MVG's journey-planner transport type for a leg's line, or null to leave modes unrestricted. */
    fun transportTypeFor(line: String, gtfsRouteType: Int?): String? = when {
        Regex("^U\\d+$").matches(line) -> "UBAHN"
        isNumberedSBahn(line) || isAnySBahn(line) -> "SBAHN"
        gtfsRouteType == 0 || gtfsRouteType == 900 -> "TRAM"
        else -> null
    }

    /** Whether an MVG line label is the leg's line - any numbered S line for an "S-Bahn" leg. */
    fun sameLine(legLine: String, mvgLabel: String): Boolean =
        mvgLabel == legLine || (isAnySBahn(legLine) && isNumberedSBahn(mvgLabel))

    /**
     * Whether an MVG line label is any of the lines a leg will accept. A leg naming bus 50 and
     * 150 over a shared stretch takes whichever turns up, so live data for either is its own.
     */
    fun sameLine(legLines: List<String>, mvgLabel: String): Boolean =
        legLines.any { sameLine(it, mvgLabel) }

    /**
     * The journey-planner mode filter for a leg's lines: only applied when every line it accepts
     * is the same mode. A leg mixing, say, a tram and a bus leaves modes unrestricted rather
     * than filtering one of its own lines out of the answer.
     */
    fun transportTypeFor(lines: List<String>, gtfsRouteType: Int?): String? {
        val types = lines.map { transportTypeFor(it, gtfsRouteType) }.distinct()
        return types.singleOrNull()
    }

    /**
     * The departure-board entry for a leg's departure: same line, planned within
     * [TIME_TOLERANCE_MINUTES]. Closest time wins; the destination only breaks ties, since the
     * timetable and MVG name places differently ("München-Pasing" / "Pasing").
     */
    fun matchDeparture(
        departures: List<MvgDeparture>,
        legLines: List<String>,
        headsign: String,
        scheduledDeparture: LocalDateTime,
        zone: ZoneId,
    ): MvgDeparture? {
        val target = scheduledDeparture.atZone(zone).toInstant().toEpochMilli()
        return departures
            .asSequence()
            .filter { sameLine(legLines, it.label) }
            .map { it to abs(it.plannedDepartureTime - target) }
            .filter { (_, diff) -> diff <= TIME_TOLERANCE_MINUTES * 60_000L }
            .minWithOrNull(
                compareBy<Pair<MvgDeparture, Long>> { (_, diff) -> diff }
                    .thenBy { (departure, _) -> if (sameDestination(departure.destination, headsign)) 0 else 1 },
            )
            ?.first
    }

    /** Loose place-name comparison: case, punctuation and a "München" prefix don't matter. */
    fun sameDestination(a: String, b: String): Boolean {
        fun norm(x: String) = x.lowercase().replace("münchen", "").replace(Regex("[^a-zäöüß]"), "")
        val na = norm(a)
        val nb = norm(b)
        return na.isNotEmpty() && nb.isNotEmpty() && (na.contains(nb) || nb.contains(na))
    }

    /**
     * The journey part that rides one of [legLines] exactly from [boardStopId] to [alightStopId],
     * preferring the one planned to leave at [scheduledDeparture] - the same trip the estimate
     * chose. With [requireSameDeparture], only that departure counts.
     */
    fun matchPart(
        connections: List<MvgConnection>,
        legLines: List<String>,
        boardStopId: String,
        alightStopId: String,
        scheduledDeparture: LocalDateTime,
        zone: ZoneId,
        requireSameDeparture: Boolean,
    ): MvgConnectionPart? {
        val candidates = connections.flatMap { it.parts }.filter { part ->
            sameLine(legLines, part.line?.label.orEmpty()) &&
                part.from?.stationGlobalId == boardStopId &&
                part.to?.stationGlobalId == alightStopId
        }
        val sameDeparture = candidates.firstOrNull { part ->
            val planned = part.from?.plannedDeparture?.let { parsePlanned(it, zone) }
            planned != null && abs(Duration.between(planned, scheduledDeparture).toMinutes()) <= 1
        }
        return sameDeparture ?: if (requireSameDeparture) null else candidates.firstOrNull()
    }

    /** Live delay per intermediate station of a part; empty when the part isn't live. */
    fun stopDelays(part: MvgConnectionPart): Map<String, Int> =
        if (!part.realTime) {
            emptyMap()
        } else {
            part.intermediateStops.mapNotNull { stop ->
                val id = stop.stationGlobalId ?: return@mapNotNull null
                id to (stop.arrivalDelayInMinutes ?: stop.departureDelayInMinutes ?: 0)
            }.toMap()
        }

    private fun parsePlanned(text: String, zone: ZoneId): LocalDateTime? =
        runCatching { OffsetDateTime.parse(text).atZoneSameInstant(zone).toLocalDateTime() }.getOrNull()
}
