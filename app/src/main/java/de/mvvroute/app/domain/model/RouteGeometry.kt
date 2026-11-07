package de.mvvroute.app.domain.model

/**
 * Turns the raw ways of an OpenStreetMap public-transport route relation into the stretch of line
 * a single leg actually rides.
 *
 * OSM is the only source that has this: the MVV GTFS feed's `shapes.txt` is empty, and a road
 * router can only follow roads - fine for a bus, meaningless for a U-Bahn in a tunnel. A route
 * relation carries the real alignment for every mode.
 *
 * Relation members come as separate ways that are usually, but not reliably, in travel order and
 * orientation, so they have to be stitched before anything can be sliced out of them.
 */
object RouteGeometry {

    /** A stop further than this from the stitched line is treated as not being on it at all. */
    private const val MAX_STOP_SNAP_METRES = 400.0

    /**
     * Joins [ways] end-to-end into one path, reversing individual ways where needed. Starts from
     * the first way and repeatedly attaches whichever remaining way begins or ends nearest the
     * current tail. Returns an empty list if there's nothing usable.
     */
    fun stitchWays(ways: List<List<MapPoint>>): List<MapPoint> {
        val usable = ways.filter { it.size >= 2 }.toMutableList()
        if (usable.isEmpty()) return emptyList()

        val path = usable.removeAt(0).toMutableList()
        while (usable.isNotEmpty()) {
            val tail = path.last()
            // Pick the nearest remaining end, so a relation listing its ways out of order (or with
            // one drawn backwards) still stitches into a single continuous line.
            val best = usable.minByOrNull { way ->
                minOf(metresBetween(tail, way.first()), metresBetween(tail, way.last()))
            } ?: break

            usable.remove(best)
            val oriented = if (metresBetween(tail, best.first()) <= metresBetween(tail, best.last())) {
                best
            } else {
                best.reversed()
            }
            // Drop the duplicated joint where the ways already share an endpoint.
            path += if (metresBetween(path.last(), oriented.first()) < 1.0) oriented.drop(1) else oriented
        }
        return path
    }

    /**
     * The stretch of [path] running between the first and last of [stops], in travel order.
     *
     * Each stop is snapped to its nearest point on the line; the slice runs between the outermost
     * two, reversed when the line is drawn against the direction of travel. Returns null when the
     * stops don't sit on this path (wrong line, wrong branch, or a relation that doesn't actually
     * cover them) - the caller is expected to fall back rather than draw something wrong.
     */
    fun sliceBetweenStops(path: List<MapPoint>, stops: List<MapPoint>): List<MapPoint>? {
        if (path.size < 2 || stops.size < 2) return null

        val firstIndex = nearestIndexOnPath(path, stops.first()) ?: return null
        val lastIndex = nearestIndexOnPath(path, stops.last()) ?: return null
        if (firstIndex == lastIndex) return null

        val slice = if (firstIndex < lastIndex) {
            path.subList(firstIndex, lastIndex + 1)
        } else {
            path.subList(lastIndex, firstIndex + 1).reversed()
        }
        return slice.takeIf { it.size >= 2 }
    }

    /** Index of the point on [path] closest to [stop], or null if nothing is near enough to count. */
    private fun nearestIndexOnPath(path: List<MapPoint>, stop: MapPoint): Int? {
        var bestIndex = -1
        var bestDistance = Double.MAX_VALUE
        path.forEachIndexed { index, point ->
            val distance = metresBetween(point, stop)
            if (distance < bestDistance) {
                bestDistance = distance
                bestIndex = index
            }
        }
        return bestIndex.takeIf { it >= 0 && bestDistance <= MAX_STOP_SNAP_METRES }
    }

    /**
     * How well a candidate relation's [path] covers [stops] - the worst distance from any stop to
     * the line, or null if any stop is off it entirely. Lower is better; used to choose between
     * the several relations a line ref returns (directions, branches, variants).
     */
    fun worstStopDistanceMetres(path: List<MapPoint>, stops: List<MapPoint>): Double? {
        if (path.isEmpty() || stops.isEmpty()) return null
        var worst = 0.0
        for (stop in stops) {
            val nearest = path.minOf { metresBetween(it, stop) }
            if (nearest > MAX_STOP_SNAP_METRES) return null
            if (nearest > worst) worst = nearest
        }
        return worst
    }

    /** Decodes a Google encoded polyline (precision 5), the format MVG's route planner returns. */
    /**
     * A walking path made to meet the line and the address it connects: the stretch before the
     * path's closest approach to [from] is cut off (a walker router can start at a station's
     * centre, out in the road, and double back), likewise after its closest approach to [to],
     * and [from]/[to] become its exact ends. Without a usable path it's the straight line.
     */
    fun connectWalk(path: List<MapPoint>, from: MapPoint, to: MapPoint): List<MapPoint> {
        if (path.size < 2) return listOf(from, to)
        val startIndex = path.indices.minBy { metresBetween(path[it], from) }
        val endIndex = (startIndex until path.size).minBy { metresBetween(path[it], to) }
        val middle = path.subList(startIndex, endIndex + 1)
        return buildList {
            add(from)
            for (point in middle) if (metresBetween(point, last()) > 0.5) add(point)
            if (metresBetween(to, last()) > 0.5) add(to) else set(lastIndex, to)
        }
    }

    fun decodePolyline(encoded: String): List<MapPoint> {
        val points = mutableListOf<MapPoint>()
        var index = 0
        var lat = 0
        var lon = 0
        while (index < encoded.length) {
            for (axis in 0..1) {
                var shift = 0
                var result = 0
                while (true) {
                    if (index >= encoded.length) return points
                    val b = encoded[index++].code - 63
                    result = result or ((b and 0x1f) shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                val delta = if (result and 1 != 0) (result shr 1).inv() else result shr 1
                if (axis == 0) lat += delta else lon += delta
            }
            points += MapPoint(lat / 1e5, lon / 1e5)
        }
        return points
    }

    /**
     * The closest point on [path] to [point] - on the line between vertices, not just at them -
     * or null if the path never comes within [maxMetres]. Used to put a station's dot on the
     * track: the timetable's station coordinate is the middle of the whole station complex,
     * which can sit a few hundred metres from the platform.
     */
    fun snapToPath(point: MapPoint, path: List<MapPoint>, maxMetres: Double = 350.0): MapPoint? {
        if (path.size < 2) return null
        // Local flat projection in metres around the point; plenty accurate at city scale.
        val metresPerDegLat = 111_320.0
        val metresPerDegLon = 111_320.0 * kotlin.math.cos(Math.toRadians(point.lat))
        fun x(p: MapPoint) = (p.lon - point.lon) * metresPerDegLon
        fun y(p: MapPoint) = (p.lat - point.lat) * metresPerDegLat

        var best: MapPoint? = null
        var bestDistanceSq = maxMetres * maxMetres
        for (i in 0 until path.size - 1) {
            val ax = x(path[i]); val ay = y(path[i])
            val bx = x(path[i + 1]); val by = y(path[i + 1])
            val dx = bx - ax; val dy = by - ay
            val lengthSq = dx * dx + dy * dy
            val t = if (lengthSq == 0.0) 0.0 else ((-ax * dx - ay * dy) / lengthSq).coerceIn(0.0, 1.0)
            val px = ax + t * dx; val py = ay + t * dy
            val distanceSq = px * px + py * py
            if (distanceSq <= bestDistanceSq) {
                bestDistanceSq = distanceSq
                best = MapPoint(point.lat + py / metresPerDegLat, point.lon + px / metresPerDegLon)
            }
        }
        return best
    }
}
