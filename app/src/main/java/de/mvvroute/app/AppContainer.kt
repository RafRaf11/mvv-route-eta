package de.mvvroute.app

import android.app.Application
import de.mvvroute.app.data.db.AppDatabase
import de.mvvroute.app.data.gtfs.GtfsDownloader
import de.mvvroute.app.data.mvg.MvgApiClient
import de.mvvroute.app.data.preferences.RecentRoutePreferences
import de.mvvroute.app.data.preferences.ThemePreferences
import de.mvvroute.app.data.repository.EstimationRepository
import de.mvvroute.app.data.routing.OsrmRoutingClient
import de.mvvroute.app.data.routing.OverpassRouteClient
import de.mvvroute.app.data.repository.GtfsSyncRepository
import de.mvvroute.app.data.repository.PreferredRouteRepository
import de.mvvroute.app.data.repository.RoutePlanningRepository
import de.mvvroute.app.data.repository.StopSearchRepository
import java.io.File
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class AppContainer(private val application: Application) {
    private val db = AppDatabase.get(application)
    private val gtfsRootDir = File(application.filesDir, "gtfs")

    // Shared across every network caller so the app keeps one connection pool / dispatcher
    // thread pool instead of each client (GTFS download, MVG live data) spinning up its own.
    private val httpClient = OkHttpClient()

    private val mvgApiClient = MvgApiClient(httpClient)

    val routeRepository = PreferredRouteRepository(db.preferredRouteDao())
    val savedPlaceRepository = de.mvvroute.app.data.repository.SavedPlaceRepository(db.savedPlaceDao())
    val stopSearchRepository = StopSearchRepository(db.gtfsCacheDao(), mvgApiClient, savedPlaceRepository)
    val delayHistoryRepository = de.mvvroute.app.data.repository.DelayHistoryRepository(db.legDelayObservationDao())
    val estimationRepository = EstimationRepository(
        candidateDao = db.legTripCandidateDao(),
        cacheDao = db.gtfsCacheDao(),
        gtfsRootDir = gtfsRootDir,
        mvgApiClient = mvgApiClient,
        roadRoutingClient = OsrmRoutingClient(httpClient),
        overpassRouteClient = OverpassRouteClient(httpClient),
        delayHistory = delayHistoryRepository,
    )
    val gtfsSyncRepository = GtfsSyncRepository(
        gtfsRootDir = gtfsRootDir,
        routeDao = db.preferredRouteDao(),
        legTripCandidateDao = db.legTripCandidateDao(),
        cacheDao = db.gtfsCacheDao(),
        downloader = GtfsDownloader(httpClient),
    )
    val backupRepository by lazy {
        de.mvvroute.app.data.backup.BackupRepository(routeRepository, savedPlaceRepository, gtfsSyncRepository)
    }
    val routePlanningRepository = RoutePlanningRepository(gtfsRootDir, db.gtfsCacheDao(), mvgApiClient = mvgApiClient)
    /** String resources in the app's current language, for ViewModels. */
    val strings = object : de.mvvroute.app.ui.Strings {
        override fun get(id: Int, vararg args: Any): String = application.getString(id, *args)
        override fun quantity(id: Int, count: Int): String = application.resources.getQuantityString(id, count, count)
    }
    val themePreferences = ThemePreferences(application)
    /** Created eagerly: it sets the walking pace the estimate code reads. */
    val walkingPreferences = de.mvvroute.app.data.preferences.WalkingPreferences(application)
    val recentRoutePreferences = RecentRoutePreferences(application)
    val departureAlertStore = de.mvvroute.app.alerts.DepartureAlertStore(application)
    val liveTripTracker = de.mvvroute.app.alerts.LiveTripTracker(application)

    /** Refreshes the home-screen widget, e.g. after the favourite changes. */
    val widgetUpdater: () -> Unit = { de.mvvroute.app.widget.RouteWidgetUpdater.requestUpdate(application) }
}

class MvvRouteApplication : Application() {
    lateinit var container: AppContainer

    // Before Android 13, the language chosen in Settings is applied by wrapping the context.
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(de.mvvroute.app.data.preferences.AppLocale.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        de.mvvroute.app.data.preferences.ThemePreferences.moveOldChoice(this)
        Look.load(this)
        container = AppContainer(this)
        // Alarms are dropped when the app is force-stopped; re-arm pending departure alerts.
        runCatching { container.departureAlertStore.rescheduleAll() }
        // A force-stop kills the service that keeps a followed trip up to date. Starting one
        // again is only allowed while the app is in the foreground, which is the case when the
        // user has just opened it - and refused otherwise, which LiveTripService.start absorbs.
        if (container.liveTripTracker.followedRouteId.value != null) {
            de.mvvroute.app.alerts.LiveTripService.start(this)
        }
        // Keep the widget's background refresh scheduled while one is on the home screen.
        if (de.mvvroute.app.widget.RouteWidgetUpdater.hasWidgets(this)) {
            de.mvvroute.app.widget.RouteWidgetUpdater.schedulePeriodic(this)
        }

        // Long-press the app icon: a shortcut per favourite, kept in step with the routes.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            container.routeRepository.observeRoutes().collect { routes ->
                de.mvvroute.app.shortcuts.FavouriteShortcuts.update(this@MvvRouteApplication, routes)
            }
        }

        // One pass over the timetable builds an index that makes every later trip lookup instant;
        // doing it now means saving a route or opening its stops never has to wait for it.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { container.gtfsSyncRepository.warmUp() }
        }

        // OSM's tile usage policy requires a real User-Agent identifying the app (otherwise
        // requests can be rejected); osmdroid also needs a writable cache path for map tiles.
        org.osmdroid.config.Configuration.getInstance().apply {
            userAgentValue = de.mvvroute.app.data.HttpUserAgent.VALUE
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
        }
    }
}
