package de.mvvroute.app.data.mvg

import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules that pair MVG's unofficial live API with the timetable. The journey fixture is a
 * trimmed, real response (Marienplatz -> Laim, two S-Bahn options), so a change in MVG's format
 * shows up here rather than as silently missing live data.
 */
class MvgMatchingTest {
    private val zone: ZoneId = ZoneId.of("Europe/Berlin")
    private val marienplatz = "de:09162:2"
    private val laim = "de:09162:9"

    private val connections: List<MvgConnection> by lazy {
        val text = javaClass.classLoader!!.getResource("mvg/routes_marienplatz_laim.json")!!.readText()
        MvgJson.decodeFromString(text)
    }

    private fun at(hour: Int, minute: Int) = LocalDateTime.of(2026, 11, 6, hour, minute)

    private fun departure(label: String, destination: String, planned: LocalDateTime, delay: Int? = null, realtime: Boolean = true, cancelled: Boolean = false) =
        MvgDeparture(
            plannedDepartureTime = planned.atZone(zone).toInstant().toEpochMilli(),
            delayInMinutes = delay,
            realtime = realtime,
            label = label,
            destination = destination,
            cancelled = cancelled,
        )

    @Test
    fun `real journey response parses with lines, platforms and per-stop delays`() {
        val part = connections.flatMap { it.parts }.first { it.line?.label == "S2" }
        assertEquals(marienplatz, part.from?.stationGlobalId)
        assertEquals(laim, part.to?.stationGlobalId)
        assertTrue(part.realTime)
        assertEquals(2, MvgMatching.stopDelays(part)["de:09162:1"])
        assertEquals(3, MvgMatching.stopDelays(part)["de:09162:100"])
    }

    @Test
    fun `an any-S-Bahn leg takes the part leaving at the scheduled minute`() {
        val s6 = MvgMatching.matchPart(connections, listOf("S-Bahn"), marienplatz, laim, at(23, 27), zone, requireSameDeparture = true)
        assertEquals("S6", s6?.line?.label)
        val s2 = MvgMatching.matchPart(connections, listOf("S-Bahn"), marienplatz, laim, at(23, 24), zone, requireSameDeparture = true)
        assertEquals("S2", s2?.line?.label)
    }

    @Test
    fun `a specific line never matches another line's part`() {
        assertNull(MvgMatching.matchPart(connections, listOf("S6"), marienplatz, laim, at(23, 24), zone, requireSameDeparture = true))
        // Without the exact-departure requirement (map paths), the same line at another time is fine.
        assertNotNull(MvgMatching.matchPart(connections, listOf("S6"), marienplatz, laim, at(23, 24), zone, requireSameDeparture = false))
    }

    @Test
    fun `a part between other stations doesn't match`() {
        assertNull(MvgMatching.matchPart(connections, listOf("S-Bahn"), marienplatz, "de:09162:1", at(23, 24), zone, requireSameDeparture = false))
    }

    @Test
    fun `departure board matches on line and minute, not on destination wording`() {
        val board = listOf(
            departure("S6", "Pasing", at(23, 7), delay = 3),
            departure("U6", "Fröttmaning", at(23, 9), delay = 1),
        )
        // The timetable says "München-Pasing"; MVG says "Pasing". Still the same train.
        val match = MvgMatching.matchDeparture(board, listOf("S6"), "München-Pasing", at(23, 7), zone)
        assertEquals(3, match?.delayInMinutes)
    }

    @Test
    fun `departures more than two minutes away don't count as the same train`() {
        val board = listOf(departure("U6", "Garching", at(23, 12)))
        assertNull(MvgMatching.matchDeparture(board, listOf("U6"), "", at(23, 9), zone))
    }

    @Test
    fun `the destination breaks ties between two trains at the same minute`() {
        val board = listOf(
            departure("S8", "Herrsching", at(23, 4), delay = 5),
            departure("S8", "Flughafen München", at(23, 4), delay = 0),
        )
        val match = MvgMatching.matchDeparture(board, listOf("S8"), "München Flughafen Terminal", at(23, 4), zone)
        assertEquals("Flughafen München", match?.destination)
    }

    @Test
    fun `cancelled departures are still matched, so the caller can skip them`() {
        val board = listOf(departure("U6", "Klinikum Großhadern", at(23, 9), cancelled = true))
        assertTrue(MvgMatching.matchDeparture(board, listOf("U6"), "", at(23, 9), zone)!!.cancelled)
    }

    @Test
    fun `a leg that accepts two lines matches either of them`() {
        val board = listOf(
            departure("150", "Freimann", at(23, 7), delay = 2),
            departure("50", "Freimann", at(23, 15), delay = 4),
        )
        val lines = listOf("50", "150")
        assertEquals(2, MvgMatching.matchDeparture(board, lines, "Freimann", at(23, 7), zone)?.delayInMinutes)
        assertEquals(4, MvgMatching.matchDeparture(board, lines, "Freimann", at(23, 15), zone)?.delayInMinutes)
        // A line the leg doesn't name is still not its train.
        assertNull(MvgMatching.matchDeparture(listOf(departure("51", "Freimann", at(23, 7))), lines, "Freimann", at(23, 7), zone))
    }

    @Test
    fun `the mode filter only applies while every accepted line is the same mode`() {
        assertEquals("UBAHN", MvgMatching.transportTypeFor(listOf("U3", "U6"), null))
        assertEquals("SBAHN", MvgMatching.transportTypeFor(listOf("S-Bahn", "S1"), null))
        // Two buses: no mode is implied by the names, so nothing is filtered either way.
        assertNull(MvgMatching.transportTypeFor(listOf("50", "150"), null))
        // Mixed modes must not filter, or the planner would hide one of the leg's own lines.
        assertNull(MvgMatching.transportTypeFor(listOf("U3", "S1"), null))
    }

    @Test
    fun `place names compare loosely`() {
        assertTrue(MvgMatching.sameDestination("München-Pasing", "Pasing"))
        assertTrue(MvgMatching.sameDestination("Johanneskirchen Bf.", "Johanneskirchen Bf"))
        assertFalse(MvgMatching.sameDestination("Pasing", "Laim"))
        assertFalse(MvgMatching.sameDestination("", "Laim"))
    }

    @Test
    fun `transport types for the journey planner`() {
        assertEquals("UBAHN", MvgMatching.transportTypeFor("U6", null))
        assertEquals("SBAHN", MvgMatching.transportTypeFor("S-Bahn", null))
        assertEquals("SBAHN", MvgMatching.transportTypeFor("S20", 2))
        assertEquals("TRAM", MvgMatching.transportTypeFor("19", 0))
        assertNull(MvgMatching.transportTypeFor("266", 3))
    }

    @Test
    fun `notice text is read from strings and the known object fields`() {
        val json = """["Plain text", {"message": "Verspätung eines vorausfahrenden Zuges", "type": "INCIDENT"}, {"title": "Bauarbeiten"}, {"type": "INFO"}]"""
        val elements = MvgJson.decodeFromString<List<kotlinx.serialization.json.JsonElement>>(json)
        assertEquals(
            listOf("Plain text", "Verspätung eines vorausfahrenden Zuges", "Bauarbeiten"),
            elements.mapNotNull(::mvgNoticeText),
        )
    }

    @Test
    fun `platforms are read whether MVG sends a number or a string`() {
        val elements = MvgJson.decodeFromString<List<kotlinx.serialization.json.JsonElement>>("""[2, "2a", null]""")
        assertEquals(listOf("2", "2a", null), elements.map(::mvgPlatformText))
    }
}
