package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.gtfs.GtfsImporter
import de.mvvroute.app.data.gtfs.ROAD_BASED_GTFS_ROUTE_TYPES
import de.mvvroute.app.data.gtfs.TripStopCall
import de.mvvroute.app.data.gtfs.TripStopQuery
import de.mvvroute.app.data.mvg.MvgApiClient
import de.mvvroute.app.data.routing.OsrmRoutingClient
import de.mvvroute.app.data.routing.OverpassRouteClient
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.MapStop
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.RouteMapData
import de.mvvroute.app.domain.model.RouteMapSegment
import de.mvvroute.app.data.gtfs.isAnySBahn
import de.mvvroute.app.data.mvg.MvgJourneys
import de.mvvroute.app.data.mvg.MvgPlace
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.RouteMapWalk
import de.mvvroute.app.data.mvg.MvgMatching
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * The map side of an estimate: line and walking paths (MVG, Overpass, OSRM, with on-disk caches),
 * stop markers, and the walks to and from a route's start and finish addresses.
 * Split out of [EstimationRepository], which keeps timetable and live-departure work.
 */
class RouteMapRepository(
    private val cacheDao: GtfsCacheDao,
    private val gtfsRootDir: File,
    private val mvgApiClient: MvgApiClient,
    private val importer: GtfsImporter,
    private val roadRoutingClient: OsrmRoutingClient,
    private val overpassRouteClient: OverpassRouteClient,
) {
    private val alignmentCache = ConcurrentHashMap<Pair<String, List<MapPoint>>, List<MapPoint>>()
    /** Real alignments survive app restarts here, so Overpass is asked once per line stretch, not once per session. */
    private val alignmentDir: File get() = File(gtfsRootDir, "alignments")
    private val extractedDir: File get() = File(gtfsRootDir, "extracted")

    /**
     * Resolves a resolved estimate's legs into map-ready geometry: for each leg, every real
     * station its *actual chosen trip* calls at between board and alight (see
     * [RouteMapSegment]'s kdoc for why this still isn't the real street/rail curve - except for a
     * bus leg, where [roadRoutingClient] snaps those same stop coordinates onto the real road
     * network; see its kdoc for the trade-offs of that). Falls back to a plain two-point
     * board-to-alight segment for a leg if the detailed stop sequence can't be resolved (feed not
     * on disk, trip not found) - degraded, not missing. Legs whose stop coordinates aren't in the
     * cached station table (e.g. a stale/partial timetable) are skipped entirely rather than
     * failing the whole map. Returns null only if nothing could be resolved.
     */
    suspend fun mapDataFor(estimate: RouteEstimate): RouteMapResult = withContext(Dispatchers.IO) {
        val (stopDetails, linePerLeg, pendingSegments, stops) = stopsFor(estimate)
        // Each leg's geometry is an independent lookup, so they go out together; the Overpass
        // client itself queues its requests to stay inside the public servers' limits.
        val segments = coroutineScope {
            pendingSegments
                .map { pending -> async { RouteMapSegment(pending.lineShortName, alignmentFor(pending), pending.legIndex) } }
                .awaitAll()
        }
        val walks = coroutineScope {
            pendingSegments.zipWithNext()
                .filter { (a, b) -> b.legIndex == a.legIndex + 1 }
                .map { (a, b) ->
                    val from = segments[pendingSegments.indexOf(a)].points.last()
                    val to = segments[pendingSegments.indexOf(b)].points.first()
                    async { walkBetween(a, b, from, to, allowNetwork = true) }
                }
                .awaitAll()
                .filterNotNull()
        }
        RouteMapResult(
            mapData = if (segments.isEmpty()) null else RouteMapData(segments, snapStopsToLines(stops, segments), walks),
            stopDetailsPerLeg = stopDetails,
            linePerLeg = linePerLeg,
        )
    }

    /**
     * Moves each stop's dot onto the nearest drawn line through it. Only real paths are snapped
     * to: a straight-hop fallback runs through the station coordinates already.
     */
    private fun snapStopsToLines(stops: List<MapStop>, segments: List<RouteMapSegment>): List<MapStop> =
        stops.map { stop ->
            val snapped = segments.asSequence()
                .mapNotNull { de.mvvroute.app.domain.model.RouteGeometry.snapToPath(stop.point, it.points) }
                .minByOrNull { de.mvvroute.app.domain.model.metresBetween(it, stop.point) }
            if (snapped != null) stop.copy(point = snapped) else stop
        }

    /**
     * The fast half of [mapDataFor]: each leg's stop list plus whatever line geometry is already
     * cached (straight lines otherwise), with no network. Lets the screen show the stops while
     * the real line geometry is still being fetched.
     */
    suspend fun quickMapDataFor(estimate: RouteEstimate): RouteMapResult = withContext(Dispatchers.IO) {
        val (stopDetails, linePerLeg, pendingSegments, stops) = stopsFor(estimate)
        val segments = pendingSegments.map { pending ->
            val cached = alignmentCache[pending.lineShortName to pending.stopPoints] ?: readStoredAlignment(pending)
            RouteMapSegment(pending.lineShortName, cached ?: pending.stopPoints, pending.legIndex)
        }
        val walks = pendingSegments.zipWithNext()
            .filter { (a, b) -> b.legIndex == a.legIndex + 1 }
            .mapNotNull { (a, b) ->
                walkBetween(
                    a, b,
                    segments[pendingSegments.indexOf(a)].points.last(),
                    segments[pendingSegments.indexOf(b)].points.first(),
                    allowNetwork = false,
                )
            }
        RouteMapResult(
            mapData = if (segments.isEmpty()) null else RouteMapData(segments, snapStopsToLines(stops, segments), walks),
            stopDetailsPerLeg = stopDetails,
            linePerLeg = linePerLeg,
        )
    }

    /**
     * The walk from [from] to [stopId]: MVG's walking route where it has one, otherwise a
     * straight-line estimate at walking pace (the same 1.1 m/s used for transfers).
     */
    suspend fun walkFromHere(from: MapPoint, stopId: String): WalkFromHere? =
        walkBetweenPointAndStop(from, stopId, towardsStop = true)
            ?.let { it.copy(minutes = de.mvvroute.app.domain.model.WalkingPace.current.scale(it.minutes)) }

    /**
     * On foot between an address [point] and the station [stopId] - to it when [towardsStop],
     * else from it. MVG's walking router first, then a straight line at walking pace. Null only
     * when the station isn't in the timetable cache and MVG couldn't route it either.
     */
    suspend fun walkBetweenPointAndStop(point: MapPoint, stopId: String, towardsStop: Boolean): WalkFromHere? {
        val nowUtc = java.time.Instant.now().toString()
        val address = MvgPlace.Coordinate(point.lat, point.lon)
        val station = MvgPlace.Station(stopId)
        val connections = runCatching {
            if (towardsStop) {
                mvgApiClient.routesBetween(address, station, nowUtc, listOf("PEDESTRIAN"))
            } else {
                mvgApiClient.routesBetween(station, address, nowUtc, listOf("PEDESTRIAN"))
            }
        }.getOrNull().orEmpty()
        MvgJourneys.walkFrom(connections)?.let { walk ->
            writePoints(endpointWalkFile(point, stopId, towardsStop), walk.path)
            return WalkFromHere(walk.minutes, walk.metres, walk.fromLabel, walk.path, routed = true)
        }

        // Fallback: straight line to the station's coordinates.
        val stationRow = cacheDao.station(stopId) ?: return null
        val target = MapPoint(stationRow.lat, stationRow.lon)
        val metres = de.mvvroute.app.domain.model.metresBetween(point, target)
        return WalkFromHere(
            minutes = de.mvvroute.app.domain.model.straightLineWalkMinutes(metres),
            metres = metres.toInt(),
            fromLabel = null,
            path = if (towardsStop) listOf(point, target) else listOf(target, point),
            routed = false,
        )
    }

    /**
     * [route] with its start/finish walks worked out for its current first and last stops.
     * A stored walk is kept if it was routed by MVG for the same stop, unless [force]; a walk
     * that can't be worked out at all keeps whatever was stored.
     */
    suspend fun withEndpointWalks(route: PreferredRoute, force: Boolean = false): PreferredRoute {
        val firstStop = route.legs.firstOrNull()?.boardStopId
        val lastStop = route.legs.lastOrNull()?.alightStopId
        suspend fun refreshed(endpoint: RouteEndpoint?, stopId: String?, towardsStop: Boolean): RouteEndpoint? {
            if (endpoint == null || stopId.isNullOrBlank()) return endpoint
            if (!force && endpoint.walkRouted && endpoint.walkStopId == stopId && endpoint.walkMinutes != null) return endpoint
            val walk = walkBetweenPointAndStop(endpoint.point, stopId, towardsStop) ?: return endpoint
            // Don't replace a routed walk for this stop with a straight-line guess from a bad connection.
            if (!walk.routed && endpoint.walkRouted && endpoint.walkStopId == stopId) return endpoint
            return endpoint.copy(
                walkMinutes = walk.minutes,
                walkMetres = walk.metres,
                walkRouted = walk.routed,
                walkStopId = stopId,
            )
        }
        return coroutineScope {
            val start = async { refreshed(route.start, firstStop, towardsStop = true) }
            val finish = async { refreshed(route.finish, lastStop, towardsStop = false) }
            route.copy(start = start.await(), finish = finish.await())
        }
    }

    /**
     * The walking paths from the start address to where the first leg's line starts, and from
     * where the last leg's line ends to the finish address, for the map. Routed from that drawn
     * point - the real platform once the line geometry is MVG's - rather than from the station's
     * centre, which can be out in the road and leave the walk hanging off the line. Without
     * [mapData] (or a segment for that leg), the station is used. Routed paths are cached on
     * disk; a failure draws a straight line.
     */
    suspend fun endpointWalkPaths(route: PreferredRoute, mapData: RouteMapData?): EndpointWalkPaths = coroutineScope {
        val lastLeg = route.legs.lastIndex
        val startAnchor = mapData?.segments?.firstOrNull { it.legIndex == 0 }?.points?.firstOrNull()
        val finishAnchor = mapData?.segments?.lastOrNull { it.legIndex == lastLeg }?.points?.lastOrNull()
        val start = route.start?.let { endpoint ->
            val stopId = route.legs.firstOrNull()?.boardStopId ?: return@let null
            async { anchoredWalk(endpoint.point, stopId, startAnchor, towardsStop = true) }
        }
        val finish = route.finish?.let { endpoint ->
            val stopId = route.legs.lastOrNull()?.alightStopId ?: return@let null
            async { anchoredWalk(endpoint.point, stopId, finishAnchor, towardsStop = false) }
        }
        val startWalk = start?.await()
        val finishWalk = finish?.await()
        EndpointWalkPaths(
            walks = listOfNotNull(startWalk?.first, finishWalk?.first),
            startMeasured = startWalk?.second,
            finishMeasured = finishWalk?.second,
        )
    }

    /**
     * The drawn walk, plus its MVG-measured minutes and metres when it was routed from the
     * platform (null otherwise) - kept beside the cached path, so a cached walk still has them.
     */
    private suspend fun anchoredWalk(
        address: MapPoint,
        stopId: String,
        anchor: MapPoint?,
        towardsStop: Boolean,
    ): Pair<RouteMapWalk, Pair<Int, Int>?>? {
        var measured: Pair<Int, Int>? = null
        val stopPoint = anchor ?: cacheDao.station(stopId)?.let { MapPoint(it.lat, it.lon) } ?: return null
        val raw = if (anchor != null) {
            val file = cacheFile(
                "walk-anchored|" + "%.6f,%.6f|%.6f,%.6f|$towardsStop".format(
                    java.util.Locale.ROOT, address.lat, address.lon, anchor.lat, anchor.lon,
                ),
            )
            val metaFile = File(file.path + ".meta")
            measured = runCatching {
                metaFile.readText().split(',').let { it[0].trim().toInt() to it[1].trim().toInt() }
            }.getOrNull()
            readPoints(file)?.takeIf { measured != null } ?: run {
                val nowUtc = java.time.Instant.now().toString()
                val addressPlace = MvgPlace.Coordinate(address.lat, address.lon)
                val anchorPlace = MvgPlace.Coordinate(anchor.lat, anchor.lon)
                val connections = runCatching {
                    if (towardsStop) {
                        mvgApiClient.routesBetween(addressPlace, anchorPlace, nowUtc, listOf("PEDESTRIAN"))
                    } else {
                        mvgApiClient.routesBetween(anchorPlace, addressPlace, nowUtc, listOf("PEDESTRIAN"))
                    }
                }.getOrNull().orEmpty()
                MvgJourneys.walkFrom(connections)?.let { walk ->
                    writePoints(file, walk.path)
                    runCatching { metaFile.writeText("${walk.minutes},${walk.metres}") }
                    measured = walk.minutes to walk.metres
                    walk.path
                }
            }
        } else {
            readPoints(endpointWalkFile(address, stopId, towardsStop))
                ?: walkBetweenPointAndStop(address, stopId, towardsStop)?.path
        }
        val from = if (towardsStop) address else stopPoint
        val to = if (towardsStop) stopPoint else address
        return RouteMapWalk(de.mvvroute.app.domain.model.RouteGeometry.connectWalk(raw.orEmpty(), from, to)) to measured
    }

    private fun endpointWalkFile(point: MapPoint, stopId: String, towardsStop: Boolean): File =
        cacheFile("walk|" + "%.6f,%.6f".format(java.util.Locale.ROOT, point.lat, point.lon) + "|$stopId|$towardsStop")

    /** MVG journeys per (from, to, time, modes), briefly shared by the map, walks and live stop times. */
    private val mvgRoutesCache = ConcurrentHashMap<String, Pair<Long, Deferred<List<de.mvvroute.app.data.mvg.MvgConnection>?>>>()

    /**
     * Forgets the cached journey-planner answers, so the next lookup really asks MVG.
     *
     * Only the live ones: the line geometry and walking paths beside them are cached on disk
     * because they don't change, and throwing those away would redraw the map for nothing.
     */
    fun invalidateLiveCaches() = mvgRoutesCache.clear()

    private suspend fun mvgRoutes(
        from: String,
        to: String,
        departureUtc: String,
        transportTypes: List<String>,
    ): List<de.mvvroute.app.data.mvg.MvgConnection>? {
        val key = "$from|$to|$departureUtc|${transportTypes.joinToString(",")}"
        val now = System.currentTimeMillis()
        val cached = mvgRoutesCache[key]?.takeIf { now - it.first < DEPARTURES_CACHE_MILLIS }?.second
        val deferred = cached ?: fetchScope.async {
            runCatching { mvgApiClient.routes(from, to, departureUtc, transportTypes) }.getOrNull()
        }.also { mvgRoutesCache[key] = now to it }
        return deferred.await()
    }

    /**
     * The part of an MVG journey that rides one of [lines] from [boardStopId] to [alightStopId],
     * preferring the one leaving at [scheduledDeparture] - i.e. the same trip the estimate chose.
     * With [requireSameDeparture], only that exact departure counts.
     */
    internal suspend fun mvgPartFor(
        lines: List<String>,
        routeType: Int?,
        boardStopId: String,
        alightStopId: String,
        scheduledDeparture: LocalDateTime,
        requireSameDeparture: Boolean,
    ): de.mvvroute.app.data.mvg.MvgConnectionPart? {
        val departureUtc = scheduledDeparture.minusMinutes(2).atZone(MUNICH_ZONE).toInstant().toString()
        val transportTypes = listOfNotNull(MvgMatching.transportTypeFor(lines, routeType))
        val connections = mvgRoutes(boardStopId, alightStopId, departureUtc, transportTypes) ?: return null
        return MvgMatching.matchPart(connections, lines, boardStopId, alightStopId, scheduledDeparture, MUNICH_ZONE, requireSameDeparture)
    }

    private data class ResolvedStops(
        val stopDetails: List<LegStopDetail?>,
        val linePerLeg: List<String?>,
        val pendingSegments: List<PendingSegment>,
        val stops: List<MapStop>,
    )

    /** The last resolved stops, so the quick and full map passes don't each re-read trips.txt. */
    @Volatile private var lastResolvedStops: Pair<List<LegEstimateKey>, ResolvedStops>? = null

    private data class LegEstimateKey(val tripId: String, val board: String, val alight: String, val departure: LocalDateTime)

    private suspend fun stopsFor(estimate: RouteEstimate): ResolvedStops {
        val key = estimate.legEstimates.map { LegEstimateKey(it.tripId, it.leg.boardStopId, it.leg.alightStopId, it.scheduledDeparture) }
        lastResolvedStops?.takeIf { it.first == key }?.let { return it.second }
        return resolveStops(estimate).also { lastResolvedStops = key to it }
    }

    private suspend fun resolveStops(estimate: RouteEstimate): ResolvedStops {
        val tripIds = estimate.legEstimates.map { it.tripId }.toSet()
        val queries = estimate.legEstimates.map { TripStopQuery(it.tripId, it.leg.boardStopId, it.leg.alightStopId) }
        val stationSequenceByQuery: Map<TripStopQuery, List<TripStopCall>>
        val routeInfoByTrip: Map<String, de.mvvroute.app.data.gtfs.TripRouteInfo>
        if (extractedDir.isDirectory) {
            stationSequenceByQuery = importer.readTripStopSequence(extractedDir, queries)
            routeInfoByTrip = importer.readRouteInfo(extractedDir, tripIds)
        } else {
            stationSequenceByQuery = emptyMap()
            routeInfoByTrip = emptyMap()
        }

        val stopCache = HashMap<String, MapStop?>()
        suspend fun stopFor(stationId: String): MapStop? =
            stopCache.getOrPut(stationId) {
                cacheDao.station(stationId)?.let { MapStop(it.name, MapPoint(it.lat, it.lon)) }
            }

        val pendingSegments = mutableListOf<PendingSegment>()
        val stopDetails = mutableListOf<LegStopDetail?>()
        for ((legIndex, legEstimate) in estimate.legEstimates.withIndex()) {
            val leg = legEstimate.leg
            val query = TripStopQuery(legEstimate.tripId, leg.boardStopId, leg.alightStopId)
            val calls = stationSequenceByQuery[query]?.takeIf { it.size >= 2 }

            stopDetails += calls?.let { resolved ->
                // GTFS call times are seconds since the service day's start, and the engine already
                // placed this leg's boarding on a real date - so anchoring on the boarding call
                // turns every other call into a real timestamp, past-midnight ones included.
                val serviceDayStart = legEstimate.scheduledDeparture
                    .minusSeconds(resolved.first().departureSeconds.toLong())
                LegStopDetail(
                    stopsTravelled = resolved.size - 1,
                    intermediateStops = resolved.drop(1).dropLast(1).mapNotNull { call ->
                        stopFor(call.stationId)?.let { stop ->
                            LegIntermediateStop(
                                stationId = call.stationId,
                                name = stop.name,
                                time = serviceDayStart
                                    .plusSeconds(call.arrivalSeconds.toLong()),
                            )
                        }
                    },
                )
            }

            val stationIds = calls?.map { it.stationId } ?: listOf(leg.boardStopId, leg.alightStopId)
            val stopPoints = stationIds.mapNotNull { stopFor(it)?.point }
            if (stopPoints.size < 2) continue

            val info = routeInfoByTrip[legEstimate.tripId]
            // A leg that accepts more than one line - "any S-Bahn", or bus 50 and 150 over the
            // same stretch - is drawn in the colours of the line the chosen trip actually runs.
            val acceptsSeveral = leg.hasAlternativeLines || isAnySBahn(leg.lineShortName)
            val drawnLine = info?.lineShortName?.takeIf { it.isNotBlank() && acceptsSeveral }
                ?: legEstimate.line
            pendingSegments += PendingSegment(
                legIndex = legIndex,
                lineShortName = drawnLine,
                stopPoints = stopPoints,
                routeType = info?.routeType,
                boardStopId = leg.boardStopId,
                alightStopId = leg.alightStopId,
                departure = legEstimate.scheduledDeparture,
            )
        }

        val linePerLeg = estimate.legEstimates.map { routeInfoByTrip[it.tripId]?.lineShortName?.takeIf { name -> name.isNotBlank() } }
        return ResolvedStops(stopDetails, linePerLeg, pendingSegments, stopCache.values.filterNotNull())
    }

    /** A leg's stops resolved and waiting for its line geometry to be looked up. */
    private data class PendingSegment(
        val legIndex: Int,
        val lineShortName: String,
        val stopPoints: List<MapPoint>,
        val routeType: Int?,
        val boardStopId: String,
        val alightStopId: String,
        val departure: LocalDateTime,
    )

    /**
     * The path MVG's own journey planner draws for this ride: ask it for connections between the
     * leg's two stations around the leg's departure and take the part on the same line that
     * runs exactly board-to-alight. Same servers as the live delays, so it works wherever those
     * do - unlike the public Overpass servers, which are often overloaded or unreachable.
     */
    private suspend fun mvgPathFor(pending: PendingSegment): List<MapPoint>? =
        mvgPartFor(
            lines = listOf(pending.lineShortName),
            routeType = pending.routeType,
            boardStopId = pending.boardStopId,
            alightStopId = pending.alightStopId,
            scheduledDeparture = pending.departure,
            requireSameDeparture = false,
        )?.pathPolyline
            ?.takeIf { it.isNotBlank() }
            ?.let { de.mvvroute.app.domain.model.RouteGeometry.decodePolyline(it) }
            ?.takeIf { it.size >= 2 }

    /**
     * The walk between two consecutive legs, as MVG's planner draws it: the in-station path from
     * one platform to the next, or a footpath between two stations. Falls back to a straight
     * dotted hop between the two lines' ends. Null when the change needs no visible walk.
     */
    private suspend fun walkBetween(
        arriving: PendingSegment,
        departing: PendingSegment,
        from: MapPoint,
        to: MapPoint,
        allowNetwork: Boolean,
    ): de.mvvroute.app.domain.model.RouteMapWalk? {
        val key = "walk|${arriving.lineShortName}|${arriving.boardStopId}|${arriving.alightStopId}|" +
            "${departing.lineShortName}|${departing.boardStopId}|${departing.alightStopId}"
        val file = cacheFile(key)
        val stored = readPoints(file)
        val path = stored
            ?: if (allowNetwork) mvgWalkFor(arriving, departing)?.also { writePoints(file, it) } else null

        // Join the walk onto both lines so the dotted path reads as one continuous route.
        val points = buildList {
            add(from)
            path?.let { addAll(it) }
            add(to)
        }.fold(mutableListOf<MapPoint>()) { acc, p ->
            if (acc.isEmpty() || de.mvvroute.app.domain.model.metresBetween(acc.last(), p) > 1.0) acc += p
            acc
        }
        val length = points.zipWithNext().sumOf { (a, b) -> de.mvvroute.app.domain.model.metresBetween(a, b) }
        return if (points.size >= 2 && length >= MIN_DRAWN_WALK_METRES) de.mvvroute.app.domain.model.RouteMapWalk(points) else null
    }

    private suspend fun mvgWalkFor(arriving: PendingSegment, departing: PendingSegment): List<MapPoint>? {
        fun matches(part: de.mvvroute.app.data.mvg.MvgConnectionPart, pending: PendingSegment): Boolean {
            val label = part.line?.label.orEmpty()
            val sameLine = MvgMatching.sameLine(pending.lineShortName, label)
            return sameLine && part.from?.stationGlobalId == pending.boardStopId &&
                part.to?.stationGlobalId == pending.alightStopId
        }
        fun decode(polyline: String?) =
            polyline?.takeIf { it.isNotBlank() }?.let { de.mvvroute.app.domain.model.RouteGeometry.decodePolyline(it) }.orEmpty()

        // 1) A planner journey that rides both legs: its interchange path is the real walk.
        val departureUtc = arriving.departure.minusMinutes(2).atZone(MUNICH_ZONE).toInstant().toString()
        val bothLegs = runCatching {
            mvgApiClient.routes(arriving.boardStopId, departing.alightStopId, departureUtc)
        }.getOrNull().orEmpty()
        for (connection in bothLegs) {
            val parts = connection.parts
            val first = parts.indexOfFirst { matches(it, arriving) }
            if (first < 0) continue
            val next = (first + 1 until parts.size).firstOrNull { parts[it].line?.transportType != "PEDESTRIAN" } ?: continue
            if (!matches(parts[next], departing)) continue
            val walk = decode(parts[first].interchangePathPolyline) +
                (first + 1 until next).flatMap { decode(parts[it].pathPolyline) }
            if (walk.size >= 2) return walk
        }

        // 2) Between two different stations: a walking-only journey between them.
        if (arriving.alightStopId != departing.boardStopId) {
            val arrivalUtc = arriving.departure.atZone(MUNICH_ZONE).toInstant().toString()
            val footOnly = runCatching {
                mvgApiClient.routes(arriving.alightStopId, departing.boardStopId, arrivalUtc)
            }.getOrNull().orEmpty()
                .firstOrNull { c -> c.parts.isNotEmpty() && c.parts.all { it.line?.transportType == "PEDESTRIAN" } }
            val walk = footOnly?.parts?.flatMap { decode(it.pathPolyline) }.orEmpty()
            if (walk.size >= 2) return walk
        }
        return null
    }

    private fun cacheFile(key: String): File {
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        return File(alignmentDir, digest.joinToString("") { "%02x".format(it) } + ".txt")
    }

    private fun readPoints(file: File): List<MapPoint>? = runCatching {
        if (!file.isFile) return null
        file.readLines().mapNotNull { line ->
            val parts = line.split(',')
            if (parts.size == 2) MapPoint(parts[0].toDouble(), parts[1].toDouble()) else null
        }.takeIf { it.size >= 2 }
    }.getOrNull()

    private fun writePoints(file: File, points: List<MapPoint>) {
        runCatching {
            alignmentDir.mkdirs()
            file.writeText(points.joinToString("\n") { "${it.lat},${it.lon}" })
        }
    }

    private fun alignmentFile(pending: PendingSegment): File {
        val key = pending.lineShortName + "|" + pending.stopPoints.joinToString(";") {
            "%.5f,%.5f".format(java.util.Locale.ROOT, it.lat, it.lon)
        }
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        return File(alignmentDir, digest.joinToString("") { "%02x".format(it) } + ".txt")
    }

    private fun readStoredAlignment(pending: PendingSegment): List<MapPoint>? = runCatching {
        val file = alignmentFile(pending)
        if (!file.isFile) return null
        file.readLines().mapNotNull { line ->
            val parts = line.split(',')
            if (parts.size == 2) MapPoint(parts[0].toDouble(), parts[1].toDouble()) else null
        }.takeIf { it.size >= 2 }
    }.getOrNull()

    private fun storeAlignment(pending: PendingSegment, points: List<MapPoint>) {
        runCatching {
            alignmentDir.mkdirs()
            alignmentFile(pending).writeText(points.joinToString("\n") { "${it.lat},${it.lon}" })
        }
    }

    /**
     * The best line geometry available for a leg, in descending order of truthfulness:
     *
     * 1. OpenStreetMap's own route relation for this line - the real alignment, and the only
     *    option that works for rail and tram as well as road modes.
     * 2. For a road-based mode only, the road network via OSRM. A fair approximation of a bus's
     *    path; meaningless for a train, which is why it's gated on the GTFS route_type.
     * 3. Straight hops between the real stops.
     *
     * Both services are free, shared and rate-limited, so results are cached for the process's
     * lifetime and every failure simply falls through to the next option.
     */
    private suspend fun alignmentFor(pending: PendingSegment): List<MapPoint> {
        val lineShortName = pending.lineShortName
        val stopPoints = pending.stopPoints
        val routeType = pending.routeType
        val cacheKey = lineShortName to stopPoints
        alignmentCache[cacheKey]?.let { return it }
        readStoredAlignment(pending)?.let { stored ->
            alignmentCache[cacheKey] = stored
            return stored
        }

        val alignment = mvgPathFor(pending)
            ?: overpassRouteClient.alignmentFor(lineShortName, stopPoints)
            ?: if (routeType in ROAD_BASED_GTFS_ROUTE_TYPES) roadRoutingClient.roadRoute(stopPoints) else null

        val resolved = alignment ?: stopPoints
        // Only worth remembering a real alignment - caching the straight-line fallback would pin
        // a transient Overpass outage for the rest of the session.
        if (alignment != null) {
            alignmentCache[cacheKey] = resolved
            storeAlignment(pending, resolved)
        }
        return resolved
    }
}
