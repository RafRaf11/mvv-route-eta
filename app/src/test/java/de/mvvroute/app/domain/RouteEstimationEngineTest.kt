package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.CalendarRule
import de.mvvroute.app.domain.model.GtfsTime
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegTripCandidate
import de.mvvroute.app.domain.model.LiveDelayLookup
import de.mvvroute.app.domain.model.LiveStatus
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.RouteEstimationEngine
import de.mvvroute.app.domain.model.ServiceCalendar
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val ALL_DAYS = DayOfWeek.entries.toSet()
private fun alwaysActiveCalendar(serviceId: String = "always") = ServiceCalendar(
    listOf(CalendarRule(serviceId, ALL_DAYS, LocalDate.of(2020, 1, 1), LocalDate.of(2030, 12, 31))),
    emptyList(),
)

private fun leg(board: String, line: String, alight: String, minTransferMinutes: Int = 0) = Leg(
    boardStopId = board,
    boardStopName = board,
    lineShortName = line,
    alightStopId = alight,
    alightStopName = alight,
    minTransferMinutes = minTransferMinutes,
)

private fun candidate(
    departure: String,
    arrival: String,
    headsign: String = "",
    serviceId: String = "always",
    tripId: String = "t-$departure",
    line: String = "",
) = LegTripCandidate(tripId, serviceId, headsign, GtfsTime.parse(departure), GtfsTime.parse(arrival), line)

private val noLiveData = LiveDelayLookup { _, _, _ -> null }

class RouteEstimationEngineTest {

    @Test
    fun `a leg on two lines takes whichever leaves first and reports that line`() = runTest {
        // Bus 50 and 150 over a shared stretch: the leg accepts both, so the 150 at 08:05 wins
        // over the 50 at 08:12, and the estimate has to say 150 and not the leg's main line.
        val leg = leg("A", "50", "B").copy(extraLines = listOf("150"))
        val candidates = listOf(
            candidate("08:12:00", "08:25:00", tripId = "t-50", line = "50"),
            candidate("08:05:00", "08:18:00", tripId = "t-150", line = "150"),
        )
        val engine = RouteEstimationEngine(alwaysActiveCalendar())

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg)),
            mapOf(leg to candidates),
            now = LocalDateTime.of(2026, 11, 2, 8, 0),
            liveDelayLookup = noLiveData,
        )

        val legEstimate = (result as RouteEstimateResult.Success).estimate.legEstimates.single()
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 5), legEstimate.scheduledDeparture)
        assertEquals("150", legEstimate.line)
    }

    @Test
    fun `a candidate with no line of its own still shows the leg's line`() = runTest {
        // Rows imported before schema 8 carry no line name; the leg's own is the right answer.
        val leg = leg("A", "U3", "B")
        val engine = RouteEstimationEngine(alwaysActiveCalendar())

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg)),
            mapOf(leg to listOf(candidate("08:10:00", "08:20:00"))),
            now = LocalDateTime.of(2026, 11, 2, 8, 0),
            liveDelayLookup = noLiveData,
        )

        assertEquals("U3", (result as RouteEstimateResult.Success).estimate.legEstimates.single().line)
    }

    @Test
    fun `single leg picks earliest departure at or after now`() = runTest {
        val leg = leg("A", "U3", "B")
        val candidates = listOf(candidate("08:10:00", "08:20:00"), candidate("08:30:00", "08:40:00"))
        val engine = RouteEstimationEngine(alwaysActiveCalendar())

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg)),
            mapOf(leg to candidates),
            now = LocalDateTime.of(2026, 11, 2, 8, 0),
            liveDelayLookup = noLiveData,
        )

        val success = result as RouteEstimateResult.Success
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 10), success.estimate.scheduledDeparture)
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 20), success.estimate.scheduledArrival)
    }

    @Test
    fun `a departure earlier than now is never chosen`() = runTest {
        val leg = leg("A", "U3", "B")
        val candidates = listOf(candidate("07:00:00", "07:10:00"), candidate("08:30:00", "08:40:00"))
        val engine = RouteEstimationEngine(alwaysActiveCalendar())

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg)),
            mapOf(leg to candidates),
            now = LocalDateTime.of(2026, 11, 2, 8, 0),
            liveDelayLookup = noLiveData,
        ) as RouteEstimateResult.Success

        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 30), result.estimate.scheduledDeparture)
    }

    @Test
    fun `chains two legs using the first legs arrival as the second legs lower bound`() = runTest {
        val leg1 = leg("A", "U3", "B")
        val leg2 = leg("B", "19", "C")
        val candidates1 = listOf(candidate("08:00:00", "08:20:00"))
        val candidates2 = listOf(candidate("08:22:00", "08:40:00"), candidate("08:35:00", "08:55:00"))
        val engine = RouteEstimationEngine(alwaysActiveCalendar())

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg1, leg2)),
            mapOf(leg1 to candidates1, leg2 to candidates2),
            now = LocalDateTime.of(2026, 11, 2, 7, 0),
            liveDelayLookup = noLiveData,
        ) as RouteEstimateResult.Success

        // Reachable right after the leg1 arrival at 08:20 -> the 08:22 leg2 trip, not the 08:35 one.
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 22), result.estimate.legEstimates[1].scheduledDeparture)
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 40), result.estimate.scheduledArrival)
    }

    @Test
    fun `minTransferMinutes on a leg delays its own earliest eligible departure`() = runTest {
        val leg1 = leg("A", "U3", "B")
        val leg2 = leg("B", "19", "C", minTransferMinutes = 5)
        val candidates1 = listOf(candidate("08:00:00", "08:20:00"))
        val candidates2 = listOf(candidate("08:22:00", "08:40:00"), candidate("08:35:00", "08:55:00"))
        val engine = RouteEstimationEngine(alwaysActiveCalendar())

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg1, leg2)),
            mapOf(leg1 to candidates1, leg2 to candidates2),
            now = LocalDateTime.of(2026, 11, 2, 7, 0),
            liveDelayLookup = noLiveData,
        ) as RouteEstimateResult.Success

        // 08:20 arrival + 5 min buffer = 08:25 earliest boarding -> the 08:22 trip no longer qualifies.
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 35), result.estimate.legEstimates[1].scheduledDeparture)
    }

    @Test
    fun `a live delay that breaks the connection re-selects the next feasible trip`() = runTest {
        val leg1 = leg("A", "U3", "B")
        val leg2 = leg("B", "19", "C")
        val candidates1 = listOf(candidate("08:00:00", "08:20:00"))
        val candidates2 = listOf(candidate("08:22:00", "08:40:00"), candidate("08:35:00", "08:55:00"))
        val engine = RouteEstimationEngine(alwaysActiveCalendar())

        // Leg 1 runs 10 minutes late, so its rider actually arrives at 08:30 - too late for the 08:22 leg2 trip.
        val lookup = LiveDelayLookup { l, _, scheduledDeparture ->
            if (l == leg1 && scheduledDeparture == LocalDateTime.of(2026, 11, 2, 8, 0)) LiveStatus(10) else null
        }

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg1, leg2)),
            mapOf(leg1 to candidates1, leg2 to candidates2),
            now = LocalDateTime.of(2026, 11, 2, 7, 0),
            liveDelayLookup = lookup,
        ) as RouteEstimateResult.Success

        assertEquals(10, result.estimate.legEstimates[0].liveDelayMinutes)
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 30), result.estimate.legEstimates[0].liveArrival)
        // Must have moved to the 08:35 trip, not the 08:22 one it would miss.
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 35), result.estimate.legEstimates[1].scheduledDeparture)
    }

    @Test
    fun `a late-night trip encoded past 24-00-00 is found from an early-morning lower bound`() = runTest {
        val leg = leg("A", "N1", "B")
        // Service day "2026-11-01" with a trip at 25:10 = 2026-11-02 01:10 real time.
        val candidates = listOf(candidate("25:10:00", "25:30:00"))
        val engine = RouteEstimationEngine(alwaysActiveCalendar())

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg)),
            mapOf(leg to candidates),
            now = LocalDateTime.of(2026, 11, 2, 0, 30),
            liveDelayLookup = noLiveData,
        ) as RouteEstimateResult.Success

        assertEquals(LocalDateTime.of(2026, 11, 2, 1, 10), result.estimate.scheduledDeparture)
    }

    @Test
    fun `no feasible candidate yields a Failure naming the right leg`() = runTest {
        val leg1 = leg("A", "U3", "B")
        val leg2 = leg("B", "19", "C")
        val engine = RouteEstimationEngine(alwaysActiveCalendar(), maxDaysAhead = 2)

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg1, leg2)),
            mapOf(leg1 to listOf(candidate("08:00:00", "08:20:00")), leg2 to emptyList()),
            now = LocalDateTime.of(2026, 11, 2, 7, 0),
            liveDelayLookup = noLiveData,
        ) as RouteEstimateResult.Failure

        assertEquals(1, result.failure.legIndex)
        assertEquals(leg2, result.failure.leg)
    }

    @Test
    fun `a service inactive today is skipped in favor of a day it does run`() = runTest {
        val leg = leg("A", "U3", "B")
        val weekdayOnly = ServiceCalendar(
            listOf(CalendarRule("weekday", setOf(DayOfWeek.MONDAY), LocalDate.of(2020, 1, 1), LocalDate.of(2030, 12, 31))),
            emptyList(),
        )
        // 2026-11-02 is a Monday; 2026-11-01 (the day before "now") is a Sunday, service inactive then.
        val candidates = listOf(candidate("08:00:00", "08:10:00", serviceId = "weekday"))
        val engine = RouteEstimationEngine(weekdayOnly)

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg)),
            mapOf(leg to candidates),
            now = LocalDateTime.of(2026, 11, 2, 7, 0),
            liveDelayLookup = noLiveData,
        ) as RouteEstimateResult.Success

        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 0), result.estimate.scheduledDeparture)
        assertTrue(weekdayOnly.isActiveOn("weekday", LocalDate.of(2026, 11, 2)))
    }

    @Test
    fun `previous departure finds the latest one strictly before the given time`() {
        val leg = leg("A", "U3", "B")
        val candidates = listOf(
            candidate("08:10:00", "08:20:00"),
            candidate("08:30:00", "08:40:00"),
            candidate("08:50:00", "09:00:00"),
        )
        val engine = RouteEstimationEngine(alwaysActiveCalendar())
        val route = PreferredRoute(name = "r", legs = listOf(leg))

        val previous = engine.previousFirstDeparture(
            route,
            mapOf(leg to candidates),
            before = LocalDateTime.of(2026, 11, 2, 8, 50),
        )

        // Strictly before: the 08:50 departure itself must not be returned.
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 30), previous)
    }

    @Test
    fun `previous departure reaches back to an earlier service day`() {
        val leg = leg("A", "U3", "B")
        val candidates = listOf(candidate("23:40:00", "23:55:00"))
        val engine = RouteEstimationEngine(alwaysActiveCalendar())
        val route = PreferredRoute(name = "r", legs = listOf(leg))

        val previous = engine.previousFirstDeparture(
            route,
            mapOf(leg to candidates),
            before = LocalDateTime.of(2026, 11, 2, 6, 0),
        )

        assertEquals(LocalDateTime.of(2026, 11, 1, 23, 40), previous)
    }

    @Test
    fun `previous departure is null when nothing runs earlier`() {
        val leg = leg("A", "U3", "B")
        val engine = RouteEstimationEngine(
            ServiceCalendar(
                listOf(CalendarRule("always", ALL_DAYS, LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 2))),
                emptyList(),
            ),
        )
        val route = PreferredRoute(name = "r", legs = listOf(leg))

        val previous = engine.previousFirstDeparture(
            route,
            mapOf(leg to listOf(candidate("08:10:00", "08:20:00"))),
            before = LocalDateTime.of(2026, 11, 2, 8, 0),
        )

        assertEquals(null, previous)
    }

    @Test
    fun `stepping back lands on the previous connection rather than skipping past it`() = runTest {
        // The first leg needs 5 minutes to reach the platform, which estimate() adds to whatever
        // anchor it is given - the anchor has to compensate or the step would return 08:30 again.
        val first = leg("A", "U3", "B", minTransferMinutes = 5)
        val engine = RouteEstimationEngine(alwaysActiveCalendar())
        val route = PreferredRoute(name = "r", legs = listOf(first))
        val candidatesByLeg = mapOf(
            first to listOf(candidate("08:10:00", "08:20:00"), candidate("08:30:00", "08:40:00")),
        )

        val previous = engine.previousFirstDeparture(
            route,
            candidatesByLeg,
            before = LocalDateTime.of(2026, 11, 2, 8, 30),
        )!!
        val result = engine.estimate(
            route,
            candidatesByLeg,
            now = engine.anchorFor(route, previous),
            liveDelayLookup = noLiveData,
        )

        val success = result as RouteEstimateResult.Success
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 10), success.estimate.scheduledDeparture)
    }

    @Test
    fun `stepping forward lands on the next connection`() = runTest {
        val first = leg("A", "U3", "B", minTransferMinutes = 5)
        val engine = RouteEstimationEngine(alwaysActiveCalendar())
        val route = PreferredRoute(name = "r", legs = listOf(first))
        val candidatesByLeg = mapOf(
            first to listOf(candidate("08:10:00", "08:20:00"), candidate("08:30:00", "08:40:00")),
        )

        val result = engine.estimate(
            route,
            candidatesByLeg,
            now = engine.anchorFor(route, LocalDateTime.of(2026, 11, 2, 8, 10).plusMinutes(1)),
            liveDelayLookup = noLiveData,
        )

        val success = result as RouteEstimateResult.Success
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 30), success.estimate.scheduledDeparture)
    }

    @Test
    fun `a cancelled departure is skipped for the next one that runs`() = runTest {
        val leg = leg("A", "U3", "B")
        val candidates = listOf(candidate("08:10:00", "08:20:00"), candidate("08:20:00", "08:30:00"), candidate("08:30:00", "08:40:00"))
        val engine = RouteEstimationEngine(alwaysActiveCalendar())
        val cancelled = LocalDateTime.of(2026, 11, 2, 8, 10)
        val lookup = LiveDelayLookup { _, _, departure ->
            if (departure == cancelled) LiveStatus(null, cancelled = true) else LiveStatus(1)
        }

        val result = engine.estimate(
            PreferredRoute(name = "r", legs = listOf(leg)),
            mapOf(leg to candidates),
            now = LocalDateTime.of(2026, 11, 2, 8, 0),
            liveDelayLookup = lookup,
        ) as RouteEstimateResult.Success

        val legEstimate = result.estimate.legEstimates.single()
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 20), legEstimate.scheduledDeparture)
        assertEquals(listOf(cancelled), legEstimate.cancelledDeparturesSkipped)
        assertEquals(1, legEstimate.liveDelayMinutes)
    }
}
