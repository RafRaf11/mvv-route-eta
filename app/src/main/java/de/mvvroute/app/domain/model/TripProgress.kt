package de.mvvroute.app.domain.model

import java.time.Duration
import java.time.LocalDateTime

/**
 * A trip cut into consecutive stages (walk to the stop, each ride, each wait for a change, walk to
 * the door), for the "trip in progress" Live Update notification. Pure, so it can be unit tested.
 */
data class TripProgress(val stages: List<Stage>) {

    sealed interface Stage {
        val start: LocalDateTime
        val end: LocalDateTime
    }

    /** Walking from the start address to the first stop. */
    data class WalkToStop(override val start: LocalDateTime, override val end: LocalDateTime, val stopName: String) : Stage

    /** On board [line] from its departure to its arrival at [alightStopName]. */
    data class Ride(
        override val start: LocalDateTime,
        override val end: LocalDateTime,
        val line: String,
        val headsign: String,
        val alightStopName: String,
        /** The next leg's line, or null on the last leg. */
        val nextLine: String?,
        /** Index of this leg in the estimate. */
        val legIndex: Int = 0,
    ) : Stage

    /** Waiting at [stopName] for [line] to leave. */
    data class Change(
        override val start: LocalDateTime,
        override val end: LocalDateTime,
        val line: String,
        val stopName: String,
        /** Index of the leg being waited for. */
        val legIndex: Int = 0,
    ) : Stage

    /** Walking from the last stop to the finish address. */
    data class WalkToDoor(override val start: LocalDateTime, override val end: LocalDateTime, val placeName: String) : Stage

    val start: LocalDateTime get() = stages.first().start
    val end: LocalDateTime get() = stages.last().end
    val totalMinutes: Int get() = minutesBetween(start, end).coerceAtLeast(1)

    /** The stage running at [now]; the first one before the trip starts, null once it's over. */
    fun stageAt(now: LocalDateTime): Stage? = when {
        !now.isBefore(end) -> null
        now.isBefore(start) -> stages.first()
        else -> stages.lastOrNull { !now.isBefore(it.start) }
    }

    /** Minutes of the trip gone at [now], clamped to 0..[totalMinutes]. */
    fun elapsedMinutes(now: LocalDateTime): Int = minutesBetween(start, now).coerceIn(0, totalMinutes)

    /** Each stage's length in minutes (at least 1, so every stage stays visible), in order. */
    fun stageMinutes(): List<Int> = stages.map { minutesBetween(it.start, it.end).coerceAtLeast(1) }

    companion object {
        fun of(estimate: RouteEstimate): TripProgress {
            val door = DoorToDoor.times(estimate)
            val legs = estimate.legEstimates
            val stages = mutableListOf<Stage>()
            val first = legs.first()
            door.leaveBy?.let { leave ->
                if (leave.isBefore(first.effectiveDeparture)) {
                    stages += WalkToStop(leave, first.effectiveDeparture, first.leg.boardStopName)
                }
            }
            legs.forEachIndexed { i, leg ->
                val next = legs.getOrNull(i + 1)
                // Keep stages consecutive even when live data makes a leg start before the last ended.
                val rideStart = maxOf(leg.effectiveDeparture, stages.lastOrNull()?.end ?: leg.effectiveDeparture)
                stages += Ride(
                    start = rideStart,
                    end = maxOf(leg.effectiveArrival, rideStart),
                    line = leg.leg.lineShortName,
                    headsign = leg.headsign,
                    alightStopName = leg.leg.alightStopName,
                    nextLine = next?.leg?.lineShortName,
                    legIndex = i,
                )
                if (next != null && next.effectiveDeparture.isAfter(stages.last().end)) {
                    stages += Change(stages.last().end, next.effectiveDeparture, next.leg.lineShortName, next.leg.boardStopName, i + 1)
                }
            }
            val finish = estimate.route.finish
            if (door.atDoor != null && finish != null && door.atDoor.isAfter(stages.last().end)) {
                stages += WalkToDoor(stages.last().end, door.atDoor, finish.label)
            }
            return TripProgress(stages)
        }

        /** Whole minutes from [a] to [b], rounded up, so "in 0 min" only shows once it's due. */
        fun minutesBetween(a: LocalDateTime, b: LocalDateTime): Int {
            val seconds = Duration.between(a, b).seconds
            return if (seconds >= 0) ((seconds + 59) / 60).toInt() else -((-seconds) / 60).toInt()
        }
    }
}
