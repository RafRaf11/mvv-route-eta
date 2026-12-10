package de.mvvroute.app.data.gtfs

import de.mvvroute.app.domain.model.CalendarException
import de.mvvroute.app.domain.model.CalendarRule
import de.mvvroute.app.domain.model.Connection
import de.mvvroute.app.domain.model.ConnectionScanRouter
import de.mvvroute.app.domain.model.Footpath
import de.mvvroute.app.domain.model.MAX_FOOTPATH_METRES
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.TRANSFER_WALK_METRES_PER_SECOND
import de.mvvroute.app.domain.model.metresBetween
import de.mvvroute.app.domain.model.GtfsTime
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegTripCandidate
import de.mvvroute.app.domain.model.ServiceCalendar
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class GtfsImportResult(
    val candidatesByLeg: Map<Leg, List<LegTripCandidate>>,
    /** Line short names from the requested legs that matched zero GTFS routes - likely a typo. */
    val unmatchedLines: Set<String>,
)

data class GtfsCalendarData(
    val rules: List<CalendarRule>,
    val exceptions: List<CalendarException>,
) {
    fun toServiceCalendar(): ServiceCalendar = ServiceCalendar(rules, exceptions)
}

/** A specific trip's board/alight station pair to resolve the intermediate stops of - see [GtfsImporter.readTripStopSequence]. */
data class TripStopQuery(val tripId: String, val boardStationId: String, val alightStationId: String)

/**
 * One station a trip calls at, with its times as GTFS seconds since the service day's start
 * (so past-midnight calls exceed 86400, exactly as the feed encodes them).
 */
data class TripStopCall(val stationId: String, val arrivalSeconds: Int, val departureSeconds: Int)

/**
 * GTFS `route_type` values (per the spec) whose vehicles actually run on the road network, so
 * road-routing (map-matching a straight stop-to-stop line onto real streets) is a meaningful
 * approximation of their real path: 3 = Bus, 11 = Trolleybus. Everything else (tram, subway,
 * rail, ferry, cable car, funicular, monorail) runs on dedicated infrastructure a road router
 * would get wrong, so those stay as straight stop-to-stop hops.
 */
val ROAD_BASED_GTFS_ROUTE_TYPES = setOf(3, 11)


data class TripRouteInfo(val routeType: Int?, val lineShortName: String)

/**
 * The line name a leg uses for "whichever S-Bahn comes first". On the Stammstrecke (Pasing to
 * Ostbahnhof) every S line runs the same tunnel, so a rider doesn't care which number turns up.
 */
const val ANY_SBAHN = "S-Bahn"

fun isAnySBahn(lineShortName: String): Boolean = lineShortName.trim().equals(ANY_SBAHN, ignoreCase = true)

/** S1, S2, ... S20 - the real S-Bahn lines, not "SEV S5" replacement buses. */
fun isNumberedSBahn(lineShortName: String): Boolean = Regex("^S\\d+$").matches(lineShortName.trim())

private data class TripMeta(val routeId: String, val serviceId: String, val headsign: String)
private data class StopEvent(val stationId: String, val stopSequence: Int, val arrival: GtfsTime, val departure: GtfsTime)

/**
 * Parses the extracted MVV GTFS feed. All reads are streaming (one pass, line by line) so the
 * ~260MB stop_times.txt is never loaded into memory - only rows belonging to trips on lines the
 * caller actually asked about are kept.
 */
class GtfsImporter {

    companion object {
        private const val SECONDS_PER_DAY = 86400
    }

    suspend fun readFeedInfo(gtfsDir: File): GtfsFeedInfo = withContext(Dispatchers.IO) {
        var result: GtfsFeedInfo? = null
        reader(gtfsDir, "feed_info.txt").use { table ->
            table.forEachRow { row ->
                if (result == null) {
                    result = GtfsFeedInfo(
                        publisherName = row["feed_publisher_name"].orEmpty(),
                        version = row["feed_version"].orEmpty(),
                        startDate = parseGtfsDate(row["feed_start_date"].orEmpty()),
                        endDate = parseGtfsDate(row["feed_end_date"].orEmpty()),
                    )
                }
            }
        }
        result ?: error("feed_info.txt was empty")
    }

    /** All station-level stops (location_type == 1), for the UI's stop search. */
    suspend fun readAllStations(gtfsDir: File): List<StationStop> = withContext(Dispatchers.IO) {
        val stations = mutableListOf<StationStop>()
        reader(gtfsDir, "stops.txt").use { table ->
            table.forEachRow { row ->
                if ((row["location_type"].orEmpty().toIntOrNull() ?: 0) == 1) {
                    val lat = row["stop_lat"]?.toDoubleOrNull()
                    val lon = row["stop_lon"]?.toDoubleOrNull()
                    if (lat != null && lon != null) {
                        stations += StationStop(
                            stationId = row["stop_id"].orEmpty(),
                            name = row["stop_name"].orEmpty(),
                            lat = lat,
                            lon = lon,
                        )
                    }
                }
            }
        }
        stations
    }

    /**
     * route_short_name -> GTFS route_color, for lines where the feed actually gives a distinct
     * color rather than a generic placeholder. Verified true for MVV regional buses (the feed's
     * color for route 266 matches its real on-screen badge color exactly); other modes (U-Bahn,
     * S-Bahn, trams, city buses) are coded as a single flat color per mode in this feed (e.g. pure
     * black for every U-Bahn line) and are skipped here - callers fall back to built-in colors for
     * those. When the same short name appears on multiple route_ids with different colors (e.g. a
     * line and its replacement-service variant), the first non-generic color found wins.
     */
    suspend fun readLineColors(gtfsDir: File): Map<String, String> = withContext(Dispatchers.IO) {
        val colors = LinkedHashMap<String, String>()
        reader(gtfsDir, "routes.txt").use { table ->
            table.forEachRow { row ->
                val shortName = row["route_short_name"].orEmpty()
                if (shortName.isEmpty() || colors.containsKey(shortName)) return@forEachRow
                val color = row["route_color"].orEmpty().uppercase()
                if (color.matches(Regex("[0-9A-F]{6}")) && color != "000000") {
                    colors[shortName] = "#$color"
                }
            }
        }
        colors
    }

    /**
     * Which line short names stop at each station, across the whole feed - for the route editor's
     * line-name suggestions once a board/alight stop is chosen. Unlike [importLegCandidates] this
     * isn't filtered to specific lines up front (we don't know the line yet), so it does one full
     * pass over stop_times.txt rather than a targeted one.
     */
    suspend fun readStationLines(gtfsDir: File): Map<String, Set<String>> = withContext(Dispatchers.IO) {
        val stationIdForStop = HashMap<String, String>()
        reader(gtfsDir, "stops.txt").use { table ->
            table.forEachRow { row ->
                val stopId = row["stop_id"].orEmpty()
                val parent = row["parent_station"].orEmpty()
                stationIdForStop[stopId] = parent.ifEmpty { stopId }
            }
        }

        val shortNameByRouteId = HashMap<String, String>()
        reader(gtfsDir, "routes.txt").use { table ->
            table.forEachRow { row ->
                shortNameByRouteId[row["route_id"].orEmpty()] = row["route_short_name"].orEmpty()
            }
        }

        val shortNameByTripId = HashMap<String, String>()
        reader(gtfsDir, "trips.txt").use { table ->
            table.forEachRow { row ->
                val shortName = shortNameByRouteId[row["route_id"].orEmpty()]
                if (!shortName.isNullOrEmpty()) {
                    shortNameByTripId[row["trip_id"].orEmpty()] = shortName
                }
            }
        }

        val linesByStation = HashMap<String, MutableSet<String>>()
        reader(gtfsDir, "stop_times.txt").use { table ->
            table.forEachRow { row ->
                val shortName = shortNameByTripId[row["trip_id"].orEmpty()] ?: return@forEachRow
                val stationId = stationIdForStop[row["stop_id"].orEmpty()] ?: return@forEachRow
                linesByStation.getOrPut(stationId) { mutableSetOf() }.add(shortName)
            }
        }
        linesByStation
    }

    suspend fun readCalendar(gtfsDir: File): GtfsCalendarData = withContext(Dispatchers.IO) {
        val rules = mutableListOf<CalendarRule>()
        reader(gtfsDir, "calendar.txt").use { table ->
            table.forEachRow { row ->
                rules += CalendarRule(
                    serviceId = row["service_id"].orEmpty(),
                    weekdays = ServiceCalendar.weekdaysFromGtfsRow(
                        monday = row["monday"] == "1",
                        tuesday = row["tuesday"] == "1",
                        wednesday = row["wednesday"] == "1",
                        thursday = row["thursday"] == "1",
                        friday = row["friday"] == "1",
                        saturday = row["saturday"] == "1",
                        sunday = row["sunday"] == "1",
                    ),
                    startDate = parseGtfsDate(row["start_date"].orEmpty()),
                    endDate = parseGtfsDate(row["end_date"].orEmpty()),
                )
            }
        }

        val exceptions = mutableListOf<CalendarException>()
        reader(gtfsDir, "calendar_dates.txt").use { table ->
            table.forEachRow { row ->
                exceptions += CalendarException(
                    serviceId = row["service_id"].orEmpty(),
                    date = parseGtfsDate(row["date"].orEmpty()),
                    added = row["exception_type"] == "1",
                )
            }
        }

        GtfsCalendarData(rules, exceptions)
    }

    suspend fun importLegCandidates(gtfsDir: File, legs: List<Leg>): GtfsImportResult = withContext(Dispatchers.IO) {
        if (legs.isEmpty()) return@withContext GtfsImportResult(emptyMap(), emptySet())

        // 1) stop_id -> station_id, from the small stops.txt.
        val stationIdForStop = HashMap<String, String>()
        reader(gtfsDir, "stops.txt").use { table ->
            table.forEachRow { row ->
                val stopId = row["stop_id"].orEmpty()
                val parent = row["parent_station"].orEmpty()
                stationIdForStop[stopId] = parent.ifEmpty { stopId }
            }
        }

        // 2) route_short_name -> route_id(s), from the small routes.txt.
        val routeIdsByShortName = HashMap<String, MutableList<String>>()
        val shortNameByRouteId = HashMap<String, String>()
        reader(gtfsDir, "routes.txt").use { table ->
            table.forEachRow { row ->
                val shortName = row["route_short_name"].orEmpty()
                val routeId = row["route_id"].orEmpty()
                routeIdsByShortName.getOrPut(shortName) { mutableListOf() }.add(routeId)
                shortNameByRouteId[routeId] = shortName
            }
        }

        // A typed line name is matched exactly first; if that misses (stray case or whitespace -
        // e.g. a keyboard auto-capitalizing "u3" to "U3" is fine, but the reverse isn't caught by
        // an exact match), fall back to a case-insensitive match against real GTFS short names.
        fun canonicalLineName(typed: String): String? =
            if (routeIdsByShortName.containsKey(typed)) {
                typed
            } else {
                routeIdsByShortName.keys.firstOrNull { it.equals(typed, ignoreCase = true) }
            }

        // "Any S-Bahn" covers every numbered S line; which of them actually serve both stops is
        // settled below by the trips themselves.
        fun routeIdsForLine(line: String): Set<String> =
            if (isAnySBahn(line)) {
                routeIdsByShortName.filterKeys { isNumberedSBahn(it) }.values.flatten().toSet()
            } else {
                canonicalLineName(line)?.let { routeIdsByShortName[it].orEmpty().toSet() }.orEmpty()
            }

        // A leg may name several lines that serve the same hop (bus 50 and 150 over the same
        // stretch), and then every one of their trips is a candidate; the estimate takes
        // whichever leaves first. A line nobody recognises is reported on its own, so naming a
        // second line with a typo doesn't make the whole leg look broken.
        val routeIdsByLeg = legs.associateWith { leg -> leg.lines.flatMap(::routeIdsForLine).toSet() }
        val unmatchedLines = legs.flatMap { leg -> leg.lines.filter { routeIdsForLine(it).isEmpty() } }.toSet()
        val candidateRouteIds = routeIdsByLeg.values.flatten().toSet()
        val interestingStationIds = legs.flatMap { listOf(it.boardStopId, it.alightStopId) }.toSet()

        // 3) trips.txt, filtered down to trips on a candidate route - small compared to stop_times.
        val tripMetaById = HashMap<String, TripMeta>()
        reader(gtfsDir, "trips.txt").use { table ->
            table.forEachRow { row ->
                val routeId = row["route_id"].orEmpty()
                if (routeId in candidateRouteIds) {
                    tripMetaById[row["trip_id"].orEmpty()] = TripMeta(
                        routeId = routeId,
                        serviceId = row["service_id"].orEmpty(),
                        headsign = row["trip_headsign"].orEmpty(),
                    )
                }
            }
        }

        // 4) The one necessary full pass over stop_times.txt: keep only events for trips we
        // already know we care about, at stops we already know we care about.
        val eventsByTrip = HashMap<String, MutableList<StopEvent>>()
        forEachStopTimeOf(gtfsDir, tripMetaById.keys) { row ->
            run {
                val tripId = row["trip_id"].orEmpty()
                if (tripMetaById.containsKey(tripId)) {
                    val stationId = stationIdForStop[row["stop_id"].orEmpty()]
                    if (stationId != null && stationId in interestingStationIds) {
                        eventsByTrip.getOrPut(tripId) { mutableListOf() } += StopEvent(
                            stationId = stationId,
                            stopSequence = row["stop_sequence"]?.toIntOrNull() ?: 0,
                            arrival = GtfsTime.parse(row["arrival_time"].orEmpty()),
                            departure = GtfsTime.parse(row["departure_time"].orEmpty()),
                        )
                    }
                }
            }
        }

        // 5) Resolve candidates per leg: a trip qualifies if it visits the board stop strictly
        // before the alight stop, in stop_sequence order.
        val candidatesByLeg = legs.associateWith { leg ->
            val legRouteIds = routeIdsByLeg[leg].orEmpty()
            buildList {
                for ((tripId, meta) in tripMetaById) {
                    if (meta.routeId !in legRouteIds) continue
                    val events = eventsByTrip[tripId] ?: continue
                    val boardEvent = events.firstOrNull { it.stationId == leg.boardStopId }
                    val alightEvent = events.firstOrNull { it.stationId == leg.alightStopId }
                    if (boardEvent != null && alightEvent != null && boardEvent.stopSequence < alightEvent.stopSequence) {
                        add(
                            LegTripCandidate(
                                tripId = tripId,
                                serviceId = meta.serviceId,
                                headsign = meta.headsign,
                                boardDeparture = boardEvent.departure,
                                alightArrival = alightEvent.arrival,
                                lineShortName = shortNameByRouteId[meta.routeId].orEmpty(),
                            ),
                        )
                    }
                }
            }
        }

        GtfsImportResult(candidatesByLeg, unmatchedLines)
    }

    /**
     * Resolves the full stop-by-stop path (every real station the trip calls at, board through
     * alight inclusive, in visiting order) for a small set of specific trips - e.g. the exact
     * trips a [de.mvvroute.app.domain.model.RouteEstimate] actually picked, for the map view. A
     * single targeted pass over stop_times.txt keyed on [queries]' trip ids; nothing here assumes
     * the trip ids came from the same route, so the caller can batch across every leg at once.
     */
    suspend fun readTripStopSequence(gtfsDir: File, queries: List<TripStopQuery>): Map<TripStopQuery, List<TripStopCall>> =
        withContext(Dispatchers.IO) {
            if (queries.isEmpty()) return@withContext emptyMap()
            val tripIds = queries.map { it.tripId }.toSet()

            val stationIdForStop = HashMap<String, String>()
            reader(gtfsDir, "stops.txt").use { table ->
                table.forEachRow { row ->
                    val stopId = row["stop_id"].orEmpty()
                    val parent = row["parent_station"].orEmpty()
                    stationIdForStop[stopId] = parent.ifEmpty { stopId }
                }
            }

            val eventsByTrip = HashMap<String, MutableList<StopEvent>>()
            forEachStopTimeOf(gtfsDir, tripIds) { row ->
                run {
                    val tripId = row["trip_id"].orEmpty()
                    if (tripId in tripIds) {
                        val stationId = stationIdForStop[row["stop_id"].orEmpty()] ?: return@forEachStopTimeOf
                        eventsByTrip.getOrPut(tripId) { mutableListOf() } += StopEvent(
                            stationId = stationId,
                            stopSequence = row["stop_sequence"]?.toIntOrNull() ?: 0,
                            arrival = GtfsTime.parse(row["arrival_time"].orEmpty()),
                            departure = GtfsTime.parse(row["departure_time"].orEmpty()),
                        )
                    }
                }
            }

            queries.associateWith { query ->
                val events = eventsByTrip[query.tripId]?.sortedBy { it.stopSequence }.orEmpty()
                val boardSequence = events.firstOrNull { it.stationId == query.boardStationId }?.stopSequence
                val alightSequence = events.firstOrNull { it.stationId == query.alightStationId }?.stopSequence
                if (boardSequence == null || alightSequence == null || boardSequence > alightSequence) {
                    emptyList()
                } else {
                    events.filter { it.stopSequence in boardSequence..alightSequence }
                        // Collapse adjacent duplicates (e.g. a platform change mapped to the same
                        // parent station twice in a row).
                        .fold(mutableListOf()) { calls, event ->
                            if (calls.lastOrNull()?.stationId != event.stationId) {
                                calls += TripStopCall(
                                    stationId = event.stationId,
                                    arrivalSeconds = event.arrival.secondsSinceServiceDayStart,
                                    departureSeconds = event.departure.secondsSinceServiceDayStart,
                                )
                            }
                            calls
                        }
                }
            }
        }

    /**
     * GTFS `route_type` for each of [tripIds]' routes - e.g. to tell a bus leg (road-routable; see
     * [ROAD_BASED_GTFS_ROUTE_TYPES]) from a rail/tram one for the map view. Trips with no match
     * (not found, or a route with no parseable route_type) are simply absent from the result.
     */
    suspend fun readRouteTypes(gtfsDir: File, tripIds: Set<String>): Map<String, Int> =
        readRouteInfo(gtfsDir, tripIds).mapNotNull { (trip, info) -> info.routeType?.let { trip to it } }.toMap()

    /** Each trip's route type and line short name, e.g. to learn which S line an "any S-Bahn" leg really took. */
    suspend fun readRouteInfo(gtfsDir: File, tripIds: Set<String>): Map<String, TripRouteInfo> = withContext(Dispatchers.IO) {
        if (tripIds.isEmpty()) return@withContext emptyMap()

        val routeIdByTrip = HashMap<String, String>()
        reader(gtfsDir, "trips.txt").use { table ->
            table.forEachRow { row ->
                val tripId = row["trip_id"].orEmpty()
                if (tripId in tripIds) {
                    routeIdByTrip[tripId] = row["route_id"].orEmpty()
                }
            }
        }

        val infoByRoute = HashMap<String, TripRouteInfo>()
        reader(gtfsDir, "routes.txt").use { table ->
            table.forEachRow { row ->
                infoByRoute[row["route_id"].orEmpty()] = TripRouteInfo(
                    routeType = row["route_type"]?.toIntOrNull(),
                    lineShortName = row["route_short_name"].orEmpty(),
                )
            }
        }

        routeIdByTrip.mapNotNull { (tripId, routeId) -> infoByRoute[routeId]?.let { tripId to it } }.toMap()
    }

    /**
     * Every scheduled hop (trip, consecutive stop pair) whose service runs on [date], network-wide -
     * the input the Connection Scan Algorithm needs to plan a journey when the caller hasn't
     * specified a route themselves. Unlike [importLegCandidates] this isn't limited to a few
     * lines/stops, so every row of stop_times.txt is inspected (though most are discarded as soon
     * as their trip is known not to run on [date], before any per-stop work).
     */
    suspend fun buildConnectionsForDate(
        gtfsDir: File,
        date: LocalDate,
        calendar: ServiceCalendar,
    ): List<Connection> = withContext(Dispatchers.IO) {
        val stationIdForStop = HashMap<String, String>()
        reader(gtfsDir, "stops.txt").use { table ->
            table.forEachRow { row ->
                val stopId = row["stop_id"].orEmpty()
                val parent = row["parent_station"].orEmpty()
                stationIdForStop[stopId] = parent.ifEmpty { stopId }
            }
        }

        val shortNameByRouteId = HashMap<String, String>()
        reader(gtfsDir, "routes.txt").use { table ->
            table.forEachRow { row ->
                shortNameByRouteId[row["route_id"].orEmpty()] = row["route_short_name"].orEmpty()
            }
        }

        // Only trips whose service actually runs on `date` are worth carrying through the big file.
        val lineByActiveTrip = HashMap<String, String>()
        reader(gtfsDir, "trips.txt").use { table ->
            table.forEachRow { row ->
                val serviceId = row["service_id"].orEmpty()
                if (calendar.isActiveOn(serviceId, date)) {
                    val shortName = shortNameByRouteId[row["route_id"].orEmpty()]
                    if (!shortName.isNullOrEmpty()) {
                        lineByActiveTrip[row["trip_id"].orEmpty()] = shortName
                    }
                }
            }
        }

        val rowsByTrip = HashMap<String, MutableList<StopEvent>>()
        reader(gtfsDir, "stop_times.txt").use { table ->
            table.forEachRow { row ->
                val tripId = row["trip_id"].orEmpty()
                if (lineByActiveTrip.containsKey(tripId)) {
                    val stationId = stationIdForStop[row["stop_id"].orEmpty()] ?: return@forEachRow
                    rowsByTrip.getOrPut(tripId) { mutableListOf() } += StopEvent(
                        stationId = stationId,
                        stopSequence = row["stop_sequence"]?.toIntOrNull() ?: 0,
                        arrival = GtfsTime.parse(row["arrival_time"].orEmpty()),
                        departure = GtfsTime.parse(row["departure_time"].orEmpty()),
                    )
                }
            }
        }

        val connections = mutableListOf<Connection>()
        for ((tripId, events) in rowsByTrip) {
            val sortedEvents = events.sortedBy { it.stopSequence }
            val line = lineByActiveTrip.getValue(tripId)
            for (i in 0 until sortedEvents.size - 1) {
                connections += Connection(
                    tripId = tripId,
                    lineShortName = line,
                    fromStationId = sortedEvents[i].stationId,
                    toStationId = sortedEvents[i + 1].stationId,
                    departureSeconds = sortedEvents[i].departure.secondsSinceServiceDayStart,
                    arrivalSeconds = sortedEvents[i + 1].arrival.secondsSinceServiceDayStart,
                )
            }
        }
        connections
    }

    /**
     * Same as [buildConnectionsForDate], but covers [date] plus the overflow of [date]'s previous
     * day's late-night trips (GTFS hours >= 24, which already land in [date]'s early-morning
     * window) in a single pass over stop_times.txt, instead of the two full passes that calling
     * [buildConnectionsForDate] twice would cost - this is the ~260MB file, so that's the
     * difference between one slow parse and two.
     */
    suspend fun buildConnectionsForPlanning(
        gtfsDir: File,
        date: LocalDate,
        calendar: ServiceCalendar,
    ): List<Connection> = withContext(Dispatchers.IO) {
        val yesterday = date.minusDays(1)

        val stationIdForStop = HashMap<String, String>()
        reader(gtfsDir, "stops.txt").use { table ->
            table.forEachRow { row ->
                val stopId = row["stop_id"].orEmpty()
                val parent = row["parent_station"].orEmpty()
                stationIdForStop[stopId] = parent.ifEmpty { stopId }
            }
        }

        val shortNameByRouteId = HashMap<String, String>()
        reader(gtfsDir, "routes.txt").use { table ->
            table.forEachRow { row ->
                shortNameByRouteId[row["route_id"].orEmpty()] = row["route_short_name"].orEmpty()
            }
        }

        // true = trip runs on `date` itself (keep every connection); false = trip only ran
        // yesterday (keep just the overflow connections departing at/after 24:00:00).
        val tripInfo = HashMap<String, Pair<String, Boolean>>() // tripId -> (lineShortName, isToday)
        reader(gtfsDir, "trips.txt").use { table ->
            table.forEachRow { row ->
                val serviceId = row["service_id"].orEmpty()
                val isToday = calendar.isActiveOn(serviceId, date)
                val isYesterday = !isToday && calendar.isActiveOn(serviceId, yesterday)
                if (isToday || isYesterday) {
                    val shortName = shortNameByRouteId[row["route_id"].orEmpty()]
                    if (!shortName.isNullOrEmpty()) {
                        tripInfo[row["trip_id"].orEmpty()] = shortName to isToday
                    }
                }
            }
        }

        val rowsByTrip = HashMap<String, MutableList<StopEvent>>()
        reader(gtfsDir, "stop_times.txt").use { table ->
            table.forEachRow { row ->
                val tripId = row["trip_id"].orEmpty()
                if (tripInfo.containsKey(tripId)) {
                    val stationId = stationIdForStop[row["stop_id"].orEmpty()] ?: return@forEachRow
                    rowsByTrip.getOrPut(tripId) { mutableListOf() } += StopEvent(
                        stationId = stationId,
                        stopSequence = row["stop_sequence"]?.toIntOrNull() ?: 0,
                        arrival = GtfsTime.parse(row["arrival_time"].orEmpty()),
                        departure = GtfsTime.parse(row["departure_time"].orEmpty()),
                    )
                }
            }
        }

        val connections = mutableListOf<Connection>()
        for ((tripId, events) in rowsByTrip) {
            val sortedEvents = events.sortedBy { it.stopSequence }
            val (line, isToday) = tripInfo.getValue(tripId)
            for (i in 0 until sortedEvents.size - 1) {
                val departureSeconds = sortedEvents[i].departure.secondsSinceServiceDayStart
                if (!isToday && departureSeconds < SECONDS_PER_DAY) continue
                connections += Connection(
                    tripId = tripId,
                    lineShortName = line,
                    fromStationId = sortedEvents[i].stationId,
                    toStationId = sortedEvents[i + 1].stationId,
                    departureSeconds = departureSeconds,
                    arrivalSeconds = sortedEvents[i + 1].arrival.secondsSinceServiceDayStart,
                )
            }
        }
        connections
    }

    /**
     * Walking transfers between nearby stations that have different IDs, such as an U-Bahn
     * station and the bus stop at one of its exits that carries another name. Straight-line
     * distance at [TRANSFER_WALK_METRES_PER_SECOND], plus the router's usual change buffer.
     * Keyed by the station walked from; each pair appears in both directions.
     */
    suspend fun buildFootpaths(
        gtfsDir: File,
        maxMetres: Double = MAX_FOOTPATH_METRES,
    ): Map<String, List<Footpath>> = withContext(Dispatchers.IO) {
        // A station's own row gives its position; a stop without a parent stands for itself.
        val points = HashMap<String, MapPoint>()
        reader(gtfsDir, "stops.txt").use { table ->
            table.forEachRow { row ->
                if (row["parent_station"].orEmpty().isNotEmpty()) return@forEachRow
                val lat = row["stop_lat"]?.toDoubleOrNull() ?: return@forEachRow
                val lon = row["stop_lon"]?.toDoubleOrNull() ?: return@forEachRow
                points[row["stop_id"].orEmpty()] = MapPoint(lat, lon)
            }
        }

        // Grid cells larger than maxMetres, so every neighbour is in the 3x3 block around a cell.
        val cellDegrees = maxMetres / 111_000.0 * 2
        fun cellOf(p: MapPoint) = Pair(floor(p.lat / cellDegrees).toInt(), floor(p.lon / cellDegrees).toInt())
        val grid = HashMap<Pair<Int, Int>, MutableList<String>>()
        for ((id, p) in points) grid.getOrPut(cellOf(p)) { mutableListOf() } += id

        val footpaths = HashMap<String, MutableList<Footpath>>()
        for ((id, p) in points) {
            val (cy, cx) = cellOf(p)
            for (dy in -1..1) for (dx in -1..1) {
                for (other in grid[Pair(cy + dy, cx + dx)].orEmpty()) {
                    if (other == id) continue
                    val metres = metresBetween(p, points.getValue(other))
                    if (metres > maxMetres) continue
                    val seconds = ceil(metres / TRANSFER_WALK_METRES_PER_SECOND).toInt() +
                        ConnectionScanRouter.MIN_TRANSFER_SECONDS
                    footpaths.getOrPut(id) { mutableListOf() } += Footpath(other, seconds)
                }
            }
        }
        footpaths
    }

    /**
     * Rows of stop_times.txt for just [tripIds], through [StopTimesIndex] so only those trips'
     * bytes are read. Falls back to a full streaming pass if the index can't be built.
     */
    private suspend fun forEachStopTimeOf(gtfsDir: File, tripIds: Set<String>, action: (Map<String, String>) -> Unit) {
        val index = runCatching { StopTimesIndex.forDirectory(gtfsDir) }.getOrNull()
        if (index != null) {
            index.forEachRowOfTrips(tripIds, action)
        } else {
            reader(gtfsDir, "stop_times.txt").use { table -> table.forEachRow(action) }
        }
    }

    /** Builds (or loads) the stop_times index ahead of time, so the first lookup doesn't pay for it. */
    suspend fun warmStopTimesIndex(gtfsDir: File) = withContext(Dispatchers.IO) {
        runCatching { StopTimesIndex.forDirectory(gtfsDir) }
        Unit
    }

    private fun reader(gtfsDir: File, fileName: String): GtfsTableReader =
        GtfsTableReader(InputStreamReader(FileInputStream(File(gtfsDir, fileName)), Charsets.UTF_8))
}
