package de.mvvroute.app.domain.model

/**
 * A single boarding at [boardStopId], riding [lineShortName], and alighting at [alightStopId].
 * Stop ids are GTFS station-level stop ids (location_type=1), which are identical to MVG's
 * live "globalId" (verified against the MVV GTFS feed and the MVG departures API).
 */
data class Leg(
    val id: Long = 0,
    val boardStopId: String,
    val boardStopName: String,
    val lineShortName: String,
    val alightStopId: String,
    val alightStopName: String,
    /** Minimum minutes needed to walk/change at [boardStopId] before this leg can be caught. */
    val minTransferMinutes: Int = 0,
)

data class PreferredRoute(
    val id: Long = 0,
    val name: String,
    val legs: List<Leg>,
    /** Pinned routes sort first; the first one drives the home-screen widget. */
    val pinned: Boolean = false,
    /** Optional street address the trip starts from, walked to the first board stop. */
    val start: RouteEndpoint? = null,
    /** Optional street address the trip ends at, walked to from the last alight stop. */
    val finish: RouteEndpoint? = null,
)
