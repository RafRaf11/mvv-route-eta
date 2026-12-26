package de.mvvroute.app

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import de.mvvroute.app.ui.AppNavHost
import de.mvvroute.app.ui.theme.MvvRouteTheme

class MainActivity : ComponentActivity() {
    /** A route to open straight away - set by a tapped alert or widget. */
    private var routeToOpen by androidx.compose.runtime.mutableStateOf<Long?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        routeToOpen = intent.routeIdExtra()
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(de.mvvroute.app.data.preferences.AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) routeToOpen = intent.routeIdExtra()
        Lang.load(this)
        enableEdgeToEdge()
        val container = (application as MvvRouteApplication).container
        setContent {
            val darkMap by container.themePreferences.darkMap.collectAsState()
            MvvRouteTheme {
                androidx.compose.runtime.CompositionLocalProvider(de.mvvroute.app.ui.components.LocalDarkMapEnabled provides darkMap) {
                    AppNavHost(routeToOpen = routeToOpen, onRouteOpened = { routeToOpen = null })
                }
            }
        }
    }

    companion object {
        private const val EXTRA_ROUTE_ID = "de.mvvroute.app.extra.ROUTE_ID"

        /** Opens the app on [routeId]'s estimate screen. */
        fun openRouteIntent(context: android.content.Context, routeId: Long): android.content.Intent =
            android.content.Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ROUTE_ID, routeId)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /**
         * Just the route extra, for a widget list row: merged into the list's shared template
         * intent (which opens [MainActivity]) when the row is tapped.
         */
        fun routeFillInIntent(routeId: Long): android.content.Intent =
            android.content.Intent().putExtra(EXTRA_ROUTE_ID, routeId)

        private fun android.content.Intent.routeIdExtra(): Long? =
            getLongExtra(EXTRA_ROUTE_ID, -1L).takeIf { it >= 0 }
    }
}
