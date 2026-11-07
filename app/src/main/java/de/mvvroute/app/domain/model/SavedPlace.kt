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

/** An address suggestion; [savedPlace] is set when it's one of the user's saved places. */
data class AddressSuggestion(val endpoint: RouteEndpoint, val savedPlace: SavedPlace? = null)
