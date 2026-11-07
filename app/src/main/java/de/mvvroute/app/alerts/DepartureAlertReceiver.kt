package de.mvvroute.app.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.mvvroute.app.MvvRouteApplication
import de.mvvroute.app.R
import de.mvvroute.app.data.repository.MUNICH_ZONE
import de.mvvroute.app.domain.model.DoorToDoor
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.RouteEstimateResult
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fires a departure alert. Before notifying it re-checks the connection with live data:
 * - the train is delayed enough that "leave now" would be early: move the alert later, quietly;
 * - the connection no longer works (a later leg is now a different trip): say so;
 * - otherwise: "Leave now", with the live times.
 * Also re-arms all alerts after a reboot or app update, since alarms don't survive either.
 */
class DepartureAlertReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MvvRouteApplication
        val store = app.container.departureAlertStore
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> store.rescheduleAll()
            ACTION_FIRE -> {
                val routeId = intent.getLongExtra(EXTRA_ROUTE_ID, -1)
                val alert = store.alertFor(routeId) ?: return
                val pending = goAsync()
                scope.launch {
                    try {
                        handle(context, app, alert)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    private suspend fun handle(context: Context, app: MvvRouteApplication, alert: DepartureAlert) {
        val container = app.container
        val store = container.departureAlertStore
        val route = container.routeRepository.getRoute(alert.routeId)
        if (route == null) {
            store.cancel(alert.routeId)
            return
        }

        // A repeating alert that was missed (phone off) only moves on to its next day.
        val firedAt = LocalDateTime.now(MUNICH_ZONE)
        if (alert.isRepeating && Duration.between(alert.departure, firedAt).toMinutes() > MISSED_AFTER_MINUTES) {
            moveOn(store, route, alert)
            return
        }

        // A broadcast gets about 10 seconds; leave room to post the notification.
        val result = withTimeoutOrNull(CHECK_TIMEOUT_MILLIS) {
            container.estimationRepository.estimateFor(route, useLiveData = true, departure = alert.departure)
        } as? RouteEstimateResult.Success

        if (result == null) {
            // No fresh data: still remind, from what was known when the alert was set.
            DepartureNotifications.show(
                context,
                alert.routeId,
                context.getString(R.string.alert_leave_now_title, alert.routeName),
                context.getString(R.string.alert_scheduled_only, alert.departure.format(timeFormat)),
            )
            moveOn(store, route, alert)
            return
        }

        val legs = result.estimate.legEstimates
        val first = legs.first()
        // A repeating alert's occurrence has no trips yet: whatever runs now is its connection.
        val sameFirstTrip = alert.tripIds.isEmpty() || first.tripId == alert.tripIds.firstOrNull()

        // Delayed: if leaving now would mean waiting a while, try again closer to the real time.
        // Timed off when to leave the start address, for a route that has one.
        val idealNotifyAt = DoorToDoor.setOffTime(result.estimate).minusMinutes(alert.leadMinutes.toLong())
        val now = LocalDateTime.now(MUNICH_ZONE)
        if (sameFirstTrip && Duration.between(now, idealNotifyAt).toMinutes() >= RESCHEDULE_THRESHOLD_MINUTES) {
            store.set(
                alert.copy(
                    notifyAtEpochMillis = idealNotifyAt.atZone(MUNICH_ZONE).toInstant().toEpochMilli(),
                    // Pin the connection now, so a later change of trip is noticed.
                    tripIds = alert.tripIds.ifEmpty { legs.map { it.tripId } },
                ),
            )
            return
        }

        val broken = alert.tripIds.isNotEmpty() && legs.map { it.tripId } != alert.tripIds
        val title = context.getString(
            if (broken) R.string.alert_connection_changed_title else R.string.alert_leave_now_title,
            alert.routeName,
        )
        DepartureNotifications.show(context, alert.routeId, title, describe(context, result.estimate, broken))
        moveOn(store, route, alert)
        container.widgetUpdater()
    }

    /**
     * Done with this occurrence: a one-off alert is removed, a repeating one is armed for its
     * next chosen day.
     */
    private fun moveOn(
        store: DepartureAlertStore,
        route: de.mvvroute.app.domain.model.PreferredRoute,
        alert: DepartureAlert,
    ) {
        val next = if (alert.isRepeating) RecurringAlerts.nextOf(alert, route, notBefore = alert.departure.plusMinutes(1)) else null
        if (next != null) store.set(next) else store.cancel(alert.routeId)
    }

    /** "U6 23:09 +2 from Goetheplatz · arrive Laim 23:30 +1", plus a note when the connection changed. */
    private fun describe(context: Context, estimate: RouteEstimate, broken: Boolean): String {
        val legs = estimate.legEstimates
        val first = legs.first()
        val last = legs.last()
        val departs = context.getString(
            R.string.alert_departs,
            first.leg.lineShortName,
            timeWithDelay(first.scheduledDeparture, first.liveDelayMinutes),
            first.leg.boardStopName,
        )
        val arrives = context.getString(
            R.string.alert_arrives,
            last.leg.alightStopName,
            timeWithDelay(last.scheduledArrival, last.liveDelayMinutes),
        )
        val door = DoorToDoor.times(estimate)
        val leave = door.leaveBy?.let { context.getString(R.string.alert_leave_by, it.format(timeFormat)) }
        val atDoor = door.atDoor?.let { at ->
            estimate.route.finish?.let { context.getString(R.string.alert_at_door, it.label, at.format(timeFormat)) }
        }
        val base = listOfNotNull(leave, departs, atDoor ?: arrives).joinToString(" · ")
        return if (broken) context.getString(R.string.alert_connection_changed_text, base) else base
    }

    private fun timeWithDelay(time: LocalDateTime, delay: Int?): String = when {
        delay == null || delay == 0 -> time.format(timeFormat)
        delay > 0 -> "${time.format(timeFormat)} +$delay"
        else -> "${time.format(timeFormat)} −${-delay}"
    }

    companion object {
        const val ACTION_FIRE = "de.mvvroute.app.action.DEPARTURE_ALERT"
        const val EXTRA_ROUTE_ID = "routeId"
        private const val CHECK_TIMEOUT_MILLIS = 8_000L
        private const val RESCHEDULE_THRESHOLD_MINUTES = 2L
        /** A repeating alert this late is skipped, not shown. */
        private const val MISSED_AFTER_MINUTES = 5L
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
