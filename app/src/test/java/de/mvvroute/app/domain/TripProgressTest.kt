package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegEstimate
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.TripProgress
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripProgressTest {
    private val laim = "de:09162:9"
    private val gertrudGrunow = "de:09162:448"
    private val legs = listOf(
        Leg(id = 1, boardStopId = laim, boardStopName = "Laim", lineShortName = "S1", alightStopId = "de:09162:320", alightStopName = "Feldmoching", minTransferMinutes = 2),
        Leg(id = 2, boardStopId = "de:09162:751", boardStopName = "Korbinianplatz", lineShortName = "50", alightStopId = gertrudGrunow, alightStopName = "Gertrud-Grunow-Straße"),
    )
    private val home = RouteEndpoint("Home", 48.1455, 11.5018, walkMinutes = 4, walkRouted = true, walkStopId = laim)
    private val office = RouteEndpoint("Office", 48.1827, 11.5971, walkMinutes = 2, walkRouted = true, walkStopId = gertrudGrunow)

    private fun at(hour: Int, minute: Int) = LocalDateTime.of(2026, 11, 9, hour, minute)

    private fun estimate(route: PreferredRoute) = RouteEstimate(
        route,
        listOf(
            LegEstimate(legs[0], "t1", "Freising", at(8, 9), at(8, 21), null, null, null),
            LegEstimate(legs[1], "t2", "Am Hart", at(8, 36), at(8, 43), 2, null, at(8, 45)),
        ),
    )

    @Test
    fun `door to door trip has walk, ride, change, ride, walk`() {
        val p = TripProgress.of(estimate(PreferredRoute(name = "Work", legs = legs, start = home, finish = office)))
        assertEquals(
            listOf("WalkToStop", "Ride", "Change", "Ride", "WalkToDoor"),
            p.stages.map { it::class.simpleName },
        )
        assertEquals(at(8, 3), p.start)
        assertEquals(at(8, 47), p.end) // live arrival 08:45 + 2 min walk
        assertEquals(listOf(6, 12, 15, 9, 2), p.stageMinutes())
        assertEquals(44, p.totalMinutes)
        assertEquals(1, (p.stages[2] as TripProgress.Change).legIndex)
        assertEquals(1, (p.stages[3] as TripProgress.Ride).legIndex)
    }

    @Test
    fun `stage and elapsed time follow the clock`() {
        val p = TripProgress.of(estimate(PreferredRoute(name = "Work", legs = legs)))
        assertTrue(p.stageAt(at(7, 50)) is TripProgress.Ride) // not started yet: the first ride
        assertEquals(0, p.elapsedMinutes(at(7, 50)))
        val change = p.stageAt(at(8, 25)) as TripProgress.Change
        assertEquals("50", change.line)
        assertEquals(16, p.elapsedMinutes(at(8, 25)))
        assertNull(p.stageAt(at(8, 45)))
        assertEquals(p.totalMinutes, p.elapsedMinutes(at(9, 0)))
    }

    @Test
    fun `minutes round up until due`() {
        assertEquals(1, TripProgress.minutesBetween(at(8, 0), at(8, 0).plusSeconds(10)))
        assertEquals(0, TripProgress.minutesBetween(at(8, 0), at(8, 0)))
    }
}
