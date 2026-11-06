package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.PreferredRouteDao
import de.mvvroute.app.data.db.dao.RouteWithLegs
import de.mvvroute.app.data.db.entities.LegEntity
import de.mvvroute.app.data.db.entities.PreferredRouteEntity
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class PreferredRouteRepository(private val dao: PreferredRouteDao) {

    fun observeRoutes(): Flow<List<PreferredRoute>> =
        dao.observeAllWithLegs().map { list -> list.map { it.toDomain() } }

    suspend fun getRoute(routeId: Long): PreferredRoute? = dao.getWithLegs(routeId)?.toDomain()

    /** The first pinned route, or null when nothing is pinned. */
    suspend fun firstPinnedRoute(): PreferredRoute? = dao.getFirstPinnedWithLegs()?.toDomain()

    suspend fun setPinned(routeId: Long, pinned: Boolean) = dao.setPinned(routeId, pinned)

    /** Creates or fully replaces a route's legs. Returns the persisted route with real ids. */
    suspend fun saveRoute(route: PreferredRoute): PreferredRoute {
        val routeId = if (route.id == 0L) {
            dao.insertRoute(PreferredRouteEntity(name = route.name, position = dao.countRoutes()))
        } else {
            // Editing a route keeps its place in the list and its pinned state.
            val existing = dao.getRouteEntity(route.id)
            dao.updateRoute(
                PreferredRouteEntity(
                    id = route.id,
                    name = route.name,
                    position = existing?.position ?: 0,
                    pinned = existing?.pinned ?: false,
                ),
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
            )
        }
        val newIds = dao.replaceLegs(routeId, legEntities)

        return dao.getWithLegs(routeId)?.toDomain() ?: route.copy(
            id = routeId,
            legs = route.legs.zip(newIds) { leg, id -> leg.copy(id = id) },
        )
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
)

private fun LegEntity.toDomain(): Leg = Leg(
    id = id,
    boardStopId = boardStopId,
    boardStopName = boardStopName,
    lineShortName = lineShortName,
    alightStopId = alightStopId,
    alightStopName = alightStopName,
    minTransferMinutes = minTransferMinutes,
)
