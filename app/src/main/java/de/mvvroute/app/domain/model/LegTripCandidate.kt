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
    /**
     * The line this trip actually runs. Normally the leg's own line, but a leg that accepts
     * several ("whichever S-Bahn comes first", or bus 50 and 150 over a shared stretch) has
     * candidates from each, and this is what lets the estimate name the right one. Blank for
     * rows stored before schema 8, which means "fall back to the leg's line".
     */
    val lineShortName: String = "",
)
