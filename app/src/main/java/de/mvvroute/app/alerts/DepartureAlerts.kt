package de.mvvroute.app.alerts

import androidx.core.content.edit
import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.mvvroute.app.MainActivity
import de.mvvroute.app.R
import de.mvvroute.app.data.repository.MUNICH_ZONE
import java.time.Instant
import java.time.LocalDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A "leave now" reminder for one connection of a saved route.
 *
 * [departureEpochMillis] is the first leg's *scheduled* departure - the connection's identity.
 * [notifyAtEpochMillis] moves later when a re-check finds the train delayed.
 */
@Serializable
data class DepartureAlert(
    val routeId: Long,
    val routeName: String,
    val departureEpochMillis: Long,
    val leadMinutes: Int,
    /** The trips the connection was made of when the alert was set, to notice if it breaks. */
    val tripIds: List<String>,
    val notifyAtEpochMillis: Long,
    /** ISO day numbers (1 = Monday) the alert repeats on; empty for a one-off alert. */
    val repeatDays: List<Int> = emptyList(),
    /** "07:42": a repeating alert is for the first connection at or after this time. */
    val repeatAt: String? = null,
) {
    val departure: LocalDateTime
        get() = LocalDateTime.ofInstant(Instant.ofEpochMilli(departureEpochMillis), MUNICH_ZONE)

    val isRepeating: Boolean get() = repeatDays.isNotEmpty() && repeatAt != null

    val repeatDaysOfWeek: Set<java.time.DayOfWeek>
        get() = repeatDays.filter { it in 1..7 }.map { java.time.DayOfWeek.of(it) }.toSet()

    val repeatTime: java.time.LocalTime?
        get() = repeatAt?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() }
}

/**
 * Stores alerts (one per route) and schedules them with AlarmManager. Small, device-local state,
 * so SharedPreferences rather than a Room table.
 */
class DepartureAlertStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("departure_alerts", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _alerts = MutableStateFlow(readAll())
    /** Every pending alert, for the UI to show which routes have one. */
    val alerts: StateFlow<List<DepartureAlert>> = _alerts

    /** The lead time last picked, offered first next time. */
    var lastLeadMinutes: Int
        get() = prefs.getInt(KEY_LAST_LEAD, 10)
        set(value) = prefs.edit { putInt(KEY_LAST_LEAD, value) }

    fun alertFor(routeId: Long): DepartureAlert? = _alerts.value.firstOrNull { it.routeId == routeId }

    fun set(alert: DepartureAlert) {
        write(_alerts.value.filterNot { it.routeId == alert.routeId } + alert)
        schedule(alert)
    }

    fun cancel(routeId: Long) {
        write(_alerts.value.filterNot { it.routeId == routeId })
        alarmManager().cancel(pendingIntentFor(routeId))
    }

    /** Re-arms every stored alert - alarms don't survive a reboot or an app update. */
    fun rescheduleAll() {
        val now = System.currentTimeMillis()
        // One-off alerts whose train left long ago are dropped rather than fired late. A missed
        // repeating one fires at once: the receiver sees it's stale and arms the next day.
        val (live, stale) = _alerts.value.partition { it.isRepeating || it.departureEpochMillis > now - STALE_AFTER_MILLIS }
        if (stale.isNotEmpty()) write(live)
        live.forEach(::schedule)
    }

    private fun schedule(alert: DepartureAlert) {
        val alarmManager = alarmManager()
        val pendingIntent = pendingIntentFor(alert.routeId)
        val at = alert.notifyAtEpochMillis.coerceAtLeast(System.currentTimeMillis() + 1_000)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (canExact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent)
        } else {
            // Without exact-alarm access the system may shift it by up to a minute.
            alarmManager.setWindow(AlarmManager.RTC_WAKEUP, at, 60_000, pendingIntent)
        }
    }

    private fun pendingIntentFor(routeId: Long): PendingIntent {
        val intent = Intent(context, DepartureAlertReceiver::class.java)
            .setAction(DepartureAlertReceiver.ACTION_FIRE)
            .putExtra(DepartureAlertReceiver.EXTRA_ROUTE_ID, routeId)
        return PendingIntent.getBroadcast(
            context,
            routeId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun alarmManager() = context.getSystemService(AlarmManager::class.java)

    private fun readAll(): List<DepartureAlert> =
        runCatching { json.decodeFromString<List<DepartureAlert>>(prefs.getString(KEY_ALERTS, "[]") ?: "[]") }
            .getOrDefault(emptyList())

    private fun write(alerts: List<DepartureAlert>) {
        prefs.edit { putString(KEY_ALERTS, json.encodeToString(alerts)) }
        _alerts.value = alerts
    }

    companion object {
        private const val KEY_ALERTS = "alerts"
        private const val KEY_LAST_LEAD = "last_lead_minutes"
        private const val STALE_AFTER_MILLIS = 30 * 60_000L
    }
}

/** Notification plumbing shared by the alert receiver. */
object DepartureNotifications {
    const val CHANNEL_ID = "departure_alerts"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.alerts_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.alerts_channel_description) },
        )
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(context: Context, routeId: Long, title: String, text: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            routeId.toInt(),
            MainActivity.openRouteIntent(context, routeId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(routeId.toInt(), notification)
        } catch (e: SecurityException) {
            // Permission withdrawn between the check and the post; nothing useful to do.
        }
    }
}
