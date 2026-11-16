package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.PreferredRouteDao
import de.mvvroute.app.data.db.dao.RouteWithLegs
import de.mvvroute.app.data.db.entities.LegEntity
import de.mvvroute.app.data.db.entities.PreferredRouteEntity
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class PreferredRouteRepository(private val dao: PreferredRouteDao) {

    fun observeRoutes(): Flow<List<PreferredRoute>> =
        dao.observeAllWithLegs().map { list -> list.map { it.toDomain() } }

    suspend fun getRoute(routeId: Long): PreferredRoute? = dao.getWithLegs(routeId)?.toDomain()

    /** The first pinned route, or null when nothing is pinned. */
    suspend fun firstPinnedRoute(): PreferredRoute? = dao.getFirstPinnedWithLegs()?.toDomain()

    /** Every pinned route, in list order. */
    suspend fun pinnedRoutes(): List<PreferredRoute> =
        dao.getAllWithLegsOnce().filter { it.route.pinned }.map { it.toDomain() }

    suspend fun setPinned(routeId: Long, pinned: Boolean) = dao.setPinned(routeId, pinned)

    /** Saves the list order the user dragged the routes into (favourites still sort first). */
    suspend fun setOrder(routeIds: List<Long>) = dao.setOrder(routeIds)

    /** Creates or fully replaces a route's legs. Returns the persisted route with real ids. */
    suspend fun saveRoute(route: PreferredRoute): PreferredRoute {
        val routeId = if (route.id == 0L) {
            dao.insertRoute(
                PreferredRouteEntity(name = route.name, position = dao.countRoutes()).withEndpoints(route.start, route.finish),
            )
        } else {
            // Editing a route keeps its place in the list and its pinned state.
            val existing = dao.getRouteEntity(route.id)
            dao.updateRoute(
                PreferredRouteEntity(
                    id = route.id,
                    name = route.name,
                    position = existing?.position ?: 0,
                    pinned = existing?.pinned ?: false,
                ).withEndpoints(route.start, route.finish),
            )
            route.id
        }

        val legEntities = route.legs.mapIndexed { index, leg ->
            LegEntity(
                routeId = routeId,
                position = index,
                boardStopId = leg.boardStopId,
                boardStopName = leg.boardStopName,
                lineShortName = leg.lineShortName,
                alightStopId = leg.alightStopId,
                alightStopName = leg.alightStopName,
                minTransferMinutes = leg.minTransferMinutes,
                extraLines = encodeExtraLines(leg.extraLines),
            )
        }
        val newIds = dao.replaceLegs(routeId, legEntities)

        return dao.getWithLegs(routeId)?.toDomain() ?: route.copy(
            id = routeId,
            legs = route.legs.zip(newIds) { leg, id -> leg.copy(id = id) },
        )
    }

    /** Replaces just the stored start/finish addresses, e.g. after a walk was re-measured. */
    suspend fun updateEndpoints(routeId: Long, start: RouteEndpoint?, finish: RouteEndpoint?) {
        val existing = dao.getRouteEntity(routeId) ?: return
        dao.updateRoute(existing.withEndpoints(start, finish))
    }

    suspend fun deleteRoute(route: PreferredRoute) {
        dao.deleteRoute(PreferredRouteEntity(id = route.id, name = route.name, position = 0))
    }
}

private fun RouteWithLegs.toDomain(): PreferredRoute = PreferredRoute(
    id = route.id,
    name = route.name,
    legs = legs.sortedBy { it.position }.map { it.toDomain() },
    pinned = route.pinned,
    start = route.startEndpoint(),
    finish = route.finishEndpoint(),
)

private fun PreferredRouteEntity.withEndpoints(start: RouteEndpoint?, finish: RouteEndpoint?) = copy(
    startLabel = start?.label,
    startLat = start?.lat,
    startLon = start?.lon,
    startWalkMinutes = start?.walkMinutes,
    startWalkMetres = start?.walkMetres,
    startWalkRouted = start?.walkRouted,
    startWalkStopId = start?.walkStopId,
    finishLabel = finish?.label,
    finishLat = finish?.lat,
    finishLon = finish?.lon,
    finishWalkMinutes = finish?.walkMinutes,
    finishWalkMetres = finish?.walkMetres,
    finishWalkRouted = finish?.walkRouted,
    finishWalkStopId = finish?.walkStopId,
)

private fun PreferredRouteEntity.startEndpoint(): RouteEndpoint? {
    val label = startLabel ?: return null
    return RouteEndpoint(
        label = label,
        lat = startLat ?: return null,
        lon = startLon ?: return null,
        walkMinutes = startWalkMinutes,
        walkMetres = startWalkMetres,
        walkRouted = startWalkRouted ?: false,
        walkStopId = startWalkStopId,
    )
}

private fun PreferredRouteEntity.finishEndpoint(): RouteEndpoint? {
    val label = finishLabel ?: return null
    return RouteEndpoint(
        label = label,
        lat = finishLat ?: return null,
        lon = finishLon ?: return null,
        walkMinutes = finishWalkMinutes,
        walkMetres = finishWalkMetres,
        walkRouted = finishWalkRouted ?: false,
        walkStopId = finishWalkStopId,
    )
}

private fun LegEntity.toDomain(): Leg = Leg(
    id = id,
    boardStopId = boardStopId,
    boardStopName = boardStopName,
    lineShortName = lineShortName,
    alightStopId = alightStopId,
    alightStopName = alightStopName,
    minTransferMinutes = minTransferMinutes,
    extraLines = decodeExtraLines(extraLines),
)

/**
 * A leg's further lines as one column. Commas separate them and a line name never contains one,
 * so no escaping is needed; blanks are dropped on the way in and out so a stray separator in a
 * hand-edited or migrated row cannot produce an empty line name.
 */
internal fun encodeExtraLines(lines: List<String>): String =
    lines.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(",")

internal fun decodeExtraLines(stored: String): List<String> =
    stored.split(',').map { it.trim() }.filter { it.isNotEmpty() }
