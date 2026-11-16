package de.mvvroute.app.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import de.mvvroute.app.R
import de.mvvroute.app.data.repository.AlternativeConnection
import de.mvvroute.app.data.repository.AlternativeRide
import de.mvvroute.app.ui.estimate.AlternativesDialog
import de.mvvroute.app.ui.estimate.EstimateViewModel
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Picking an alternative: the whole row acts, not just the link at the bottom of it. */
@RunWith(RobolectricTestRunner::class)
class AlternativesDialogTest {
    @get:Rule val compose = createComposeRule()

    private fun at(hour: Int, minute: Int) = LocalDateTime.of(2026, 11, 16, hour, minute)

    private fun ride(line: String) = AlternativeRide(
        boardStopId = "a",
        boardStopName = "Klinikum Großhadern",
        line = line,
        headsign = "Garching",
        alightStopId = "b",
        alightStopName = "Alte Heide",
        departure = at(18, 18),
        arrival = at(18, 59),
        departureDelayMinutes = null,
        arrivalDelayMinutes = null,
    )

    private fun option(
        departure: LocalDateTime,
        arrival: LocalDateTime,
        cancelled: Boolean = false,
        rides: List<AlternativeRide> = listOf(ride("U6")),
    ) = AlternativeConnection(
        departure = departure,
        departureDelayMinutes = null,
        arrival = arrival,
        arrivalDelayMinutes = null,
        lines = rides.map { it.line },
        cancelled = cancelled,
        rides = rides,
    )

    private fun show(
        options: List<AlternativeConnection>,
        canGoEarlier: Boolean = false,
        isLoading: Boolean = false,
        onUse: (AlternativeConnection) -> Unit = {},
        onEarlier: () -> Unit = {},
        onLater: () -> Unit = {},
    ) {
        compose.setContent {
            MaterialTheme {
                AlternativesDialog(
                    state = EstimateViewModel.AlternativesState(
                        fromStopName = "Klinikum Großhadern",
                        isLoading = isLoading,
                        options = options,
                        // canGoEarlier is after > earliestAfter; MIN for both means "first page".
                        after = if (canGoEarlier) at(19, 0) else LocalDateTime.MIN,
                        earliestAfter = LocalDateTime.MIN,
                    ),
                    lineColors = emptyMap(),
                    onUse = onUse,
                    onEarlier = onEarlier,
                    onLater = onLater,
                    onDismiss = {},
                )
            }
        }
    }

    private fun label(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    @Test
    fun `tapping the times of a connection chooses it`() {
        var chosen: AlternativeConnection? = null
        val first = option(at(18, 18), at(18, 59))
        val second = option(at(18, 28), at(19, 9))
        show(listOf(first, second), onUse = { chosen = it })

        compose.onNodeWithText("18:28 – 19:09").performClick()

        assertEquals(second.departure, chosen?.departure)
    }

    @Test
    fun `the link inside the row still works`() {
        var chosen: AlternativeConnection? = null
        show(listOf(option(at(18, 18), at(18, 59))), onUse = { chosen = it })

        compose.onNodeWithText(label(R.string.alternatives_use)).performClick()

        assertEquals(at(18, 18), chosen?.departure)
    }

    @Test
    fun `earlier and later page through the connections`() {
        var earlier = 0
        var later = 0
        show(
            listOf(option(at(18, 18), at(18, 59))),
            canGoEarlier = true,
            onEarlier = { earlier++ },
            onLater = { later++ },
        )

        compose.onNodeWithText(label(R.string.estimate_earlier)).performClick()
        compose.onNodeWithText(label(R.string.estimate_later)).performClick()

        assertEquals(1, earlier)
        assertEquals(1, later)
    }

    @Test
    fun `earlier is not offered on the first page, which already starts as early as possible`() {
        show(listOf(option(at(18, 18), at(18, 59))), canGoEarlier = false)

        compose.onNodeWithText(label(R.string.estimate_earlier)).assertIsNotEnabled()
        compose.onNodeWithText(label(R.string.estimate_later)).assertIsEnabled()
    }

    @Test
    fun `the page already on screen stays while the next one loads`() {
        show(listOf(option(at(18, 18), at(18, 59))), isLoading = true)

        // Not replaced by the spinner - only the very first load takes over the sheet.
        compose.onNodeWithText("18:18 – 18:59").assertIsDisplayed()
        compose.onNodeWithText(label(R.string.estimate_later)).assertIsNotEnabled()
    }

    @Test
    fun `a cancelled connection is not offered and does nothing when tapped`() {
        var chosen: AlternativeConnection? = null
        show(listOf(option(at(18, 18), at(18, 59), cancelled = true)), onUse = { chosen = it })

        compose.onNodeWithText("18:18 – 18:59").performClick()

        assertNull(chosen)
    }

    @Test
    fun `a connection the planner gave no rides for is not offered`() {
        var chosen: AlternativeConnection? = null
        show(listOf(option(at(18, 18), at(18, 59), rides = emptyList())), onUse = { chosen = it })

        compose.onNodeWithText("18:18 – 18:59").performClick()

        assertNull(chosen)
    }
}
