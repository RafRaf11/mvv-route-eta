package de.mvvroute.app.data.mvg

import kotlinx.serialization.Serializable

/**
 * Response shapes for MVG's unofficial live API (the same one https://www.mvg.de itself calls).
 * There is no public contract for this - fields are verified against the live API as of
 * November 2026 and against the mondbaron/mvgapi wrapper's source. Unknown/renamed fields are
 * tolerated (see [de.mvvroute.app.data.mvg.MvgJson]) since MVG is known to change this without notice.
 */
@Serializable
data class MvgLocation(
    val globalId: String,
    val name: String,
    val place: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val type: String? = null,
)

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
)

/** One journey from MVG's route planner; only the parts' line and path geometry are used here. */
@Serializable
data class MvgConnection(val parts: List<MvgConnectionPart> = emptyList())

@Serializable
data class MvgConnectionPart(
    val from: MvgConnectionStop? = null,
    val to: MvgConnectionStop? = null,
    val line: MvgConnectionLine? = null,
    /** Google encoded-polyline path of the vehicle's actual route - what MVG's own map draws. */
    val pathPolyline: String = "",
    /** Walk from this part's arrival platform to the next part's departure platform, if any. */
    val interchangePathPolyline: String? = null,
)

@Serializable
data class MvgConnectionStop(val stationGlobalId: String? = null, val name: String? = null)

@Serializable
data class MvgConnectionLine(val label: String = "", val transportType: String? = null)
