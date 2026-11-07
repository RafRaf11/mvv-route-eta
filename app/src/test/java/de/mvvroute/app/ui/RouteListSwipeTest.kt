package de.mvvroute.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import de.mvvroute.app.MainActivity
import de.mvvroute.app.MvvRouteApplication
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The route list's swipe gestures, on the real app with one saved route. */
@RunWith(RobolectricTestRunner::class)
class RouteListSwipeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val name = "Home to Work"
    private val app get() = compose.activity.application as MvvRouteApplication

    @Before
    fun saveRoute() {
        runBlocking {
            // The app's database outlives a single test here; start each one from just this route.
            val repository = app.container.routeRepository
            repository.observeRoutes().first().forEach { repository.deleteRoute(it) }
            app.container.routeRepository.saveRoute(
                PreferredRoute(
                    name = name,
                    legs = listOf(Leg(boardStopId = "a", boardStopName = "Laim", lineShortName = "S-Bahn", alightStopId = "b", alightStopName = "Marienplatz")),
                ),
            )
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount(name) > 0 }
    }

    @Test
    fun `swiping left deletes the route and Undo brings it back`() {
        compose.onNodeWithText(name).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        val undo = compose.activity.getString(R.string.routes_undo)
        compose.onNodeWithText(undo).assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTextCount(name))

        compose.onNodeWithText(undo).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount(name) > 0 }
        compose.onNodeWithText(name).assertIsDisplayed()
        // Still saved: undo happened before the deletion went through.
        assertEquals(1, runBlocking { app.container.routeRepository.observeRoutes().first().size })
    }

    @Test
    fun `swiping right opens the editor`() {
        compose.onNodeWithText(name).performTouchInput { swipeRight() }
        compose.waitForIdle()
        compose.onNodeWithText(compose.activity.getString(R.string.route_edit_title_edit)).assertIsDisplayed()
    }

    @Test
    fun `dragging a route by its handle reorders the list and saves it`() {
        val second = runBlocking {
            app.container.routeRepository.saveRoute(
                PreferredRoute(name = "Work to Home", legs = listOf(Leg(boardStopId = "b", boardStopName = "Marienplatz", lineShortName = "U6", alightStopId = "a", alightStopName = "Laim"))),
            )
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Work to Home") > 0 }
        // Drag the second route above the first.
        compose.onNode(androidx.compose.ui.test.hasTestTag("drag-${second.id}"), useUnmergedTree = true).performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -40f))
            moveBy(androidx.compose.ui.geometry.Offset(0f, -200f))
            up()
        }
        compose.waitForIdle()
        compose.waitUntil(5_000) {
            runBlocking { app.container.routeRepository.observeRoutes().first().map { it.name } } == listOf("Work to Home", name)
        }
    }

    @Test
    fun `TalkBack's Move down action reorders too`() {
        runBlocking {
            app.container.routeRepository.saveRoute(PreferredRoute(name = "Work to Home", legs = emptyList()))
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Work to Home") > 0 }
        // The row (not its text) carries the accessibility actions, as TalkBack sees them.
        val label = compose.activity.getString(R.string.routes_move_down)
        val row = compose.onNode(
            androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText(name)) and
                androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.CustomActions),
        ).fetchSemanticsNode()
        val action = row.config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnUiThread { action.action() }
        compose.waitUntil(5_000) {
            runBlocking { app.container.routeRepository.observeRoutes().first().map { it.name } } == listOf("Work to Home", name)
        }
    }

    private fun androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>.onAllNodesWithTextCount(text: String): Int =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
