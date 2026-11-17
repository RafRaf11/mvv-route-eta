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
    /**
     * The line the chosen trip actually runs, when the timetable knows it. It only differs from
     * the leg's own line on a leg that accepts several - "whichever S-Bahn comes first", or bus
     * 50 and 150 over a shared stretch - and then this is the one to show and to announce.
     * Blank means "nothing more specific than the leg"; read it through [line].
     */
    val tripLineShortName: String = "",
) {
    /** The line to show for this leg: the chosen trip's, falling back to the leg's own. */
    val line: String get() = tripLineShortName.ifBlank { leg.lineShortName }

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

    /** The trip chosen for each leg, in order - what identifies this connection from any other. */
    val tripIds: List<String> get() = legEstimates.map { it.tripId }

    /** True when [other] is the same connection: the same trips, in the same order. */
    fun sameTripAs(other: RouteEstimate): Boolean = tripIds == other.tripIds

    /**
     * True when every leg is one of the saved route's own, so this connection can be re-planned
     * from the stored timetable. False for a trip taken from the alternatives sheet, whose legs
     * are MVG's rides and carry negative ids on purpose.
     */
    val followsSavedRoute: Boolean get() = legEstimates.all { it.leg.id > 0 }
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
