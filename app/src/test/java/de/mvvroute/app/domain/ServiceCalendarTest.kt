package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.CalendarException
import de.mvvroute.app.domain.model.CalendarRule
import de.mvvroute.app.domain.model.ServiceCalendar
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceCalendarTest {

    private val weekdayService = CalendarRule(
        serviceId = "weekday",
        weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
        startDate = LocalDate.of(2026, 11, 1),
        endDate = LocalDate.of(2027, 1, 31),
    )

    @Test
    fun `active on a matching weekday within range`() {
        val calendar = ServiceCalendar(listOf(weekdayService), emptyList())
        // 2026-11-02 is a Monday.
        assertTrue(calendar.isActiveOn("weekday", LocalDate.of(2026, 11, 2)))
    }

    @Test
    fun `inactive on a non-matching weekday`() {
        val calendar = ServiceCalendar(listOf(weekdayService), emptyList())
        // 2026-11-07 is a Saturday.
        assertFalse(calendar.isActiveOn("weekday", LocalDate.of(2026, 11, 7)))
    }

    @Test
    fun `inactive outside the date range`() {
        val calendar = ServiceCalendar(listOf(weekdayService), emptyList())
        assertFalse(calendar.isActiveOn("weekday", LocalDate.of(2026, 10, 31)))
    }

    @Test
    fun `exception removes service on an otherwise-active day`() {
        val holiday = CalendarException("weekday", LocalDate.of(2026, 11, 2), added = false)
        val calendar = ServiceCalendar(listOf(weekdayService), listOf(holiday))
        assertFalse(calendar.isActiveOn("weekday", LocalDate.of(2026, 11, 2)))
    }

    @Test
    fun `exception adds service on an otherwise-inactive day`() {
        val addedRun = CalendarException("weekday", LocalDate.of(2026, 11, 7), added = true)
        val calendar = ServiceCalendar(listOf(weekdayService), listOf(addedRun))
        assertTrue(calendar.isActiveOn("weekday", LocalDate.of(2026, 11, 7)))
    }

    @Test
    fun `unknown service is never active`() {
        val calendar = ServiceCalendar(listOf(weekdayService), emptyList())
        assertFalse(calendar.isActiveOn("does-not-exist", LocalDate.of(2026, 11, 2)))
    }
}
