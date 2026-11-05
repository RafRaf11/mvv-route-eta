package de.mvvroute.app

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import de.mvvroute.app.ui.AppNavHost
import de.mvvroute.app.ui.theme.MvvRouteTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as MvvRouteApplication).container
        setContent {
            val themeMode by container.themePreferences.themeMode.collectAsState()
            MvvRouteTheme(themeMode = themeMode) {
                AppNavHost()
            }
        }
    }
}
