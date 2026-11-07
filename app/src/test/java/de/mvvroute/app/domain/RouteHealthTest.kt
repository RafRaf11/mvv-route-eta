package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.CalendarRule
import de.mvvroute.app.domain.model.GtfsTime
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.LegTripCandidate
import de.mvvroute.app.domain.model.RouteHealth
import de.mvvroute.app.domain.model.ServiceCalendar
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Modelled on the real November 2026 timetable: line "U", a shuttle Goetheplatz - Implerstraße,
 * runs all day Mon-Thu and Sundays until 26 Nov, and only a handful of trips on Fri/Sat.
 */
class RouteHealthTest {
    private fun date(day: Int, month: Int = 11) = LocalDate.of(2026, month, day)
    private val today = date(7) // a Saturday
    private val everyDay = DayOfWeek.entries.toSet()

    private val calendar = ServiceCalendar(
        listOf(
            CalendarRule("u-weekdays", setOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY), date(2), date(26)),
            CalendarRule("u-sundays", setOf(SUNDAY), date(1), date(22)),
            CalendarRule("u-frsa", setOf(FRIDAY, SATURDAY), date(6), date(21)),
            CalendarRule("u6-daily", everyDay, date(1), date(14, 12)),
            CalendarRule("bus-weekdays", setOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY), date(1), date(14, 12)),
        ),
        emptyList(),
    )

    private fun trips(serviceId: String, count: Int) = (0 until count).map {
        LegTripCandidate("$serviceId-$it", serviceId, "", GtfsTime(8 * 3600 + it * 300), GtfsTime(8 * 3600 + it * 300 + 120))
    }

    private val u6 = Leg(id = 1, boardStopId = "a", boardStopName = "Alte Heide", lineShortName = "U6", alightStopId = "g", alightStopName = "Goetheplatz")
    private val shuttle = Leg(id = 2, boardStopId = "g", boardStopName = "Goetheplatz", lineShortName = "U", alightStopId = "i", alightStopName = "Implerstraße")
    private val bus = Leg(id = 3, boardStopId = "k", boardStopName = "Klinikum Großhadern", lineShortName = "266", alightStopId = "m", alightStopName = "Martinsried")

    private val candidates = mapOf(
        u6 to trips("u6-daily", 100),
        shuttle to trips("u-weekdays", 200) + trips("u-sundays", 200) + trips("u-frsa", 6),
        bus to trips("bus-weekdays", 40),
    )

    @Test
    fun `the shuttle is reported as ending and thin on Fridays and Saturdays`() {
        val notices = RouteHealth.check(listOf(u6, shuttle), candidates, calendar, today)
        val notice = notices.single()
        assertEquals(1, notice.legIndex)
        assertEquals("U", notice.line)
        assertEquals(date(26), notice.endsOn)
        assertEquals(listOf(date(7), date(13)), notice.thinDays) // today (Sat) and next Friday
    }

    @Test
    fun `a line running every day until the timetable ends says nothing`() {
        assertTrue(RouteHealth.check(listOf(u6), candidates, calendar, today).isEmpty())
    }

    @Test
    fun `a bus that only runs on weekdays isn't worth a warning`() {
        assertTrue(RouteHealth.check(listOf(bus), candidates, calendar, today).isEmpty())
    }

    @Test
    fun `a line that keeps running but is thin on a weekday is still mentioned`() {
        val tuesdayGap = ServiceCalendar(
            listOf(CalendarRule("u6-no-tue", everyDay - TUESDAY, date(1), date(14, 12))),
            emptyList(),
        )
        val leg = u6.copy(id = 9)
        val notice = RouteHealth.check(listOf(leg), mapOf(leg to trips("u6-no-tue", 50)), tuesdayGap, today).single()
        assertNull(notice.endsOn)
        assertEquals(listOf(date(10)), notice.thinDays)
    }

    @Test
    fun `a leg with no trips left is said to have none`() {
        val notice = RouteHealth.check(listOf(shuttle), candidates, calendar, date(1, 12)).single()
        assertTrue(notice.noTrips)
    }

    @Test
    fun `no timetable, no notices`() {
        assertTrue(RouteHealth.check(listOf(u6), candidates, ServiceCalendar(emptyList(), emptyList()), today).isEmpty())
    }

    @Test
    fun `a line ending with the timetable period (the December change) isn't reported`() {
        // Like the real feed: a third of all services end on 12 Dec, when the next year's
        // timetable isn't published yet; bus 266 is one of them.
        val periodEnd = date(12, 12)
        val rules = (1..30).map { CalendarRule("period-$it", everyDay, date(1), periodEnd) } +
            (1..60).map { CalendarRule("long-$it", everyDay, date(1), date(31, 1).plusYears(1)) } +
            CalendarRule("u-weekdays", setOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY), date(2), date(26))
        val feed = ServiceCalendar(rules, emptyList())
        val bus266 = bus.copy(id = 20, lineShortName = "266")
        val legs = mapOf(bus266 to trips("period-1", 40), shuttle to trips("u-weekdays", 200))
        val notices = RouteHealth.check(listOf(bus266, shuttle), legs, feed, today)
        // Only the shuttle, which really ends on its own date.
        assertEquals(listOf("U"), notices.map { it.line })
        assertEquals(date(26), notices.single().endsOn)
    }
}
