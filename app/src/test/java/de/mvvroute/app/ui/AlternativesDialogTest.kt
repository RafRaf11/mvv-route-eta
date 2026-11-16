package de.mvvroute.app.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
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

    private fun show(options: List<AlternativeConnection>, onUse: (AlternativeConnection) -> Unit) {
        compose.setContent {
            MaterialTheme {
                AlternativesDialog(
                    state = EstimateViewModel.AlternativesState(
                        fromStopName = "Klinikum Großhadern",
                        isLoading = false,
                        options = options,
                    ),
                    lineColors = emptyMap(),
                    onUse = onUse,
                    onDismiss = {},
                )
            }
        }
    }

    @Test
    fun `tapping the times of a connection chooses it`() {
        var chosen: AlternativeConnection? = null
        val first = option(at(18, 18), at(18, 59))
        val second = option(at(18, 28), at(19, 9))
        show(listOf(first, second)) { chosen = it }

        compose.onNodeWithText("18:28 – 19:09").performClick()

        assertEquals(second.departure, chosen?.departure)
    }

    @Test
    fun `the link inside the row still works`() {
        var chosen: AlternativeConnection? = null
        show(listOf(option(at(18, 18), at(18, 59)))) { chosen = it }

        val useLabel = ApplicationProvider.getApplicationContext<Context>().getString(R.string.alternatives_use)
        compose.onNodeWithText(useLabel).performClick()

        assertEquals(at(18, 18), chosen?.departure)
    }

    @Test
    fun `a cancelled connection is not offered and does nothing when tapped`() {
        var chosen: AlternativeConnection? = null
        show(listOf(option(at(18, 18), at(18, 59), cancelled = true))) { chosen = it }

        compose.onNodeWithText("18:18 – 18:59").performClick()

        assertNull(chosen)
    }

    @Test
    fun `a connection the planner gave no rides for is not offered`() {
        var chosen: AlternativeConnection? = null
        show(listOf(option(at(18, 18), at(18, 59), rides = emptyList()))) { chosen = it }

        compose.onNodeWithText("18:18 – 18:59").performClick()

        assertNull(chosen)
    }
}
