package de.mvvroute.app.domain.model

/**
 * Turning a saved route into the way back.
 *
 * A commute is almost always travelled in both directions, and the return trip uses the same
 * stops and lines in the opposite order - so it can be derived from the route that already
 * exists rather than built stop by stop a second time.
 */
object RouteReversal {

    /**
     * [route] travelled the other way, as a new unsaved route called [name]: the legs in
     * reverse order, each one boarding where it used to alight, and the start and finish
     * addresses swapped.
     *
     * The legs' lines are kept as they are - a stretch served by bus 50 and 150 one way is
     * served by both the other way too.
     */
    fun reverse(route: PreferredRoute, name: String): PreferredRoute = PreferredRoute(
        name = name,
        legs = reverseLegs(route.legs),
        // The new route starts where the old one finished; the stored walks still fit, because
        // the walk's stop is the old last alight stop, which is the new first board stop.
        start = route.finish,
        finish = route.start,
    )

    /**
     * The legs in reverse riding order, each with its stops swapped and the right boarding
     * buffer.
     *
     * The buffer belongs to the leg being *boarded*: it is the time needed to make the change
     * at that leg's board stop. Reversing moves every change onto the other of its two legs, so
     * the buffers shift by one leg as well - the change between the last two legs of the way
     * out is the change between the first two of the way back. The first leg of the way back
     * has no change before it, so it keeps the original first leg's buffer, which plays the
     * same role there: the time allowed to reach the very first stop.
     */
    private fun reverseLegs(legs: List<Leg>): List<Leg> {
        if (legs.isEmpty()) return emptyList()
        val last = legs.lastIndex
        return legs.indices.map { index ->
            val source = legs[last - index]
            source.copy(
                id = 0,
                boardStopId = source.alightStopId,
                boardStopName = source.alightStopName,
                alightStopId = source.boardStopId,
                alightStopName = source.boardStopName,
                minTransferMinutes = if (index == 0) legs[0].minTransferMinutes else legs[last + 1 - index].minTransferMinutes,
            )
        }
    }
}
