package de.mvvroute.app.shortcuts

import de.mvvroute.app.domain.model.PreferredRoute
import org.junit.Assert.assertEquals
import org.junit.Test

class FavouriteShortcutsTest {
    private fun route(id: Long, name: String, pinned: Boolean) = PreferredRoute(id = id, name = name, legs = emptyList(), pinned = pinned)

    @Test
    fun `favourites become shortcuts in list order, others don't`() {
        val routes = listOf(
            route(3, "Home to Work", pinned = true),
            route(1, "Laim to Garching", pinned = false),
            route(7, "Work to Home", pinned = true),
        )
        val specs = FavouriteShortcuts.specs(routes)
        assertEquals(listOf("route-3", "route-7"), specs.map { it.id })
        assertEquals(listOf(0, 1), specs.map { it.rank })
        assertEquals(7L, specs[1].routeId)
    }

    @Test
    fun `at most four, and long names are shortened for the short label`() {
        val routes = (1L..6L).map { route(it, "Martinsried, Kopernikusweg to Alte Heide $it", pinned = true) }
        val specs = FavouriteShortcuts.specs(routes)
        assertEquals(4, specs.size)
        assertEquals(25, specs.first().shortLabel.length)
        assertEquals("Martinsried, Kopernikusweg to Alte Heide 1", specs.first().longLabel)
    }
}
