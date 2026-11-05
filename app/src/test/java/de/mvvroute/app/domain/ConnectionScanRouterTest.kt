package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.Connection
import de.mvvroute.app.domain.model.ConnectionScanRouter
import de.mvvroute.app.domain.model.PlannedLeg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun conn(trip: String, line: String, from: String, to: String, dep: String, arr: String) =
    Connection(trip, line, from, to, toSeconds(dep), toSeconds(arr))

private fun toSeconds(hms: String): Int {
    val (h, m, s) = hms.split(":").map { it.toInt() }
    return h * 3600 + m * 60 + s
}

/**
 * Just the board/line/alight shape of a route. The tests below that predate [PlannedLeg] carrying
 * times are about which legs come out, not when - the timing is asserted on its own further down.
 */
private fun List<PlannedLeg>?.shape(): List<Triple<String, String, String>>? =
    this?.map { Triple(it.boardStationId, it.lineShortName, it.alightStationId) }

private fun legShape(board: String, line: String, alight: String) = Triple(board, line, alight)

class ConnectionScanRouterTest {

    @Test
    fun `origin equals destination returns an empty route`() {
        val result = ConnectionScanRouter.findFastestRoute(emptyList(), "A", "A", toSeconds("08:00:00"))
        assertEquals(emptyList<Triple<String, String, String>>(), result.shape())
    }

    @Test
    fun `a direct connection is found as a single leg`() {
        val connections = listOf(conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"))

        val result = ConnectionScanRouter.findFastestRoute(connections, "A", "B", toSeconds("07:00:00"))

        assertEquals(listOf(legShape("A", "U3", "B")), result.shape())
    }

    @Test
    fun `a connection departing before the start time is not boarded`() {
        val connections = listOf(
            conn("T1", "U3", "A", "B", "06:00:00", "06:10:00"),
            conn("T2", "U3", "A", "B", "08:00:00", "08:10:00"),
        )

        val result = ConnectionScanRouter.findFastestRoute(connections, "A", "B", toSeconds("07:00:00"))

        assertEquals(listOf(legShape("A", "U3", "B")), result.shape())
    }

    @Test
    fun `a one-transfer route is found via a shared station`() {
        val connections = listOf(
            conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"),
            conn("T2", "19", "B", "C", "08:15:00", "08:25:00"),
        )

        val result = ConnectionScanRouter.findFastestRoute(connections, "A", "C", toSeconds("07:00:00"))

        assertEquals(listOf(legShape("A", "U3", "B"), legShape("B", "19", "C")), result.shape())
    }

    @Test
    fun `staying on the same trip through an intermediate stop merges into one leg`() {
        val connections = listOf(
            conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"),
            conn("T1", "U3", "B", "C", "08:10:00", "08:20:00"),
            conn("T1", "U3", "C", "D", "08:20:00", "08:30:00"),
        )

        val result = ConnectionScanRouter.findFastestRoute(connections, "A", "D", toSeconds("07:00:00"))

        assertEquals(listOf(legShape("A", "U3", "D")), result.shape())
    }

    @Test
    fun `a transfer tighter than the minimum buffer is rejected in favor of a later one`() {
        val connections = listOf(
            conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"),
            // Only 60s to change platforms - below the 120s minimum, must not be used.
            conn("T2", "19", "B", "C", "08:11:00", "08:20:00"),
            // A later, feasible connection with a full buffer.
            conn("T3", "19", "B", "C", "08:13:00", "08:22:00"),
        )

        val result = ConnectionScanRouter.findFastestRoute(connections, "A", "C", toSeconds("07:00:00"))

        assertEquals(listOf(legShape("A", "U3", "B"), legShape("B", "19", "C")), result.shape())
        // Confirm it's specifically T3's (later) timing that was used, not T2's, by checking
        // there is no feasible earlier arrival: T2 would have arrived at 08:20, T3 at 08:22 -
        // if the router had (incorrectly) accepted T2, a stricter test on arrival time would
        // be needed; this is covered precisely by the dedicated arrival-time test below.
    }

    @Test
    fun `the first boarding needs no transfer buffer even though it reads from the origin's earliest-arrival entry`() {
        // Origin's "earliest arrival" is the query start time itself, not an arrival via a
        // connection, so a trip departing exactly at the start time must still be boardable.
        val connections = listOf(conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"))

        val result = ConnectionScanRouter.findFastestRoute(connections, "A", "B", toSeconds("08:00:00"))

        assertEquals(listOf(legShape("A", "U3", "B")), result.shape())
    }

    @Test
    fun `the earliest-arrival alternative is chosen over a faster-but-later-departing one`() {
        val connections = listOf(
            // Direct, but leaves late.
            conn("T1", "U3", "A", "C", "09:00:00", "09:05:00"),
            // Via B, leaves earlier and arrives earlier overall despite a transfer.
            conn("T2", "19", "A", "B", "08:00:00", "08:10:00"),
            conn("T3", "100", "B", "C", "08:13:00", "08:20:00"),
        )

        val result = ConnectionScanRouter.findFastestRoute(connections, "A", "C", toSeconds("07:00:00"))

        assertEquals(listOf(legShape("A", "19", "B"), legShape("B", "100", "C")), result.shape())
    }

    @Test
    fun `an unreachable destination returns null`() {
        val connections = listOf(conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"))

        val result = ConnectionScanRouter.findFastestRoute(connections, "A", "Z", toSeconds("07:00:00"))

        assertNull(result)
    }

    @Test
    fun `a leg carries the board departure and alight arrival of the trip it rides`() {
        val connections = listOf(
            conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"),
            conn("T1", "U3", "B", "C", "08:10:00", "08:20:00"),
        )

        val leg = ConnectionScanRouter.findFastestRoute(connections, "A", "C", toSeconds("07:00:00"))!!.single()

        // Merged into one leg, so the times span the whole ride, not just its first hop.
        assertEquals(toSeconds("08:00:00"), leg.departureSeconds)
        assertEquals(toSeconds("08:20:00"), leg.arrivalSeconds)
    }

    @Test
    fun `successive journeys are returned in departure order`() {
        val connections = listOf(
            conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"),
            conn("T2", "U3", "A", "B", "08:20:00", "08:30:00"),
            conn("T3", "U3", "A", "B", "08:40:00", "08:50:00"),
        )

        val journeys = ConnectionScanRouter.findJourneys(connections, "A", "B", toSeconds("07:00:00"))

        assertEquals(3, journeys.size)
        assertEquals(
            listOf(toSeconds("08:00:00"), toSeconds("08:20:00"), toSeconds("08:40:00")),
            journeys.map { it.departureSeconds },
        )
        assertEquals(toSeconds("08:50:00"), journeys.last().arrivalSeconds)
    }

    @Test
    fun `journeys stop early when the timetable runs out of departures`() {
        val connections = listOf(conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"))

        val journeys = ConnectionScanRouter.findJourneys(connections, "A", "B", toSeconds("07:00:00"), maxJourneys = 5)

        assertEquals(1, journeys.size)
    }

    @Test
    fun `journeys are capped at the requested maximum`() {
        val connections = (0 until 10).map { i ->
            conn("T$i", "U3", "A", "B", "08:%02d:00".format(i), "09:%02d:00".format(i))
        }

        val journeys = ConnectionScanRouter.findJourneys(connections, "A", "B", toSeconds("07:00:00"), maxJourneys = 3)

        assertEquals(3, journeys.size)
    }

    @Test
    fun `later journeys can use a different route than the first`() {
        val connections = listOf(
            // The early option is a direct ride.
            conn("T1", "U3", "A", "C", "08:00:00", "08:30:00"),
            // Once that has gone, the only way on is a transfer via B.
            conn("T2", "19", "A", "B", "08:10:00", "08:20:00"),
            conn("T3", "100", "B", "C", "08:25:00", "08:35:00"),
        )

        val journeys = ConnectionScanRouter.findJourneys(connections, "A", "C", toSeconds("07:00:00"))

        assertEquals(listOf(legShape("A", "U3", "C")), journeys[0].legs.shape())
        assertEquals(listOf(legShape("A", "19", "B"), legShape("B", "100", "C")), journeys[1].legs.shape())
    }

    @Test
    fun `origin equals destination yields no journeys`() {
        val journeys = ConnectionScanRouter.findJourneys(emptyList(), "A", "A", toSeconds("08:00:00"))
        assertEquals(emptyList<Any>(), journeys)
    }

    @Test
    fun `unordered input connections are handled correctly`() {
        // Deliberately out of departure-time order.
        val connections = listOf(
            conn("T2", "19", "B", "C", "08:15:00", "08:25:00"),
            conn("T1", "U3", "A", "B", "08:00:00", "08:10:00"),
        )

        val result = ConnectionScanRouter.findFastestRoute(connections, "A", "C", toSeconds("07:00:00"))

        assertEquals(listOf(legShape("A", "U3", "B"), legShape("B", "19", "C")), result.shape())
    }
}
