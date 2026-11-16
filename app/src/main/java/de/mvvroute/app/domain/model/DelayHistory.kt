package de.mvvroute.app.domain.model

import java.time.LocalDateTime

/** How late one departure of a leg actually was, as recorded from live data. */
data class DelayObservation(
    val legId: Long,
    /** The line that actually ran it. */
    val line: String,
    val scheduledDeparture: LocalDateTime,
    /** Minutes late (negative: early). Meaningless when [cancelled]. */
    val delayMinutes: Int,
    val cancelled: Boolean = false,
)

/** Up to this many minutes late still counts as on time - the usual yardstick for city transit. */
const val PUNCTUAL_WITHIN_MINUTES = 2

/** Below this many observations the numbers say more about luck than about the line. */
const val MIN_OBSERVATIONS_FOR_STATS = 3

/**
 * What a set of observations says about one leg (or a whole route).
 *
 * Cancellations are counted but kept out of the delay averages: a train that never ran was not
 * "infinitely late", and folding it in as a number would make the average meaningless.
 */
data class DelayStats(
    val observations: Int,
    val cancelled: Int,
    /** Observations that ran within [PUNCTUAL_WITHIN_MINUTES] of the timetable. */
    val punctual: Int,
    /** Mean minutes late across the departures that ran; 0 when none did. */
    val averageDelayMinutes: Double,
    /** The worst delay seen, in minutes; 0 when nothing ran or nothing was late. */
    val worstDelayMinutes: Int,
    /** The most recent departure observed, for "last seen" - null when there are none. */
    val lastObserved: LocalDateTime? = null,
) {
    /** Departures that actually ran. */
    val ran: Int get() = observations - cancelled

    /** Share of the departures that ran that were on time, 0.0..1.0; 0 when none ran. */
    val punctualShare: Double get() = if (ran <= 0) 0.0 else punctual.toDouble() / ran

    /** Share of departures that were cancelled, 0.0..1.0. */
    val cancelledShare: Double get() = if (observations <= 0) 0.0 else cancelled.toDouble() / observations

    /** False while there is too little recorded to be worth showing a percentage for. */
    val isMeaningful: Boolean get() = observations >= MIN_OBSERVATIONS_FOR_STATS

    companion object {
        val EMPTY = DelayStats(0, 0, 0, 0.0, 0)
    }
}

object DelayHistory {

    fun summarise(observations: List<DelayObservation>): DelayStats {
        if (observations.isEmpty()) return DelayStats.EMPTY
        val ran = observations.filterNot { it.cancelled }
        return DelayStats(
            observations = observations.size,
            cancelled = observations.count { it.cancelled },
            punctual = ran.count { it.delayMinutes <= PUNCTUAL_WITHIN_MINUTES },
            averageDelayMinutes = if (ran.isEmpty()) 0.0 else ran.sumOf { it.delayMinutes }.toDouble() / ran.size,
            worstDelayMinutes = ran.maxOfOrNull { it.delayMinutes }?.coerceAtLeast(0) ?: 0,
            lastObserved = observations.maxOfOrNull { it.scheduledDeparture },
        )
    }

    /** The same summary per leg, keyed by leg id. Legs with nothing recorded are absent. */
    fun byLeg(observations: List<DelayObservation>): Map<Long, DelayStats> =
        observations.groupBy { it.legId }.mapValues { (_, rows) -> summarise(rows) }

    /**
     * The route as a whole. A trip is only as punctual as its worst leg, so the route's figures
     * are taken per departure-day over the legs seen that day rather than by pooling every leg's
     * observations - otherwise a four-leg route would look better than a one-leg route simply
     * because three of its legs were fine.
     */
    fun forRoute(observations: List<DelayObservation>): DelayStats {
        if (observations.isEmpty()) return DelayStats.EMPTY
        val perTrip = observations.groupBy { it.scheduledDeparture.toLocalDate() }.map { (_, rows) ->
            val cancelled = rows.any { it.cancelled }
            DelayObservation(
                legId = 0,
                line = rows.first().line,
                scheduledDeparture = rows.maxOf { it.scheduledDeparture },
                delayMinutes = rows.filterNot { it.cancelled }.maxOfOrNull { it.delayMinutes } ?: 0,
                cancelled = cancelled,
            )
        }
        return summarise(perTrip)
    }
}
