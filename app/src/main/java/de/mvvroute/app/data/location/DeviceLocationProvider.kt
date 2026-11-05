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

    companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
    }
}
