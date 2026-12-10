package de.mvvroute.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
import de.mvvroute.app.data.repository.MUNICH_ZONE
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimateResult
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Home-screen widget for one route: its next connection with live delays. Which route is chosen
 * when the widget is placed ([RouteWidgetConfigureActivity]) and can be changed from the
 * launcher's widget settings; "first favourite" follows whichever route is pinned first.
 *
 * Android only lets widgets refresh themselves every 30 minutes, so the actual work runs in
 * [RouteWidgetWorker] - for this widget and [FavouritesWidgetProvider] alike: every 15 minutes
 * (WorkManager's minimum), right after a shown connection can no longer be caught, when the
 * favourites change, and when a refresh button is tapped.
 */
class RouteWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        RouteWidgetUpdater.requestUpdate(context)
    }

    override fun onEnabled(context: Context) {
        RouteWidgetUpdater.schedulePeriodic(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        WidgetRouteStore(context).remove(appWidgetIds)
    }

    override fun onDisabled(context: Context) {
        RouteWidgetUpdater.cancelIfNoWidgets(context)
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

    private val providers = listOf(RouteWidgetProvider::class.java, FavouritesWidgetProvider::class.java)

    fun hasWidgets(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        return providers.any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
    }

    /** Refresh every widget now - a no-op when none is on the home screen. */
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

    /** Stops the background refresh once the last widget of either kind is removed. */
    fun cancelIfNoWidgets(context: Context) {
        if (hasWidgets(context)) return
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK)
        WorkManager.getInstance(context).cancelUniqueWork(NEXT_DEPARTURE_WORK)
    }

    /** Roll the widgets on a minute after [setOffEpochMillis], when that connection is gone. */
    fun scheduleAfter(context: Context, setOffEpochMillis: Long) {
        val delayMillis = setOffEpochMillis - System.currentTimeMillis() + 60_000
        if (delayMillis <= 0) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            NEXT_DEPARTURE_WORK,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<RouteWidgetWorker>().setInitialDelay(delayMillis, TimeUnit.MILLISECONDS).build(),
        )
    }

    fun refreshIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, RouteWidgetProvider::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}

class RouteWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val manager = AppWidgetManager.getInstance(context)
        val routeWidgetIds = manager.getAppWidgetIds(ComponentName(context, RouteWidgetProvider::class.java))
        val favouritesWidgetIds = manager.getAppWidgetIds(ComponentName(context, FavouritesWidgetProvider::class.java))
        if (routeWidgetIds.isEmpty() && favouritesWidgetIds.isEmpty()) return Result.success()

        val repository = (context as MvvRouteApplication).container.routeRepository
        val store = WidgetRouteStore(context)
        val firstPinned = if (routeWidgetIds.any { store.routeFor(it) == null }) repository.firstPinnedRoute() else null

        // What each single-route widget shows; a chosen route that has since been deleted is
        // shown as such rather than silently swapped for another.
        val shownByWidget = routeWidgetIds.associateWith { id ->
            val chosen = store.routeFor(id)
            if (chosen == null) WidgetChoice(firstPinned, followsFirstPinned = true) else WidgetChoice(repository.getRoute(chosen))
        }
        val favourites = if (favouritesWidgetIds.isNotEmpty()) repository.pinnedRoutes() else emptyList()

        // Each route is estimated once, however many widgets show it.
        val routes = (shownByWidget.values.mapNotNull { it.route } + favourites).distinctBy { it.id }
        val rows = rowsFor(routes)

        for ((id, choice) in shownByWidget) {
            manager.updateAppWidget(id, routeWidgetViews(context, id, choice, choice.route?.let { rows[it.id] }))
        }
        if (favouritesWidgetIds.isNotEmpty()) {
            FavouritesWidget.publish(context, favouritesWidgetIds, favourites.mapNotNull { rows[it.id] })
        }

        rows.values.mapNotNull { it.setOffEpochMillis }.minOrNull()?.let { RouteWidgetUpdater.scheduleAfter(context, it) }
        return Result.success()
    }

    private class WidgetChoice(val route: PreferredRoute?, val followsFirstPinned: Boolean = false)

    private suspend fun rowsFor(routes: List<PreferredRoute>): Map<Long, WidgetRouteRow> = coroutineScope {
        val estimation = (applicationContext as MvvRouteApplication).container.estimationRepository
        routes.map { route ->
            async {
                val estimate = withTimeoutOrNull(ESTIMATE_TIMEOUT_MILLIS) {
                    estimation.estimateNow(route, useLiveData = true)
                } as? RouteEstimateResult.Success
                route.id to WidgetRows.rowFor(route, estimate?.estimate) { it.atZone(MUNICH_ZONE).toInstant().toEpochMilli() }
            }
        }.awaitAll().toMap()
    }

    private fun routeWidgetViews(context: Context, appWidgetId: Int, choice: WidgetChoice, row: WidgetRouteRow?): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_route)
        views.setOnClickPendingIntent(R.id.widget_refresh, RouteWidgetUpdater.refreshIntent(context))
        val route = choice.route

        if (route == null || row == null) {
            views.setTextViewText(R.id.widget_title, context.getString(R.string.app_name))
            views.setTextViewText(
                R.id.widget_departure,
                context.getString(if (choice.followsFirstPinned) R.string.widget_no_favourite else R.string.widget_route_deleted),
            )
            views.setViewVisibility(R.id.widget_lines, View.GONE)
            views.setViewVisibility(R.id.widget_arrival, View.GONE)
            views.setViewVisibility(R.id.widget_updated, View.GONE)
            views.setViewVisibility(R.id.widget_countdown, View.GONE)
            // A deleted choice needs a new one; otherwise open the app to pin something.
            views.setOnClickPendingIntent(
                R.id.widget_root,
                if (choice.followsFirstPinned) openIntent(context, appWidgetId, null) else RouteWidgetConfigureActivity.pendingIntent(context, appWidgetId),
            )
            return views
        }

        views.setTextViewText(R.id.widget_title, route.name)
        views.setOnClickPendingIntent(R.id.widget_root, openIntent(context, appWidgetId, route.id))
        views.setTextViewText(R.id.widget_departure, WidgetText.departure(context, row))
        val visibility = if (row.hasConnection) View.VISIBLE else View.GONE
        views.setViewVisibility(R.id.widget_lines, visibility)
        views.setViewVisibility(R.id.widget_arrival, visibility)
        if (row.hasConnection) {
            views.setTextViewText(R.id.widget_lines, WidgetText.lines(context, row))
            views.setTextViewText(R.id.widget_arrival, WidgetText.arrival(row))
        }
        WidgetText.bindCountdown(context, views, R.id.widget_countdown, row)
        views.setViewVisibility(R.id.widget_updated, View.VISIBLE)
        views.setTextViewText(
            R.id.widget_updated,
            context.getString(R.string.widget_updated, LocalDateTime.now(MUNICH_ZONE).format(timeFormat)),
        )
        return views
    }

    /** One per widget (the request code): a shared one would make every widget open the same route. */
    private fun openIntent(context: Context, appWidgetId: Int, routeId: Long?): PendingIntent =
        PendingIntent.getActivity(
            context,
            appWidgetId,
            if (routeId != null) MainActivity.openRouteIntent(context, routeId) else Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        private const val ESTIMATE_TIMEOUT_MILLIS = 25_000L
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    }
}
