package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.GtfsTime
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GtfsTimeTest {

    @Test
    fun `parses normal time of day`() {
        val t = GtfsTime.parse("08:05:00")
        assertEquals(8 * 3600 + 5 * 60, t.secondsSinceServiceDayStart)
    }

    @Test
    fun `parses past-midnight time without rolling the day`() {
        val t = GtfsTime.parse("25:13:00")
        assertEquals(25 * 3600 + 13 * 60, t.secondsSinceServiceDayStart)
    }

    @Test
    fun `resolves past-midnight time onto the following calendar day`() {
        val serviceDate = LocalDate.of(2026, 11, 2)
        val t = GtfsTime.parse("25:13:00")
        val resolved = t.toLocalDateTime(serviceDate)
        assertEquals(LocalDateTime.of(2026, 11, 3, 1, 13, 0), resolved)
    }

    @Test
    fun `resolves normal time onto the same calendar day`() {
        val serviceDate = LocalDate.of(2026, 11, 2)
        val t = GtfsTime.parse("08:05:00")
        assertEquals(LocalDateTime.of(2026, 11, 2, 8, 5, 0), t.toLocalDateTime(serviceDate))
    }

    @Test
    fun `compares chronologically`() {
        assertTrue(GtfsTime.parse("08:00:00") < GtfsTime.parse("08:00:01"))
        assertTrue(GtfsTime.parse("23:59:00") < GtfsTime.parse("24:01:00"))
    }
}
