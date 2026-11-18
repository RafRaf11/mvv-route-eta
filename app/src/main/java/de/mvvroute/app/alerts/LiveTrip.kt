package de.mvvroute.app.alerts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import de.mvvroute.app.MainActivity
import de.mvvroute.app.MvvRouteApplication
import de.mvvroute.app.R
import de.mvvroute.app.data.repository.MUNICH_ZONE
import de.mvvroute.app.domain.model.FollowedTrip
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.TripProgress
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Follow this trip": an ongoing notification with a segmented progress bar (Android 16+ Live
 * Update, promoted to the status bar chip and lock screen where the system allows it), refreshed
 * with live data until the trip is over. Older Android versions get the same text with a plain
 * progress bar.
 *
 * The ticking itself lives in [LiveTripService]: a foreground service, because alarms could not
 * keep this up to date (see that class). This type owns what is followed and how it is drawn.
 */
class LiveTripTracker(private val context: Context) {
    private val prefs = context.getSharedPreferences("live_trip", Context.MODE_PRIVATE)

    private val _followedRouteId = MutableStateFlow(prefs.getLong(KEY_ROUTE, NONE).takeIf { it != NONE })
    /** The route being followed, or null. Only one trip at a time. */
    val followedRouteId: StateFlow<Long?> = _followedRouteId

    private val departureEpochMillis: Long get() = prefs.getLong(KEY_DEPARTURE, 0)

    /**
     * The exact trip being followed, kept in memory so a connection that isn't the saved route
     * - one picked from the alternatives sheet - can be followed at all. The route id and
     * departure in [prefs] are the fallback after the process has been killed, which can only
     * describe the saved route.
     */
    private var followedTrip: RouteEstimate? = null

    /**
     * Re-points the notification at [estimate] when it is the route already being followed.
     *
     * Changing the connection on screen - Later, Earlier, a refresh, or taking an alternative -
     * used to leave the notification describing the trip that was being followed when the button
     * was first pressed, which is how it came to name a change the screen no longer showed.
     */
    fun retargetIfFollowing(estimate: RouteEstimate) {
        if (_followedRouteId.value != estimate.route.id) return
        if (followedTrip?.sameTripAs(estimate) == true) return
        prefs.edit { putLong(KEY_DEPARTURE, estimate.scheduledDeparture.atZone(MUNICH_ZONE).toInstant().toEpochMilli()) }
        followedTrip = estimate
        replacedChosenDeparture = null
        show(estimate)
    }

    /** Starts following [estimate]'s connection and shows it at once. */
    fun start(estimate: RouteEstimate) {
        val departure = estimate.scheduledDeparture.atZone(MUNICH_ZONE).toInstant().toEpochMilli()
        prefs.edit {
            putLong(KEY_ROUTE, estimate.route.id)
            putLong(KEY_DEPARTURE, departure)
        }
        _followedRouteId.value = estimate.route.id
        followedTrip = estimate
        replacedChosenDeparture = null
        // Drawn before the service starts: a foreground service has to hand the system a
        // notification within a few seconds, and this is the one it uses.
        show(estimate)
        LiveTripService.start(context)
    }

    /** True while a trip is being followed; the service's loop ends when this goes false. */
    val isFollowing: Boolean get() = _followedRouteId.value != null

    /**
     * The most recently built notification, for the service to start itself in the foreground
     * with. Null when nothing is being followed.
     */
    fun currentNotification(): android.app.Notification? = lastNotification.takeIf { isFollowing }

    private var lastNotification: android.app.Notification? = null

    /**
     * Set when the chosen departure was cancelled and the next one took its place, so the
     * notification can say that rather than appearing to have changed its mind.
     */
    private var replacedChosenDeparture: LocalDateTime? = null

    /**
     * Why the system won't show the trip as a Live Update, or null when it can (or the phone is
     * older than Android 16, where there are no Live Updates).
     */
    fun promotionBlocker(): PromotionBlocker? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return null
        val manager = context.getSystemService(NotificationManager::class.java)
        val posted = manager.activeNotifications.firstOrNull { it.id == NOTIFICATION_ID }?.notification
        return when {
            !manager.canPostPromotedNotifications() -> PromotionBlocker.SWITCHED_OFF
            posted != null && !posted.hasPromotableCharacteristics() -> PromotionBlocker.NOT_PROMOTABLE
            else -> null
        }
    }

    enum class PromotionBlocker { SWITCHED_OFF, NOT_PROMOTABLE }

    fun stop() {
        prefs.edit {
            remove(KEY_ROUTE)
            remove(KEY_DEPARTURE)
        }
        _followedRouteId.value = null
        followedTrip = null
        lastNotification = null
        replacedChosenDeparture = null
        LiveTripService.stop(context)
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    /** Re-checks the followed trip with live data and redraws it; stops once it's over. */
    internal suspend fun refresh() {
        val routeId = _followedRouteId.value ?: return
        val container = (context.applicationContext as MvvRouteApplication).container
        val followed = followedTrip
        val estimate = if (followed != null && !followed.followsSavedRoute) {
            // Not the saved route, so there are no stored timetable rows to re-plan from: MVG
            // is asked about these exact rides instead. That path keeps the same trips by
            // construction, so there is nothing to reconcile afterwards.
            withTimeoutOrNull(CHECK_TIMEOUT_MILLIS) {
                container.estimationRepository.refreshLiveTimes(followed)
            }
        } else {
            val route = container.routeRepository.getRoute(routeId) ?: return stop()
            // The anchor is the departure chosen when Follow was pressed, read back from
            // storage every time. It used to be taken from the last estimate instead, which
            // meant one tick that came back with a later connection moved the anchor with it -
            // and from then on the notification followed that one, for good.
            val anchor = LocalDateTime.ofInstant(Instant.ofEpochMilli(departureEpochMillis), MUNICH_ZONE)
            val replanned = (
                withTimeoutOrNull(CHECK_TIMEOUT_MILLIS) {
                    container.estimationRepository.estimateFor(route, useLiveData = true, departure = anchor)
                } as? RouteEstimateResult.Success
                )?.estimate
            when (val outcome = replanned?.let { FollowedTrip.reconcile(anchor, it) }) {
                is FollowedTrip.Outcome.Same -> outcome.estimate
                is FollowedTrip.Outcome.Replaced -> {
                    prefs.edit {
                        putLong(
                            KEY_DEPARTURE,
                            outcome.estimate.scheduledDeparture.atZone(MUNICH_ZONE).toInstant().toEpochMilli(),
                        )
                    }
                    replacedChosenDeparture = anchor
                    outcome.estimate
                }
                // Keep showing the trip being followed; its countdown still runs, and the next
                // tick asks again.
                FollowedTrip.Outcome.Unrelated -> {
                    followed?.let { show(it) }
                    return
                }
                null -> null
            }
        }
        if (estimate == null) return
        followedTrip = estimate
        val result = RouteEstimateResult.Success(estimate)
        // Platforms come from a second MVG lookup; the trip still shows without them.
        val details = withTimeoutOrNull(DETAILS_TIMEOUT_MILLIS) {
            runCatching { container.estimationRepository.liveLegDetails(result.estimate) }.getOrNull()
        }.orEmpty()
        show(result.estimate, details)
    }

    private fun show(estimate: RouteEstimate, details: List<de.mvvroute.app.data.repository.LegLiveDetail?> = emptyList()) {
        val progress = TripProgress.of(estimate)
        val now = LocalDateTime.now(MUNICH_ZONE)
        if (!now.isBefore(progress.end.plusMinutes(KEEP_AFTER_ARRIVAL_MINUTES))) return stop()
        if (!DepartureNotifications.canPost(context)) return stop()
        ensureChannel()
        val notification = build(estimate, progress, now, details)
        lastNotification = notification
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            return stop()
        }
    }

    private fun build(
        estimate: RouteEstimate,
        progress: TripProgress,
        now: LocalDateTime,
        details: List<de.mvvroute.app.data.repository.LegLiveDetail?>,
    ): android.app.Notification {
        val stage = progress.stageAt(now)
        val minutesLeft = stage?.let { TripProgress.minutesBetween(now, it.end).coerceAtLeast(0) } ?: 0
        val described = stage?.let { withPlatform(describe(it, now, estimate), it, now, details) }
            ?: context.getString(R.string.live_arrives, progress.end.format(timeFormat))
        val text = replacedChosenDeparture?.let {
            context.getString(R.string.live_replaced, it.format(timeFormat), described)
        } ?: described

        val ride = context.getColor(R.color.live_ride)
        val idle = context.getColor(R.color.live_idle)
        val style = NotificationCompat.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressSegments(
                progress.stages.zip(progress.stageMinutes()).map { (s, minutes) ->
                    NotificationCompat.ProgressStyle.Segment(minutes)
                        .setColor(if (s is TripProgress.Ride) ride else idle)
                },
            )
            .setProgress(progress.elapsedMinutes(now))

        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            MainActivity.openRouteIntent(context, estimate.route.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopAction = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            Intent(context, LiveTripReceiver::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_live_trip)
            .setContentTitle(estimate.route.name)
            .setContentText(text)
            // When this was last refreshed: with the countdown alone there is no way to tell a
            // live notification from one that stopped updating, which is exactly the doubt that
            // sent the rider to the app to check.
            .setSubText(context.getString(R.string.live_arrives_updated, progress.end.format(timeFormat), now.format(timeFormat)))
            .setStyle(style)
            // Android 16+: lifts the notification into the status bar chip and lock screen.
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(context.getString(R.string.live_minutes_chip, minutesLeft))
            .setOngoing(true)
            // Live Updates show on the lock screen; nothing here is private.
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.live_stop), stopAction)
            .build()
    }

    /** Adds "· Platform 2" for the platform the rider heads for next, where MVG knows it. */
    private fun withPlatform(
        text: String,
        stage: TripProgress.Stage,
        now: LocalDateTime,
        details: List<de.mvvroute.app.data.repository.LegLiveDetail?>,
    ): String {
        val legIndex = when {
            stage is TripProgress.WalkToStop -> 0
            stage is TripProgress.Ride && now.isBefore(stage.start) -> stage.legIndex
            stage is TripProgress.Ride && stage.nextLine != null -> stage.legIndex + 1
            stage is TripProgress.Change -> stage.legIndex
            else -> return text
        }
        val platform = details.getOrNull(legIndex)?.boardPlatform ?: return text
        return context.getString(R.string.live_with_platform, text, platform)
    }

    /** The leg's live delay in minutes, or null when it is on time or nothing is known. */
    private fun delayOf(estimate: RouteEstimate, legIndex: Int): Int? =
        estimate.legEstimates.getOrNull(legIndex)?.liveDelayMinutes?.takeIf { it > 0 }

    private fun describe(stage: TripProgress.Stage, now: LocalDateTime, estimate: RouteEstimate): String {
        val minutes = TripProgress.minutesBetween(now, stage.end).coerceAtLeast(0)
        val first = estimate.legEstimates.first()
        return when {
            now.isBefore(stage.start) && stage is TripProgress.Ride -> {
                val until = TripProgress.minutesBetween(now, stage.start).coerceAtLeast(0)
                val late = delayOf(estimate, stage.legIndex)
                if (late == null) {
                    context.getString(R.string.live_before_start, stage.line, stage.headsign, until)
                } else {
                    context.getString(R.string.live_before_start_late, stage.line, stage.headsign, until, late)
                }
            }
            // The delay is spelled out, because the countdown on its own is ambiguous: a
            // departure that keeps slipping holds "in 1 min" for minutes on end, and from the
            // outside that is indistinguishable from a notification that has frozen.
            stage is TripProgress.WalkToStop -> delayOf(estimate, 0).let { late ->
                if (late == null) {
                    context.getString(R.string.live_walk_to_stop, stage.stopName, first.line, minutes)
                } else {
                    context.getString(R.string.live_walk_to_stop_late, stage.stopName, first.line, minutes, late)
                }
            }
            stage is TripProgress.Ride && stage.nextLine != null -> context.getString(
                R.string.live_ride_change, stage.line, stage.headsign, stage.nextLine, stage.alightStopName, minutes,
            )
            stage is TripProgress.Ride -> context.getString(
                R.string.live_ride_last, stage.line, stage.headsign, stage.alightStopName, minutes,
            )
            stage is TripProgress.Change -> context.getString(R.string.live_change, stage.stopName, stage.line, minutes)
            stage is TripProgress.WalkToDoor -> context.getString(R.string.live_walk_to_door, stage.placeName, minutes)
            else -> ""
        }
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            // Default importance: Live Updates must not be low-importance, but they shouldn't ring.
            NotificationChannel(CHANNEL_ID, context.getString(R.string.live_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
                .apply {
                    description = context.getString(R.string.live_channel_description)
                    setSound(null, null)
                    enableVibration(false)
                },
        )
    }

    companion object {
        const val CHANNEL_ID = "live_trip"
        const val ACTION_STOP = "de.mvvroute.app.action.LIVE_TRIP_STOP"
        const val NOTIFICATION_ID = 0x4C49_5645 // "LIVE"
        private const val KEY_ROUTE = "route_id"
        private const val KEY_DEPARTURE = "departure"
        private const val NONE = -1L
        private const val CHECK_TIMEOUT_MILLIS = 6_000L
        private const val DETAILS_TIMEOUT_MILLIS = 3_000L
        private const val KEEP_AFTER_ARRIVAL_MINUTES = 2L
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    }
}

/**
 * The notification's Stop button, and tidying up after a reboot or an app update.
 *
 * There is no tick action any more - [LiveTripService] does the ticking. A reboot or an update
 * kills the service, and a foreground service may not be started from either of those
 * broadcasts, so a trip that was being followed is simply dropped. In practice the trip is long
 * over by the time the phone has restarted, and a notification that can no longer update itself
 * is worse than none.
 */
class LiveTripReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val tracker = (context.applicationContext as MvvRouteApplication).container.liveTripTracker
        when (intent.action) {
            LiveTripTracker.ACTION_STOP, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                tracker.stop()
        }
    }
}
