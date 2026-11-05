package de.mvvroute.app.domain.model

import java.time.LocalDate
import java.time.LocalDateTime

/** Looks up a live delay (in minutes) for a specific scheduled departure, or null if unknown. */
fun interface LiveDelayLookup {
    suspend fun delayMinutesFor(leg: Leg, headsign: String, scheduledDeparture: LocalDateTime): Int?
}

private data class ResolvedDeparture(
    val candidate: LegTripCandidate,
    val serviceDate: LocalDate,
    val departure: LocalDateTime,
    val arrival: LocalDateTime,
)

/**
 * Chains a sequence of fixed legs into a single trip estimate, always picking - per leg - the
 * earliest scheduled trip that is still reachable given the (possibly live-delay-adjusted)
 * arrival of the previous leg. This mirrors how the user actually travels their known route,
 * rather than re-deriving a route the way a general journey planner would.
 */
class RouteEstimationEngine(
    private val calendar: ServiceCalendar,
    private val maxDaysAhead: Int = 15,
) {

    /**
     * @param candidatesByLeg the full set of matched GTFS trips per leg (from the targeted import),
     *   independent of time of day.
     * @param liveDelayLookup optional live-data source; pass a lookup that always returns null to
     *   get a pure schedule-based estimate.
     */
    suspend fun estimate(
        route: PreferredRoute,
        candidatesByLeg: Map<Leg, List<LegTripCandidate>>,
        now: LocalDateTime,
        liveDelayLookup: LiveDelayLookup,
    ): RouteEstimateResult {
        val legEstimates = mutableListOf<LegEstimate>()
        var lowerBound = now

        for ((index, leg) in route.legs.withIndex()) {
            // `minTransferMinutes` belongs to the leg being boarded (time needed to make *this*
            // connection), so it is applied to this leg's own lower bound, not the previous leg's.
            val candidates = candidatesByLeg[leg].orEmpty()
            val resolved = findNextDeparture(candidates, lowerBound.plusMinutes(leg.minTransferMinutes.toLong()))
                ?: return RouteEstimateResult.Failure(
                    EstimateFailure(index, leg, EstimateFailureReason.NO_UPCOMING_DEPARTURE_FOUND),
                )

            val delayMinutes = liveDelayLookup.delayMinutesFor(leg, resolved.candidate.headsign, resolved.departure)
            val liveDeparture = delayMinutes?.let { resolved.departure.plusMinutes(it.toLong()) }
            val liveArrival = delayMinutes?.let { resolved.arrival.plusMinutes(it.toLong()) }

            legEstimates += LegEstimate(
                leg = leg,
                tripId = resolved.candidate.tripId,
                headsign = resolved.candidate.headsign,
                scheduledDeparture = resolved.departure,
                scheduledArrival = resolved.arrival,
                liveDelayMinutes = delayMinutes,
                liveDeparture = liveDeparture,
                liveArrival = liveArrival,
            )

            lowerBound = liveArrival ?: resolved.arrival
        }

        return RouteEstimateResult.Success(RouteEstimate(route, legEstimates))
    }

    private fun findNextDeparture(
        candidates: List<LegTripCandidate>,
        lowerBound: LocalDateTime,
    ): ResolvedDeparture? {
        if (candidates.isEmpty()) return null

        // Small overlapping window first: a late-night trip encoded on "yesterday"'s service day
        // with an hour >= 24 can still land after `lowerBound`, so it must be considered
        // alongside today's and tomorrow's normal-hours trips.
        val initialWindow = (-1..2).mapNotNull { offset ->
            resolveForDay(candidates, lowerBound.toLocalDate().plusDays(offset.toLong()), lowerBound)
        }
        initialWindow.minByOrNull { it.departure }?.let { return it }

        for (offset in 3..maxDaysAhead) {
            val dayMatches = resolveForDay(candidates, lowerBound.toLocalDate().plusDays(offset.toLong()), lowerBound)
            if (dayMatches != null) return dayMatches
        }
        return null
    }

    /** Returns the earliest feasible candidate whose service runs on [serviceDate], if any. */
    private fun resolveForDay(
        candidates: List<LegTripCandidate>,
        serviceDate: LocalDate,
        lowerBound: LocalDateTime,
    ): ResolvedDeparture? {
        var best: ResolvedDeparture? = null
        for (candidate in candidates) {
            if (!calendar.isActiveOn(candidate.serviceId, serviceDate)) continue
            val departure = candidate.boardDeparture.toLocalDateTime(serviceDate)
            if (departure.isBefore(lowerBound)) continue
            val arrival = candidate.alightArrival.toLocalDateTime(serviceDate)
            if (best == null || departure.isBefore(best.departure)) {
                best = ResolvedDeparture(candidate, serviceDate, departure, arrival)
            }
        }
        return best
    }
}
