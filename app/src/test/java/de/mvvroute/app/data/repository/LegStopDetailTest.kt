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
        assertEquals(listOf(1, 3), adjusted.intermediateStops.map { it.delayMinutes })
        // Times stay as timetabled; the delay is shown next to them.
        assertEquals(t.plusMinutes(4), adjusted.intermediateStops[1].time)
    }

    @Test
    fun `no live data leaves stops without a delay`() {
        assertEquals(detail, detail.withDelays(null, null))
    }

    @Test
    fun `early and on-time stops keep their own value`() {
        val adjusted = detail.withDelays(legDelayMinutes = 2, perStop = mapOf("de:1" to 0, "de:2" to -1))
        assertEquals(listOf(0, -1), adjusted.intermediateStops.map { it.delayMinutes })
    }
}
