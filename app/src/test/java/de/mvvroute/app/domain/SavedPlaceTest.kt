package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.SavedPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPlaceTest {
    private val home = SavedPlace(id = 1, name = "Home", address = "Musterstraße 12", lat = 48.1455, lon = 11.5018)

    @Test
    fun `matches by name or address, ignoring case`() {
        assertTrue(home.matches("ho"))
        assertTrue(home.matches("HOME"))
        assertTrue(home.matches("muster"))
        assertTrue(home.matches(" 12 "))
        assertFalse(home.matches("Work"))
        assertFalse(home.matches("   "))
    }

    @Test
    fun `as an endpoint it is labelled with its name`() {
        val endpoint = home.toEndpoint()
        assertEquals("Home", endpoint.label)
        assertEquals(48.1455, endpoint.lat, 0.0)
        assertEquals(null, endpoint.walkMinutes)
    }
}
