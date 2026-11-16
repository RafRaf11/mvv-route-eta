package de.mvvroute.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.Leg

/** A small rounded, colored chip for a transit line, matching the MVV-App's own badge style. */
@Composable
fun LineBadge(lineShortName: String, storedColors: Map<String, String>, modifier: Modifier = Modifier) {
    val color = resolveLineColor(lineShortName, storedColors)
    LineBadge(lineShortName, color, modifier)
}

@Composable
fun LineBadge(lineShortName: String, color: Color, modifier: Modifier = Modifier) {
    // Screen readers say "U-Bahn U2" / "Bus 50" rather than spelling out "U 2".
    val description = when (LineKind.of(lineShortName)) {
        LineKind.SBAHN -> stringResource(R.string.line_kind_sbahn, lineShortName)
        LineKind.UBAHN -> stringResource(R.string.line_kind_ubahn, lineShortName)
        LineKind.TRAM -> stringResource(R.string.line_kind_tram, lineShortName)
        LineKind.BUS -> stringResource(R.string.line_kind_bus, lineShortName)
        LineKind.OTHER -> stringResource(R.string.line_kind_other, lineShortName)
    }
    Text(
        text = lineShortName,
        color = Color.White,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier
            .semantics { contentDescription = description }
            // A full capsule/pill (percent-based, so it stays fully rounded at any badge width),
            // matching the reference trip-planner apps' line chips rather than a slightly-rounded
            // rectangle.
            .background(color, RoundedCornerShape(percent = 50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/**
 * Every line a leg will accept, as badges. One badge for the usual leg; for a leg that takes
 * whichever of several lines comes first, each line gets its own badge in its own colour, kept
 * tight together so the group still reads as one leg.
 */
@Composable
fun LegLineBadges(leg: Leg, storedColors: Map<String, String>, modifier: Modifier = Modifier) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        for (line in leg.lines) LineBadge(line, storedColors)
    }
}

/** What kind of vehicle a Munich line name stands for, for accessibility labels. */
enum class LineKind {
    SBAHN, UBAHN, TRAM, BUS, OTHER;

    companion object {
        // MVG tram lines (day and night); every other plain number is a bus.
        private val tramNumbers = setOf(12, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 25, 26, 27, 28, 29, 37)

        fun of(line: String): LineKind {
            val name = line.trim().uppercase()
            val number = name.trimStart('N', 'X').toIntOrNull()
            return when {
                name == "S" || name.matches(Regex("S\\d+")) -> SBAHN
                name == "U" || name.matches(Regex("U\\d+")) -> UBAHN
                number != null && !name.startsWith("X") && number in tramNumbers -> TRAM
                number != null -> BUS
                else -> OTHER
            }
        }
    }
}
