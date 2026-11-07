package de.mvvroute.app.domain.model

data class MapPoint(val lat: Double, val lon: Double)

data class MapStop(val name: String, val point: MapPoint)

/**
 * One leg's path for drawing on a map, as a sequence of straight hops through every real stop the
 * chosen trip calls at between board and alight (inclusive) - not just its two endpoints. The MVV
 * GTFS feed carries no shapes.txt data (no route geometry at all - verified empty), so this is the
 * most accurate line that can be drawn from the data available: straight segments stop-to-stop,
 * not the real street/rail curve a full shapes-aware renderer (like the official app) shows.
 */
data class RouteMapSegment(
    val lineShortName: String,
    val points: List<MapPoint>,
    /** Which of the estimate's legs this draws; -1 when unknown. */
    val legIndex: Int = -1,
)

/** Where a change between legs is walked: the dotted line on the map, the way the official app shows it. */
data class RouteMapWalk(val points: List<MapPoint>)

data class RouteMapData(
    val segments: List<RouteMapSegment>,
    val stops: List<MapStop>,
    val walks: List<RouteMapWalk> = emptyList(),
)
