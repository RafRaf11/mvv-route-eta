package de.mvvroute.app.data.repository

import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegEstimate
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlternativePlanTest {
    private fun at(hour: Int, minute: Int) = LocalDateTime.of(2026, 11, 9, hour, minute)

    private val legs = listOf(
        Leg(id = 1, boardStopId = "laim", boardStopName = "Laim", lineShortName = "S-Bahn", alightStopId = "marienplatz", alightStopName = "Marienplatz"),
        Leg(id = 2, boardStopId = "marienplatz", boardStopName = "Marienplatz", lineShortName = "U6", alightStopId = "garching", alightStopName = "Garching"),
    )
    private val estimate = RouteEstimate(
        PreferredRoute(id = 5, name = "Laim to Garching", legs = legs),
        listOf(
            LegEstimate(legs[0], "t1", "Ebersberg", at(8, 59), at(9, 10), null, null, null),
            LegEstimate(legs[1], "t2", "Garching", at(9, 16), at(9, 49), null, null, null),
        ),
    )

    private val viaHbf = AlternativeConnection(
        departure = at(9, 13), departureDelayMinutes = 1, arrival = at(9, 52), arrivalDelayMinutes = 0,
        lines = listOf("U3", "U6"), cancelled = false,
        rides = listOf(
            AlternativeRide("marienplatz", "Marienplatz", "U3", "Moosach", "odeonsplatz", "Odeonsplatz", at(9, 13), at(9, 15), 1, 1,
                listOf(de.mvvroute.app.data.repository.LegIntermediateStop("Somewhere", at(9, 14), "x"))),
            AlternativeRide("odeonsplatz", "Odeonsplatz", "U6", "Garching", "garching", "Garching", at(9, 20), at(9, 52), null, null),
        ),
    )

    @Test
    fun `a trip taken from the alternatives sheet is not the saved route any more`() {
        assertTrue(estimate.followsSavedRoute)

        val applied = AlternativePlan.apply(estimate, fromLegIndex = 1, alternative = viaHbf)!!

        // This is what tells the live-trip notification it cannot re-plan from the timetable and
        // has to ask MVG about these exact rides instead.
        assertFalse(applied.followsSavedRoute)
        assertTrue(applied.legEstimates.drop(1).all { it.leg.id < 0 })
    }

    @Test
    fun `an alternative is a different connection from the one it replaced`() {
        val applied = AlternativePlan.apply(estimate, fromLegIndex = 1, alternative = viaHbf)!!

        assertFalse(applied.sameTripAs(estimate))
        assertTrue(applied.sameTripAs(applied))
        // The leg that was kept keeps its trip; only the rest changed.
        assertEquals("t1", applied.tripIds.first())
    }

    @Test
    fun `legs before the change stay, the rest are the alternative's rides`() {
        val applied = AlternativePlan.apply(estimate, fromLegIndex = 1, alternative = viaHbf)!!
        assertEquals(listOf("S-Bahn", "U3", "U6"), applied.legEstimates.map { it.leg.lineShortName })
        assertEquals("t1", applied.legEstimates[0].tripId)
        assertTrue(applied.legEstimates.drop(1).all { it.tripId.startsWith(ALTERNATIVE_TRIP_PREFIX) })
        assertTrue(applied.legEstimates.drop(1).all { it.leg.id < 0 })
        // Live delays carry over; a ride without live data has none.
        assertEquals(at(9, 14), applied.legEstimates[1].effectiveDeparture)
        assertNull(applied.legEstimates[2].liveDelayMinutes)
        assertEquals(at(9, 52), applied.effectiveArrival)
        assertEquals(estimate.route, applied.route)
    }

    @Test
    fun `stop lists come from MVG for the alternative's legs only`() {
        val applied = AlternativePlan.apply(estimate, 1, viaHbf)!!
        val details = AlternativePlan.stopDetails(applied, viaHbf, 1)
        assertNull(details[0])
        assertEquals(listOf("Somewhere"), details[1]!!.intermediateStops.map { it.name })
        assertEquals(2, details[1]!!.stopsTravelled)
        assertEquals(1, details[2]!!.stopsTravelled)
    }

    @Test
    fun `an alternative without rides, or a change that doesn't exist, can't be used`() {
        assertNull(AlternativePlan.apply(estimate, 1, viaHbf.copy(rides = emptyList())))
        assertNull(AlternativePlan.apply(estimate, 5, viaHbf))
    }
}
