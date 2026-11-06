package de.mvvroute.app.domain.model

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Great-circle distance in metres (haversine). */
fun metresBetween(a: MapPoint, b: MapPoint): Double {
    val earthRadiusMetres = 6_371_000.0
    val lat1 = Math.toRadians(a.lat)
    val lat2 = Math.toRadians(b.lat)
    val deltaLat = Math.toRadians(b.lat - a.lat)
    val deltaLon = Math.toRadians(b.lon - a.lon)
    val h = sin(deltaLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(deltaLon / 2).pow(2)
    return 2 * earthRadiusMetres * asin(sqrt(h))
}
