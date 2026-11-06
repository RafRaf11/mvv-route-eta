package de.mvvroute.app.data.routing

import de.mvvroute.app.domain.model.MapPoint
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OverpassRouteClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OverpassRouteClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OverpassRouteClient(baseUrls = listOf(server.url("/api/interpreter").toString()))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    /** A relation whose single way runs straight north through the given latitudes. */
    private fun relationJson(lats: List<Double>, lon: Double = 11.580, extraMembers: String = ""): String {
        val geometry = lats.joinToString(",") { """{"lat":$it,"lon":$lon}""" }
        return """
            {"elements":[{"type":"relation","members":[$extraMembers{"type":"way","role":"","geometry":[$geometry]}]}]}
        """.trimIndent()
    }

    @Test
    fun `returns the stretch of the relation between the leg's stops`() = runTest {
        val lats = (0..9).map { 48.100 + it * 0.001 }
        server.enqueue(MockResponse().setBody(relationJson(lats)).setHeader("Content-Type", "application/json"))

        val alignment = client.alignmentFor("U6", listOf(MapPoint(48.102, 11.580), MapPoint(48.106, 11.580)))!!

        // Compared with a tolerance because the fixture's own latitudes are built by repeated
        // addition, which doesn't land exactly on the round values asserted here.
        assertEquals(48.102, alignment.first().lat, 1e-6)
        assertEquals(48.106, alignment.last().lat, 1e-6)
        // The real alignment carries the shape between the stops, not just the two endpoints.
        assertTrue(alignment.size > 2)
    }

    @Test
    fun `posts an Overpass query naming the requested line`() = runTest {
        server.enqueue(MockResponse().setBody(relationJson(listOf(48.100, 48.101, 48.102))))

        client.alignmentFor("U6", listOf(MapPoint(48.100, 11.580), MapPoint(48.102, 11.580)))

        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("U6"))
        assertTrue(body.contains("relation"))
    }

    @Test
    fun `ignores stop and platform members when building the alignment`() = runTest {
        val lats = (0..9).map { 48.100 + it * 0.001 }
        // A platform node far off the line - including it would wreck the geometry.
        val platform = """{"type":"way","role":"platform","geometry":[{"lat":48.300,"lon":11.900}]},"""
        server.enqueue(MockResponse().setBody(relationJson(lats, extraMembers = platform)))

        val alignment = client.alignmentFor("U6", listOf(MapPoint(48.102, 11.580), MapPoint(48.106, 11.580)))!!

        assertTrue(alignment.none { it.lat > 48.2 })
    }

    @Test
    fun `picks the relation that passes closest to the leg's stops`() = runTest {
        val onLine = (0..9).joinToString(",") { """{"lat":${48.100 + it * 0.001},"lon":11.580}""" }
        // A same-ref relation on a different branch, a few hundred metres east.
        val otherBranch = (0..9).joinToString(",") { """{"lat":${48.100 + it * 0.001},"lon":11.585}""" }
        server.enqueue(
            MockResponse().setBody(
                """
                {"elements":[
                  {"type":"relation","members":[{"type":"way","role":"","geometry":[$otherBranch]}]},
                  {"type":"relation","members":[{"type":"way","role":"","geometry":[$onLine]}]}
                ]}
                """.trimIndent(),
            ),
        )

        val alignment = client.alignmentFor("U6", listOf(MapPoint(48.102, 11.580), MapPoint(48.106, 11.580)))!!

        assertTrue("expected the branch the stops actually sit on", alignment.all { it.lon == 11.580 })
    }

    @Test
    fun `returns null when no relation covers the stops`() = runTest {
        // A relation for this ref exists, but nowhere near this leg.
        server.enqueue(MockResponse().setBody(relationJson(listOf(48.900, 48.901, 48.902), lon = 12.5)))

        val alignment = client.alignmentFor("U6", listOf(MapPoint(48.102, 11.580), MapPoint(48.106, 11.580)))

        assertNull(alignment)
    }

    @Test
    fun `returns null on a server error`() = runTest {
        server.enqueue(MockResponse().setResponseCode(504))
        assertNull(client.alignmentFor("U6", listOf(MapPoint(48.1, 11.58), MapPoint(48.2, 11.58))))
    }

    @Test
    fun `returns null for a blank line or a single stop without calling out`() = runTest {
        assertNull(client.alignmentFor("", listOf(MapPoint(48.1, 11.58), MapPoint(48.2, 11.58))))
        assertNull(client.alignmentFor("U6", listOf(MapPoint(48.1, 11.58))))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `tolerates unknown fields in the response`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {"version":0.6,"generator":"Overpass","elements":[
                  {"type":"relation","id":1,"tags":{"ref":"U6"},"members":[
                    {"type":"way","ref":99,"role":"","geometry":[
                      {"lat":48.100,"lon":11.580},{"lat":48.101,"lon":11.580},{"lat":48.102,"lon":11.580}]}]}]}
                """.trimIndent(),
            ),
        )

        assertNotNull(client.alignmentFor("U6", listOf(MapPoint(48.100, 11.580), MapPoint(48.102, 11.580))))
    }
}
