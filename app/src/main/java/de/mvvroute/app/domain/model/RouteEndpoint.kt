package de.mvvroute.app.domain.model

import java.time.LocalDateTime

/** Walking speed for straight-line estimates - the same pace transfers use ([LegTransfer]). */
const val WALKING_METRES_PER_SECOND = 1.1

/**
 * A street address a route starts or finishes at, e.g. "Musterstraße 12", with the walk
 * between it and the route's first board stop (start) or last alight stop (finish).
 *
 * The walk is worked out when the route is saved and stored with it, so estimates stay
 * door-to-door without a network connection.
 */
data class RouteEndpoint(
    val label: String,
    val lat: Double,
    val lon: Double,
    /** Minutes on foot between the address and the stop; null until worked out. */
    val walkMinutes: Int? = null,
    val walkMetres: Int? = null,
    /** True when [walkMinutes] comes from MVG's walking router, false for a straight-line guess. */
    val walkRouted: Boolean = false,
    /** The stop the walk was worked out for, so a changed first/last leg triggers a recompute. */
    val walkStopId: String? = null,
) {
    val point: MapPoint get() = MapPoint(lat, lon)

    /** A stored walk that still matches [stopId], at the user's walking pace. */
    fun walkMinutesFor(stopId: String): Int? =
        walkMinutes?.takeIf { walkStopId == stopId }?.let { WalkingPace.current.scale(it) }
}

/** Minutes on foot for [metres] in a straight line, rounded up and never zero. */
fun straightLineWalkMinutes(metres: Double): Int =
    kotlin.math.ceil(metres / WALKING_METRES_PER_SECOND / 60.0).toInt().coerceAtLeast(1)

/** The door-to-door view of an estimate: when to leave the start address and reach the finish. */
data class DoorToDoorTimes(
    /** Leave the start address by this (live where known); null without a start address. */
    val leaveBy: LocalDateTime?,
    /** At the finish address (live where known); null without a finish address. */
    val atDoor: LocalDateTime?,
    val startWalkMinutes: Int?,
    val finishWalkMinutes: Int?,
)

object DoorToDoor {
    /**
     * [leaveBy] = first departure - walk to the stop - that leg's boarding buffer;
     * [atDoor] = final arrival + walk from the stop. Uses live times where the estimate has them.
     */
    fun times(estimate: RouteEstimate): DoorToDoorTimes {
        val route = estimate.route
        val first = estimate.legEstimates.first()
        val last = estimate.legEstimates.last()
        val startWalk = route.start?.walkMinutesFor(first.leg.boardStopId)
        val finishWalk = route.finish?.walkMinutesFor(last.leg.alightStopId)
        return DoorToDoorTimes(
            leaveBy = startWalk?.let {
                first.effectiveDeparture.minusMinutes((it + first.leg.minTransferMinutes).toLong())
            },
            atDoor = finishWalk?.let { last.effectiveArrival.plusMinutes(it.toLong()) },
            startWalkMinutes = startWalk,
            finishWalkMinutes = finishWalk,
        )
    }

    /**
     * Where the rider actually has to be: at the finish address when the route has one (walk
     * included), otherwise at the last stop. Live times where they are known.
     *
     * This is the yardstick for any deadline, so both the arrive-by search and the screen that
     * reports how it did must read it from here rather than each deciding for itself.
     */
    fun arrivalAtDestination(estimate: RouteEstimate): LocalDateTime =
        times(estimate).atDoor ?: estimate.effectiveArrival

    /** When the rider has to set off: [DoorToDoorTimes.leaveBy] with a start address, else the first departure. */
    fun setOffTime(estimate: RouteEstimate): LocalDateTime = times(estimate).leaveBy ?: estimate.effectiveDeparture

    /**
     * The earliest the first train can be caught when setting off from the start address at
     * [now]: the estimate engine adds the boarding buffer itself, so only the walk is added here.
     */
    fun earliestAtFirstStop(route: PreferredRoute, now: LocalDateTime): LocalDateTime {
        val firstStop = route.legs.firstOrNull()?.boardStopId ?: return now
        val walk = route.start?.walkMinutesFor(firstStop) ?: return now
        return now.plusMinutes(walk.toLong())
    }
}
