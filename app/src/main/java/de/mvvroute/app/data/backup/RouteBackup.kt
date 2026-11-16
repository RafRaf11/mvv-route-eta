package de.mvvroute.app.data.backup

import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.SavedPlace
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The backup file: saved routes and saved places as JSON, so they can be moved to another
 * install (e.g. before switching to a build signed with a different key, which needs an
 * uninstall). Ids are left out - they belong to one database - and so are timetable matches,
 * which are rebuilt on import.
 */
@Serializable
data class BackupFile(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: String = "",
    val routes: List<BackupRoute> = emptyList(),
    val places: List<BackupPlace> = emptyList(),
) {
    companion object {
        const val FORMAT = "mvv-route-eta-backup"
        const val VERSION = 1
    }
}

@Serializable
data class BackupRoute(
    val name: String,
    val pinned: Boolean = false,
    val legs: List<BackupLeg>,
    val start: BackupEndpoint? = null,
    val finish: BackupEndpoint? = null,
)

@Serializable
data class BackupLeg(
    val boardStopId: String,
    val boardStopName: String,
    val lineShortName: String,
    val alightStopId: String,
    val alightStopName: String,
    val minTransferMinutes: Int = 0,
    /** Defaulted, so a backup written before multi-line legs still reads. */
    val extraLines: List<String> = emptyList(),
)

@Serializable
data class BackupEndpoint(
    val label: String,
    val lat: Double,
    val lon: Double,
    val walkMinutes: Int? = null,
    val walkMetres: Int? = null,
    val walkRouted: Boolean = false,
    val walkStopId: String? = null,
)

@Serializable
data class BackupPlace(val name: String, val address: String, val lat: Double, val lon: Double)

/** [newerVersion]: the file is a backup, but from a newer version of the app than this one. */
class BackupFormatException(message: String, val newerVersion: Boolean = false) : Exception(message)

object RouteBackup {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(routes: List<PreferredRoute>, places: List<SavedPlace>, exportedAt: String): String =
        json.encodeToString(
            BackupFile.serializer(),
            BackupFile(
                exportedAt = exportedAt,
                routes = routes.map { route ->
                    BackupRoute(
                        name = route.name,
                        pinned = route.pinned,
                        legs = route.legs.map {
                            BackupLeg(
                                it.boardStopId,
                                it.boardStopName,
                                it.lineShortName,
                                it.alightStopId,
                                it.alightStopName,
                                it.minTransferMinutes,
                                it.extraLines,
                            )
                        },
                        start = route.start?.toBackup(),
                        finish = route.finish?.toBackup(),
                    )
                },
                places = places.map { BackupPlace(it.name, it.address, it.lat, it.lon) },
            ),
        )

    /** Reads a backup; throws [BackupFormatException] for anything that isn't one this app can read. */
    fun decode(text: String): BackupFile {
        val file = runCatching { json.decodeFromString(BackupFile.serializer(), text) }
            .getOrElse { throw BackupFormatException("Not a route backup file") }
        if (file.format != BackupFile.FORMAT) throw BackupFormatException("Not a route backup file")
        if (file.version > BackupFile.VERSION) throw BackupFormatException("Made by a newer version of the app", newerVersion = true)
        return file
    }

    fun BackupRoute.toDomain(): PreferredRoute = PreferredRoute(
        name = name,
        pinned = pinned,
        legs = legs.map { Leg(boardStopId = it.boardStopId, boardStopName = it.boardStopName, lineShortName = it.lineShortName, alightStopId = it.alightStopId, alightStopName = it.alightStopName, minTransferMinutes = it.minTransferMinutes, extraLines = it.extraLines) },
        start = start?.toDomain(),
        finish = finish?.toDomain(),
    )

    /** Same name and the same legs: importing it again would only make a duplicate. */
    fun sameRoute(a: PreferredRoute, b: PreferredRoute): Boolean =
        a.name == b.name && a.legs.map { it.copy(id = 0) } == b.legs.map { it.copy(id = 0) }

    private fun RouteEndpoint.toBackup() = BackupEndpoint(label, lat, lon, walkMinutes, walkMetres, walkRouted, walkStopId)
    private fun BackupEndpoint.toDomain() = RouteEndpoint(label, lat, lon, walkMinutes, walkMetres, walkRouted, walkStopId)
}
