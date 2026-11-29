package de.mvvroute.app.domain.model

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * How far apart two differently named stations may be for the route planner to offer walking
 * between them, e.g. an U-Bahn station and the bus stop at one of its exits.
 */
const val MAX_FOOTPATH_METRES = 400.0

/** Below this much slack a transfer is worth flagging - you'd have to move promptly to make it. */
const val TIGHT_TRANSFER_MINUTES = 2L

/**
 * Walking pace used to estimate how long a transfer on foot takes. Deliberately slower than open
 * pavement (~1.4 m/s): changing stations means stairs, escalators, platforms and crowds. The MVV
 * feed carries no walking-route data at all, so both this pace and the straight-line distance it
 * is applied to are estimates, not measurements.
 */
const val TRANSFER_WALK_METRES_PER_SECOND = 1.1

/** The gap between two consecutive legs: where you change, how far you walk, and how much slack is left. */
data class LegTransfer(
    val toStopName: String,
    /** True when both legs use the same station - a platform change, with no distance to cover. */
    val samePlace: Boolean,
    /** Straight-line metres to walk; null when [samePlace], or when either stop's coordinates are unknown. */
    val walkMeters: Int?,
    val walkMinutes: Int,
    /** Minutes between arriving on one leg and the next one departing, live-adjusted where known. */
    val gapMinutes: Long,
) {
    /** What's left of the gap once the walk is done - negative means the connection doesn't actually work. */
    val slackMinutes: Long get() = gapMinutes - walkMinutes

    val isTight: Boolean get() = slackMinutes < TIGHT_TRANSFER_MINUTES
    val isImpossible: Boolean get() = slackMinutes < 0
}

/**
 * Builds a [LegTransfer], estimating the walk only when the two legs genuinely use different
 * stops and both have known coordinates. Same-station changes carry no distance; a planned walk
 * to a nearby station or a hand-built route connects two different stops.
 */
fun legTransfer(
    toStopName: String,
    samePlace: Boolean,
    from: MapPoint?,
    to: MapPoint?,
    gapMinutes: Long,
): LegTransfer {
    if (samePlace || from == null || to == null) {
        return LegTransfer(toStopName, samePlace, walkMeters = null, walkMinutes = 0, gapMinutes = gapMinutes)
    }
    val metres = metresBetween(from, to)
    return LegTransfer(
        toStopName = toStopName,
        samePlace = false,
        walkMeters = metres.roundToInt(),
        // Rounded up: arriving with part of a minute still to walk doesn't make the connection.
        walkMinutes = WalkingPace.current.scale(ceil(metres / TRANSFER_WALK_METRES_PER_SECOND / 60.0).toInt()),
        gapMinutes = gapMinutes,
    )
}
