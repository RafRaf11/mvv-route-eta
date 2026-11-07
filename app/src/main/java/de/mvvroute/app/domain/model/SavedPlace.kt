package de.mvvroute.app.domain.model

/** A named address the user saved, e.g. "Home" at Musterstraße 12. */
data class SavedPlace(
    val id: Long = 0,
    val name: String,
    val address: String,
    val lat: Double,
    val lon: Double,
) {
    /**
     * As a route's start or finish: labelled with the place's name, so the estimate reads
     * "Leave Home by 08:03" rather than repeating the street.
     */
    fun toEndpoint(): RouteEndpoint = RouteEndpoint(label = name, lat = lat, lon = lon)

    /** Whether typing [query] should suggest this place: its name or its address contains it. */
    fun matches(query: String): Boolean {
        val q = query.trim()
        return q.isNotEmpty() && (name.contains(q, ignoreCase = true) || address.contains(q, ignoreCase = true))
    }
}

/**
 * An address suggestion; [savedPlace] is set when it's one of the user's saved places.
 * [area] is shown under it ("80687 München"), [fullAddress] is what saving it as a place keeps
 * ("Musterstraße 12, 80687 München").
 */
data class AddressSuggestion(
    val endpoint: RouteEndpoint,
    val savedPlace: SavedPlace? = null,
    val area: String? = null,
    val fullAddress: String? = null,
) {
    /** The line under the suggestion: a saved place's address, else the postcode and town. */
    val detail: String? get() = savedPlace?.address ?: area
}
