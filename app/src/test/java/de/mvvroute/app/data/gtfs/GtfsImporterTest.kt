package de.mvvroute.app.data.gtfs

import de.mvvroute.app.domain.model.Leg
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GtfsImporterTest {

    private lateinit var gtfsDir: File
    private val importer = GtfsImporter()

    @Before
    fun setUp() {
        gtfsDir = Files.createTempDirectory("gtfs-test").toFile()

        write(
            "stops.txt",
            """
            stop_id,stop_code,stop_name,stop_lat,stop_lon,stop_url,location_type,parent_station,platform_code
            STA,,Station A,48.1,11.5,,1,,
            STB,,Station B,48.2,11.6,,1,,
            STC,,Station C,48.3,11.7,,1,,
            STD,,Station D,48.4,11.8,,1,,
            PA1,,Station A Platform 1,48.1,11.5,,0,STA,1
            PB1,,Station B Platform 1,48.2,11.6,,0,STB,1
            PC1,,Station C Platform 1,48.3,11.7,,0,STC,1
            PD1,,Station D Platform 1,48.4,11.8,,0,STD,1
            """.trimIndent(),
        )

        write(
            "routes.txt",
            """
            route_id,agency_id,route_short_name,route_long_name,route_type,route_color,route_text_color,route_url,ticketing_deep_link_id
            R1,ag1,U3,Real U3,1,,,,
            R2,ag1,U3,SEV U3,3,,,,
            R3,ag1,N1,Night Bus,3,,,,
            R4,ag1,X1,Test Line,1,,,,
            """.trimIndent(),
        )

        write(
            "trips.txt",
            """
            route_id,service_id,trip_id,shape_id,trip_headsign,trip_short_name,direction_id
            R1,SVC1,T1,,B City,,0
            R2,SVC1,T2,,SEV C City,,0
            R3,SVC2,T3,,Overflow,,0
            R4,SVC1,T4,,X Line,,0
            """.trimIndent(),
        )

        write(
            "stop_times.txt",
            """
            trip_id,arrival_time,departure_time,stop_id,stop_sequence,stop_headsign,pickup_type,drop_off_type,shape_dist_traveled,timepoint
            T1,08:00:00,08:00:00,PA1,1,,0,0,,1
            T1,08:10:00,08:10:00,PB1,2,,0,0,,1
            T2,08:05:00,08:05:00,PA1,1,,0,0,,1
            T2,08:15:00,08:15:00,PC1,2,,0,0,,1
            T3,24:50:00,24:50:00,PC1,1,,0,0,,1
            T3,25:10:00,25:10:00,PD1,2,,0,0,,1
            T4,09:00:00,09:00:00,PA1,1,,0,0,,1
            T4,09:05:00,09:05:00,PB1,2,,0,0,,1
            T4,09:10:00,09:10:00,PC1,3,,0,0,,1
            T4,09:15:00,09:15:00,PD1,4,,0,0,,1
            """.trimIndent(),
        )

        write(
            "calendar.txt",
            """
            service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
            SVC1,1,1,1,1,1,1,1,20260101,20271231
            SVC2,0,0,0,0,0,0,0,20260101,20271231
            """.trimIndent(),
        )

        write(
            "calendar_dates.txt",
            """
            service_id,date,exception_type
            SVC2,20261104,1
            """.trimIndent(),
        )

        write(
            "feed_info.txt",
            """
            feed_publisher_name,feed_publisher_url,feed_lang,feed_start_date,feed_end_date,feed_version
            MVV,https://example.invalid,DE,20260101,20271231,test-version
            """.trimIndent(),
        )
    }

    @After
    fun tearDown() {
        gtfsDir.deleteRecursively()
    }

    private fun write(name: String, content: String) {
        File(gtfsDir, name).writeText(content + "\n")
    }

    @Test
    fun `matches only the trip that actually visits both leg stops in order`() = runTest {
        val leg = Leg(boardStopId = "STA", boardStopName = "Station A", lineShortName = "U3", alightStopId = "STB", alightStopName = "Station B")

        val result = importer.importLegCandidates(gtfsDir, listOf(leg))

        val candidates = result.candidatesByLeg[leg].orEmpty()
        assertEquals(1, candidates.size)
        assertEquals("T1", candidates.single().tripId)
        assertEquals("B City", candidates.single().headsign)
        assertTrue(result.unmatchedLines.isEmpty())
    }

    @Test
    fun `a leg naming two lines collects the trips of both, each tagged with its own line`() = runTest {
        // R1 (U3) runs STA->STB at 08:00, R4 (X1) runs STA->...->STB at 09:00: the same hop,
        // so a leg that will take either should end up with both trips to choose from.
        val leg = Leg(
            boardStopId = "STA",
            boardStopName = "Station A",
            lineShortName = "U3",
            alightStopId = "STB",
            alightStopName = "Station B",
            extraLines = listOf("X1"),
        )

        val result = importer.importLegCandidates(gtfsDir, listOf(leg))

        val candidates = result.candidatesByLeg[leg].orEmpty()
        assertEquals(setOf("T1", "T4"), candidates.map { it.tripId }.toSet())
        assertEquals("U3", candidates.single { it.tripId == "T1" }.lineShortName)
        assertEquals("X1", candidates.single { it.tripId == "T4" }.lineShortName)
        assertTrue(result.unmatchedLines.isEmpty())
    }

    @Test
    fun `only the unknown one of a leg's lines is reported, so a typo doesn't condemn the leg`() = runTest {
        val leg = Leg(
            boardStopId = "STA",
            boardStopName = "Station A",
            lineShortName = "U3",
            alightStopId = "STB",
            alightStopName = "Station B",
            extraLines = listOf("X9"),
        )

        val result = importer.importLegCandidates(gtfsDir, listOf(leg))

        assertEquals(listOf("T1"), result.candidatesByLeg[leg].orEmpty().map { it.tripId })
        assertEquals(setOf("X9"), result.unmatchedLines)
    }

    @Test
    fun `an unknown line short name is reported as unmatched`() = runTest {
        val leg = Leg(boardStopId = "STA", boardStopName = "Station A", lineShortName = "U9", alightStopId = "STB", alightStopName = "Station B")

        val result = importer.importLegCandidates(gtfsDir, listOf(leg))

        assertTrue(result.candidatesByLeg[leg].orEmpty().isEmpty())
        assertEquals(setOf("U9"), result.unmatchedLines)
    }

    @Test
    fun `a line name matches case-insensitively as a fallback`() = runTest {
        val leg = Leg(boardStopId = "STA", boardStopName = "Station A", lineShortName = "u3", alightStopId = "STB", alightStopName = "Station B")

        val result = importer.importLegCandidates(gtfsDir, listOf(leg))

        val candidates = result.candidatesByLeg[leg].orEmpty()
        assertEquals(1, candidates.size)
        assertEquals("T1", candidates.single().tripId)
        assertTrue(result.unmatchedLines.isEmpty())
    }

    @Test
    fun `two legs on routes sharing a short name are matched independently`() = runTest {
        // R1 (real U3, type 1) stops at STA->STB; R2 (SEV U3, type 3) stops at STA->STC only.
        val legToB = Leg(boardStopId = "STA", boardStopName = "Station A", lineShortName = "U3", alightStopId = "STB", alightStopName = "Station B")
        val legToC = Leg(boardStopId = "STA", boardStopName = "Station A", lineShortName = "U3", alightStopId = "STC", alightStopName = "Station C")

        val result = importer.importLegCandidates(gtfsDir, listOf(legToB, legToC))

        assertEquals(listOf("T1"), result.candidatesByLeg[legToB].orEmpty().map { it.tripId })
        assertEquals(listOf("T2"), result.candidatesByLeg[legToC].orEmpty().map { it.tripId })
    }

    @Test
    fun `reads which lines serve each station`() = runTest {
        val stationLines = importer.readStationLines(gtfsDir)

        assertEquals(setOf("U3", "X1"), stationLines["STA"])
        assertEquals(setOf("U3", "X1"), stationLines["STB"])
        assertEquals(setOf("U3", "N1", "X1"), stationLines["STC"])
        assertEquals(setOf("N1", "X1"), stationLines["STD"])
        assertTrue(stationLines["does-not-exist"].isNullOrEmpty())
    }

    @Test
    fun `builds network-wide connections for a given date`() = runTest {
        val calendar = importer.readCalendar(gtfsDir).toServiceCalendar()

        val connections = importer.buildConnectionsForDate(gtfsDir, LocalDate.of(2026, 11, 5), calendar)

        // T1 (1 hop) + T2 (1 hop) + T4 (3 hops across its 4 stops) = 5.
        assertEquals(5, connections.size)
        val t1 = connections.single { it.tripId == "T1" }
        assertEquals("STA", t1.fromStationId)
        assertEquals("STB", t1.toStationId)
        assertEquals("U3", t1.lineShortName)
        assertEquals(8 * 3600, t1.departureSeconds)
        assertEquals(8 * 3600 + 600, t1.arrivalSeconds)

        val t2 = connections.single { it.tripId == "T2" }
        assertEquals("STA", t2.fromStationId)
        assertEquals("STC", t2.toStationId)

        assertEquals(3, connections.count { it.tripId == "T4" })
    }

    @Test
    fun `builds no footpaths between stations kilometres apart`() = runTest {
        // The fixture's stations are ~13 km apart from each other.
        assertTrue(importer.buildFootpaths(gtfsDir).isEmpty())
    }

    @Test
    fun `builds footpaths both ways between nearby stations`() = runTest {
        val footpaths = importer.buildFootpaths(gtfsDir, maxMetres = 20_000.0)

        val ab = footpaths["STA"].orEmpty().single { it.toStationId == "STB" }
        val ba = footpaths["STB"].orEmpty().single { it.toStationId == "STA" }
        assertEquals(ab.seconds, ba.seconds)
        // Platforms belong to their station and never get footpaths of their own.
        assertTrue(footpaths.keys.none { it.startsWith("P") })
    }

    @Test
    fun `combined planning pass includes todays connections`() = runTest {
        val calendar = importer.readCalendar(gtfsDir).toServiceCalendar()

        val connections = importer.buildConnectionsForPlanning(gtfsDir, LocalDate.of(2026, 11, 5), calendar)

        assertTrue(connections.any { it.tripId == "T1" })
        assertTrue(connections.any { it.tripId == "T2" })
    }

    @Test
    fun `combined planning pass includes only the past-midnight overflow of the previous days late trip`() = runTest {
        val calendar = importer.readCalendar(gtfsDir).toServiceCalendar()

        // SVC2 (and so T3) only runs on 2026-11-04 - querying 2026-11-05 should still pick up
        // T3's 24:50->25:10 hop, since that's really 00:50->01:10 on the 5th.
        val connections = importer.buildConnectionsForPlanning(gtfsDir, LocalDate.of(2026, 11, 5), calendar)

        val overflow = connections.singleOrNull { it.tripId == "T3" }
        assertEquals("STC", overflow?.fromStationId)
        assertEquals("STD", overflow?.toStationId)
        assertEquals(24 * 3600 + 50 * 60, overflow?.departureSeconds)
    }

    @Test
    fun `combined planning pass excludes the previous days late trip entirely on an unrelated date`() = runTest {
        val calendar = importer.readCalendar(gtfsDir).toServiceCalendar()

        // Neither 2026-11-10 nor 2026-11-09 is 2026-11-04, so T3 (SVC2) must not appear at all.
        val connections = importer.buildConnectionsForPlanning(gtfsDir, LocalDate.of(2026, 11, 10), calendar)

        assertTrue(connections.none { it.tripId == "T3" })
    }

    @Test
    fun `builds no connections for a date outside the service calendar`() = runTest {
        val calendar = importer.readCalendar(gtfsDir).toServiceCalendar()

        val connections = importer.buildConnectionsForDate(gtfsDir, LocalDate.of(2020, 1, 1), calendar)

        assertTrue(connections.isEmpty())
    }

    @Test
    fun `reads only station-level stops for the stop picker`() = runTest {
        val stations = importer.readAllStations(gtfsDir)
        assertEquals(setOf("STA", "STB", "STC", "STD"), stations.map { it.stationId }.toSet())
    }

    @Test
    fun `reads feed info`() = runTest {
        val info = importer.readFeedInfo(gtfsDir)
        assertEquals("test-version", info.version)
        assertEquals("MVV", info.publisherName)
    }

    @Test
    fun `resolves the full intermediate stop sequence for a specific trip`() = runTest {
        val query = TripStopQuery(tripId = "T4", boardStationId = "STA", alightStationId = "STC")

        val result = importer.readTripStopSequence(gtfsDir, listOf(query))

        assertEquals(listOf("STA", "STB", "STC"), result[query]?.map { it.stationId })
    }

    @Test
    fun `each resolved stop carries the trip's call times`() = runTest {
        val query = TripStopQuery(tripId = "T4", boardStationId = "STA", alightStationId = "STC")

        val calls = importer.readTripStopSequence(gtfsDir, listOf(query))[query].orEmpty()

        // T4 calls at 09:00, 09:05, 09:10 - the times the expandable stop list shows.
        assertEquals(
            listOf(9 * 3600, 9 * 3600 + 300, 9 * 3600 + 600),
            calls.map { it.arrivalSeconds },
        )
        assertEquals(9 * 3600, calls.first().departureSeconds)
    }

    @Test
    fun `intermediate stop sequence excludes stops after the alight station`() = runTest {
        val query = TripStopQuery(tripId = "T4", boardStationId = "STA", alightStationId = "STB")

        val result = importer.readTripStopSequence(gtfsDir, listOf(query))

        assertEquals(listOf("STA", "STB"), result[query]?.map { it.stationId })
    }

    @Test
    fun `intermediate stop sequence is empty for a trip that was never found`() = runTest {
        val query = TripStopQuery(tripId = "does-not-exist", boardStationId = "STA", alightStationId = "STB")

        val result = importer.readTripStopSequence(gtfsDir, listOf(query))

        assertEquals(emptyList<TripStopCall>(), result[query])
    }

    @Test
    fun `resolves route_type per trip for road-routing decisions`() = runTest {
        val routeTypes = importer.readRouteTypes(gtfsDir, setOf("T1", "T2", "T3", "does-not-exist"))

        assertEquals(1, routeTypes["T1"]) // real U3 - subway, not road-based
        assertEquals(3, routeTypes["T2"]) // SEV U3 - rail-replacement bus
        assertEquals(3, routeTypes["T3"]) // N1 - night bus
        assertTrue(!routeTypes.containsKey("does-not-exist"))
    }

    @Test
    fun `reads calendar rules`() = runTest {
        val calendar = importer.readCalendar(gtfsDir)
        assertEquals(setOf("SVC1", "SVC2"), calendar.rules.map { it.serviceId }.toSet())
        assertEquals(1, calendar.exceptions.size)
        assertNull(calendar.rules.singleOrNull { it.serviceId == "missing" })
    }
}
