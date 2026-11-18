package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.FollowedTrip
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegEstimate
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowedTripTest {
    private val legs = listOf(
        Leg(id = 1, boardStopId = "de:09162:9", boardStopName = "Laim", lineShortName = "S1", alightStopId = "de:09162:320", alightStopName = "Feldmoching", minTransferMinutes = 2),
        Leg(id = 2, boardStopId = "de:09162:751", boardStopName = "Korbinianplatz", lineShortName = "50", alightStopId = "de:09162:448", alightStopName = "Gertrud-Grunow-Straße"),
    )
    private val route = PreferredRoute(name = "Work", legs = legs)

    private fun at(hour: Int, minute: Int) = LocalDateTime.of(2026, 11, 18, hour, minute)

    private fun estimate(
        departure: LocalDateTime,
        skipped: List<LocalDateTime> = emptyList(),
        firstTripId: String = "t1",
    ) = RouteEstimate(
        route,
        listOf(
            LegEstimate(legs[0], firstTripId, "Freising", departure, departure.plusMinutes(12), null, null, null, skipped),
            LegEstimate(legs[1], "t2", "Am Hart", departure.plusMinutes(27), departure.plusMinutes(34), null, null, null),
        ),
    )

    @Test
    fun `the same departure is the trip being followed`() {
        val outcome = FollowedTrip.reconcile(at(8, 9), estimate(at(8, 9)))
        assertTrue(outcome is FollowedTrip.Outcome.Same)
    }

    @Test
    fun `a delay does not change which connection is followed`() {
        // Only the live times move; the scheduled departure that identifies the trip does not.
        val delayed = RouteEstimate(
            route,
            listOf(
                LegEstimate(legs[0], "t1", "Freising", at(8, 9), at(8, 21), 7, at(8, 16), at(8, 28)),
                LegEstimate(legs[1], "t2", "Am Hart", at(8, 46), at(8, 53), null, null, null),
            ),
        )
        assertTrue(FollowedTrip.reconcile(at(8, 9), delayed) is FollowedTrip.Outcome.Same)
    }

    @Test
    fun `a cancelled departure is replaced by the next one`() {
        val outcome = FollowedTrip.reconcile(at(8, 9), estimate(at(8, 29), skipped = listOf(at(8, 9)), firstTripId = "t9"))
        assertTrue(outcome is FollowedTrip.Outcome.Replaced)
        assertEquals(at(8, 29), (outcome as FollowedTrip.Outcome.Replaced).estimate.scheduledDeparture)
    }

    @Test
    fun `a later connection for no stated reason is not adopted`() {
        // This is the drift that used to move the notification onto another connection: a
        // re-plan comes back with a departure that was never reported cancelled.
        assertEquals(
            FollowedTrip.Outcome.Unrelated,
            FollowedTrip.reconcile(at(8, 9), estimate(at(8, 29), firstTripId = "t9")),
        )
    }

    @Test
    fun `an estimate with no legs is not adopted`() {
        assertEquals(
            FollowedTrip.Outcome.Unrelated,
            FollowedTrip.reconcile(at(8, 9), RouteEstimate(route, emptyList())),
        )
    }
}
