package de.mvvroute.app.domain.model

import java.time.LocalDateTime

/**
 * Decides whether a freshly re-planned estimate is still the connection the rider chose to
 * follow.
 *
 * The live notification re-plans the saved route on every tick, anchored on the departure that
 * was picked when "Follow" was pressed. Re-planning can come back with a *different* first
 * departure - the chosen one was reported cancelled, or the timetable the engine reads changed
 * underneath it - and adopting that silently is how the notification came to describe a later
 * connection than the one being followed, with no sign that it had moved.
 *
 * So the outcome is made explicit: keep it, adopt it because the chosen departure is gone, or
 * throw it away and carry on showing the trip that is actually being followed.
 */
object FollowedTrip {

    sealed interface Outcome {
        /** Same connection as the one being followed: use it. */
        data class Same(val estimate: RouteEstimate) : Outcome

        /**
         * The followed departure will not run, so the next one that does takes its place. The
         * notification says so rather than quietly renumbering itself.
         */
        data class Replaced(val estimate: RouteEstimate) : Outcome

        /**
         * A different connection for no stated reason. Not adopted: the previous estimate stays
         * on screen with its clock still ticking, and the next tick tries again.
         */
        data object Unrelated : Outcome
    }

    /**
     * @param anchor the scheduled departure of the first leg of the connection being followed.
     */
    fun reconcile(anchor: LocalDateTime, estimate: RouteEstimate): Outcome {
        val first = estimate.legEstimates.firstOrNull() ?: return Outcome.Unrelated
        return when {
            first.scheduledDeparture == anchor -> Outcome.Same(estimate)
            // The engine walks past cancelled departures and records each one it skipped; the
            // followed departure among them is proof that it is gone, not that we lost track.
            anchor in first.cancelledDeparturesSkipped -> Outcome.Replaced(estimate)
            else -> Outcome.Unrelated
        }
    }
}
