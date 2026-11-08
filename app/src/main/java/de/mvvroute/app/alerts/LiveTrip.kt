package de.mvvroute.app.alerts

import android.app.AlarmManager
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
 * with live data once a minute until the trip is over. Older Android versions get the same text
 * with a plain progress bar.
 */
class LiveTripTracker(private val context: Context) {
    private val prefs = context.getSharedPreferences("live_trip", Context.MODE_PRIVATE)

    private val _followedRouteId = MutableStateFlow(prefs.getLong(KEY_ROUTE, NONE).takeIf { it != NONE })
    /** The route being followed, or null. Only one trip at a time. */
    val followedRouteId: StateFlow<Long?> = _followedRouteId

    private val departureEpochMillis: Long get() = prefs.getLong(KEY_DEPARTURE, 0)

    /** Starts following [estimate]'s connection and shows it at once. */
    fun start(estimate: RouteEstimate) {
        val departure = estimate.scheduledDeparture.atZone(MUNICH_ZONE).toInstant().toEpochMilli()
        prefs.edit {
            putLong(KEY_ROUTE, estimate.route.id)
            putLong(KEY_DEPARTURE, departure)
        }
        _followedRouteId.value = estimate.route.id
        show(estimate)
        // Fetch platforms (and fresh delays) straight away rather than in a minute.
        context.sendBroadcast(Intent(context, LiveTripReceiver::class.java).setAction(ACTION_TICK))
    }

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
        prefs.edit { clear() }
        _followedRouteId.value = null
        alarmManager().cancel(tickIntent())
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    /** Re-checks the followed trip with live data and redraws it; stops once it's over. */
    internal suspend fun refresh() {
        val routeId = _followedRouteId.value ?: return
        val container = (context.applicationContext as MvvRouteApplication).container
        val route = container.routeRepository.getRoute(routeId) ?: return stop()
        val departure = LocalDateTime.ofInstant(Instant.ofEpochMilli(departureEpochMillis), MUNICH_ZONE)
        val result = withTimeoutOrNull(CHECK_TIMEOUT_MILLIS) {
            container.estimationRepository.estimateFor(route, useLiveData = true, departure = departure)
        } as? RouteEstimateResult.Success
        if (result == null) return scheduleTick()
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
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, build(estimate, progress, now, details))
        } catch (e: SecurityException) {
            return stop()
        }
        scheduleTick()
    }

    private fun build(
        estimate: RouteEstimate,
        progress: TripProgress,
        now: LocalDateTime,
        details: List<de.mvvroute.app.data.repository.LegLiveDetail?>,
    ): android.app.Notification {
        val stage = progress.stageAt(now)
        val minutesLeft = stage?.let { TripProgress.minutesBetween(now, it.end).coerceAtLeast(0) } ?: 0
        val text = stage?.let { withPlatform(describe(it, now, estimate), it, now, details) } ?: context.getString(R.string.live_arrives, progress.end.format(timeFormat))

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
            .setSubText(context.getString(R.string.live_arrives, progress.end.format(timeFormat)))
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

    private fun describe(stage: TripProgress.Stage, now: LocalDateTime, estimate: RouteEstimate): String {
        val minutes = TripProgress.minutesBetween(now, stage.end).coerceAtLeast(0)
        val first = estimate.legEstimates.first()
        return when {
            now.isBefore(stage.start) && stage is TripProgress.Ride -> context.getString(
                R.string.live_before_start, stage.line, stage.headsign,
                TripProgress.minutesBetween(now, stage.start).coerceAtLeast(0),
            )
            stage is TripProgress.WalkToStop -> context.getString(
                R.string.live_walk_to_stop, stage.stopName, first.leg.lineShortName, minutes,
            )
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

    private fun scheduleTick() {
        val at = System.currentTimeMillis() + TICK_MILLIS
        val alarmManager = alarmManager()
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (canExact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tickIntent())
        } else {
            alarmManager.setWindow(AlarmManager.RTC_WAKEUP, at, 30_000, tickIntent())
        }
    }

    private fun tickIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        NOTIFICATION_ID + 1,
        Intent(context, LiveTripReceiver::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun alarmManager() = context.getSystemService(AlarmManager::class.java)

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
        const val ACTION_TICK = "de.mvvroute.app.action.LIVE_TRIP_TICK"
        const val ACTION_STOP = "de.mvvroute.app.action.LIVE_TRIP_STOP"
        private const val NOTIFICATION_ID = 0x4C49_5645 // "LIVE"
        private const val KEY_ROUTE = "route_id"
        private const val KEY_DEPARTURE = "departure"
        private const val NONE = -1L
        private const val TICK_MILLIS = 60_000L
        private const val CHECK_TIMEOUT_MILLIS = 6_000L
        private const val DETAILS_TIMEOUT_MILLIS = 3_000L
        private const val KEEP_AFTER_ARRIVAL_MINUTES = 2L
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    }
}

/** Minute ticks and the notification's Stop button; re-arms after a reboot or app update. */
class LiveTripReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val tracker = (context.applicationContext as MvvRouteApplication).container.liveTripTracker
        when (intent.action) {
            LiveTripTracker.ACTION_STOP -> tracker.stop()
            LiveTripTracker.ACTION_TICK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pending = goAsync()
                scope.launch {
                    try {
                        tracker.refresh()
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
