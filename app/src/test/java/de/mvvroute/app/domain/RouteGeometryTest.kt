package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.RouteGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteGeometryTest {

    // A straight north-south line of points roughly 110m apart (0.001 degrees of latitude).
    private fun northSouth(count: Int, startLat: Double = 48.100) =
        (0 until count).map { MapPoint(startLat + it * 0.001, 11.580) }

    @Test
    fun `stitching a single way returns it unchanged`() {
        val way = northSouth(3)
        assertEquals(way, RouteGeometry.stitchWays(listOf(way)))
    }

    @Test
    fun `ways are joined end to end without duplicating the shared joint`() {
        val first = listOf(MapPoint(48.100, 11.580), MapPoint(48.101, 11.580))
        val second = listOf(MapPoint(48.101, 11.580), MapPoint(48.102, 11.580))

        val stitched = RouteGeometry.stitchWays(listOf(first, second))

        assertEquals(3, stitched.size)
        assertEquals(MapPoint(48.100, 11.580), stitched.first())
        assertEquals(MapPoint(48.102, 11.580), stitched.last())
    }

    @Test
    fun `a way drawn backwards is reversed before being joined`() {
        val first = listOf(MapPoint(48.100, 11.580), MapPoint(48.101, 11.580))
        // Same stretch onward, but listed against the direction of travel.
        val reversedSecond = listOf(MapPoint(48.102, 11.580), MapPoint(48.101, 11.580))

        val stitched = RouteGeometry.stitchWays(listOf(first, reversedSecond))

        assertEquals(MapPoint(48.100, 11.580), stitched.first())
        assertEquals(MapPoint(48.102, 11.580), stitched.last())
    }

    @Test
    fun `ways listed out of order are still stitched into one line`() {
        val a = listOf(MapPoint(48.100, 11.580), MapPoint(48.101, 11.580))
        val b = listOf(MapPoint(48.101, 11.580), MapPoint(48.102, 11.580))
        val c = listOf(MapPoint(48.102, 11.580), MapPoint(48.103, 11.580))

        val stitched = RouteGeometry.stitchWays(listOf(a, c, b))

        assertEquals(MapPoint(48.100, 11.580), stitched.first())
        assertEquals(MapPoint(48.103, 11.580), stitched.last())
        assertEquals(4, stitched.size)
    }

    @Test
    fun `degenerate ways are ignored`() {
        assertTrue(RouteGeometry.stitchWays(listOf(emptyList(), listOf(MapPoint(48.1, 11.5)))).isEmpty())
    }

    @Test
    fun `slicing returns only the stretch between the outer stops`() {
        val path = northSouth(10)
        // Board at the 3rd point, alight at the 7th.
        val stops = listOf(path[2], path[6])

        val slice = RouteGeometry.sliceBetweenStops(path, stops)!!

        assertEquals(path[2], slice.first())
        assertEquals(path[6], slice.last())
        assertEquals(5, slice.size)
    }

    @Test
    fun `slicing reverses when the line runs against the direction of travel`() {
        val path = northSouth(10)
        // Riding southbound, against the way the relation is drawn.
        val stops = listOf(path[7], path[1])

        val slice = RouteGeometry.sliceBetweenStops(path, stops)!!

        assertEquals(path[7], slice.first())
        assertEquals(path[1], slice.last())
    }

    @Test
    fun `slicing snaps stops that sit slightly off the line`() {
        val path = northSouth(10)
        // Platform coordinates are rarely exactly on the track centreline.
        val stops = listOf(
            MapPoint(path[2].lat, path[2].lon + 0.0005),
            MapPoint(path[6].lat, path[6].lon - 0.0005),
        )

        assertNotNull(RouteGeometry.sliceBetweenStops(path, stops))
    }

    @Test
    fun `slicing refuses stops that are nowhere near the line`() {
        val path = northSouth(10)
        // A different part of the city entirely - the wrong relation for this leg.
        val stops = listOf(MapPoint(48.200, 11.700), MapPoint(48.210, 11.710))

        assertNull(RouteGeometry.sliceBetweenStops(path, stops))
    }

    @Test
    fun `coverage is null when any stop is off the line`() {
        val path = northSouth(10)
        val stops = listOf(path[1], MapPoint(48.300, 11.900))

        assertNull(RouteGeometry.worstStopDistanceMetres(path, stops))
    }

    @Test
    fun `coverage prefers the relation that passes closest to every stop`() {
        val onLine = northSouth(10)
        val offset = onLine.map { MapPoint(it.lat, it.lon + 0.002) }
        val stops = listOf(onLine[2], onLine[6])

        val closeCoverage = RouteGeometry.worstStopDistanceMetres(onLine, stops)!!
        val farCoverage = RouteGeometry.worstStopDistanceMetres(offset, stops)!!

        assertTrue("expected the on-line relation to score better", closeCoverage < farCoverage)
    }

    @Test
    fun `decodes a Google encoded polyline`() {
        val points = RouteGeometry.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, points.size)
        assertEquals(38.5, points[0].lat, 1e-9)
        assertEquals(-120.2, points[0].lon, 1e-9)
        assertEquals(40.7, points[1].lat, 1e-9)
        assertEquals(-120.95, points[1].lon, 1e-9)
        assertEquals(43.252, points[2].lat, 1e-9)
        assertEquals(-126.453, points[2].lon, 1e-9)
    }

    @Test
    fun `snaps a station onto the line between vertices`() {
        val path = listOf(MapPoint(48.0, 11.0), MapPoint(48.0, 11.01))
        val snapped = RouteGeometry.snapToPath(MapPoint(48.001, 11.005), path)!!
        assertEquals(48.0, snapped.lat, 1e-6)
        assertEquals(11.005, snapped.lon, 1e-6)
        assertNull(RouteGeometry.snapToPath(MapPoint(48.01, 11.005), path))
    }
}
