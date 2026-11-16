package de.mvvroute.app.alerts

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import de.mvvroute.app.MvvRouteApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps a followed trip up to date for as long as it runs.
 *
 * This used to be a chain of alarms, one re-armed at the end of each tick. That had two problems
 * on a real phone. `setExactAndAllowWhileIdle` is rate-limited once the device enters Doze, so
 * the "live" view could be ten minutes stale while the phone sat in a pocket; and because the
 * next alarm was only scheduled after a tick finished, a single tick that didn't finish - a
 * broadcast whose process was killed mid-flight, which `goAsync` only protects for a few seconds
 * - ended the chain for good, leaving a notification frozen at whatever it last said.
 *
 * A foreground service has neither problem: it is exempt from Doze while it runs, and its loop
 * doesn't have to re-arm itself. It lives exactly as long as the trip does.
 */
class LiveTripService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ticker: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val tracker = (applicationContext as MvvRouteApplication).container.liveTripTracker
        // Must happen within a few seconds of starting, so it uses whatever the tracker last
        // built rather than waiting for a network round trip.
        val notification = tracker.currentNotification()
        if (notification == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(this, LiveTripTracker.NOTIFICATION_ID, notification, FOREGROUND_TYPE)
        } else {
            startForeground(LiveTripTracker.NOTIFICATION_ID, notification)
        }

        if (ticker == null) {
            ticker = scope.launch {
                while (isActive) {
                    // Any failure is just "no fresh data this time"; the loop keeps the clock
                    // moving regardless, which is most of what makes the notification feel live.
                    runCatching { tracker.refresh() }
                    if (!tracker.isFollowing) break
                    delay(TICK_MILLIS)
                }
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        ticker?.cancel()
        ticker = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /**
         * How often the notification is rebuilt. The countdown is what makes it look alive, so
         * this is deliberately faster than live data changes: MVG is only re-asked when the
         * repository's own 30-second cache has expired, so a 10-second tick costs at most one
         * fetch per stop per half minute, not one every tick.
         */
        const val TICK_MILLIS = 10_000L

        private const val FOREGROUND_TYPE = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE

        fun start(context: Context) {
            val intent = Intent(context, LiveTripService::class.java)
            // Starting a foreground service is only allowed from the foreground; the button that
            // gets here is on screen, but a boot or app-update restart would be refused.
            runCatching { androidx.core.content.ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, LiveTripService::class.java)) }
        }
    }
}
