package de.mvvroute.app.data.mvg

import de.mvvroute.app.data.repository.toEndpoint
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Addresses at either end of a route, read from real MVG responses recorded in November 2026:
 * Musterstraße 12 -> Beispielweg 4, and the walks between those addresses and
 * their nearest stations.
 */
class MvgJourneysTest {
    private val zone: ZoneId = ZoneId.of("Europe/Berlin")

    private inline fun <reified T> fixture(name: String): T =
        MvgJson.decodeFromString(javaClass.classLoader!!.getResource("mvg/$name")!!.readText())

    @Test
    fun `address search results parse without a globalId`() {
        val results = fixture<List<MvgLocation>>("locations_gertrud_grunow.json")
        val station = results.first { it.type == "STATION" }
        val address = results.first { it.type == "ADDRESS" }
        assertEquals("de:09162:448", station.globalId)
        assertEquals("", address.globalId)
        assertEquals("Beispielweg 4", address.name)
        assertNotNull(address.latitude)
    }

    @Test
    fun `an address in Munich becomes an endpoint labelled with just the street`() {
        val address = fixture<List<MvgLocation>>("locations_musterstrasse_12.json").single()
        val endpoint = address.toEndpoint()!!
        assertEquals("Musterstraße 12", endpoint.label)
        assertEquals(48.14549, endpoint.lat, 0.0001)
        assertEquals(11.50182, endpoint.lon, 0.0001)
    }

    @Test
    fun `an address outside Munich keeps its town in the label`() {
        val endpoint = MvgLocation(name = "Bahnhofstraße 1", place = "Freising", latitude = 48.4, longitude = 11.7).toEndpoint()
        assertEquals("Bahnhofstraße 1, Freising", endpoint?.label)
    }

    @Test
    fun `a result without coordinates is no endpoint`() {
        assertNull(MvgLocation(name = "Somewhere").toEndpoint())
    }

    @Test
    fun `walk from an address to a station has duration, distance and a path`() {
        val walk = MvgJourneys.walkFrom(fixture("walk_address_to_laim.json"))!!
        assertEquals(3, walk.minutes)
        assertEquals(259, walk.metres)
        assertTrue(walk.path.size >= 2)
        assertEquals("Musterstraße 12", walk.fromLabel)
    }

    @Test
    fun `the walking journey is picked over MVG's taxi suggestion`() {
        val connections = fixture<List<MvgConnection>>("walk_gertrud_grunow_to_address.json")
        assertTrue(connections.any { c -> c.parts.any { it.line?.transportType == "TAXI" } })
        val walk = MvgJourneys.walkFrom(connections)!!
        assertEquals(1, walk.minutes)
        assertEquals(57, walk.metres)
    }

    @Test
    fun `no walk without a walking-only journey`() {
        assertNull(MvgJourneys.walkFrom(fixture("routes_address_to_address.json")))
        assertNull(MvgJourneys.walkFrom(emptyList()))
    }

    @Test
    fun `address to address journey becomes rides between stations`() {
        val journeys = MvgJourneys.journeysFrom(fixture("routes_address_to_address.json"), zone)
        assertEquals(2, journeys.size)

        val first = journeys.first()
        assertEquals(listOf("S1", "U2", "50"), first.rides.map { it.lineLabel })
        assertEquals("de:09162:9", first.rides[0].boardStationId)
        assertEquals("Laim", first.rides[0].boardStationName)
        assertEquals("de:09162:320", first.rides[0].alightStationId)
        // The change from the U2 to the bus is a walk between two different stations.
        assertEquals("de:09162:750", first.rides[1].alightStationId)
        assertEquals("de:09162:751", first.rides[2].boardStationId)
        assertEquals("de:09162:448", first.rides[2].alightStationId)
        // Door to door: leaving the front door, arriving at the other one.
        assertEquals(LocalDateTime.of(2026, 11, 9, 7, 58), first.departure)
        assertEquals(LocalDateTime.of(2026, 11, 9, 8, 45), first.arrival)

        assertEquals(listOf("S2", "U2", "150"), journeys[1].rides.map { it.lineLabel })
    }

    @Test
    fun `a journey that is only walking or uses a taxi gives no rides`() {
        assertNull(MvgJourneys.journeyFrom(fixture<List<MvgConnection>>("walk_address_to_laim.json").first(), zone))
        val taxi = fixture<List<MvgConnection>>("walk_gertrud_grunow_to_address.json")
            .first { c -> c.parts.any { it.line?.transportType == "TAXI" } }
        assertNull(MvgJourneys.journeyFrom(taxi, zone))
    }

    @Test
    fun `routes url uses coordinates for addresses and ids for stations`() {
        val url = MvgApiClient(baseUrl = "https://example.test/").routesUrl(
            MvgPlace.Coordinate(48.1, 11.5),
            MvgPlace.Station("de:09162:448"),
            "2026-11-09T07:00:00Z",
            listOf("PEDESTRIAN"),
        )
        assertEquals("48.1", url.queryParameter("originLatitude"))
        assertEquals("11.5", url.queryParameter("originLongitude"))
        assertNull(url.queryParameter("originStationGlobalId"))
        assertEquals("de:09162:448", url.queryParameter("destinationStationGlobalId"))
        assertEquals("PEDESTRIAN", url.queryParameter("transportTypes"))
    }

    private val hbfToAltomuenster: MvgConnection by lazy { fixture<List<MvgConnection>>("routes_hbf_altomuenster.json").single() }

    @Test
    fun `a real change between two S2 trains stays two legs`() {
        // Recorded: Hauptbahnhof -> Altomünster changes at Dachau to the branch line's train.
        val journey = MvgJourneys.journeyFrom(hbfToAltomuenster, zone)!!
        assertEquals(listOf("S2", "S2"), journey.rides.map { it.lineLabel })
        assertTrue(journey.rides[0].alightStationName.startsWith("Dachau"))
    }

    @Test
    fun `staying on board through a station makes one leg`() {
        val parts = hbfToAltomuenster.parts.toMutableList()
        val second = parts.indexOfLast { it.line?.label == "S2" }
        parts[second] = parts[second].copy(noChangeRequired = true)
        val journey = MvgJourneys.journeyFrom(MvgConnection(parts), zone)!!
        val ride = journey.rides.single()
        assertEquals("S2", ride.lineLabel)
        assertTrue(ride.boardStationName.startsWith("München Hbf"))
        assertEquals("Altomünster", ride.alightStationName)
    }

    @Test
    fun `staying on board under another line number keeps two legs`() {
        val parts = hbfToAltomuenster.parts.toMutableList()
        val second = parts.indexOfLast { it.line?.label == "S2" }
        parts[second] = parts[second].copy(noChangeRequired = true, line = parts[second].line?.copy(label = "S20"))
        val journey = MvgJourneys.journeyFrom(MvgConnection(parts), zone)!!
        assertEquals(listOf("S2", "S20"), journey.rides.map { it.lineLabel })
    }
}
