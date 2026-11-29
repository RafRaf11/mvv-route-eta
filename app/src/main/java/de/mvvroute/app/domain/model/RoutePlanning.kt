package de.mvvroute.app.domain.model

/** One ride on a single trip between two consecutive scheduled stops - the atomic unit the Connection Scan Algorithm operates on. */
data class Connection(
    val tripId: String,
    val lineShortName: String,
    val fromStationId: String,
    val toStationId: String,
    val departureSeconds: Int,
    val arrivalSeconds: Int,
)

/**
 * A walk between two nearby stations with different IDs (e.g. an U-Bahn station and a bus stop
 * with its own name at one of its exits). [seconds] already includes the change buffer.
 */
data class Footpath(val toStationId: String, val seconds: Int)

/** One line segment of a planned journey, ready to become a [Leg] once stop names are resolved. */
data class PlannedLeg(
    val boardStationId: String,
    val lineShortName: String,
    val alightStationId: String,
    /** Seconds since the service day's start - can exceed 86400 for a past-midnight trip, like GTFS times. */
    val departureSeconds: Int,
    val arrivalSeconds: Int,
)

/** A complete origin-to-destination option: its legs, and the clock window they span. */
data class PlannedJourney(val legs: List<PlannedLeg>) {
    val departureSeconds: Int get() = legs.first().departureSeconds
    val arrivalSeconds: Int get() = legs.last().arrivalSeconds
}

/**
 * Finds the earliest-arrival journey from [originStationId] to [destinationStationId] departing
 * at or after [startSeconds], using the Connection Scan Algorithm (Dibbelt, Pajor, Strasser,
 * Wagner): sort every (trip, consecutive-stop) hop by departure time, then sweep once, tracking
 * the earliest reachable arrival at each station. Transfers happen at the same station with a
 * fixed minimum buffer, or by walking a [Footpath] to a nearby station between two rides. No
 * buffer is needed for the very first boarding (the rider is already standing at the origin),
 * and journeys never start or end with a walk.
 *
 * Returns null if the destination isn't reachable; an empty list if origin == destination.
 */
object ConnectionScanRouter {
    const val MIN_TRANSFER_SECONDS = 120

    fun findFastestRoute(
        connections: List<Connection>,
        originStationId: String,
        destinationStationId: String,
        startSeconds: Int,
        footpaths: Map<String, List<Footpath>> = emptyMap(),
    ): List<PlannedLeg>? {
        if (originStationId == destinationStationId) return emptyList()
        return scan(connections.sortedBy { it.departureSeconds }, originStationId, destinationStationId, startSeconds, footpaths)
    }

    /**
     * Several journey options, earliest first: the fastest one leaving at or after [startSeconds],
     * then the fastest leaving after *that* one departs, and so on. Successive departures are how
     * a timetable actually offers alternatives - as the clock moves the best route genuinely
     * changes, so later options naturally differ in lines and transfers, not just in time.
     *
     * Returns fewer than [maxJourneys] (possibly none) when the timetable runs out of departures,
     * and an empty list if origin == destination.
     */
    fun findJourneys(
        connections: List<Connection>,
        originStationId: String,
        destinationStationId: String,
        startSeconds: Int,
        maxJourneys: Int = 5,
        footpaths: Map<String, List<Footpath>> = emptyMap(),
    ): List<PlannedJourney> {
        if (originStationId == destinationStationId || maxJourneys <= 0) return emptyList()

        // Sorted once and reused across every scan: each scan is a single linear pass, so sorting
        // the whole network's connections per alternative would dominate the cost.
        val sorted = connections.sortedBy { it.departureSeconds }
        val journeys = mutableListOf<PlannedJourney>()
        var earliestDeparture = startSeconds

        repeat(maxJourneys) {
            var legs = scan(sorted, originStationId, destinationStationId, earliestDeparture, footpaths)
            if (legs.isNullOrEmpty()) return journeys
            // Leave as late as still arrives this early: otherwise an option can ride one stop
            // the wrong way and back just to catch the same train a direct departure would.
            while (true) {
                val later = scan(sorted, originStationId, destinationStationId, legs!!.first().departureSeconds + 1, footpaths)
                if (later.isNullOrEmpty() || later.last().arrivalSeconds != legs.last().arrivalSeconds) break
                legs = later
            }
            journeys += PlannedJourney(legs!!)
            // The next option has to leave strictly later, or the same journey repeats forever.
            earliestDeparture = legs.first().departureSeconds + 1
        }
        return journeys
    }

    private fun scan(
        sorted: List<Connection>,
        originStationId: String,
        destinationStationId: String,
        startSeconds: Int,
        footpaths: Map<String, List<Footpath>>,
    ): List<PlannedLeg>? {
        // Arrival by riding, and separately "ready to board" after a walk. Kept apart so a walk
        // can't reach the destination on its own or chain into another walk.
        val earliestArrival = HashMap<String, Int>()
        val inConnection = HashMap<String, Connection>()
        val walkReady = HashMap<String, Int>()
        val walkedFrom = HashMap<String, String>()
        // Where each trip was first boarded: the stop the rider actually gets on, whatever
        // other ride happens to reach a later stop of that trip sooner.
        val tripEntered = HashMap<String, Connection>()
        earliestArrival[originStationId] = startSeconds

        for (c in sorted) {
            val canBoard = tripEntered.containsKey(c.tripId) || isBoardable(c, earliestArrival, inConnection, walkReady)
            if (!canBoard) continue

            tripEntered.putIfAbsent(c.tripId, c)
            val currentBest = earliestArrival[c.toStationId]
            if (currentBest == null || c.arrivalSeconds < currentBest) {
                earliestArrival[c.toStationId] = c.arrivalSeconds
                inConnection[c.toStationId] = c
                for (walk in footpaths[c.toStationId].orEmpty()) {
                    val ready = c.arrivalSeconds + walk.seconds
                    val best = walkReady[walk.toStationId]
                    if (best == null || ready < best) {
                        walkReady[walk.toStationId] = ready
                        walkedFrom[walk.toStationId] = c.toStationId
                    }
                }
            }
        }

        if (!earliestArrival.containsKey(destinationStationId)) return null
        return backtraceLegs(destinationStationId, originStationId, inConnection, tripEntered, earliestArrival, walkReady, walkedFrom)
    }

    private fun isBoardable(
        connection: Connection,
        earliestArrival: Map<String, Int>,
        inConnection: Map<String, Connection>,
        walkReady: Map<String, Int>,
    ): Boolean {
        val walkedIn = walkReady[connection.fromStationId]
        if (walkedIn != null && walkedIn <= connection.departureSeconds) return true
        val readyAt = earliestArrival[connection.fromStationId] ?: return false
        // Only a *real* transfer (reached via another connection, not the query's own origin)
        // needs the minimum-transfer buffer.
        val buffer = if (inConnection.containsKey(connection.fromStationId)) MIN_TRANSFER_SECONDS else 0
        return readyAt + buffer <= connection.departureSeconds
    }

    private fun backtraceLegs(
        destinationStationId: String,
        originStationId: String,
        inConnection: Map<String, Connection>,
        tripEntered: Map<String, Connection>,
        earliestArrival: Map<String, Int>,
        walkReady: Map<String, Int>,
        walkedFrom: Map<String, String>,
    ): List<PlannedLeg> {
        val legs = mutableListOf<PlannedLeg>()
        var cursor = destinationStationId
        while (cursor != originStationId) {
            val exit = inConnection[cursor] ?: error("Inconsistent search state: no path to $cursor")
            val enter = tripEntered.getValue(exit.tripId)
            legs += PlannedLeg(
                boardStationId = enter.fromStationId,
                lineShortName = exit.lineShortName,
                alightStationId = exit.toStationId,
                departureSeconds = enter.departureSeconds,
                arrivalSeconds = exit.arrivalSeconds,
            )
            cursor = enter.fromStationId
            if (cursor == originStationId) break
            // If no ride got here in time to make that boarding (with the change buffer), the
            // rider walked in from a nearby station instead.
            val rodeIn = earliestArrival[cursor]
            val walkedIn = walkReady[cursor]
            val rideWorks = rodeIn != null && rodeIn + MIN_TRANSFER_SECONDS <= enter.departureSeconds
            if (!rideWorks && walkedIn != null && walkedIn <= enter.departureSeconds) {
                cursor = walkedFrom.getValue(cursor)
            }
        }
        return legs.reversed()
    }
}
