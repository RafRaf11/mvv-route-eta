package de.mvvroute.app.data.repository

import de.mvvroute.app.data.gtfs.StationStop
import de.mvvroute.app.data.mvg.MvgLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankingTest {

    private fun stop(id: String, name: String) = StationStop(id, name, 48.0, 11.0)

    private val munichMarienplatz = stop("de:09162:2", "Marienplatz")
    private val marienplatzStops = listOf(
        stop("de:09187:100", "Bad Aibling, Marienplatz"),
        stop("de:09177:200", "Dorfen, Marienplatz"),
        stop("de:09175:300", "Ebersberg, Marienplatz"),
        stop("de:09178:400", "Freising, Marienplatz"),
        munichMarienplatz,
    )

    @Test
    fun `Munich's Marienplatz comes before other towns' Marienplatz`() {
        val ranked = SearchRanking.rankStations(marienplatzStops, "marienplatz")
        assertEquals(munichMarienplatz, ranked.first())
        // The quick search keeps four stations once addresses arrive: Munich's must be among them.
        assertTrue(munichMarienplatz in ranked.take(4))
    }

    @Test
    fun `a stop that starts with what was typed beats one that only contains it`() {
        val stops = listOf(stop("de:09162:9", "Am Marienplatzl"), stop("de:09162:2", "Marienplatz"), stop("de:09162:8", "Hauptbahnhof"))
        assertEquals(listOf("Marienplatz", "Am Marienplatzl"), SearchRanking.rankStations(stops, "marienpl").map { it.name })
    }

    @Test
    fun `typing the town finds that town's stop first`() {
        val ranked = SearchRanking.rankStations(marienplatzStops, "Marienplatz Freising")
        assertEquals(listOf("Freising, Marienplatz"), ranked.map { it.name })
        assertEquals("Freising, Marienplatz", SearchRanking.rankStations(marienplatzStops, "freising, marienpl").single().name)
    }

    @Test
    fun `an exact name wins even from another town, then Munich at the same match`() {
        val stops = listOf(stop("de:09162:50", "Freisinger Landstraße"), stop("de:09178:1", "Freising"), stop("de:09178:400", "Freising, Marienplatz"))
        assertEquals(listOf("Freising", "Freisinger Landstraße", "Freising, Marienplatz"), SearchRanking.rankStations(stops, "freising").map { it.name })
    }

    @Test
    fun `the database is asked for the longest word, and a missing word drops the stop`() {
        assertEquals("marienplatz", SearchRanking.databaseWord("Freising, Marienplatz"))
        assertNull(SearchRanking.matchQuality("Dorfen, Marienplatz", "freising marienplatz"))
    }

    private fun address(name: String, place: String, lat: Double, lon: Double) =
        MvgLocation(name = name, place = place, latitude = lat, longitude = lon, type = "ADDRESS")

    private val munich = address("Hauptstraße 1", "München", 48.14, 11.58)
    private val garching = address("Hauptstraße 1", "Garching b. München", 48.25, 11.65)
    private val landshut = address("Hauptstraße 1", "Landshut", 48.54, 12.15)

    @Test
    fun `Munich addresses first, and nothing outside the MVV area unless a town was typed`() {
        assertEquals(listOf(munich, garching), SearchRanking.rankAddresses(listOf(garching, landshut, munich), narrowed = false))
        assertEquals(listOf(garching, landshut), SearchRanking.rankAddresses(listOf(garching, landshut), narrowed = true))
    }

    @Test
    fun `the MVV area reaches Freising but not Landshut`() {
        assertTrue(SearchRanking.inMvvArea(address("x", "Freising", 48.40, 11.74)))
        assertFalse(SearchRanking.inMvvArea(landshut))
    }
}
