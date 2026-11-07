package de.mvvroute.app.ui.components

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The dark map filter on the standard OSM tile colours. */
@RunWith(RobolectricTestRunner::class)
class MapTileFiltersTest {
    private val m = MapTileFilters.darkMatrix().array

    private fun apply(r: Int, g: Int, b: Int): IntArray = IntArray(3) { row ->
        val o = row * 5
        (m[o] * r + m[o + 1] * g + m[o + 2] * b + m[o + 4]).toInt().coerceIn(0, 255)
    }

    @Test
    fun `the light map background becomes a dark slate`() {
        val land = apply(242, 239, 233) // OSM's land colour
        assertTrue(land.joinToString(), land.all { it in 20..70 })
        assertTrue("slightly blue, like the app", land[2] >= land[0])
    }

    @Test
    fun `water stays blue and woods stay green, unlike a plain inversion`() {
        val water = apply(170, 211, 223)
        assertTrue(water.joinToString(), water[2] > water[0])
        val wood = apply(173, 209, 158)
        assertTrue(wood.joinToString(), wood[1] > wood[0] && wood[1] > wood[2])
    }

    @Test
    fun `dark label text becomes light`() {
        val text = apply(20, 20, 20)
        assertTrue(text.joinToString(), text.all { it > 150 })
    }
}
