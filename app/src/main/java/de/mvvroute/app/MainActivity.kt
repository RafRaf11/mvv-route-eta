package de.mvvroute.app

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import de.mvvroute.app.data.preferences.ThemeMode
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
        enableEdgeToEdge()
        val container = (application as MvvRouteApplication).container
        setContent {
            val themeMode by container.themePreferences.themeMode.collectAsState()
            val useDarkColors = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // enableEdgeToEdge() alone only reacts to the system's own dark-mode setting, not
            // this app's manual Settings > Appearance override - without this, picking "Dark"
            // while the system is in light mode (or vice versa) left the status/navigation bar
            // icons in the wrong contrast for our actual background.
            LaunchedEffect(useDarkColors) {
                val insetsController = WindowCompat.getInsetsController(window, window.decorView)
                insetsController.isAppearanceLightStatusBars = !useDarkColors
                insetsController.isAppearanceLightNavigationBars = !useDarkColors
            }
            val darkMap by container.themePreferences.darkMap.collectAsState()
            MvvRouteTheme(themeMode = themeMode) {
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
