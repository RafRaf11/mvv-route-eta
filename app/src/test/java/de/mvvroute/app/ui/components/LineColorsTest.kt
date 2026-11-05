package de.mvvroute.app.ui.components

import de.mvvroute.app.ui.theme.MvvBusOrangeDefault
import de.mvvroute.app.ui.theme.MvvGenericTransferGray
import de.mvvroute.app.ui.theme.MvvSBahnGreen
import de.mvvroute.app.ui.theme.MvvUBahnBlue
import org.junit.Assert.assertEquals
import org.junit.Test

class LineColorsTest {

    @Test
    fun `a stored GTFS color takes priority over any built-in default`() {
        val color = resolveLineColor("266", mapOf("266" to "#005262"))
        assertEquals(0xFF005262.toInt(), color.toArgb())
    }

    @Test
    fun `an invalid stored color string falls back to the built-in default`() {
        val color = resolveLineColor("100", mapOf("100" to "not-a-color"))
        assertEquals(MvvBusOrangeDefault, color)
    }

    @Test
    fun `a bare U falls back to the generic transfer gray`() {
        assertEquals(MvvGenericTransferGray, resolveLineColor("U", emptyMap()))
    }

    @Test
    fun `a numbered U-Bahn line falls back to the built-in U-Bahn blue`() {
        assertEquals(MvvUBahnBlue, resolveLineColor("U6", emptyMap()))
        assertEquals(MvvUBahnBlue, resolveLineColor("u3", emptyMap()))
    }

    @Test
    fun `a numbered S-Bahn line falls back to the built-in S-Bahn green`() {
        assertEquals(MvvSBahnGreen, resolveLineColor("S1", emptyMap()))
    }

    @Test
    fun `an unmatched line falls back to the generic bus orange`() {
        assertEquals(MvvBusOrangeDefault, resolveLineColor("19", emptyMap()))
        assertEquals(MvvBusOrangeDefault, resolveLineColor("266", emptyMap()))
    }
}

private fun androidx.compose.ui.graphics.Color.toArgb(): Int {
    val r = (red * 255.0f + 0.5f).toInt()
    val g = (green * 255.0f + 0.5f).toInt()
    val b = (blue * 255.0f + 0.5f).toInt()
    val a = (alpha * 255.0f + 0.5f).toInt()
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}
