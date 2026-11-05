package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.legTransfer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegTransferTest {

    // Two real Munich stops roughly 300m apart (Marienplatz and Rindermarkt area).
    private val marienplatz = MapPoint(48.1374, 11.5755)
    private val nearby = MapPoint(48.1366, 11.5721)

    @Test
    fun `a same-station change carries no walking distance`() {
        val transfer = legTransfer("Marienplatz", samePlace = true, from = marienplatz, to = marienplatz, gapMinutes = 5)

        assertTrue(transfer.samePlace)
        assertNull(transfer.walkMeters)
        assertEquals(0, transfer.walkMinutes)
        // With nothing to walk, the whole gap is slack.
        assertEquals(5, transfer.slackMinutes)
    }

    @Test
    fun `a change between different stops estimates distance and walking time`() {
        val transfer = legTransfer("Rindermarkt", samePlace = false, from = marienplatz, to = nearby, gapMinutes = 10)

        val metres = transfer.walkMeters!!
        // Haversine over this pair is ~270m; assert the band rather than a brittle exact value.
        assertTrue("expected ~270m, got $metres", metres in 230..310)
        assertEquals(5, transfer.walkMinutes)
        assertEquals(5, transfer.slackMinutes)
    }

    @Test
    fun `walking time is rounded up so a part-minute walk still costs a minute`() {
        // ~270m at 1.1 m/s is ~4.1 minutes, which must not round down to 4.
        val transfer = legTransfer("Rindermarkt", samePlace = false, from = marienplatz, to = nearby, gapMinutes = 10)
        assertEquals(5, transfer.walkMinutes)
    }

    @Test
    fun `unknown coordinates fall back to no walking estimate`() {
        val transfer = legTransfer("Somewhere", samePlace = false, from = null, to = nearby, gapMinutes = 4)

        assertNull(transfer.walkMeters)
        assertEquals(0, transfer.walkMinutes)
        assertEquals(4, transfer.slackMinutes)
    }

    @Test
    fun `a roomy change is not flagged as tight`() {
        val transfer = legTransfer("Marienplatz", samePlace = true, from = null, to = null, gapMinutes = 8)

        assertFalse(transfer.isTight)
        assertFalse(transfer.isImpossible)
    }

    @Test
    fun `a change with under two minutes of slack is flagged as tight`() {
        val transfer = legTransfer("Marienplatz", samePlace = true, from = null, to = null, gapMinutes = 1)

        assertTrue(transfer.isTight)
        assertFalse(transfer.isImpossible)
    }

    @Test
    fun `a walk longer than the gap is flagged as impossible`() {
        // ~5 minutes of walking with only 2 minutes to do it in.
        val transfer = legTransfer("Rindermarkt", samePlace = false, from = marienplatz, to = nearby, gapMinutes = 2)

        assertEquals(-3, transfer.slackMinutes)
        assertTrue(transfer.isTight)
        assertTrue(transfer.isImpossible)
    }
}
