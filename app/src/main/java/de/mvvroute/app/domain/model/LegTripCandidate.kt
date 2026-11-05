package de.mvvroute.app.domain.model

/**
 * One scheduled trip (from the GTFS feed) that was confirmed, during import, to serve a leg's
 * board stop before its alight stop, in order, on the matching line. There can be several
 * (different times of day, different calendars) per leg.
 */
data class LegTripCandidate(
    val tripId: String,
    val serviceId: String,
    val headsign: String,
    val boardDeparture: GtfsTime,
    val alightArrival: GtfsTime,
)
