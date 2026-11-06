package de.mvvroute.app.data.routing

import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.RouteGeometry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val OverpassJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

@Serializable
private data class OverpassResponse(val elements: List<OverpassElement> = emptyList())

@Serializable
private data class OverpassElement(val members: List<OverpassMember> = emptyList())

@Serializable
private data class OverpassMember(
    val type: String? = null,
    val role: String? = null,
    val geometry: List<OverpassPoint> = emptyList(),
)

@Serializable
private data class OverpassPoint(val lat: Double, val lon: Double)

/**
 * Fetches a transit line's real alignment from OpenStreetMap's public-transport route relations
 * via the Overpass API.
 *
 * This is the only source that has it for every mode: the MVV GTFS feed ships an empty
 * `shapes.txt`, and a road router can only follow roads - which is right for a bus and wrong for
 * a U-Bahn in a tunnel. A route relation carries the actual track or road the line runs on.
 *
 * Overpass is a free, shared, rate-limited community service, so results are meant to be cached
 * and every call fails soft: any problem returns null and the caller falls back to a plainer line
 * rather than showing nothing.
 */
class OverpassRouteClient(
    client: OkHttpClient = OkHttpClient(),
    private val baseUrls: List<String> = MIRROR_URLS,
) {
    // Overpass answers slowly under load - well past OkHttp's 10s default, which used to cut
    // nearly every rail query off and leave straight lines on the map.
    private val client: OkHttpClient = client.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    /** The public servers allow only a couple of parallel requests per client; more get HTTP 429. */
    private val requestLock = Mutex()

    /**
     * The alignment of [lineRef] between the first and last of [stops], or null if OSM has no
     * relation that covers them.
     *
     * A line ref matches several relations - one per direction, plus branches and variants - so
     * every candidate is scored on how closely it passes all of this leg's stops and the best is
     * sliced down to the ridden stretch. A relation that misses any stop is rejected outright,
     * which is what keeps a wrong branch from being drawn confidently.
     */
    suspend fun alignmentFor(lineRef: String, stops: List<MapPoint>): List<MapPoint>? =
        withContext(Dispatchers.IO) {
            if (lineRef.isBlank() || stops.size < 2) return@withContext null

            val response = requestLock.withLock {
                baseUrls.firstNotNullOfOrNull { url -> runCatching { queryRelations(url, lineRef, stops) }.getOrNull() }
            } ?: return@withContext null

            response.elements
                .map { element ->
                    // Role-less way members are the track/road itself; stops and platforms carry
                    // roles and would otherwise scatter points across the alignment.
                    val ways = element.members
                        .filter { it.type == "way" && it.role.isNullOrBlank() }
                        .map { member -> member.geometry.map { MapPoint(it.lat, it.lon) } }
                    RouteGeometry.stitchWays(ways)
                }
                .filter { it.size >= 2 }
                .mapNotNull { path -> RouteGeometry.worstStopDistanceMetres(path, stops)?.let { path to it } }
                .minByOrNull { (_, worstDistance) -> worstDistance }
                ?.let { (path, _) -> RouteGeometry.sliceBetweenStops(path, stops) }
        }

    private fun queryRelations(baseUrl: String, lineRef: String, stops: List<MapPoint>): OverpassResponse? {
        val padding = 0.02 // ~2km, enough to catch a relation whose ways run outside the stops' box.
        val south = stops.minOf { it.lat } - padding
        val west = stops.minOf { it.lon } - padding
        val north = stops.maxOf { it.lat } + padding
        val east = stops.maxOf { it.lon } + padding

        // `out geom` inlines each member way's coordinates, so one request is enough - no second
        // round trip to resolve node ids.
        val query = """
            [out:json][timeout:$QUERY_TIMEOUT_SECONDS];
            relation["type"="route"]["route"~"^(subway|light_rail|tram|train|bus|trolleybus|monorail|ferry)$"]["ref"="$lineRef"]($south,$west,$north,$east);
            out geom;
        """.trimIndent()

        val request = Request.Builder()
            .url(baseUrl)
            .header("User-Agent", "MvvRouteEta/1.0 (personal, non-commercial use)")
            .post(FormBody.Builder().add("data", query).build())
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            return OverpassJson.decodeFromString<OverpassResponse>(body)
        }
    }

    companion object {
        const val BASE_URL = "https://overpass-api.de/api/interpreter"
        /** Tried in order: the main instance first, then public mirrors when it's busy or down. */
        val MIRROR_URLS = listOf(
            BASE_URL,
            "https://overpass.private.coffee/api/interpreter",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        )
        private const val QUERY_TIMEOUT_SECONDS = 25
    }
}
