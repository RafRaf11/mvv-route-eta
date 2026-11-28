package de.mvvroute.app.widget

import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegEstimate
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.RouteEstimate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetRowsTest {
    private val laim = "de:09162:9"
    private val garching = "de:09162:1490"
    private val legs = listOf(
        Leg(id = 1, boardStopId = laim, boardStopName = "Laim", lineShortName = "S-Bahn", alightStopId = "de:09162:2", alightStopName = "Marienplatz", minTransferMinutes = 1),
        Leg(id = 2, boardStopId = "de:09162:2", boardStopName = "Marienplatz", lineShortName = "U6", alightStopId = garching, alightStopName = "Garching, Forschungszentrum"),
    )
    private val home = RouteEndpoint("Musterstraße 12", 48.14, 11.50, walkMinutes = 4, walkRouted = true, walkStopId = laim)
    private val campus = RouteEndpoint("Boltzmannstraße 3", 48.26, 11.67, walkMinutes = 6, walkRouted = true, walkStopId = garching)

    private fun at(hour: Int, minute: Int) = LocalDateTime.of(2026, 11, 9, hour, minute)
    private val toMillis: (LocalDateTime) -> Long = { it.toInstant(ZoneOffset.UTC).toEpochMilli() }

    private fun estimate(route: PreferredRoute) = RouteEstimate(
        route,
        listOf(
            LegEstimate(legs[0], "t1", "Ebersberg", at(8, 59), at(9, 10), 2, at(9, 1), at(9, 12)),
            LegEstimate(legs[1], "t2", "Garching", at(9, 16), at(9, 49), null, null, null),
        ),
    )

    @Test
    fun `a plain route shows the train's own times`() {
        val route = PreferredRoute(id = 7, name = "Laim to Garching", legs = legs)
        val row = WidgetRows.rowFor(route, estimate(route), toMillis)
        assertEquals(7L, row.routeId)
        assertEquals("S  ›  U6", row.lines)
        assertNull(row.leaveBy)
        assertEquals("08:59", row.departureTime)
        assertEquals(2, row.departureDelay)
        assertEquals("Laim", row.departureStop)
        assertEquals("09:49", row.arrivalTime)
        assertEquals("Garching, Forschungszentrum", row.arrivalPlace)
        // Rolls on once the (live) train has left.
        assertEquals(toMillis(at(9, 1)), row.setOffEpochMillis)
        assertTrue(row.hasConnection)
        // Live 09:01 at Laim to the timetabled 09:49 at Garching.
        assertEquals(48L, row.travelMinutes)
    }

    @Test
    fun `a route with addresses shows leave-by and arrival at the door`() {
        val route = PreferredRoute(id = 8, name = "Home to campus", legs = legs, start = home, finish = campus)
        val row = WidgetRows.rowFor(route, estimate(route), toMillis)
        assertEquals("08:56", row.leaveBy) // live 09:01 - 4 min walk - 1 min buffer
        assertEquals("09:55", row.arrivalTime) // 09:49 + 6 min walk
        assertNull(row.arrivalDelay)
        assertEquals("Boltzmannstraße 3", row.arrivalPlace)
        // Rolls on once it's too late to leave home for this train.
        assertEquals(toMillis(at(8, 56)), row.setOffEpochMillis)
        // Station to station, not door to door.
        assertEquals(48L, row.travelMinutes)
    }

    @Test
    fun `no estimate gives a row with just the name`() {
        val row = WidgetRows.rowFor(PreferredRoute(id = 9, name = "Night bus", legs = legs), null, toMillis)
        assertEquals("Night bus", row.name)
        assertFalse(row.hasConnection)
        assertNull(row.setOffEpochMillis)
    }
}
