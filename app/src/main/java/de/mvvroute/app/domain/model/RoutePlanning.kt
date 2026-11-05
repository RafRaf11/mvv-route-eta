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

/** One line segment of a planned journey, ready to become a [Leg] once stop names are resolved. */
data class PlannedLeg(
    val boardStationId: String,
    val lineShortName: String,
    val alightStationId: String,
)

/**
 * Finds the earliest-arrival journey from [originStationId] to [destinationStationId] departing
 * at or after [startSeconds], using the Connection Scan Algorithm (Dibbelt, Pajor, Strasser,
 * Wagner): sort every (trip, consecutive-stop) hop by departure time, then sweep once, tracking
 * the earliest reachable arrival at each station. Transfers are only considered at the same
 * station, with a fixed minimum buffer - no walking between different nearby stations, and no
 * buffer needed for the very first boarding (the rider is already standing at the origin).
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
    ): List<PlannedLeg>? {
        if (originStationId == destinationStationId) return emptyList()

        val sorted = connections.sortedBy { it.departureSeconds }
        val earliestArrival = HashMap<String, Int>()
        val inConnection = HashMap<String, Connection>()
        val tripReached = HashSet<String>()
        earliestArrival[originStationId] = startSeconds

        for (c in sorted) {
            val canBoard = tripReached.contains(c.tripId) || isBoardable(c, earliestArrival, inConnection)
            if (!canBoard) continue

            tripReached += c.tripId
            val currentBest = earliestArrival[c.toStationId]
            if (currentBest == null || c.arrivalSeconds < currentBest) {
                earliestArrival[c.toStationId] = c.arrivalSeconds
                inConnection[c.toStationId] = c
            }
        }

        if (!earliestArrival.containsKey(destinationStationId)) return null
        return backtraceAndMergeLegs(destinationStationId, originStationId, inConnection)
    }

    private fun isBoardable(
        connection: Connection,
        earliestArrival: Map<String, Int>,
        inConnection: Map<String, Connection>,
    ): Boolean {
        val readyAt = earliestArrival[connection.fromStationId] ?: return false
        // Only a *real* transfer (reached via another connection, not the query's own origin)
        // needs the minimum-transfer buffer.
        val buffer = if (inConnection.containsKey(connection.fromStationId)) MIN_TRANSFER_SECONDS else 0
        return readyAt + buffer <= connection.departureSeconds
    }

    private fun backtraceAndMergeLegs(
        destinationStationId: String,
        originStationId: String,
        inConnection: Map<String, Connection>,
    ): List<PlannedLeg> {
        val hops = mutableListOf<Connection>()
        var cursor = destinationStationId
        while (cursor != originStationId) {
            val c = inConnection[cursor] ?: error("Inconsistent search state: no path to $cursor")
            hops += c
            cursor = c.fromStationId
        }
        hops.reverse()

        val legs = mutableListOf<PlannedLeg>()
        var i = 0
        while (i < hops.size) {
            val tripId = hops[i].tripId
            val board = hops[i].fromStationId
            var j = i
            while (j + 1 < hops.size && hops[j + 1].tripId == tripId) j++
            legs += PlannedLeg(board, hops[i].lineShortName, hops[j].toStationId)
            i = j + 1
        }
        return legs
    }
}
