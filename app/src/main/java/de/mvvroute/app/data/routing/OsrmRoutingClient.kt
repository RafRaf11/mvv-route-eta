package de.mvvroute.app.data.routing

import de.mvvroute.app.domain.model.MapPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

private val OsrmJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

@Serializable
private data class OsrmRouteResponse(val code: String, val routes: List<OsrmRoute> = emptyList())

@Serializable
private data class OsrmRoute(val geometry: OsrmGeometry)

@Serializable
private data class OsrmGeometry(val coordinates: List<List<Double>>)

/**
 * Snaps a sequence of stop coordinates onto the real road network, for bus legs only (see
 * [de.mvvroute.app.data.gtfs.ROAD_BASED_GTFS_ROUTE_TYPES] - rail/tram run on dedicated
 * infrastructure a *driving* profile would route incorrectly for). Uses OSRM's public demo
 * server: free, but explicitly not meant for production use - no uptime/rate-limit guarantees.
 * Every call fails soft: any problem (network, non-2xx, no route found) returns null, and the
 * caller falls back to the plain straight stop-to-stop line.
 */
class OsrmRoutingClient(
    private val client: OkHttpClient = OkHttpClient(),
    private val baseUrl: String = BASE_URL,
) {
    suspend fun roadRoute(waypoints: List<MapPoint>): List<MapPoint>? = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) return@withContext null

        val coordinates = waypoints.joinToString(";") { "${it.lon},${it.lat}" }
        val url = "$baseUrl/route/v1/driving/$coordinates?overview=full&geometries=geojson"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "MvvRouteEta/1.0 (personal, non-commercial use)")
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                val parsed = OsrmJson.decodeFromString<OsrmRouteResponse>(body)
                if (parsed.code != "Ok") return@withContext null
                parsed.routes.firstOrNull()?.geometry?.coordinates
                    ?.mapNotNull { point -> point.getOrNull(1)?.let { lat -> point.getOrNull(0)?.let { lon -> MapPoint(lat, lon) } } }
                    ?.takeIf { it.size >= 2 }
            }
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        const val BASE_URL = "https://router.project-osrm.org"
    }
}
