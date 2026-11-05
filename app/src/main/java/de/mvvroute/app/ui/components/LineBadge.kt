package de.mvvroute.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** A small rounded, colored chip for a transit line, matching the MVV-App's own badge style. */
@Composable
fun LineBadge(lineShortName: String, storedColors: Map<String, String>, modifier: Modifier = Modifier) {
    val color = resolveLineColor(lineShortName, storedColors)
    LineBadge(lineShortName, color, modifier)
}

@Composable
fun LineBadge(lineShortName: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text = lineShortName,
        color = Color.White,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier
            // A full capsule/pill (percent-based, so it stays fully rounded at any badge width),
            // matching the reference trip-planner apps' line chips rather than a slightly-rounded
            // rectangle.
            .background(color, RoundedCornerShape(percent = 50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}
