package de.mvvroute.app.domain.model

import java.time.Duration
import java.time.LocalDateTime

data class LegEstimate(
    val leg: Leg,
    /** The specific GTFS trip chosen for this leg at estimate time - which stations it actually stops at can differ by time of day/calendar, so the map needs this, not just the leg's board/alight stops. */
    val tripId: String,
    val headsign: String,
    val scheduledDeparture: LocalDateTime,
    val scheduledArrival: LocalDateTime,
    val liveDelayMinutes: Int?,
    val liveDeparture: LocalDateTime?,
    val liveArrival: LocalDateTime?,
    /** Earlier departures of this leg that live data says are cancelled, so this one was taken instead. */
    val cancelledDeparturesSkipped: List<LocalDateTime> = emptyList(),
) {
    /** The best known arrival: live if we have it, otherwise the scheduled one. */
    val effectiveArrival: LocalDateTime get() = liveArrival ?: scheduledArrival
    val effectiveDeparture: LocalDateTime get() = liveDeparture ?: scheduledDeparture
}

data class RouteEstimate(
    val route: PreferredRoute,
    val legEstimates: List<LegEstimate>,
) {
    val scheduledDeparture: LocalDateTime get() = legEstimates.first().scheduledDeparture
    val scheduledArrival: LocalDateTime get() = legEstimates.last().scheduledArrival
    val effectiveDeparture: LocalDateTime get() = legEstimates.first().effectiveDeparture
    val effectiveArrival: LocalDateTime get() = legEstimates.last().effectiveArrival

    val scheduledTotalDuration: Duration get() = Duration.between(scheduledDeparture, scheduledArrival)
    val effectiveTotalDuration: Duration get() = Duration.between(effectiveDeparture, effectiveArrival)

    val hasLiveData: Boolean get() = legEstimates.any { it.liveDelayMinutes != null }
}

/** Why no estimate could be produced for a leg (and therefore the whole route). */
enum class EstimateFailureReason {
    NO_UPCOMING_DEPARTURE_FOUND,
}

data class EstimateFailure(
    val legIndex: Int,
    val leg: Leg,
    val reason: EstimateFailureReason,
)

sealed interface RouteEstimateResult {
    data class Success(val estimate: RouteEstimate) : RouteEstimateResult
    data class Failure(val failure: EstimateFailure) : RouteEstimateResult
}
