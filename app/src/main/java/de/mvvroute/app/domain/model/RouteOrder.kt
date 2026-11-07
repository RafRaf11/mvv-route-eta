package de.mvvroute.app.domain.model

/**
 * Moving a route within the list by dragging: favourites stay above the other routes, so a
 * route only moves within its own group.
 */
object RouteOrder {
    /** [routes] with the route at [from] moved to [to], or null when that would cross groups. */
    fun move(routes: List<PreferredRoute>, from: Int, to: Int): List<PreferredRoute>? {
        if (from !in routes.indices || to !in routes.indices || from == to) return null
        if (routes[from].pinned != routes[to].pinned) return null
        return routes.toMutableList().apply { add(to, removeAt(from)) }
    }
}
