package de.mvvroute.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import de.mvvroute.app.MainActivity
import de.mvvroute.app.R
import de.mvvroute.app.data.repository.MUNICH_ZONE
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Home-screen widget listing every pinned route with its next connection. Refreshed together
 * with [RouteWidgetProvider] by [RouteWidgetWorker]; tapping a row opens that route.
 */
class FavouritesWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        RouteWidgetUpdater.requestUpdate(context)
    }

    override fun onEnabled(context: Context) {
        RouteWidgetUpdater.schedulePeriodic(context)
    }

    override fun onDisabled(context: Context) {
        RouteWidgetUpdater.cancelIfNoWidgets(context)
    }
}

object FavouritesWidget {
    /** Rows shown on Android 9-11, which can't build a scrolling list without a service. */
    private const val MAX_FIXED_ROWS = 6
    private const val OPEN_ROUTE_REQUEST_CODE = 2
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    fun publish(context: Context, appWidgetIds: IntArray, rows: List<WidgetRouteRow>) {
        val manager = AppWidgetManager.getInstance(context)
        for (id in appWidgetIds) manager.updateAppWidget(id, views(context, rows))
    }

    private fun views(context: Context, rows: List<WidgetRouteRow>): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_favourites)
        views.setOnClickPendingIntent(R.id.favourites_refresh, RouteWidgetUpdater.refreshIntent(context))
        views.setTextViewText(
            R.id.favourites_updated,
            context.getString(R.string.widget_updated, LocalDateTime.now(MUNICH_ZONE).format(timeFormat)),
        )
        views.setViewVisibility(R.id.favourites_empty, if (rows.isEmpty()) View.VISIBLE else View.GONE)
        views.setOnClickPendingIntent(R.id.favourites_empty, openApp(context))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setViewVisibility(R.id.favourites_list, View.VISIBLE)
            views.setViewVisibility(R.id.favourites_rows, View.GONE)
            val items = RemoteViews.RemoteCollectionItems.Builder()
                .setHasStableIds(true)
                .setViewTypeCount(1)
                .apply { rows.forEach { addItem(it.routeId, rowViews(context, it, clickable = false)) } }
                .build()
            views.setRemoteAdapter(R.id.favourites_list, items)
            // Rows fill in which route to open; the template is the activity it opens.
            views.setPendingIntentTemplate(R.id.favourites_list, rowClickTemplate(context))
        } else {
            views.setViewVisibility(R.id.favourites_list, View.GONE)
            views.setViewVisibility(R.id.favourites_rows, View.VISIBLE)
            views.removeAllViews(R.id.favourites_rows)
            rows.take(MAX_FIXED_ROWS).forEach { views.addView(R.id.favourites_rows, rowViews(context, it, clickable = true)) }
            val hidden = rows.size - MAX_FIXED_ROWS
            views.setViewVisibility(R.id.favourites_more, if (hidden > 0) View.VISIBLE else View.GONE)
            if (hidden > 0) views.setTextViewText(R.id.favourites_more, context.getString(R.string.widget_favourites_more, hidden))
        }
        return views
    }

    private fun rowViews(context: Context, row: WidgetRouteRow, clickable: Boolean): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_favourites_row)
        views.setTextViewText(R.id.row_name, row.name)
        views.setTextViewText(R.id.row_departure, WidgetText.departure(context, row))
        val visibility = if (row.hasConnection) View.VISIBLE else View.GONE
        views.setViewVisibility(R.id.row_lines, visibility)
        views.setViewVisibility(R.id.row_arrival, visibility)
        if (row.hasConnection) {
            views.setTextViewText(R.id.row_lines, WidgetText.lines(context, row))
            views.setTextViewText(R.id.row_arrival, WidgetText.arrival(row))
        }
        WidgetText.bindCountdown(context, views, R.id.row_countdown, row)
        if (clickable) {
            views.setOnClickPendingIntent(
                R.id.row_root,
                PendingIntent.getActivity(
                    context,
                    // One per route, or every row would open the same one.
                    (OPEN_ROUTE_REQUEST_CODE.toLong() * 1_000_003 + row.routeId).toInt(),
                    MainActivity.openRouteIntent(context, row.routeId),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        } else {
            views.setOnClickFillInIntent(R.id.row_root, MainActivity.routeFillInIntent(row.routeId))
        }
        return views
    }

    private fun rowClickTemplate(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            OPEN_ROUTE_REQUEST_CODE,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            // Mutable: each row's fill-in intent adds the route to open.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

    private fun openApp(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            OPEN_ROUTE_REQUEST_CODE + 1,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
