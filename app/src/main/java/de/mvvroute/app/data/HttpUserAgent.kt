package de.mvvroute.app.data

import de.mvvroute.app.BuildConfig

/**
 * The one User-Agent sent to every outside service (MVG, MVV's GTFS feed, OSRM, Overpass and the
 * OSM tile servers). Their usage policies ask for an identifying agent; keeping it in one place
 * stops the copies drifting apart and keeps the version in it current.
 */
object HttpUserAgent {
    val VALUE: String = "MvvRouteEta/${BuildConfig.VERSION_NAME} (personal, non-commercial use; +https://github.com/RafRaf11/mvv-route-eta)"
}
