package de.mvvroute.app.data.routing

import de.mvvroute.app.domain.model.MapPoint
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OsrmRoutingClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OsrmRoutingClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OsrmRoutingClient(baseUrl = server.url("").toString().trimEnd('/'))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `parses a successful route response into waypoints`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {"code":"Ok","routes":[{"geometry":{"type":"LineString","coordinates":[[11.5,48.1],[11.55,48.12],[11.6,48.2]]}}]}
                """.trimIndent(),
            ).setHeader("Content-Type", "application/json"),
        )

        val result = client.roadRoute(listOf(MapPoint(48.1, 11.5), MapPoint(48.2, 11.6)))

        assertEquals(
            listOf(MapPoint(48.1, 11.5), MapPoint(48.12, 11.55), MapPoint(48.2, 11.6)),
            result,
        )

        val recordedPath = server.takeRequest().path!!
        assertTrue(recordedPath.contains("11.5,48.1;11.6,48.2"))
        assertTrue(recordedPath.contains("geometries=geojson"))
    }

    @Test
    fun `returns null for fewer than two waypoints`() = runTest {
        val result = client.roadRoute(listOf(MapPoint(48.1, 11.5)))
        assertNull(result)
    }

    @Test
    fun `returns null on a non-2xx response`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        val result = client.roadRoute(listOf(MapPoint(48.1, 11.5), MapPoint(48.2, 11.6)))
        assertNull(result)
    }

    @Test
    fun `returns null when OSRM reports no route found`() = runTest {
        server.enqueue(
            MockResponse().setBody("""{"code":"NoRoute","routes":[]}""")
                .setHeader("Content-Type", "application/json"),
        )
        val result = client.roadRoute(listOf(MapPoint(48.1, 11.5), MapPoint(48.2, 11.6)))
        assertNull(result)
    }

    @Test
    fun `tolerates an unknown field being added to the response`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {"code":"Ok","waypoints":[{"somethingNew":1}],"routes":[{"geometry":{"type":"LineString","coordinates":[[11.5,48.1],[11.6,48.2]]},"distance":123.4}]}
                """.trimIndent(),
            ).setHeader("Content-Type", "application/json"),
        )

        val result = client.roadRoute(listOf(MapPoint(48.1, 11.5), MapPoint(48.2, 11.6)))

        assertEquals(listOf(MapPoint(48.1, 11.5), MapPoint(48.2, 11.6)), result)
    }
}
