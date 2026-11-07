package de.mvvroute.app.data.repository

import de.mvvroute.app.data.mvg.MvgLocation

/**
 * What was typed into an address field, split so MVG can be asked: MVG's search finds
 * "Hauptstraße 1" but nothing for "Hauptstraße 1, 85748 Garching" - so the street and number
 * go to MVG, and a postcode or town typed after them filters what comes back. That matters:
 * "Hauptstraße 1" alone exists in some thirty towns around Munich.
 */
data class AddressQuery(
    /** Sent to MVG: the street and house number, or everything when there's no number. */
    val street: String,
    /** A five-digit German postcode, e.g. "85748". */
    val postCode: String? = null,
    /** A town typed after the house number, e.g. "Garching". */
    val town: String? = null,
) {
    /** Whether results need narrowing down - then MVG is asked for addresses only (more of them). */
    val isNarrowed: Boolean get() = postCode != null || town != null

    fun accepts(location: MvgLocation): Boolean {
        if (postCode != null && location.postCode != postCode && !location.name.contains(postCode)) return false
        if (town != null) {
            val place = location.place.orEmpty()
            // "Garching" finds "Garching b. München"; "Neufahrn" finds "Neufahrn bei Freising".
            if (!place.contains(town, ignoreCase = true) && !location.name.contains(town, ignoreCase = true)) return false
        }
        return true
    }

    companion object {
        private val POSTCODE = Regex("""(?<!\d)\d{5}(?!\d)""")

        /** Up to and including the house number ("Hauptstraße 1", "Hauptstraße 1a", "... 1 a"), then the rest. */
        private val STREET_AND_NUMBER = Regex("""^(.*?\d+(?:\s?[a-zA-Z](?![\p{L}]))?)(?:[\s,]+(.*))?$""")

        fun parse(text: String): AddressQuery {
            val trimmed = text.trim()
            val postCode = POSTCODE.find(trimmed)?.value
            val rest = (if (postCode != null) trimmed.replaceFirst(postCode, " ") else trimmed)
                .replace(Regex("""\s+"""), " ")
                .trim(' ', ',')
            if (rest.isEmpty()) return AddressQuery(street = postCode ?: trimmed, postCode = null)

            val match = STREET_AND_NUMBER.matchEntire(rest)
            val (street, town) = when {
                match != null -> match.groupValues[1].trim(' ', ',') to match.groupValues[2]
                // No house number: "Marienplatz, München" - the part after a comma is the town.
                rest.contains(',') -> rest.substringBefore(',') to rest.substringAfter(',')
                else -> rest to ""
            }
            return AddressQuery(
                street = street.trim(' ', ','),
                postCode = postCode,
                town = town.trim(' ', ',').takeIf { it.isNotEmpty() },
            )
        }
    }
}

/** "80687 München": the postcode and town of an MVG address, for showing under it. */
internal fun MvgLocation.area(): String? =
    listOfNotNull(postCode?.takeIf { it.isNotBlank() }, place?.takeIf { it.isNotBlank() })
        .joinToString(" ")
        .takeIf { it.isNotEmpty() }

/** "Musterstraße 12, 80687 München" - what a saved place keeps as its address. */
internal fun MvgLocation.fullAddress(): String {
    val area = area() ?: return name
    // MVG sometimes puts the postcode into the name already ("Parkring 3, 85748 Garching").
    return if (postCode != null && name.contains(postCode)) name else "$name, $area"
}
