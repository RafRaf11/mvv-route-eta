package de.mvvroute.app.data.repository

import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegEstimate
import de.mvvroute.app.domain.model.RouteEstimate

/** Prefix of the trip id given to a leg that came from an alternative rather than the timetable. */
const val ALTERNATIVE_TRIP_PREFIX = "mvg-alt:"

/**
 * A trip that follows the saved route up to a change, then [alternative] from there - "use this
 * one instead" from the alternatives sheet, for this trip only (the saved route is untouched).
 */
object AlternativePlan {

    /**
     * [estimate]'s legs before [fromLegIndex], then one leg per ride of [alternative]. Null
     * when the alternative has no rides to use (e.g. MVG gave only a walk).
     */
    fun apply(estimate: RouteEstimate, fromLegIndex: Int, alternative: AlternativeConnection): RouteEstimate? {
        if (alternative.rides.isEmpty() || fromLegIndex !in estimate.legEstimates.indices) return null
        val kept = estimate.legEstimates.take(fromLegIndex)
        val replaced = alternative.rides.mapIndexed { index, ride ->
            LegEstimate(
                // Negative ids: these legs aren't saved, so nothing may look them up as saved legs.
                leg = Leg(
                    id = -(index + 1L),
                    boardStopId = ride.boardStopId,
                    boardStopName = ride.boardStopName,
                    lineShortName = ride.line,
                    alightStopId = ride.alightStopId,
                    alightStopName = ride.alightStopName,
                ),
                tripId = "$ALTERNATIVE_TRIP_PREFIX${ride.line}|${ride.boardStopId}|${ride.departure}",
                headsign = ride.headsign,
                scheduledDeparture = ride.departure,
                scheduledArrival = ride.arrival,
                liveDelayMinutes = ride.departureDelayMinutes,
                liveDeparture = ride.departureDelayMinutes?.let { ride.departure.plusMinutes(it.toLong()) },
                liveArrival = ride.arrivalDelayMinutes?.let { ride.arrival.plusMinutes(it.toLong()) },
                tripLineShortName = ride.line,
            )
        }
        return estimate.copy(legEstimates = kept + replaced)
    }

    /** The stop lists for [estimate]'s alternative legs, from MVG; null for the saved ones. */
    fun stopDetails(estimate: RouteEstimate, alternative: AlternativeConnection, fromLegIndex: Int): List<LegStopDetail?> =
        estimate.legEstimates.indices.map { index ->
            val ride = alternative.rides.getOrNull(index - fromLegIndex) ?: return@map null
            if (index < fromLegIndex) return@map null
            LegStopDetail(stopsTravelled = ride.intermediateStops.size + 1, intermediateStops = ride.intermediateStops)
        }
}
