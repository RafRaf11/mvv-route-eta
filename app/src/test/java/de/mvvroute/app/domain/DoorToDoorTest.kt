package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.DoorToDoor
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegEstimate
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.straightLineWalkMinutes
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DoorToDoorTest {
    private val laim = "de:09162:9"
    private val gertrudGrunow = "de:09162:448"

    private val legs = listOf(
        Leg(id = 1, boardStopId = laim, boardStopName = "Laim", lineShortName = "S1", alightStopId = "de:09162:320", alightStopName = "Feldmoching", minTransferMinutes = 2),
        Leg(id = 2, boardStopId = "de:09162:751", boardStopName = "Korbinianplatz", lineShortName = "50", alightStopId = gertrudGrunow, alightStopName = "Gertrud-Grunow-Straße"),
    )
    private val home = RouteEndpoint("Musterstraße 12", 48.1455, 11.5018, walkMinutes = 4, walkMetres = 259, walkRouted = true, walkStopId = laim)
    private val office = RouteEndpoint("Beispielweg 4", 48.1827, 11.5971, walkMinutes = 2, walkMetres = 57, walkRouted = true, walkStopId = gertrudGrunow)

    private fun at(hour: Int, minute: Int) = LocalDateTime.of(2026, 11, 9, hour, minute)

    private fun estimate(route: PreferredRoute, firstDelay: Int? = null, lastDelay: Int? = null) = RouteEstimate(
        route,
        listOf(
            LegEstimate(legs[0], "t1", "Freising", at(8, 9), at(8, 21), firstDelay, firstDelay?.let { at(8, 9).plusMinutes(it.toLong()) }, null),
            LegEstimate(legs[1], "t2", "Am Hart", at(8, 36), at(8, 43), lastDelay, null, lastDelay?.let { at(8, 43).plusMinutes(it.toLong()) }),
        ),
    )

    @Test
    fun `leave by takes off the walk and the boarding buffer, at door adds the final walk`() {
        val times = DoorToDoor.times(estimate(PreferredRoute(name = "Work", legs = legs, start = home, finish = office)))
        assertEquals(at(8, 3), times.leaveBy) // 08:09 - 4 min walk - 2 min buffer
        assertEquals(at(8, 45), times.atDoor)
        assertEquals(4, times.startWalkMinutes)
        assertEquals(2, times.finishWalkMinutes)
    }

    @Test
    fun `live delays move both door times`() {
        val times = DoorToDoor.times(estimate(PreferredRoute(name = "Work", legs = legs, start = home, finish = office), firstDelay = 3, lastDelay = 5))
        assertEquals(at(8, 6), times.leaveBy)
        assertEquals(at(8, 50), times.atDoor)
    }

    @Test
    fun `the destination is the door when there is a finish address, and the last stop otherwise`() {
        val withAddress = estimate(PreferredRoute(name = "Work", legs = legs, start = home, finish = office))
        // 08:43 at Gertrud-Grunow-Straße plus the 2-minute walk.
        assertEquals(at(8, 45), DoorToDoor.arrivalAtDestination(withAddress))

        val withoutAddress = estimate(PreferredRoute(name = "Work", legs = legs))
        assertEquals(at(8, 43), DoorToDoor.arrivalAtDestination(withoutAddress))
    }

    @Test
    fun `a live delay on the last leg moves the destination arrival`() {
        val delayed = estimate(PreferredRoute(name = "Work", legs = legs, finish = office), lastDelay = 5)
        assertEquals(at(8, 50), DoorToDoor.arrivalAtDestination(delayed))
    }

    @Test
    fun `without addresses there are no door times and setting off is the first departure`() {
        val plain = estimate(PreferredRoute(name = "Work", legs = legs))
        val times = DoorToDoor.times(plain)
        assertNull(times.leaveBy)
        assertNull(times.atDoor)
        assertEquals(at(8, 9), DoorToDoor.setOffTime(plain))
    }

    @Test
    fun `a walk measured for a different stop is ignored`() {
        val stale = home.copy(walkStopId = "de:09162:2")
        val times = DoorToDoor.times(estimate(PreferredRoute(name = "Work", legs = legs, start = stale)))
        assertNull(times.leaveBy)
    }

    @Test
    fun `the earliest train is the one you can walk to`() {
        val route = PreferredRoute(name = "Work", legs = legs, start = home)
        assertEquals(at(8, 4), DoorToDoor.earliestAtFirstStop(route, at(8, 0)))
        assertEquals(at(8, 0), DoorToDoor.earliestAtFirstStop(route.copy(start = null), at(8, 0)))
    }

    @Test
    fun `straight-line walks round up and never take zero minutes`() {
        assertEquals(1, straightLineWalkMinutes(0.0))
        assertEquals(1, straightLineWalkMinutes(66.0))
        assertEquals(2, straightLineWalkMinutes(67.0))
        assertEquals(4, straightLineWalkMinutes(259.0))
    }

    @Test
    fun `a slower walking pace means leaving earlier and arriving later`() {
        val route = PreferredRoute(name = "Work", legs = legs, start = home, finish = office)
        try {
            de.mvvroute.app.domain.model.WalkingPace.current = de.mvvroute.app.domain.model.WalkingPace.SLOW
            val times = DoorToDoor.times(estimate(route))
            assertEquals(6, times.startWalkMinutes) // 4 min at 0.7x pace, rounded up
            assertEquals(at(8, 1), times.leaveBy) // 08:09 - 6 - 2 min buffer
            assertEquals(3, times.finishWalkMinutes)
        } finally {
            de.mvvroute.app.domain.model.WalkingPace.current = de.mvvroute.app.domain.model.WalkingPace.NORMAL
        }
    }

    @Test
    fun `pace scaling rounds up and never reaches zero`() {
        val brisk = de.mvvroute.app.domain.model.WalkingPace.BRISK
        assertEquals(4, brisk.scale(4)) // 3.33 -> 4
        assertEquals(5, brisk.scale(6))
        assertEquals(1, brisk.scale(1))
        assertEquals(0, brisk.scale(0))
        assertEquals(10, de.mvvroute.app.domain.model.WalkingPace.NORMAL.scale(10))
    }
}
