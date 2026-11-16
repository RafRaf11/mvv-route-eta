package de.mvvroute.app.data.backup

import de.mvvroute.app.data.backup.RouteBackup.toDomain
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.SavedPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteBackupTest {
    private val route = PreferredRoute(
        id = 12,
        name = "Home to work",
        pinned = true,
        legs = listOf(
            Leg(id = 30, boardStopId = "de:09162:9", boardStopName = "Laim", lineShortName = "S-Bahn", alightStopId = "de:09162:2", alightStopName = "Marienplatz", minTransferMinutes = 2),
            Leg(id = 31, boardStopId = "de:09162:2", boardStopName = "Marienplatz", lineShortName = "U6", alightStopId = "de:09162:1490", alightStopName = "Garching", extraLines = listOf("U3")),
        ),
        start = RouteEndpoint("Home", 48.1455, 11.5018, walkMinutes = 4, walkMetres = 259, walkRouted = true, walkStopId = "de:09162:9"),
    )
    private val home = SavedPlace(id = 3, name = "Home", address = "Musterstraße 12", lat = 48.1455, lon = 11.5018)

    @Test
    fun `routes and places survive a round trip, without database ids`() {
        val text = RouteBackup.encode(listOf(route), listOf(home), "2026-11-09T08:00+01:00[Europe/Berlin]")
        val file = RouteBackup.decode(text)
        assertEquals(1, file.routes.size)
        val restored = file.routes.single().toDomain()
        assertEquals(route.copy(id = 0, legs = route.legs.map { it.copy(id = 0) }), restored)
        assertEquals(BackupPlace("Home", "Musterstraße 12", 48.1455, 11.5018), file.places.single())
        assertFalse(text.contains("\"id\""))
    }

    @Test
    fun `the same route with other ids is a duplicate, a renamed one isn't`() {
        val copy = route.copy(id = 99, legs = route.legs.map { it.copy(id = it.id + 100) })
        assertTrue(RouteBackup.sameRoute(route, copy))
        assertFalse(RouteBackup.sameRoute(route, copy.copy(name = "Other")))
    }

    @Test
    fun `a backup written before multi-line legs still reads, with no further lines`() {
        val text = """
            {"format":"mvv-route-eta-backup","version":1,"routes":[{"name":"Old","legs":[
            {"boardStopId":"a","boardStopName":"A","lineShortName":"50","alightStopId":"b","alightStopName":"B"}]}]}
        """.trimIndent()
        val leg = RouteBackup.decode(text).routes.single().toDomain().legs.single()
        assertEquals(emptyList<String>(), leg.extraLines)
        assertEquals(listOf("50"), leg.lines)
    }

    @Test
    fun `other files are refused`() {
        assertThrows(BackupFormatException::class.java) { RouteBackup.decode("not json") }
        assertThrows(BackupFormatException::class.java) { RouteBackup.decode("""{"format":"something-else","routes":[]}""") }
        assertThrows(BackupFormatException::class.java) { RouteBackup.decode("""{"format":"mvv-route-eta-backup","version":99}""") }
    }

    @Test
    fun `fields added in later versions are ignored`() {
        val file = RouteBackup.decode("""{"format":"mvv-route-eta-backup","version":1,"routes":[],"places":[],"newField":true}""")
        assertTrue(file.routes.isEmpty())
    }
}
