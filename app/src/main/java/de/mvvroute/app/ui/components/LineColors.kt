package de.mvvroute.app.ui.components

import androidx.compose.ui.graphics.Color
import de.mvvroute.app.ui.theme.MvvBusOrangeDefault
import de.mvvroute.app.ui.theme.MvvGenericTransferGray
import de.mvvroute.app.ui.theme.MvvSBahnGreen
import de.mvvroute.app.ui.theme.MvvUBahnBlue

private val uBahnPattern = Regex("U\\d+", RegexOption.IGNORE_CASE)
private val sBahnPattern = Regex("S\\d+", RegexOption.IGNORE_CASE)

/**
 * Resolves the badge color for a line, mirroring the real MVV-App as closely as the data allows:
 * 1. [storedColors] - the GTFS feed's own route_color for this line, when the feed actually gives
 *    it a distinct value (confirmed accurate for MVV regional buses; see
 *    [de.mvvroute.app.data.gtfs.GtfsImporter.readLineColors]).
 * 2. Otherwise a built-in mode color, pixel-sampled from real screenshots of the MVV-App where
 *    possible (U-Bahn blue and the generic-"U" transfer gray are confirmed this way for at least
 *    one real line each), and reasoned from internally-consistent GTFS data for S-Bahn (every
 *    S-Bahn line shares one green in the feed, suggesting it's an intentional mode color). Trams
 *    and unmatched lines fall back to the same orange confirmed for city buses - there's no
 *    screenshot evidence for a separate tram color.
 */
fun resolveLineColor(lineShortName: String, storedColors: Map<String, String>): Color {
    val trimmed = lineShortName.trim()
    storedColors[trimmed]?.let { hex -> parseHexColorOrNull(hex)?.let { return it } }
    return when {
        trimmed.equals("U", ignoreCase = true) -> MvvGenericTransferGray
        de.mvvroute.app.data.gtfs.isAnySBahn(trimmed) -> MvvSBahnGreen
        trimmed.matches(uBahnPattern) -> MvvUBahnBlue
        trimmed.matches(sBahnPattern) -> MvvSBahnGreen
        else -> MvvBusOrangeDefault
    }
}

private fun parseHexColorOrNull(hex: String): Color? {
    val normalized = hex.removePrefix("#")
    if (!normalized.matches(Regex("[0-9A-Fa-f]{6}"))) return null
    val rgb = normalized.toInt(16)
    return Color(red = (rgb shr 16) and 0xFF, green = (rgb shr 8) and 0xFF, blue = rgb and 0xFF)
}
