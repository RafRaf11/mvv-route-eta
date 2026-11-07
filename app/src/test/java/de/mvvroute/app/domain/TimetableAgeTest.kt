package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.TimetableAge
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class TimetableAgeTest {
    private val today = LocalDate.of(2026, 11, 7)

    @Test
    fun `counts days since download and days left`() {
        val age = TimetableAge.of(LocalDate.of(2026, 10, 26), LocalDate.of(2026, 12, 13), today)
        assertEquals(12, age.daysSinceDownload)
        assertEquals(36, age.daysLeft)
        assertEquals(TimetableAge.Status.CURRENT, age.status)
    }

    @Test
    fun `warns in the last week and after the end`() {
        assertEquals(TimetableAge.Status.ENDING_SOON, TimetableAge.of(today, today.plusDays(6), today).status)
        assertEquals(TimetableAge.Status.ENDING_SOON, TimetableAge.of(today, today, today).status)
        assertEquals(TimetableAge.Status.CURRENT, TimetableAge.of(today, today.plusDays(7), today).status)
        assertEquals(TimetableAge.Status.EXPIRED, TimetableAge.of(today, today.minusDays(1), today).status)
    }
}
