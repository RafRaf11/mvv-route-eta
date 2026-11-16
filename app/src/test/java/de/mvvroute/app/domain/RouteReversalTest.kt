package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.RouteReversal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteReversalTest {

    private val home = RouteEndpoint("Home", 48.14, 11.50, walkMinutes = 5, walkStopId = "A")
    private val work = RouteEndpoint("Work", 48.26, 11.67, walkMinutes = 7, walkStopId = "D")

    private val legs = listOf(
        Leg(id = 1, boardStopId = "A", boardStopName = "A", lineShortName = "S1", alightStopId = "B", alightStopName = "B", minTransferMinutes = 2),
        Leg(id = 2, boardStopId = "B", boardStopName = "B", lineShortName = "U6", alightStopId = "C", alightStopName = "C", minTransferMinutes = 4),
        Leg(id = 3, boardStopId = "C", boardStopName = "C", lineShortName = "50", alightStopId = "D", alightStopName = "D", minTransferMinutes = 6, extraLines = listOf("150")),
    )
    private val route = PreferredRoute(id = 9, name = "Home to Work", legs = legs, pinned = true, start = home, finish = work)

    @Test
    fun `the way back rides the same legs in the opposite order`() {
        val back = RouteReversal.reverse(route, "Work to Home")

        assertEquals("Work to Home", back.name)
        assertEquals(listOf("50", "U6", "S1"), back.legs.map { it.lineShortName })
        assertEquals(listOf("D", "C", "B"), back.legs.map { it.boardStopId })
        assertEquals(listOf("C", "B", "A"), back.legs.map { it.alightStopId })
        assertEquals(listOf("C", "B", "A"), back.legs.map { it.alightStopName })
        // A stretch served by two lines one way is served by both the other way too.
        assertEquals(listOf("150"), back.legs[0].extraLines)
    }

    @Test
    fun `it is a new unsaved route, not an edit of the old one`() {
        val back = RouteReversal.reverse(route, "Work to Home")

        assertEquals(0L, back.id)
        assertTrue(back.legs.all { it.id == 0L })
        // Reversing shouldn't quietly make a second favourite.
        assertEquals(false, back.pinned)
    }

    @Test
    fun `the addresses swap and their stored walks still fit`() {
        val back = RouteReversal.reverse(route, "Work to Home")

        assertEquals(work, back.start)
        assertEquals(home, back.finish)
        // The walk was measured to D, which is now where the trip starts, so it still applies.
        assertEquals(7, back.start?.walkMinutesFor(back.legs.first().boardStopId))
        assertEquals(5, back.finish?.walkMinutesFor(back.legs.last().alightStopId))
    }

    @Test
    fun `the change buffers move with the changes they belong to`() {
        val back = RouteReversal.reverse(route, "Work to Home")

        // Changing at C took 6 minutes on the way out; it is the first change on the way back.
        assertEquals(6, back.legs[1].minTransferMinutes)
        // Changing at B took 4 minutes either way.
        assertEquals(4, back.legs[2].minTransferMinutes)
        // Nothing precedes the first leg, so it keeps the route's own getting-there allowance.
        assertEquals(2, back.legs[0].minTransferMinutes)
    }

    @Test
    fun `a single-leg route just swaps its ends`() {
        val single = PreferredRoute(name = "hop", legs = listOf(legs[0]))
        val back = RouteReversal.reverse(single, "back")

        assertEquals("B", back.legs.single().boardStopId)
        assertEquals("A", back.legs.single().alightStopId)
        assertEquals(2, back.legs.single().minTransferMinutes)
    }

    @Test
    fun `a route with no legs reverses to one with no legs`() {
        assertEquals(emptyList<Leg>(), RouteReversal.reverse(PreferredRoute(name = "empty", legs = emptyList()), "back").legs)
    }
}
