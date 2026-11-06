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
    ): List<MvgConnection> = withContext(Dispatchers.IO) {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("routes")
            .addQueryParameter("originStationGlobalId", originGlobalId)
            .addQueryParameter("destinationStationGlobalId", destinationGlobalId)
            .addQueryParameter("routingDateTime", departureUtc)
            .apply { if (transportTypes.isNotEmpty()) addQueryParameter("transportTypes", transportTypes.joinToString(",")) }
            .build()
        execute(url)
    }

    /** Journeys from a coordinate (e.g. the user's position) to a station, by [transportTypes]. */
    suspend fun routesFromLocation(
        latitude: Double,
        longitude: Double,
        destinationGlobalId: String,
        departureUtc: String,
        transportTypes: List<String>,
    ): List<MvgConnection> = withContext(Dispatchers.IO) {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("routes")
            .addQueryParameter("originLatitude", latitude.toString())
            .addQueryParameter("originLongitude", longitude.toString())
            .addQueryParameter("destinationStationGlobalId", destinationGlobalId)
            .addQueryParameter("routingDateTime", departureUtc)
            .addQueryParameter("transportTypes", transportTypes.joinToString(","))
            .build()
        execute(url)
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
