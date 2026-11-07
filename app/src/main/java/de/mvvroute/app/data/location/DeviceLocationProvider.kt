package de.mvvroute.app.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import de.mvvroute.app.domain.model.MapPoint

/**
 * The device's own last known position, for the "you are here" dot on the expanded route map.
 *
 * Uses the platform [LocationManager] rather than Play Services' fused provider: one fewer
 * dependency, and a last known fix is all this needs - the map shows where you are relative to a
 * route, it doesn't navigate. Nothing is tracked in the background and nothing leaves the device.
 */
class DeviceLocationProvider(private val context: Context) {

    fun hasPermission(): Boolean = PERMISSIONS.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    /** Null when permission is missing, location is off, or nothing has fixed a position yet. */
    @SuppressLint("MissingPermission") // Guarded by hasPermission() above.
    fun lastKnownLocation(): MapPoint? {
        if (!hasPermission()) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        return manager.allProviders
            // A provider can throw if it's disabled or unavailable on this device, which is a
            // normal state here rather than an error - just fall through to the other providers.
            .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let { MapPoint(it.latitude, it.longitude) }
    }

    /**
     * A fresh position where the system can give one quickly (Android 11+), else the last known
     * one. Null without permission or any fix.
     */
    @SuppressLint("MissingPermission") // Guarded by hasPermission().
    suspend fun currentLocation(timeoutMillis: Long = 8_000): MapPoint? {
        if (!hasPermission()) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return lastKnownLocation()
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return lastKnownLocation()
        // The fused provider only exists from Android 12 (API 31); on 11 start with GPS.
        val candidates = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        } else {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        }
        val provider = candidates
            .firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
            ?: return lastKnownLocation()
        val fresh = kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) {
            kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { continuation ->
                val cancel = android.os.CancellationSignal()
                continuation.invokeOnCancellation { cancel.cancel() }
                runCatching {
                    manager.getCurrentLocation(provider, cancel, context.mainExecutor) { location ->
                        if (continuation.isActive) continuation.resumeWith(Result.success(location))
                    }
                }.onFailure { if (continuation.isActive) continuation.resumeWith(Result.success(null)) }
            }
        }
        return fresh?.let { MapPoint(it.latitude, it.longitude) } ?: lastKnownLocation()
    }

    companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
    }
}
