package de.mvvroute.app.domain.model

data class MapPoint(val lat: Double, val lon: Double)

data class MapStop(val name: String, val point: MapPoint)

/**
 * A straight line between one leg's board and alight stop, for drawing on a map. The MVV GTFS
 * feed carries no shapes.txt data (no route geometry at all - verified empty), so this is the
 * most accurate line that can be drawn from the data available: "as the crow flies" between
 * stops, not the real street/rail path a full shapes-aware renderer (like the official app) shows.
 */
data class RouteMapSegment(val lineShortName: String, val from: MapPoint, val to: MapPoint)

data class RouteMapData(val segments: List<RouteMapSegment>, val stops: List<MapStop>)
