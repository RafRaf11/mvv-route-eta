package de.mvvroute.app.data.repository

import de.mvvroute.app.data.mvg.MvgJson
import de.mvvroute.app.data.mvg.MvgLocation
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressQueryTest {

    @Test
    fun `street and number alone go to MVG as typed`() {
        assertEquals(AddressQuery("Musterstraße 12"), AddressQuery.parse("  Musterstraße 12 "))
        assertFalse(AddressQuery.parse("Musterstraße 12").isNarrowed)
    }

    @Test
    fun `a postcode is taken out of the query`() {
        assertEquals(AddressQuery("Hauptstraße 1", postCode = "85748"), AddressQuery.parse("Hauptstraße 1 85748"))
        assertEquals(AddressQuery("Hauptstraße 1", postCode = "85748"), AddressQuery.parse("Hauptstraße 1, 85748"))
        assertEquals(AddressQuery("Hauptstraße 1", postCode = "85579", town = "Neubiberg"), AddressQuery.parse("Hauptstraße 1, 85579 Neubiberg"))
    }

    @Test
    fun `a town after the house number narrows too`() {
        assertEquals(AddressQuery("Hauptstraße 1", town = "Eching"), AddressQuery.parse("Hauptstraße 1 Eching"))
        assertEquals(AddressQuery("Hauptstraße 1a", town = "Eching"), AddressQuery.parse("Hauptstraße 1a, Eching"))
        assertEquals(AddressQuery("Hauptstraße 1 a", town = "Gauting"), AddressQuery.parse("Hauptstraße 1 a Gauting"))
    }

    @Test
    fun `without a house number a comma separates the town`() {
        assertEquals(AddressQuery("Marienplatz", town = "München"), AddressQuery.parse("Marienplatz, München"))
        assertEquals(AddressQuery("Marienplatz"), AddressQuery.parse("Marienplatz"))
    }

    @Test
    fun `a postcode on its own is searched as it is`() {
        assertEquals(AddressQuery("85748"), AddressQuery.parse("85748"))
    }

    private val hauptstrasse1: List<MvgLocation> by lazy {
        MvgJson.decodeFromString(javaClass.classLoader!!.getResource("mvg/locations_hauptstrasse_1.json")!!.readText())
    }

    @Test
    fun `the recorded answer is narrowed by postcode or town`() {
        assertTrue(hauptstrasse1.size > 20)
        val byPostCode = hauptstrasse1.filter(AddressQuery.parse("Hauptstraße 1, 85579")::accepts)
        assertTrue(byPostCode.isNotEmpty())
        assertTrue(byPostCode.all { it.postCode == "85579" })
        val byTown = hauptstrasse1.filter(AddressQuery.parse("Hauptstraße 1 Haimhausen")::accepts)
        assertTrue(byTown.isNotEmpty())
        assertTrue(byTown.all { it.place == "Haimhausen" })
        assertTrue(hauptstrasse1.none(AddressQuery.parse("Hauptstraße 1, 10115")::accepts))
    }

    @Test
    fun `the full address carries postcode and town`() {
        val laim = MvgLocation(name = "Musterstraße 12", postCode = "80687", place = "München", latitude = 48.1, longitude = 11.5)
        assertEquals("80687 München", laim.area())
        assertEquals("Musterstraße 12, 80687 München", laim.fullAddress())
        // MVG sometimes has the postcode in the name already.
        val parkring = MvgLocation(name = "Parkring 3, 85748 Garching", postCode = "85748", place = "Garching b. München")
        assertEquals("Parkring 3, 85748 Garching", parkring.fullAddress())
        val bare = MvgLocation(name = "Somewhere")
        assertNull(bare.area())
        assertEquals("Somewhere", bare.fullAddress())
    }
}
