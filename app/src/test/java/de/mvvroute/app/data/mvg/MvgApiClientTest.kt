package de.mvvroute.app.data.mvg

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The JSON fixtures here are verbatim captures from the real, live
 * www.mvg.de/api/bgw-pt/v3 endpoints (taken November 2026), not invented data - this pins the
 * client to what the unofficial API actually returns.
 */
class MvgApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: MvgApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = MvgApiClient(baseUrl = server.url("/").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `parses a real locations response`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                [{"latitude":48.140027,"longitude":11.561066,"place":"München","name":"Hauptbahnhof (U, Tram)","globalId":"de:09162:6","divaId":6,"hasZoomData":true,"transportTypes":["UBAHN","TRAM"],"aliases":"","tariffZones":"m","type":"STATION"},
                 {"latitude":48.140291,"longitude":11.559602,"place":"München","name":"München Hbf","globalId":"de:09162:100","divaId":100,"hasZoomData":false,"transportTypes":["BAHN","SBAHN","BUS"],"aliases":"","tariffZones":"m","type":"STATION"}]
                """.trimIndent(),
            ).setHeader("Content-Type", "application/json"),
        )

        val results = client.searchStations("Hauptbahnhof")

        assertEquals(2, results.size)
        assertEquals("de:09162:6", results[0].globalId)
        assertEquals("Hauptbahnhof (U, Tram)", results[0].name)
        assertEquals(48.140027, results[0].latitude!!, 0.00001)

        val recordedPath = server.takeRequest().path!!
        assertTrue(recordedPath.contains("locations"))
        assertTrue(recordedPath.contains("query=Hauptbahnhof"))
    }

    @Test
    fun `parses a real departures response including delay`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                [{"plannedDepartureTime":1793807820000,"realtime":true,"delayInMinutes":2,"realtimeDepartureTime":1793807940000,
                  "transportType":"TRAM","label":"19","divaId":"02019","network":"swm","trainType":"","destination":"Berg am Laim Bf.",
                  "cancelled":false,"sev":false,"messages":[],"infos":[],"bannerHash":"","occupancy":"UNKNOWN",
                  "stationGlobalId":"de:09162:6","stopPointGlobalId":"de:09162:6:2:1","lineId":"swm:02019:G:H:016","tripId":"2137000","tripCode":191}]
                """.trimIndent(),
            ).setHeader("Content-Type", "application/json"),
        )

        val results = client.departures("de:09162:6", limit = 5)

        assertEquals(1, results.size)
        val departure = results.single()
        assertEquals("19", departure.label)
        assertEquals("Berg am Laim Bf.", departure.destination)
        assertEquals(2, departure.delayInMinutes)
        assertEquals(1793807820000L, departure.plannedDepartureTime)
        assertEquals(1793807940000L, departure.realtimeDepartureTime)
        assertTrue(departure.realtime)
    }

    @Test(expected = MvgApiException::class)
    fun `a non-2xx response is surfaced as a soft-failable exception`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        client.departures("de:09162:6")
    }

    @Test
    fun `tolerates an unknown field being added to the response`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """[{"plannedDepartureTime":1,"realtime":false,"label":"U3","destination":"X","somethingNew":{"a":1}}]""",
            ).setHeader("Content-Type", "application/json"),
        )

        val results = client.departures("de:09162:6")
        assertEquals(1, results.size)
    }
}
