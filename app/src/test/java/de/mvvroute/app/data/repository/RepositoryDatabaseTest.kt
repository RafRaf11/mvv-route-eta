package de.mvvroute.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import de.mvvroute.app.data.backup.BackupRepository
import de.mvvroute.app.data.db.AppDatabase
import de.mvvroute.app.data.db.entities.CalendarRuleEntity
import de.mvvroute.app.data.db.entities.LegTripCandidateEntity
import de.mvvroute.app.data.db.entities.StationStopEntity
import de.mvvroute.app.data.mvg.MvgApiClient
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.RouteEstimateResult
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The repositories against a real (in-memory) Room database, run on the JVM by Robolectric:
 * what the pure-logic tests can't cover - saving and reading routes with their addresses, the
 * backup round trip, and an estimate built from stored timetable matches. MVG is pointed at a
 * closed port, so everything that needs it takes its offline path.
 */
@RunWith(RobolectricTestRunner::class)
class RepositoryDatabaseTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var db: AppDatabase
    private lateinit var routes: PreferredRouteRepository
    private lateinit var places: SavedPlaceRepository
    private lateinit var estimation: EstimationRepository
    private lateinit var gtfsSync: GtfsSyncRepository

    private val laim = "de:09162:9"
    private val marienplatz = "de:09162:2"
    private val garching = "de:09184:460"

    private val home = RouteEndpoint("Home", 48.1455, 11.5018)
    private val work = RouteEndpoint("Work", 48.2650, 11.6713)

    private val legs = listOf(
        Leg(boardStopId = laim, boardStopName = "Laim", lineShortName = "S-Bahn", alightStopId = marienplatz, alightStopName = "Marienplatz", minTransferMinutes = 1),
        Leg(boardStopId = marienplatz, boardStopName = "Marienplatz", lineShortName = "U6", alightStopId = garching, alightStopName = "Garching, Forschungszentrum", minTransferMinutes = 3),
    )

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val root = folder.newFolder("gtfs")
        routes = PreferredRouteRepository(db.preferredRouteDao())
        places = SavedPlaceRepository(db.savedPlaceDao())
        // A closed port: MVG calls fail at once, as with no connection.
        val offlineMvg = MvgApiClient(baseUrl = "http://127.0.0.1:9/")
        estimation = EstimationRepository(db.legTripCandidateDao(), db.gtfsCacheDao(), root, mvgApiClient = offlineMvg)
        gtfsSync = GtfsSyncRepository(root, db.preferredRouteDao(), db.legTripCandidateDao(), db.gtfsCacheDao())
        db.gtfsCacheDao().insertStations(
            listOf(
                StationStopEntity(laim, "Laim", 48.1446, 11.5032),
                StationStopEntity(marienplatz, "Marienplatz", 48.1373, 11.5755),
                StationStopEntity(garching, "Garching, Forschungszentrum", 48.2649, 11.6713),
            ),
        )
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `a route with both addresses is saved and read back`() = runBlocking {
        val saved = routes.saveRoute(PreferredRoute(name = "Home to Work", legs = legs, start = home, finish = work))
        assertTrue(saved.id > 0)
        val read = routes.getRoute(saved.id)!!
        assertEquals(home, read.start)
        assertEquals(work, read.finish)
        assertEquals(listOf("S-Bahn", "U6"), read.legs.map { it.lineShortName })

        routes.setPinned(saved.id, true)
        routes.updateEndpoints(saved.id, home.copy(walkMinutes = 4, walkStopId = laim), null)
        val updated = routes.getRoute(saved.id)!!
        assertEquals(4, updated.start?.walkMinutes)
        assertNull(updated.finish)
        assertTrue(updated.pinned)
        assertEquals(listOf(saved.id), routes.pinnedRoutes().map { it.id })
    }

    @Test
    fun `a leg's further lines survive the round trip, order kept and blanks dropped`() = runBlocking {
        val multi = legs[1].copy(lineShortName = "50", extraLines = listOf("150", " ", "X50"))
        val saved = routes.saveRoute(PreferredRoute(name = "Shared stretch", legs = listOf(legs[0], multi)))

        val read = routes.getRoute(saved.id)!!
        assertEquals(emptyList<String>(), read.legs[0].extraLines)
        assertEquals(listOf("150", "X50"), read.legs[1].extraLines)
        assertEquals(listOf("50", "150", "X50"), read.legs[1].lines)
        assertEquals("50/150/X50", read.legs[1].lineLabel)
    }

    @Test
    fun `without MVG the address walks fall back to straight lines and are stored`() = runBlocking {
        val withWalks = estimation.withEndpointWalks(PreferredRoute(name = "r", legs = legs, start = home, finish = work))
        val start = withWalks.start!!
        assertFalse(start.walkRouted)
        assertEquals(laim, start.walkStopId)
        // Home is about 300 m from Laim's station point: a few minutes at 1.1 m/s.
        assertTrue(start.walkMinutes!! in 3..6)
        assertEquals(garching, withWalks.finish!!.walkStopId)

        val saved = routes.saveRoute(withWalks)
        assertEquals(start.walkMinutes, routes.getRoute(saved.id)!!.start?.walkMinutes)
    }

    @Test
    fun `backup export and import restore a deleted route with its pin, addresses and places`() = runBlocking {
        val backup = BackupRepository(routes, places, gtfsSync)
        val saved = routes.saveRoute(PreferredRoute(name = "Home to Work", legs = legs, start = home, finish = work))
        routes.setPinned(saved.id, true)
        places.add("Home", "Musterstraße 12, 80687 München", home.lat, home.lon)

        val json = backup.exportJson()
        routes.deleteRoute(routes.getRoute(saved.id)!!)
        places.delete(places.all().single().id)

        val first = backup.importJson(json)
        assertEquals(1, first.routesAdded)
        assertEquals(1, first.placesAdded)
        val restored = routes.observeRoutes().first().single()
        assertEquals("Home to Work", restored.name)
        assertTrue(restored.pinned)
        assertEquals(home, restored.start)
        assertEquals("Musterstraße 12, 80687 München", places.all().single().address)

        // Importing the same file again only finds duplicates.
        val again = backup.importJson(json)
        assertEquals(0, again.routesAdded)
        assertEquals(1, again.routesSkipped)
        assertEquals(0, again.placesAdded)
    }

    @Test
    fun `an estimate is built from the stored timetable matches`() = runBlocking {
        val today = LocalDate.now(MUNICH_ZONE)
        db.gtfsCacheDao().insertCalendarRules(
            listOf(CalendarRuleEntity("daily", true, true, true, true, true, true, true, today.minusDays(5).toEpochDay(), today.plusDays(90).toEpochDay())),
        )
        val route = routes.saveRoute(PreferredRoute(name = "Laim to Garching", legs = legs))
        // S-Bahn every 10 minutes 06:00-22:00 Laim -> Marienplatz (11 min); U6 every 10 minutes
        // from 06:05, Marienplatz -> Garching (33 min).
        fun trips(legId: Long, firstMinute: Int, rideMinutes: Int) = (0 until 97).map { i ->
            val depart = (firstMinute + i * 10) * 60
            LegTripCandidateEntity(legId = legId, tripId = "t$legId-$i", serviceId = "daily", headsign = "", boardDepartureSeconds = depart, alightArrivalSeconds = depart + rideMinutes * 60)
        }
        db.legTripCandidateDao().insertAll(trips(route.legs[0].id, 6 * 60, 11))
        db.legTripCandidateDao().insertAll(trips(route.legs[1].id, 6 * 60 + 5, 33))

        val result = estimation.estimateFor(route, useLiveData = false, departure = today.atTime(LocalTime.of(10, 0)))
        val estimate = (result as RouteEstimateResult.Success).estimate
        assertEquals(today.atTime(10, 0), estimate.legEstimates[0].scheduledDeparture)
        assertEquals(today.atTime(10, 11), estimate.legEstimates[0].scheduledArrival)
        // 10:11 arrival + 3 minutes to change: the 10:15 U6 is the first one catchable.
        assertEquals(today.atTime(10, 15), estimate.legEstimates[1].scheduledDeparture)
        assertEquals(today.atTime(10, 48), estimate.scheduledArrival)
        assertNull(estimate.legEstimates[0].liveDelayMinutes)

        // Every leg runs daily until long after the coming weeks: nothing to warn about.
        assertTrue(estimation.serviceNotices(route).isEmpty())
    }

    /** The timetable the arrive-by tests scan: both legs every 10 minutes, all day. */
    private suspend fun tenMinuteService(): PreferredRoute {
        val today = LocalDate.now(MUNICH_ZONE)
        db.gtfsCacheDao().insertCalendarRules(
            listOf(CalendarRuleEntity("daily", true, true, true, true, true, true, true, today.minusDays(5).toEpochDay(), today.plusDays(90).toEpochDay())),
        )
        val route = routes.saveRoute(PreferredRoute(name = "Laim to Garching", legs = legs))
        fun trips(legId: Long, firstMinute: Int, rideMinutes: Int) = (0 until 97).map { i ->
            val depart = (firstMinute + i * 10) * 60
            LegTripCandidateEntity(legId = legId, tripId = "t$legId-$i", serviceId = "daily", headsign = "", boardDepartureSeconds = depart, alightArrivalSeconds = depart + rideMinutes * 60)
        }
        db.legTripCandidateDao().insertAll(trips(route.legs[0].id, 6 * 60, 11))
        db.legTripCandidateDao().insertAll(trips(route.legs[1].id, 6 * 60 + 5, 33))
        return route
    }

    @Test
    fun `arrive by picks the last connection that still gets there in time`() = runBlocking {
        val today = LocalDate.now(MUNICH_ZONE)
        val route = tenMinuteService()

        val outcome = estimation.estimateArrivingBy(
            route,
            useLiveData = false,
            arriveBy = today.atTime(11, 0),
            now = today.atTime(9, 0),
        )
        val estimate = (outcome.result as RouteEstimateResult.Success).estimate

        // 10:10 -> 10:21, change, 10:25 U6 -> 10:58. The 10:20 would only land at 11:08.
        assertEquals(today.atTime(10, 10), estimate.scheduledDeparture)
        assertEquals(today.atTime(10, 58), estimate.scheduledArrival)
        assertTrue(outcome.makesIt)
        assertEquals(2L, outcome.slackMinutes)
    }

    @Test
    fun `arrive by still shows the earliest connection when none of them make it`() = runBlocking {
        val today = LocalDate.now(MUNICH_ZONE)
        val route = tenMinuteService()

        val outcome = estimation.estimateArrivingBy(
            route,
            useLiveData = false,
            arriveBy = today.atTime(9, 30),
            now = today.atTime(9, 0),
        )
        val estimate = (outcome.result as RouteEstimateResult.Success).estimate

        assertEquals(today.atTime(9, 10), estimate.scheduledDeparture)
        assertFalse(outcome.makesIt)
        // 09:58 against a 09:30 deadline.
        assertEquals(-28L, outcome.slackMinutes)
    }

    @Test
    fun `arrive by counts the walk to the finish address`() = runBlocking {
        val today = LocalDate.now(MUNICH_ZONE)
        val route = tenMinuteService()
        // A 10-minute walk from the last stop: 10:58 at the platform is 11:08 at the door, so
        // the connection that was good enough without an address no longer is.
        val withFinish = route.copy(finish = work.copy(walkMinutes = 10, walkStopId = garching))

        val outcome = estimation.estimateArrivingBy(
            withFinish,
            useLiveData = false,
            arriveBy = today.atTime(11, 0),
            now = today.atTime(9, 0),
        )
        val estimate = (outcome.result as RouteEstimateResult.Success).estimate

        assertEquals(today.atTime(10, 0), estimate.scheduledDeparture)
        assertEquals(today.atTime(10, 48), estimate.scheduledArrival)
        assertTrue(outcome.makesIt)
        // 10:48 + 10 minutes on foot = 10:58, two minutes before the deadline.
        assertEquals(2L, outcome.slackMinutes)
    }

    @Test
    fun `refreshing keeps the connection on screen where Later moves on`() = runBlocking {
        val today = LocalDate.now(MUNICH_ZONE)
        val route = tenMinuteService()

        val shown = (estimation.estimateFor(route, useLiveData = false, departure = today.atTime(LocalTime.of(10, 0)))
            as RouteEstimateResult.Success).estimate
        assertEquals(today.atTime(10, 0), shown.scheduledDeparture)

        // A refresh re-estimates the *same* departure, however much time has passed since - this
        // is what "Now" cannot do, because its lower bound has moved past the train by then.
        val refreshed = (estimation.estimateFor(route, useLiveData = false, departure = shown.scheduledDeparture)
            as RouteEstimateResult.Success).estimate
        assertEquals(shown.scheduledDeparture, refreshed.scheduledDeparture)
        assertEquals(shown.scheduledArrival, refreshed.scheduledArrival)

        val later = (estimation.estimateLaterThan(route, useLiveData = false, reference = shown.scheduledDeparture)
            as RouteEstimateResult.Success).estimate
        assertEquals(today.atTime(10, 10), later.scheduledDeparture)
    }

    @Test
    fun `observed delays are recorded once per departure and read back per leg`() = runBlocking {
        val today = LocalDate.now(MUNICH_ZONE)
        val route = tenMinuteService()
        val history = DelayHistoryRepository(db.legDelayObservationDao())
        val now = today.atTime(10, 0)

        fun legEstimate(leg: de.mvvroute.app.domain.model.Leg, minute: Int, delay: Int?, cancelledAt: List<LocalDateTime> = emptyList()) =
            de.mvvroute.app.domain.model.LegEstimate(
                leg = leg,
                tripId = "t",
                headsign = "",
                scheduledDeparture = today.atTime(minute / 60, minute % 60),
                scheduledArrival = today.atTime(minute / 60, minute % 60).plusMinutes(11),
                liveDelayMinutes = delay,
                liveDeparture = null,
                liveArrival = null,
                cancelledDeparturesSkipped = cancelledAt,
                tripLineShortName = "S3",
            )

        val estimate = de.mvvroute.app.domain.model.RouteEstimate(
            route,
            listOf(
                legEstimate(route.legs[0], 10 * 60, 4, listOf(today.atTime(9, 50))),
                // Over an hour away and without live data: neither is an observation.
                legEstimate(route.legs[1], 12 * 60, null),
            ),
        )
        history.record(estimate, now)
        // Seeing the same departure again must not count it twice.
        history.record(estimate, now.plusMinutes(1))

        val observations = history.observationsFor(routes.getRoute(route.id)!!)
        assertEquals(2, observations.size)
        val delayed = observations.single { !it.cancelled }
        assertEquals(route.legs[0].id, delayed.legId)
        assertEquals(4, delayed.delayMinutes)
        // The chosen trip's own line, which is what a multi-line leg actually ran.
        assertEquals("S3", delayed.line)
        assertEquals(today.atTime(10, 0), delayed.scheduledDeparture)
        // The skipped cancellation is worth remembering too.
        assertEquals(today.atTime(9, 50), observations.single { it.cancelled }.scheduledDeparture)

        history.clear()
        assertEquals(emptyList<de.mvvroute.app.domain.model.DelayObservation>(), history.observationsFor(routes.getRoute(route.id)!!))
    }

    @Test
    fun `deleting a route forgets its delay history`() = runBlocking {
        val today = LocalDate.now(MUNICH_ZONE)
        val route = tenMinuteService()
        val history = DelayHistoryRepository(db.legDelayObservationDao())
        history.record(
            de.mvvroute.app.domain.model.RouteEstimate(
                route,
                listOf(
                    de.mvvroute.app.domain.model.LegEstimate(
                        leg = route.legs[0],
                        tripId = "t",
                        headsign = "",
                        scheduledDeparture = today.atTime(10, 0),
                        scheduledArrival = today.atTime(10, 11),
                        liveDelayMinutes = 1,
                        liveDeparture = null,
                        liveArrival = null,
                    ),
                ),
            ),
            today.atTime(10, 0),
        )
        assertEquals(1, history.count())

        routes.deleteRoute(routes.getRoute(route.id)!!)
        assertEquals(0, history.count())
    }

    @Test
    fun `a leg whose service ends soon is reported`() = runBlocking {
        val today = LocalDate.now(MUNICH_ZONE)
        db.gtfsCacheDao().insertCalendarRules(
            listOf(
                CalendarRuleEntity("daily", true, true, true, true, true, true, true, today.toEpochDay(), today.plusDays(90).toEpochDay()),
                CalendarRuleEntity("shuttle", true, true, true, true, true, true, true, today.toEpochDay(), today.plusDays(10).toEpochDay()),
            ),
        )
        val route = routes.saveRoute(PreferredRoute(name = "r", legs = legs))
        db.legTripCandidateDao().insertAll(listOf(LegTripCandidateEntity(legId = route.legs[0].id, tripId = "a", serviceId = "daily", headsign = "", boardDepartureSeconds = 36000, alightArrivalSeconds = 36600)))
        db.legTripCandidateDao().insertAll(listOf(LegTripCandidateEntity(legId = route.legs[1].id, tripId = "b", serviceId = "shuttle", headsign = "", boardDepartureSeconds = 37000, alightArrivalSeconds = 38000)))

        val notice = estimation.serviceNotices(route).single()
        assertEquals("U6", notice.line)
        assertNotNull(notice.endsOn)
        assertEquals(today.plusDays(10), notice.endsOn)
    }

    @Test
    fun `a dragged order is saved, with favourites still first`() = runBlocking {
        val a = routes.saveRoute(PreferredRoute(name = "A", legs = legs))
        val b = routes.saveRoute(PreferredRoute(name = "B", legs = legs))
        val c = routes.saveRoute(PreferredRoute(name = "C", legs = legs))
        routes.setPinned(c.id, true)
        assertEquals(listOf("C", "A", "B"), routes.observeRoutes().first().map { it.name })

        routes.setOrder(listOf(c.id, b.id, a.id))
        assertEquals(listOf("C", "B", "A"), routes.observeRoutes().first().map { it.name })
        // The widget's "first favourite" follows the list order too.
        routes.setPinned(a.id, true)
        assertEquals("C", routes.firstPinnedRoute()?.name)
        routes.setOrder(listOf(a.id, c.id, b.id))
        assertEquals("A", routes.firstPinnedRoute()?.name)
    }
}
