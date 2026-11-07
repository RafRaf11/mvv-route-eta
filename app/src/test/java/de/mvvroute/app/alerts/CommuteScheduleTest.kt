package de.mvvroute.app.alerts

import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommuteScheduleTest {
    private val weekdays = (1..5).map { DayOfWeek.of(it) }.toSet()
    private val time = LocalTime.of(7, 42)

    // 2026-11-09 is a Monday.
    private fun on(day: Int, hour: Int, minute: Int) = LocalDateTime.of(2026, 11, day, hour, minute)

    @Test
    fun `today when the reminder is still ahead`() {
        val next = CommuteSchedule.next(weekdays, time, minutesBefore = 15, now = on(9, 7, 0))!!
        assertEquals(on(9, 7, 42), next.departure)
        assertEquals(on(9, 7, 27), next.notifyAt)
    }

    @Test
    fun `tomorrow once today's reminder time has passed`() {
        val next = CommuteSchedule.next(weekdays, time, minutesBefore = 15, now = on(9, 7, 30))!!
        assertEquals(on(10, 7, 42), next.departure)
    }

    @Test
    fun `friday evening goes to monday`() {
        val next = CommuteSchedule.next(weekdays, time, minutesBefore = 10, now = on(13, 18, 0))!!
        assertEquals(MONDAY, next.departure.dayOfWeek)
        assertEquals(on(16, 7, 42), next.departure)
    }

    @Test
    fun `not before skips the occurrence that just fired`() {
        // Fired at 07:32 for today's 07:42; the next one must be another day.
        val next = CommuteSchedule.next(weekdays, time, 10, now = on(9, 7, 32), notBefore = on(9, 7, 43))!!
        assertEquals(on(10, 7, 42), next.departure)
    }

    @Test
    fun `only the chosen days`() {
        val next = CommuteSchedule.next(setOf(WEDNESDAY), time, 10, now = on(9, 12, 0))!!
        assertEquals(on(11, 7, 42), next.departure)
        assertNull(CommuteSchedule.next(emptySet(), time, 10, now = on(9, 12, 0)))
    }

    @Test
    fun `with a start address the walk and boarding buffer come off too`() {
        val leg = Leg(boardStopId = "de:09162:9", boardStopName = "Laim", lineShortName = "S-Bahn", alightStopId = "x", alightStopName = "X", minTransferMinutes = 2)
        val plain = PreferredRoute(name = "r", legs = listOf(leg))
        assertEquals(10, CommuteSchedule.minutesBefore(plain, 10))
        val home = RouteEndpoint("Home", 48.1, 11.5, walkMinutes = 4, walkStopId = "de:09162:9")
        assertEquals(16, CommuteSchedule.minutesBefore(plain.copy(start = home), 10))
        // A walk measured for another stop doesn't count.
        assertEquals(10, CommuteSchedule.minutesBefore(plain.copy(start = home.copy(walkStopId = "other")), 10))
    }

    @Test
    fun `days read as a range, a list, or every day`() {
        val name: (DayOfWeek) -> String = { it.name.take(3).lowercase().replaceFirstChar(Char::uppercase) }
        assertEquals("Mon–Fri", CommuteSchedule.describeDays(weekdays, name, "day"))
        assertEquals("Sat, Sun", CommuteSchedule.describeDays(setOf(SUNDAY, SATURDAY), name, "day"))
        assertEquals("Mon, Wed, Fri", CommuteSchedule.describeDays(setOf(FRIDAY, MONDAY, WEDNESDAY), name, "day"))
        assertEquals("day", CommuteSchedule.describeDays(DayOfWeek.entries.toSet(), name, "day"))
    }

    @Test
    fun `next occurrence of a stored alert leaves its trips open`() {
        val leg = Leg(boardStopId = "a", boardStopName = "A", lineShortName = "U6", alightStopId = "b", alightStopName = "B")
        val route = PreferredRoute(id = 3, name = "Work", legs = listOf(leg))
        val alert = DepartureAlert(
            routeId = 3, routeName = "old name", departureEpochMillis = 0, leadMinutes = 10,
            tripIds = listOf("t1"), notifyAtEpochMillis = 0, repeatDays = listOf(1, 2, 3, 4, 5), repeatAt = "07:42",
        )
        assertTrue(alert.isRepeating)
        val next = RecurringAlerts.nextOf(alert, route, now = on(9, 8, 0))!!
        assertEquals("Work", next.routeName)
        assertTrue(next.tripIds.isEmpty())
        assertEquals(on(10, 7, 42), next.departure)
    }

    @Test
    fun `alerts stored before repeating existed still load as one-off`() {
        val old = """{"routeId":1,"routeName":"r","departureEpochMillis":5,"leadMinutes":10,"tripIds":["t"],"notifyAtEpochMillis":4}"""
        val alert = kotlinx.serialization.json.Json.decodeFromString(DepartureAlert.serializer(), old)
        assertEquals(false, alert.isRepeating)
    }
}
