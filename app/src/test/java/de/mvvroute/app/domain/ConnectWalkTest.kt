package de.mvvroute.app.domain

import de.mvvroute.app.data.mvg.MvgConnection
import de.mvvroute.app.data.mvg.MvgJourneys
import de.mvvroute.app.data.mvg.MvgJson
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.RouteGeometry
import de.mvvroute.app.domain.model.metresBetween
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The walk from a stop to a finish address must meet the drawn line. Recorded case: MVG's
 * walk from the station "Gertrud-Grunow-Straße" starts at the station's centre, out in the road
 * west of where bus 50 actually stops, and doubles back - drawn as-is it hung off the line.
 */
class ConnectWalkTest {
    private val busPlatform = MapPoint(48.182916, 11.596568) // where MVG's bus 50 path ends
    private val address = MapPoint(48.1827036, 11.5971289) // Beispielweg 4

    private fun walkPath(fixture: String): List<MapPoint> {
        val text = javaClass.classLoader!!.getResource("mvg/$fixture")!!.readText()
        return MvgJourneys.walkFrom(MvgJson.decodeFromString<List<MvgConnection>>(text))!!.path
    }

    /** Asked from the station id: starts at the station's centre. */
    private val stationWalk by lazy { walkPath("walk_gertrud_grunow_to_address.json") }

    /** Asked from where the bus line ends - what the map now does. */
    private val platformWalk by lazy { walkPath("walk_platform_to_address.json") }

    @Test
    fun `the recorded walk starts away from the bus platform`() {
        assertTrue(metresBetween(stationWalk.first(), busPlatform) > 30)
    }

    @Test
    fun `a walk asked for from the platform starts there and meets the address`() {
        assertTrue(metresBetween(platformWalk.first(), busPlatform) < 5)
        val walk = RouteGeometry.connectWalk(platformWalk, busPlatform, address)
        assertEquals(busPlatform, walk.first())
        assertEquals(address, walk.last())
        assertTrue(walk.zipWithNext().all { (a, b) -> metresBetween(a, b) < 25 })
    }

    @Test
    fun `a station-centre walk is joined to the platform without its detour`() {
        val stationCentre = stationWalk.first()
        val walk = RouteGeometry.connectWalk(stationWalk, busPlatform, address)
        assertEquals(busPlatform, walk.first())
        assertEquals(address, walk.last())
        // The stretch out in the road around the station's centre is dropped.
        assertTrue(walk.none { metresBetween(it, stationCentre) < 5 })
    }

    @Test
    fun `no walk at all becomes a straight line`() {
        assertEquals(listOf(busPlatform, address), RouteGeometry.connectWalk(emptyList(), busPlatform, address))
    }

    @Test
    fun `a path that already meets both ends is kept as it is`() {
        val path = listOf(MapPoint(48.0, 11.0), MapPoint(48.001, 11.0), MapPoint(48.002, 11.0))
        assertEquals(path, RouteGeometry.connectWalk(path, path.first(), path.last()))
    }
}
