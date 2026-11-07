package de.mvvroute.app.ui

import de.mvvroute.app.ui.components.LineKind
import org.junit.Assert.assertEquals
import org.junit.Test

class LineKindTest {
    @Test
    fun `munich line names map to their vehicle`() {
        assertEquals(LineKind.SBAHN, LineKind.of("S1"))
        assertEquals(LineKind.SBAHN, LineKind.of("S"))
        assertEquals(LineKind.UBAHN, LineKind.of("U6"))
        assertEquals(LineKind.TRAM, LineKind.of("19"))
        assertEquals(LineKind.TRAM, LineKind.of("N19"))
        assertEquals(LineKind.BUS, LineKind.of("50"))
        assertEquals(LineKind.BUS, LineKind.of("X30"))
        assertEquals(LineKind.BUS, LineKind.of("N40"))
        assertEquals(LineKind.BUS, LineKind.of("210"))
        assertEquals(LineKind.OTHER, LineKind.of("RB"))
    }
}
