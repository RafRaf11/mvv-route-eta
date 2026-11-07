package de.mvvroute.app.data.mvg

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

val MvgJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

class MvgApiException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Thin client for MVG's unofficial live-departures API (www.mvg.de/api/bgw-pt/v3). This is not an
 * official, documented API - MVG's own site terms reserve the right to revoke access for
 * automated use, and the endpoint shape has changed before. Every call fails soft from the
 * caller's point of view: callers should treat any [MvgApiException] as "no live data available"
 * and fall back to the static timetable rather than surfacing a hard error.
 */
class MvgApiClient(
    client: OkHttpClient = OkHttpClient(),
    private val baseUrl: String = BASE_URL,
) {
    // Live data is a nice-to-have on top of the timetable: a request that hasn't answered in a
    // few seconds is better given up on than left holding the screen for OkHttp's default 10s+.
    private val client: OkHttpClient = client.newBuilder()
        .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(7, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    suspend fun searchStations(query: String): List<MvgLocation> = withContext(Dispatchers.IO) {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("locations")
            .addQueryParameter("query", query)
            .addQueryParameter("locationTypes", "STATION")
            .build()
        execute(url)
    }

    /**
     * Street addresses and points of interest matching [query] (no stations - those come from
     * the timetable), e.g. "Musterstraße 12". Each has coordinates but no globalId.
     */
    suspend fun searchAddresses(query: String, addressesOnly: Boolean = false): List<MvgLocation> = withContext(Dispatchers.IO) {
        // Addresses only gets far more of them (40+ for "Hauptstraße 1" against a handful mixed
        // with points of interest) - needed when a postcode or town will narrow them down.
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("locations")
            .addQueryParameter("query", query)
            .addQueryParameter("locationTypes", if (addressesOnly) "ADDRESS" else "ADDRESS,POI")
            .build()
        execute<MvgLocation>(url).filter { it.latitude != null && it.longitude != null }
    }

    suspend fun departures(
        globalId: String,
        limit: Int = 10,
        offsetMinutes: Int = 0,
    ): List<MvgDeparture> = withContext(Dispatchers.IO) {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("departures")
            .addQueryParameter("globalId", globalId)
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("offsetInMinutes", offsetMinutes.toString())
            .build()
        execute(url)
    }

    /**
     * MVG's journey planner between two stations from [departureUtc] (ISO-8601 instant), limited
     * to [transportTypes] (e.g. "UBAHN", "SBAHN", "TRAM", "BUS") when given.
     */
    suspend fun routes(
        originGlobalId: String,
        destinationGlobalId: String,
        departureUtc: String,
        transportTypes: List<String> = emptyList(),
    ): List<MvgConnection> =
        routesBetween(MvgPlace.Station(originGlobalId), MvgPlace.Station(destinationGlobalId), departureUtc, transportTypes)

    /** Journeys from a coordinate (e.g. the user's position) to a station, by [transportTypes]. */
    suspend fun routesFromLocation(
        latitude: Double,
        longitude: Double,
        destinationGlobalId: String,
        departureUtc: String,
        transportTypes: List<String>,
    ): List<MvgConnection> =
        routesBetween(MvgPlace.Coordinate(latitude, longitude), MvgPlace.Station(destinationGlobalId), departureUtc, transportTypes)

    /**
     * MVG's journey planner between any two places - stations or coordinates - from
     * [departureUtc] (ISO-8601 instant). A journey to or from a coordinate starts or ends with a
     * PEDESTRIAN part whose stop has no station id.
     */
    suspend fun routesBetween(
        origin: MvgPlace,
        destination: MvgPlace,
        departureUtc: String,
        transportTypes: List<String> = emptyList(),
    ): List<MvgConnection> = withContext(Dispatchers.IO) {
        execute(routesUrl(origin, destination, departureUtc, transportTypes))
    }

    internal fun routesUrl(
        origin: MvgPlace,
        destination: MvgPlace,
        departureUtc: String,
        transportTypes: List<String>,
    ): okhttp3.HttpUrl {
        val builder = baseUrl.toHttpUrl().newBuilder().addPathSegment("routes")
        fun place(prefix: String, place: MvgPlace) = when (place) {
            is MvgPlace.Station -> builder.addQueryParameter("${prefix}StationGlobalId", place.globalId)
            is MvgPlace.Coordinate -> builder
                .addQueryParameter("${prefix}Latitude", place.latitude.toString())
                .addQueryParameter("${prefix}Longitude", place.longitude.toString())
        }
        place("origin", origin)
        place("destination", destination)
        builder.addQueryParameter("routingDateTime", departureUtc)
        if (transportTypes.isNotEmpty()) builder.addQueryParameter("transportTypes", transportTypes.joinToString(","))
        return builder.build()
    }

    private inline fun <reified T> execute(url: okhttp3.HttpUrl): List<T> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw MvgApiException("MVG API call failed: HTTP ${response.code} for $url")
                }
                val body = response.body ?: throw MvgApiException("MVG API call returned no body for $url")
                return MvgJson.decodeFromString(body.string())
            }
        } catch (e: MvgApiException) {
            throw e
        } catch (e: Exception) {
            throw MvgApiException("MVG API call failed for $url", e)
        }
    }

    companion object {
        const val BASE_URL = "https://www.mvg.de/api/bgw-pt/v3/"
        const val USER_AGENT = "MvvRouteEta/1.0 (personal, non-commercial use)"
    }
}
