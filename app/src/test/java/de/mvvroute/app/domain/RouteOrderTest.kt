package de.mvvroute.app.domain

import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteOrderTest {
    private fun route(id: Long, pinned: Boolean) = PreferredRoute(id = id, name = "r$id", legs = emptyList(), pinned = pinned)
    // Favourites first, as the list shows them.
    private val list = listOf(route(1, true), route(2, true), route(3, false), route(4, false), route(5, false))

    @Test
    fun `routes move within their group`() {
        assertEquals(listOf(2L, 1L, 3L, 4L, 5L), RouteOrder.move(list, 0, 1)!!.map { it.id })
        assertEquals(listOf(1L, 2L, 5L, 3L, 4L), RouteOrder.move(list, 4, 2)!!.map { it.id })
    }

    @Test
    fun `favourites and other routes don't cross`() {
        assertNull(RouteOrder.move(list, 1, 2))
        assertNull(RouteOrder.move(list, 2, 0))
    }

    @Test
    fun `out of range or no move does nothing`() {
        assertNull(RouteOrder.move(list, 0, 0))
        assertNull(RouteOrder.move(list, 0, -1))
        assertNull(RouteOrder.move(list, 4, 5))
    }
}
