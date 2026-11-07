package de.mvvroute.app.widget

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.mvvroute.app.MvvRouteApplication
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.ui.components.LineBadge
import de.mvvroute.app.ui.theme.MvvRouteTheme

/**
 * Asks which route a newly placed route widget shows - and again from the launcher's widget
 * settings. Backing out of the first time cancels placing the widget, as Android expects.
 */
class RouteWidgetConfigureActivity : ComponentActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(de.mvvroute.app.data.preferences.AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        setResult(Activity.RESULT_CANCELED, resultIntent())

        enableEdgeToEdge()
        val container = (application as MvvRouteApplication).container
        val store = WidgetRouteStore(this)
        val hadChoice = store.hasChoice(appWidgetId)
        val current = store.routeFor(appWidgetId)
        setContent {
            val themeMode by container.themePreferences.themeMode.collectAsState()
            val routes by produceState<List<PreferredRoute>?>(null) {
                container.routeRepository.observeRoutes().collect { value = it }
            }
            val lineColors by produceState(emptyMap<String, String>()) {
                value = container.gtfsSyncRepository.lineColors()
            }
            MvvRouteTheme(themeMode = themeMode) {
                RouteChooser(
                    routes = routes,
                    lineColors = lineColors,
                    selected = current,
                    hasSelection = hadChoice,
                    onPick = ::choose,
                )
            }
        }
    }

    /** [routeId] null: follow the first pinned route. */
    private fun choose(routeId: Long?) {
        WidgetRouteStore(this).set(appWidgetId, routeId)
        RouteWidgetUpdater.schedulePeriodic(this)
        RouteWidgetUpdater.requestUpdate(this)
        setResult(Activity.RESULT_OK, resultIntent())
        finish()
    }

    private fun resultIntent() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)

    companion object {
        /** Opens the chooser for an existing widget, e.g. when its route was deleted. */
        fun pendingIntent(context: Context, appWidgetId: Int): PendingIntent =
            PendingIntent.getActivity(
                context,
                CONFIGURE_REQUEST_OFFSET + appWidgetId,
                Intent(context, RouteWidgetConfigureActivity::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        /** Keeps these request codes apart from the widgets' own "open route" intents. */
        private const val CONFIGURE_REQUEST_OFFSET = 1_000_000
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteChooser(
    routes: List<PreferredRoute>?,
    lineColors: Map<String, String>,
    selected: Long?,
    hasSelection: Boolean,
    onPick: (Long?) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.widget_choose_title)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                ChoiceCard(
                    selected = hasSelection && selected == null,
                    onClick = { onPick(null) },
                ) {
                    Text(stringResource(R.string.widget_choose_first_favourite), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.widget_choose_first_favourite_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when {
                routes == null -> Unit
                routes.isEmpty() -> item {
                    Text(
                        stringResource(R.string.widget_choose_no_routes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                else -> items(routes, key = { it.id }) { route ->
                    ChoiceCard(selected = route.id == selected, onClick = { onPick(route.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                route.name,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (route.pinned) {
                                Icon(
                                    painterResource(R.drawable.ic_star),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 6.dp),
                        ) {
                            for (leg in route.legs) LineBadge(leg.lineShortName, lineColors)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceCard(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) { content() }
    }
}
