package de.mvvroute.app.data.mvg

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Response shapes for MVG's unofficial live API (the same one https://www.mvg.de itself calls).
 * There is no public contract for this - fields are verified against the live API as of
 * November 2026 and against the mondbaron/mvgapi wrapper's source. Unknown/renamed fields are
 * tolerated (see [de.mvvroute.app.data.mvg.MvgJson]) since MVG is known to change this without notice.
 */
@Serializable
data class MvgLocation(
    /** Set for stations; addresses and points of interest have none. */
    val globalId: String = "",
    val name: String,
    val place: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** "STATION", "ADDRESS" or "POI". */
    val type: String? = null,
    val postCode: String? = null,
)

/** Where an MVG journey starts or ends: a station by its id, or any coordinate (an address). */
sealed interface MvgPlace {
    data class Station(val globalId: String) : MvgPlace
    data class Coordinate(val latitude: Double, val longitude: Double) : MvgPlace
}

@Serializable
data class MvgDeparture(
    val plannedDepartureTime: Long,
    val realtimeDepartureTime: Long? = null,
    val delayInMinutes: Int? = null,
    val realtime: Boolean = false,
    val label: String,
    val destination: String,
    val transportType: String? = null,
    val cancelled: Boolean = false,
    val stationGlobalId: String? = null,
    /** Platform number; MVG leaves it out where it doesn't apply (most bus stops). */
    val platform: JsonElement? = null,
    val platformChanged: Boolean = false,
    val infos: List<JsonElement> = emptyList(),
    val messages: List<JsonElement> = emptyList(),
)

/** One journey from MVG's route planner; only the parts' line and path geometry are used here. */
@Serializable
data class MvgConnection(val parts: List<MvgConnectionPart> = emptyList())

@Serializable
data class MvgConnectionPart(
    val from: MvgConnectionStop? = null,
    val to: MvgConnectionStop? = null,
    val line: MvgConnectionLine? = null,
    val intermediateStops: List<MvgConnectionStop> = emptyList(),
    /** Google encoded-polyline path of the vehicle's actual route - what MVG's own map draws. */
    val pathPolyline: String = "",
    /** Metres, for walking parts. */
    val distance: Double? = null,
    /** Walk from this part's arrival platform to the next part's departure platform, if any. */
    val interchangePathPolyline: String? = null,
    /** Whether the stop delays on this part are live rather than just the timetable. */
    val realTime: Boolean = false,
    val isCancelled: Boolean = false,
    /**
     * True when this part continues the previous one without changing vehicle - the train or
     * bus runs on, so the rider stays seated. Real changes (e.g. S2 to the Altomünster branch at
     * Dachau) leave it false.
     */
    val noChangeRequired: Boolean = false,
    /** Disruption notes, e.g. {"message": "...", "type": "INCIDENT"}; the shape isn't documented. */
    val infos: List<JsonElement> = emptyList(),
    val messages: List<JsonElement> = emptyList(),
)

/**
 * Readable text of an MVG info/message entry, whatever shape it comes in: a plain string, or an
 * object with one of the text fields MVG has been seen to use.
 */
fun mvgNoticeText(element: JsonElement): String? {
    val text = when (element) {
        is JsonPrimitive -> element.content
        is JsonObject -> listOf("message", "title", "text", "description", "subtitle")
            .firstNotNullOfOrNull { key -> (element[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } }
        is JsonArray -> null
    }
    return text?.trim()?.takeIf { it.isNotEmpty() }
}

/** A platform field as text ("2", "2a"), or null. */
fun mvgPlatformText(element: JsonElement?): String? =
    (element as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

@Serializable
data class MvgConnectionStop(
    /** Empty for an address at either end of a journey. */
    val stationGlobalId: String? = null,
    val name: String? = null,
    /** ISO-8601 with offset, e.g. 2026-11-06T23:09:00+01:00. */
    val plannedDeparture: String? = null,
    /** Live delays; MVG leaves them out when the vehicle is on time or has no live data. */
    val arrivalDelayInMinutes: Int? = null,
    val departureDelayInMinutes: Int? = null,
    val platform: JsonElement? = null,
    val platformChanged: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
)

@Serializable
data class MvgConnectionLine(
    val label: String = "",
    val transportType: String? = null,
    /** Where the line is heading, e.g. "Ebersberg (Oberbay)". */
    val destination: String? = null,
)
