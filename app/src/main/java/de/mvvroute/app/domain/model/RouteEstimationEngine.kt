package de.mvvroute.app.domain.model

import java.time.LocalDate
import java.time.LocalDateTime

/** What live data says about one scheduled departure. */
data class LiveStatus(
    /** Minutes late (negative: early), or null when the source has no live time. */
    val delayMinutes: Int?,
    /** The departure won't run. */
    val cancelled: Boolean = false,
)

/** Looks up live data for a specific scheduled departure, or null if nothing is known. */
fun interface LiveDelayLookup {
    suspend fun delayMinutesFor(leg: Leg, headsign: String, scheduledDeparture: LocalDateTime): LiveStatus?
}

/** How many cancelled departures in a row a leg skips before giving up on live data for it. */
private const val MAX_CANCELLED_SKIPS = 6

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
    val calendar: ServiceCalendar,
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
            var searchFrom = lowerBound.plusMinutes(leg.minTransferMinutes.toLong())
            val skippedCancelled = mutableListOf<LocalDateTime>()
            var resolved: ResolvedDeparture
            var status: LiveStatus?
            // A cancelled departure isn't a connection: move on to the next one that runs.
            while (true) {
                resolved = findNextDeparture(candidates, searchFrom)
                    ?: return RouteEstimateResult.Failure(
                        EstimateFailure(index, leg, EstimateFailureReason.NO_UPCOMING_DEPARTURE_FOUND),
                    )
                status = liveDelayLookup.delayMinutesFor(leg, resolved.candidate.headsign, resolved.departure)
                if (status?.cancelled != true || skippedCancelled.size >= MAX_CANCELLED_SKIPS) break
                skippedCancelled += resolved.departure
                searchFrom = resolved.departure.plusMinutes(1)
            }
            val delayMinutes = status?.takeUnless { it.cancelled }?.delayMinutes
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
                cancelledDeparturesSkipped = skippedCancelled,
                tripLineShortName = resolved.candidate.lineShortName,
            )

            lowerBound = liveArrival ?: resolved.arrival
        }

        return RouteEstimateResult.Success(RouteEstimate(route, legEstimates))
    }

    /**
     * The value to pass as `now` to [estimate] so that the first leg can actually depart at
     * [departure].
     *
     * [estimate] applies the first leg's own boarding buffer to whatever it's given, so handing it
     * a departure time directly would push the lower bound past that departure and silently return
     * the *next* connection instead. Backing the anchor off by the same buffer lands on it.
     */
    fun anchorFor(route: PreferredRoute, departure: LocalDateTime): LocalDateTime {
        val firstLegBuffer = route.legs.firstOrNull()?.minTransferMinutes ?: 0
        return departure.minusMinutes(firstLegBuffer.toLong())
    }

    /**
     * The first leg's latest departure strictly before [before], or null if the timetable has none
     * within the searched window.
     *
     * [estimate]'s scan only ever moves forward ("the next departure at or after X"), so stepping
     * back to the previous connection can't reuse it and needs this backwards lookup instead.
     */
    fun previousFirstDeparture(
        route: PreferredRoute,
        candidatesByLeg: Map<Leg, List<LegTripCandidate>>,
        before: LocalDateTime,
    ): LocalDateTime? {
        val firstLeg = route.legs.firstOrNull() ?: return null
        val candidates = candidatesByLeg[firstLeg].orEmpty()

        var latest: LocalDateTime? = null
        // Every service day in the window is checked rather than stopping at the first one with a
        // match: a late-night trip is encoded on the *previous* service day with an hour >= 24, so
        // an earlier service date can still hold a later clock time than the date before `before`.
        for (offset in 0..maxDaysAhead) {
            val serviceDate = before.toLocalDate().minusDays(offset.toLong())
            for (candidate in candidates) {
                if (!calendar.isActiveOn(candidate.serviceId, serviceDate)) continue
                val departure = candidate.boardDeparture.toLocalDateTime(serviceDate)
                if (departure.isBefore(before) && (latest == null || departure.isAfter(latest))) {
                    latest = departure
                }
            }
        }
        return latest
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
