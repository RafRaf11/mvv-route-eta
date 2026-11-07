package de.mvvroute.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.mvvroute.app.MainActivity
import de.mvvroute.app.MvvRouteApplication
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.DoorToDoor
import de.mvvroute.app.data.gtfs.isAnySBahn
import de.mvvroute.app.data.repository.MUNICH_ZONE
import de.mvvroute.app.domain.model.RouteEstimateResult
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Home-screen widget for the pinned favourite: its next connection with live delays.
 *
 * Android only lets widgets refresh themselves every 30 minutes, so the actual work runs in
 * [RouteWidgetWorker]: every 15 minutes (WorkManager's minimum), right after the shown train
 * leaves, when the favourite changes, and when the refresh button is tapped.
 */
class RouteWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        RouteWidgetUpdater.requestUpdate(context)
    }

    override fun onEnabled(context: Context) {
        RouteWidgetUpdater.schedulePeriodic(context)
    }

    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(RouteWidgetUpdater.PERIODIC_WORK)
        WorkManager.getInstance(context).cancelUniqueWork(RouteWidgetUpdater.NEXT_DEPARTURE_WORK)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == RouteWidgetUpdater.ACTION_REFRESH) RouteWidgetUpdater.requestUpdate(context)
    }
}

object RouteWidgetUpdater {
    const val ACTION_REFRESH = "de.mvvroute.app.action.WIDGET_REFRESH"
    const val PERIODIC_WORK = "route_widget_periodic"
    const val NEXT_DEPARTURE_WORK = "route_widget_next_departure"
    private const val NOW_WORK = "route_widget_now"

    fun hasWidgets(context: Context): Boolean =
        AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, RouteWidgetProvider::class.java))
            .isNotEmpty()

    /** Refresh now - a no-op when no widget is on the home screen. */
    fun requestUpdate(context: Context) {
        if (!hasWidgets(context)) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            NOW_WORK,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<RouteWidgetWorker>().build(),
        )
    }

    fun schedulePeriodic(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RouteWidgetWorker>(15, TimeUnit.MINUTES).build(),
        )
    }

    /** Roll the widget on to the next connection once the shown one has left. */
    fun scheduleAfter(context: Context, departure: LocalDateTime) {
        val delayMillis = Duration.between(LocalDateTime.now(MUNICH_ZONE), departure).toMillis() + 60_000
        if (delayMillis <= 0) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            NEXT_DEPARTURE_WORK,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<RouteWidgetWorker>().setInitialDelay(delayMillis, TimeUnit.MILLISECONDS).build(),
        )
    }
}

class RouteWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, RouteWidgetProvider::class.java))
        if (ids.isEmpty()) return Result.success()

        val container = (context as MvvRouteApplication).container
        val route = container.routeRepository.firstPinnedRoute()
        val views = RemoteViews(context.packageName, R.layout.widget_route)
        views.setOnClickPendingIntent(R.id.widget_refresh, refreshIntent(context))

        if (route == null) {
            views.setTextViewText(R.id.widget_title, context.getString(R.string.app_name))
            views.setTextViewText(R.id.widget_departure, context.getString(R.string.widget_no_favourite))
            views.setViewVisibility(R.id.widget_lines, View.GONE)
            views.setViewVisibility(R.id.widget_arrival, View.GONE)
            views.setViewVisibility(R.id.widget_updated, View.GONE)
            views.setOnClickPendingIntent(R.id.widget_root, openIntent(context, null))
            manager.updateAppWidget(ids, views)
            return Result.success()
        }

        views.setTextViewText(R.id.widget_title, route.name)
        views.setOnClickPendingIntent(R.id.widget_root, openIntent(context, route.id))

        val result = withTimeoutOrNull(25_000) {
            container.estimationRepository.estimateNow(route, useLiveData = true)
        } as? RouteEstimateResult.Success

        if (result == null) {
            views.setTextViewText(R.id.widget_departure, context.getString(R.string.widget_no_connection))
            views.setViewVisibility(R.id.widget_lines, View.GONE)
            views.setViewVisibility(R.id.widget_arrival, View.GONE)
        } else {
            val legs = result.estimate.legEstimates
            val first = legs.first()
            val last = legs.last()
            views.setViewVisibility(R.id.widget_lines, View.VISIBLE)
            views.setViewVisibility(R.id.widget_arrival, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_lines,
                legs.joinToString("  ›  ") { if (isAnySBahn(it.leg.lineShortName)) "S" else it.leg.lineShortName },
            )
            val door = DoorToDoor.times(result.estimate)
            views.setTextViewText(
                R.id.widget_departure,
                SpannableStringBuilder().apply {
                    // With a start address, when to leave home matters more than the train itself.
                    door.leaveBy?.let { append(context.getString(R.string.widget_leave_by, it.format(timeFormat))).append(" · ") }
                    append(timeWithDelay(first.scheduledDeparture, first.liveDelayMinutes))
                    append("  ")
                    append(first.leg.boardStopName)
                },
            )
            val finish = result.estimate.route.finish
            views.setTextViewText(
                R.id.widget_arrival,
                SpannableStringBuilder().apply {
                    append("→ ")
                    if (door.atDoor != null && finish != null) {
                        append(door.atDoor.format(timeFormat))
                        append("  ")
                        append(finish.label)
                    } else {
                        append(timeWithDelay(last.scheduledArrival, last.liveDelayMinutes))
                        append("  ")
                        append(last.leg.alightStopName)
                    }
                },
            )
            // Once it's too late to leave for this train, move on to the next one.
            RouteWidgetUpdater.scheduleAfter(context, DoorToDoor.setOffTime(result.estimate))
        }
        views.setViewVisibility(R.id.widget_updated, View.VISIBLE)
        views.setTextViewText(
            R.id.widget_updated,
            context.getString(R.string.widget_updated, LocalDateTime.now(MUNICH_ZONE).format(timeFormat)),
        )
        manager.updateAppWidget(ids, views)
        return Result.success()
    }

    /** "23:09" in bold, then a red "+2" or green "−1" like the app. */
    private fun timeWithDelay(time: LocalDateTime, delay: Int?): CharSequence {
        val text = SpannableStringBuilder(time.format(timeFormat))
        text.setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (delay != null && delay != 0) {
            val start = text.length + 1
            text.append(if (delay > 0) " +$delay" else " −${-delay}")
            val color = if (delay > 0) 0xFFFF897D.toInt() else 0xFF2FD6A0.toInt()
            text.setSpan(ForegroundColorSpan(color), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(StyleSpan(android.graphics.Typeface.BOLD), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return text
    }

    private fun refreshIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, RouteWidgetProvider::class.java).setAction(RouteWidgetUpdater.ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun openIntent(context: Context, routeId: Long?): PendingIntent =
        PendingIntent.getActivity(
            context,
            1,
            if (routeId != null) MainActivity.openRouteIntent(context, routeId) else Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    }
}
