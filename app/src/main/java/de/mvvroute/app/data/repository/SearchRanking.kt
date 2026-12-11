package de.mvvroute.app.data.repository

import de.mvvroute.app.data.gtfs.StationStop
import de.mvvroute.app.data.mvg.MvgLocation
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * The order search results are offered in. Alphabetical order put "Bad Aibling, Marienplatz",
 * "Dorfen, Marienplatz", "Ebersberg, Marienplatz" and "Freising, Marienplatz" ahead of
 * Munich's own Marienplatz - and once addresses arrived only four stations were kept, so the
 * one meant was shown for a moment and then dropped.
 *
 * Stations: the best match first, Munich ahead of other towns at the same quality, then
 * alphabetical. A town typed along with the stop ("Marienplatz Freising", "freising, marienpl")
 * finds that town's stop, because every typed word only has to appear somewhere in the name.
 *
 * Addresses: Munich first. Places outside the MVV area only once the query names a town or a
 * postcode - typing "Hauptstraße 1" should not offer one in Landshut.
 */
object SearchRanking {

    /** Munich's stops all carry the city's municipality key in their id, e.g. "de:09162:2". */
    private const val MUNICH_ID_PREFIX = "de:09162:"

    /** Marienplatz, and how far out the MVV network reaches from it (Freising ~33 km, Bad Tölz ~45 km). */
    private const val CENTRE_LAT = 48.1374
    private const val CENTRE_LON = 11.5755
    const val MVV_RADIUS_KM = 55.0

    fun isMunich(stop: StationStop): Boolean = stop.stationId.startsWith(MUNICH_ID_PREFIX)

    /** The words of a query, without commas: "Freising, Marienplatz" -> [freising, marienplatz]. */
    fun words(query: String): List<String> =
        query.lowercase().split(Regex("""[\s,]+""")).filter { it.isNotEmpty() }

    /** The longest typed word - the one the database is asked for, as it narrows the most. */
    fun databaseWord(query: String): String = words(query).maxByOrNull { it.length } ?: query.trim()

    /**
     * How well [name] matches: 0 the whole name or its stop part ("Marienplatz" in
     * "Bad Aibling, Marienplatz") is what was typed, 1 one of them starts with it, 2 a word in
     * the name starts with it, 3 it only appears inside a word, null when a typed word is missing.
     */
    fun matchQuality(name: String, query: String): Int? {
        val typed = words(query)
        if (typed.isEmpty()) return null
        val lower = name.lowercase()
        if (typed.any { it !in lower }) return null
        if (typed.size > 1) return if (typed.all { word -> wordsOf(lower).any { it.startsWith(word) } }) 1 else 3
        val word = typed.single()
        val stopPart = lower.substringAfterLast(", ")
        return when {
            lower == word || stopPart == word -> 0
            lower.startsWith(word) || stopPart.startsWith(word) -> 1
            wordsOf(lower).any { it.startsWith(word) } -> 2
            else -> 3
        }
    }

    private fun wordsOf(name: String) = name.split(Regex("""[\s,()/-]+""")).filter { it.isNotEmpty() }

    /** The matching stations, best first; those missing a typed word are dropped. */
    fun rankStations(stations: List<StationStop>, query: String): List<StationStop> =
        stations.mapNotNull { stop -> matchQuality(stop.name, query)?.let { stop to it } }
            .sortedWith(
                compareBy<Pair<StationStop, Int>> { it.second }
                    .thenBy { if (isMunich(it.first)) 0 else 1 }
                    .thenBy { it.first.name.lowercase() },
            )
            .map { it.first }

    fun isMunich(location: MvgLocation): Boolean =
        location.place?.trim().equals("München", ignoreCase = true)

    /** Within the MVV area, judged by the distance from the centre. */
    fun inMvvArea(location: MvgLocation): Boolean {
        val lat = location.latitude ?: return false
        val lon = location.longitude ?: return false
        val dy = (lat - CENTRE_LAT) * 111.2
        val dx = (lon - CENTRE_LON) * 111.2 * cos(Math.toRadians(CENTRE_LAT))
        return sqrt(dx * dx + dy * dy) <= MVV_RADIUS_KM
    }

    /**
     * Munich's addresses first, then the rest of the MVV area, each in MVG's own order.
     * Anything further out is kept only when [narrowed] - a town or postcode was typed.
     */
    fun rankAddresses(locations: List<MvgLocation>, narrowed: Boolean): List<MvgLocation> =
        locations.filter { narrowed || inMvvArea(it) }
            .sortedBy { if (isMunich(it)) 0 else 1 }
}
