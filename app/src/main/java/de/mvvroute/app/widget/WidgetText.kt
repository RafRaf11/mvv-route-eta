package de.mvvroute.app.widget

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import de.mvvroute.app.R

/** The text both widgets show for a [WidgetRouteRow]. */
object WidgetText {

    /** "Leave 08:03 · 08:09 +2  Laim", or the no-connection message. */
    fun departure(context: Context, row: WidgetRouteRow): CharSequence {
        if (!row.hasConnection) return context.getString(R.string.widget_no_connection)
        return SpannableStringBuilder().apply {
            // With a start address, when to leave home matters more than the train itself.
            row.leaveBy?.let { append(context.getString(R.string.widget_leave_by, it)).append(" · ") }
            append(timeWithDelay(row.departureTime.orEmpty(), row.departureDelay))
            append("  ")
            append(row.departureStop.orEmpty())
        }
    }

    /** "50 › U6 › 266 · 1 h 15 min" - the lines, then the time from first stop to last. */
    fun lines(context: Context, row: WidgetRouteRow): CharSequence {
        val minutes = row.travelMinutes ?: return row.lines.orEmpty()
        val duration = if (minutes < 60) {
            context.getString(R.string.widget_duration_minutes, minutes)
        } else {
            context.getString(R.string.widget_duration_hours, minutes / 60, minutes % 60)
        }
        return context.getString(R.string.widget_lines_duration, row.lines.orEmpty(), duration)
    }

    /** "→ 08:45  Beispielweg 4". */
    fun arrival(row: WidgetRouteRow): CharSequence = SpannableStringBuilder().apply {
        append("→ ")
        append(timeWithDelay(row.arrivalTime.orEmpty(), row.arrivalDelay))
        append("  ")
        append(row.arrivalPlace.orEmpty())
    }

    /**
     * A live countdown in [viewId] - "Leave in 07:12" with a start address, else "Departs in" -
     * ticking on the home screen by itself between refreshes. Hidden without a connection or
     * once the time has passed (the widget rolls on a minute later).
     */
    fun bindCountdown(context: Context, views: RemoteViews, viewId: Int, row: WidgetRouteRow, nowMillis: Long = System.currentTimeMillis()) {
        val target = row.setOffEpochMillis
        if (target == null || target <= nowMillis) {
            views.setViewVisibility(viewId, View.GONE)
            return
        }
        // Chronometers run on the elapsed-realtime clock, not wall-clock time.
        val base = SystemClock.elapsedRealtime() + (target - nowMillis)
        val format = context.getString(if (row.leaveBy != null) R.string.widget_countdown_leave else R.string.widget_countdown_departs)
        views.setChronometer(viewId, base, format, true)
        views.setChronometerCountDown(viewId, true)
        views.setViewVisibility(viewId, View.VISIBLE)
    }

    /** "23:09" in bold, then a red "+2" or green "−1" like the app. */
    private fun timeWithDelay(time: String, delay: Int?): CharSequence {
        val text = SpannableStringBuilder(time)
        text.setSpan(StyleSpan(Typeface.BOLD), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (delay != null && delay != 0) {
            val start = text.length + 1
            text.append(if (delay > 0) " +$delay" else " −${-delay}")
            val color = if (delay > 0) 0xFFFF897D.toInt() else 0xFF2FD6A0.toInt()
            text.setSpan(ForegroundColorSpan(color), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(StyleSpan(Typeface.BOLD), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return text
    }
}
