package de.mvvroute.app

import android.app.Application
import de.mvvroute.app.data.db.AppDatabase
import de.mvvroute.app.data.repository.EstimationRepository
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.data.repository.RoutePlanningRepository
import de.mvvroute.app.data.repository.StopSearchRepository
import java.io.File

class AppContainer(application: Application) {
    private val db = AppDatabase.get(application)
    private val gtfsRootDir = File(application.filesDir, "gtfs")

    val routeRepository = PreferredRouteRepository(db.preferredRouteDao())
    val stopSearchRepository = StopSearchRepository(db.gtfsCacheDao())
    val estimationRepository = EstimationRepository(db.legTripCandidateDao(), db.gtfsCacheDao())
    val gtfsSyncRepository = GtfsSyncRepository(
        gtfsRootDir = gtfsRootDir,
        routeDao = db.preferredRouteDao(),
        legTripCandidateDao = db.legTripCandidateDao(),
        cacheDao = db.gtfsCacheDao(),
    )
    val routePlanningRepository = RoutePlanningRepository(gtfsRootDir, db.gtfsCacheDao())
}

class MvvRouteApplication : Application() {
    lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // OSM's tile usage policy requires a real User-Agent identifying the app (otherwise
        // requests can be rejected); osmdroid also needs a writable cache path for map tiles.
        org.osmdroid.config.Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
        }
    }
}
