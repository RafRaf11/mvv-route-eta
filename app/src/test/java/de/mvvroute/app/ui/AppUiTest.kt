package de.mvvroute.app.ui

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import de.mvvroute.app.MainActivity
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.WalkingPace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The real app started on the JVM (Robolectric) and driven through its screens - the checks a
 * person would otherwise do by tapping around after a build. A fresh install: no timetable,
 * no routes.
 */
@RunWith(RobolectricTestRunner::class)
class AppUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun text(@StringRes id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    @After
    fun resetPace() {
        WalkingPace.current = WalkingPace.NORMAL
    }

    @Test
    fun `a fresh install opens on the route list and asks for the timetable`() {
        compose.onNodeWithText(text(R.string.routes_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.routes_no_timetable)).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.routes_add_cd)).assertIsDisplayed()
    }

    @Test
    fun `the add button opens the editor, which explains the timetable is missing`() {
        compose.onNodeWithContentDescription(text(R.string.routes_add_cd)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.route_edit_title_new)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.route_edit_no_timetable_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.route_edit_go_to_settings)).assertIsDisplayed()
    }

    @Test
    fun `settings offer language, appearance, walking pace, saved places and backup`() {
        compose.onNodeWithText(text(R.string.nav_settings)).performClick()
        compose.waitForIdle()
        // "Settings" is both the screen's title and the bottom bar's label.
        compose.onAllNodesWithText(text(R.string.settings_title)).assertCountEquals(2)
        compose.onNodeWithText(text(R.string.settings_language_header)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.language_german)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.settings_walking_header)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.settings_places_header)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.settings_backup_header)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.settings_update_timetable)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `choosing a walking pace in settings changes the pace walks are timed at`() {
        compose.onNodeWithText(text(R.string.nav_settings)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.walking_pace_brisk)).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.walking_pace_brisk)).assertIsSelected()
        assertEquals(WalkingPace.BRISK, WalkingPace.current)
    }
}

/** The same app with the phone set to German: every screen checked here is in German. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "de")
class AppUiGermanTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `on a German phone the app speaks German`() {
        compose.onNodeWithText("Meine Routen").assertIsDisplayed()
        compose.onNodeWithText("Noch kein Fahrplan geladen. Öffne die Einstellungen und tippe auf „Fahrplan aktualisieren“.").assertIsDisplayed()
        compose.onNodeWithText("Einstellungen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Sprache").assertIsDisplayed()
        compose.onNodeWithText("Gehtempo").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Zügig").performScrollTo().assertIsDisplayed()
    }
}
