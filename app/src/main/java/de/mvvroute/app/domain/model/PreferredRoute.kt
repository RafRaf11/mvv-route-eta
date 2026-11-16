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
    /**
     * Further lines that serve this exact board-to-alight hop the same way, so whichever comes
     * first can be taken - bus 50 and 150 share the stretch from Gertrud-Grunow-Strasse to Alte
     * Heide, for instance. Empty for the usual single-line leg. [lineShortName] stays the leg's
     * main line: it is what the leg is named after and what shows when no trip has been chosen.
     */
    val extraLines: List<String> = emptyList(),
) {
    /**
     * Every line this leg will accept, main one first, with blanks and repeats dropped. The
     * importer, the live matching and the badges all work from this rather than [lineShortName].
     */
    val lines: List<String>
        get() = (listOf(lineShortName) + extraLines).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** True when the leg is happy with more than one line, so the trip decides which it really is. */
    val hasAlternativeLines: Boolean get() = lines.size > 1

    /** "50/150" - for a one-line row where several badges will not fit. */
    val lineLabel: String get() = lines.joinToString("/")
}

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
