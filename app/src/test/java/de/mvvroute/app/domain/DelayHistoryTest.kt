package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.DelayHistory
import de.mvvroute.app.domain.model.DelayObservation
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DelayHistoryTest {

    private fun observation(day: Int, legId: Long = 1, delay: Int = 0, cancelled: Boolean = false) =
        DelayObservation(
            legId = legId,
            line = "U6",
            scheduledDeparture = LocalDateTime.of(2026, 3, day, 8, 0),
            delayMinutes = delay,
            cancelled = cancelled,
        )

    @Test
    fun `nothing recorded is not the same as perfectly punctual`() {
        val stats = DelayHistory.summarise(emptyList())
        assertEquals(0, stats.observations)
        assertEquals(0.0, stats.punctualShare, 0.0)
        assertFalse(stats.isMeaningful)
    }

    @Test
    fun `on time means within the punctuality threshold, not exactly on the minute`() {
        val stats = DelayHistory.summarise(
            listOf(observation(1, delay = 0), observation(2, delay = 2), observation(3, delay = 3)),
        )
        assertEquals(3, stats.observations)
        assertEquals(2, stats.punctual)
        assertEquals(2.0 / 3.0, stats.punctualShare, 1e-9)
        assertTrue(stats.isMeaningful)
    }

    @Test
    fun `a cancellation counts as a cancellation, not as an enormous delay`() {
        val stats = DelayHistory.summarise(
            listOf(observation(1, delay = 2), observation(2, delay = 4), observation(3, cancelled = true)),
        )
        assertEquals(3, stats.observations)
        assertEquals(1, stats.cancelled)
        assertEquals(2, stats.ran)
        // The average is over the two that ran: (2 + 4) / 2.
        assertEquals(3.0, stats.averageDelayMinutes, 1e-9)
        assertEquals(4, stats.worstDelayMinutes)
        assertEquals(1.0 / 3.0, stats.cancelledShare, 1e-9)
    }

    @Test
    fun `running early is not a delay`() {
        val stats = DelayHistory.summarise(listOf(observation(1, delay = -2), observation(2, delay = -1)))
        assertEquals(2, stats.punctual)
        assertEquals(0, stats.worstDelayMinutes)
        assertEquals(-1.5, stats.averageDelayMinutes, 1e-9)
    }

    @Test
    fun `each leg is summarised on its own`() {
        val byLeg = DelayHistory.byLeg(
            listOf(
                observation(1, legId = 1, delay = 0),
                observation(2, legId = 1, delay = 1),
                observation(1, legId = 2, delay = 9),
            ),
        )
        assertEquals(setOf(1L, 2L), byLeg.keys)
        assertEquals(2, byLeg.getValue(1L).punctual)
        assertEquals(0, byLeg.getValue(2L).punctual)
        assertEquals(9, byLeg.getValue(2L).worstDelayMinutes)
    }

    @Test
    fun `a trip is only as punctual as its worst leg that day`() {
        // Two legs on each of three days; the second leg is late on one of them.
        val rows = listOf(
            observation(1, legId = 1, delay = 0), observation(1, legId = 2, delay = 0),
            observation(2, legId = 1, delay = 0), observation(2, legId = 2, delay = 12),
            observation(3, legId = 1, delay = 0), observation(3, legId = 2, delay = 1),
        )
        val route = DelayHistory.forRoute(rows)

        // Three trips, not six departures, and the late day counts once against the route.
        assertEquals(3, route.observations)
        assertEquals(2, route.punctual)
        assertEquals(12, route.worstDelayMinutes)
        // Pooling the legs instead would have called it five out of six.
        assertEquals(5, DelayHistory.summarise(rows).punctual)
    }

    @Test
    fun `a day with a cancelled leg is a cancelled trip`() {
        val route = DelayHistory.forRoute(
            listOf(
                observation(1, legId = 1, delay = 1),
                observation(1, legId = 2, cancelled = true),
            ),
        )
        assertEquals(1, route.observations)
        assertEquals(1, route.cancelled)
        assertEquals(0, route.ran)
    }
}
