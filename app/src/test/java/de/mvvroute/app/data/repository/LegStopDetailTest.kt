package de.mvvroute.app.data.repository

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class LegStopDetailTest {
    private val t = LocalDateTime.of(2026, 11, 6, 23, 0)
    private val detail = LegStopDetail(
        stopsTravelled = 3,
        intermediateStops = listOf(
            LegIntermediateStop("A", t.plusMinutes(2), "de:1"),
            LegIntermediateStop("B", t.plusMinutes(4), "de:2"),
        ),
    )

    @Test
    fun `each stop uses its own live delay, falling back to the leg's`() {
        val adjusted = detail.withDelays(legDelayMinutes = 1, perStop = mapOf("de:2" to 3))
        assertEquals(t.plusMinutes(3), adjusted.intermediateStops[0].time)
        assertEquals(t.plusMinutes(7), adjusted.intermediateStops[1].time)
    }

    @Test
    fun `no delays leaves the timetable times`() {
        assertEquals(detail, detail.withDelays(null, null))
        assertEquals(detail, detail.withDelay(0))
    }

    @Test
    fun `a stop reported on time stays on time even when boarding was late`() {
        val adjusted = detail.withDelays(legDelayMinutes = 2, perStop = mapOf("de:1" to 0, "de:2" to 0))
        assertEquals(t.plusMinutes(2), adjusted.intermediateStops[0].time)
    }
}
