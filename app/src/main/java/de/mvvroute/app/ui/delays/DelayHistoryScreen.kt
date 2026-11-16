package de.mvvroute.app.ui.delays

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.DelayStats
import de.mvvroute.app.domain.model.Leg
import de.mvvroute.app.domain.model.PUNCTUAL_WITHIN_MINUTES
import de.mvvroute.app.ui.appViewModel
import de.mvvroute.app.ui.components.LegLineBadges
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val LAST_SEEN: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM, HH:mm")

/**
 * What this route's departures have actually done, as recorded from live data on this phone.
 *
 * Deliberately plain numbers rather than a chart: the question people ask of this screen is
 * "should I take the earlier one?", and a punctuality share with a worst case answers that
 * better than a graph of a few dozen points would.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DelayHistoryScreen(routeId: Long, onBack: () -> Unit) {
    val viewModel = appViewModel { container ->
        DelayHistoryViewModel(
            routeId,
            container.routeRepository,
            container.delayHistoryRepository,
            container.gtfsSyncRepository,
        )
    }
    val route = viewModel.route

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.delays_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.primary,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            if (viewModel.isLoading) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
            }
            item {
                Text(
                    route?.name.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (!viewModel.isLoading && viewModel.routeStats.observations == 0) {
                item {
                    Text(
                        stringResource(R.string.delays_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
            } else {
                item { SectionHeader(stringResource(R.string.delays_route_header)) }
                item { StatsCard(viewModel.routeStats) }
                if (route != null && route.legs.size > 1) {
                    item { SectionHeader(stringResource(R.string.delays_leg_header)) }
                    items(route.legs, key = { it.id }) { leg ->
                        LegStatsCard(leg, viewModel.legStats[leg.id] ?: DelayStats.EMPTY, viewModel.lineColors)
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.delays_privacy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
            if (viewModel.routeStats.observations > 0) {
                item {
                    TextButton(onClick = viewModel::clear) { Text(stringResource(R.string.delays_clear)) }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun LegStatsCard(leg: Leg, stats: DelayStats, lineColors: Map<String, String>) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
            LegLineBadges(leg, lineColors)
            Text(
                "${leg.boardStopName} → ${leg.alightStopName}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        StatsCard(stats)
    }
}

@Composable
private fun StatsCard(stats: DelayStats) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            if (stats.observations == 0) {
                Text(stringResource(R.string.delays_thin, 0), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            Text(
                stringResource(R.string.delays_observations, stats.observations),
                style = MaterialTheme.typography.titleSmall,
            )
            if (!stats.isMeaningful) {
                // Fewer than a handful of departures: show them, but don't dress them up as a rate.
                Text(
                    stringResource(R.string.delays_thin, stats.observations),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (stats.ran > 0) {
                Text(
                    stringResource(
                        R.string.delays_punctual,
                        (stats.punctualShare * 100).roundToInt(),
                        PUNCTUAL_WITHIN_MINUTES,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.delays_average, formatMinutes(stats.averageDelayMinutes)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.delays_worst, stats.worstDelayMinutes),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (stats.cancelled > 0) {
                Text(
                    stringResource(R.string.delays_cancelled, stats.cancelled),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            stats.lastObserved?.let {
                Text(
                    stringResource(R.string.delays_last_seen, LAST_SEEN.format(it)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One decimal, so "0.4 min late on average" doesn't round away to "0". */
internal fun formatMinutes(value: Double): String = String.format(java.util.Locale.ROOT, "%.1f", value)
