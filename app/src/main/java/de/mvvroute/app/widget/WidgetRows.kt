package de.mvvroute.app.widget

import de.mvvroute.app.data.gtfs.isAnySBahn
import de.mvvroute.app.domain.model.DoorToDoor
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimate
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

/**
 * One route's next connection, ready to show in a widget - the single-route widget and each row
 * of the favourites list. Plain values, so the formatting rules can be tested without Android.
 */
data class WidgetRouteRow(
    val routeId: Long,
    val name: String,
    /** Null when no connection was found; the times below are then null too. */
    val lines: String? = null,
    /** "08:03" - when to leave the start address; null without one. */
    val leaveBy: String? = null,
    val departureTime: String? = null,
    val departureDelay: Int? = null,
    val departureStop: String? = null,
    val arrivalTime: String? = null,
    /** Live delay for the arrival; null when [arrivalTime] is already door-to-door. */
    val arrivalDelay: Int? = null,
    /** The last stop, or the finish address when the route has one. */
    val arrivalPlace: String? = null,
    /** Minutes from boarding at the first stop to getting off at the last, live where known. */
    val travelMinutes: Long? = null,
    /** Epoch millis of when the rider sets off, to roll the widget on afterwards. */
    val setOffEpochMillis: Long? = null,
) {
    val hasConnection: Boolean get() = departureTime != null
}

object WidgetRows {
    /**
     * The row for [route]: with a start address, "leave by" comes first and the arrival is at
     * the finish address; otherwise the train's own times. Without [estimate], just the name.
     */
    fun rowFor(route: PreferredRoute, estimate: RouteEstimate?, toEpochMillis: (LocalDateTime) -> Long): WidgetRouteRow {
        if (estimate == null) return WidgetRouteRow(routeId = route.id, name = route.name)
        val legs = estimate.legEstimates
        val first = legs.first()
        val last = legs.last()
        val door = DoorToDoor.times(estimate)
        val finish = route.finish
        val atDoor = door.atDoor?.takeIf { finish != null }
        return WidgetRouteRow(
            routeId = route.id,
            name = route.name,
            lines = legs.joinToString("  ›  ") { if (isAnySBahn(it.line)) "S" else it.line },
            leaveBy = door.leaveBy?.format(timeFormat),
            departureTime = first.scheduledDeparture.format(timeFormat),
            departureDelay = first.liveDelayMinutes,
            departureStop = first.leg.boardStopName,
            arrivalTime = (atDoor ?: last.scheduledArrival).format(timeFormat),
            arrivalDelay = if (atDoor != null) null else last.liveDelayMinutes,
            arrivalPlace = if (atDoor != null) finish?.label else last.leg.alightStopName,
            travelMinutes = Duration.between(first.effectiveDeparture, last.effectiveArrival).toMinutes(),
            setOffEpochMillis = toEpochMillis(DoorToDoor.setOffTime(estimate)),
        )
    }
}
