package de.mvvroute.app.ui

import de.mvvroute.app.ui.estimate.pickDay
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ArriveByDayTest {

    private val now = LocalDateTime.of(2026, 3, 17, 14, 30)

    @Test
    fun `a time later today is today`() {
        assertEquals(now.toLocalDate(), pickDay(now, LocalTime.of(17, 0), tomorrow = false))
    }

    @Test
    fun `a time that has already gone is read as tomorrow, not as a deadline in the past`() {
        assertEquals(now.toLocalDate().plusDays(1), pickDay(now, LocalTime.of(9, 0), tomorrow = false))
    }

    @Test
    fun `the current minute counts as gone - there is no trip that arrives now`() {
        assertEquals(now.toLocalDate().plusDays(1), pickDay(now, LocalTime.of(14, 30), tomorrow = false))
    }

    @Test
    fun `choosing tomorrow always means tomorrow, even for a time still to come today`() {
        assertEquals(now.toLocalDate().plusDays(1), pickDay(now, LocalTime.of(17, 0), tomorrow = true))
    }
}
