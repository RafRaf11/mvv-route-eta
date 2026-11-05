package de.mvvroute.app.ui.estimate

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.LegEstimate
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.RouteMapData
import de.mvvroute.app.ui.appViewModel
import de.mvvroute.app.ui.components.LineBadge
import de.mvvroute.app.ui.components.RouteMapView
import java.time.format.DateTimeFormatter

private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstimateScreen(routeId: Long, onBack: () -> Unit) {
    val viewModel = appViewModel { container ->
        EstimateViewModel(routeId, container.routeRepository, container.estimationRepository, container.gtfsSyncRepository)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(viewModel.route?.name ?: stringResource(R.string.estimate_title_fallback)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.estimate_live_delay_label))
                Switch(checked = viewModel.useLiveData, onCheckedChange = viewModel::toggleLiveData)
            }

            Button(
                onClick = viewModel::estimateNow,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                enabled = !viewModel.isLoading,
            ) {
                Text(stringResource(if (viewModel.isLoading) R.string.estimate_checking else R.string.estimate_refresh))
            }

            if (viewModel.isLoading) {
                CircularProgressIndicator(modifier = Modifier.padding(16.dp))
            }

            // The result below (map + every leg) can be taller than the screen, so it needs its
            // own scrollable region - without this, a route with several legs got the tail end of
            // its leg list clipped by the bottom of the screen with no way to reach it (only the
            // toggle/button above stayed fixed; nothing below them could scroll as a whole).
            Box(modifier = Modifier.weight(1f)) {
                when (val result = viewModel.result) {
                    null -> Unit
                    is RouteEstimateResult.Success -> EstimateSuccess(result.estimate, viewModel.lineColors, viewModel.mapData)
                    is RouteEstimateResult.Failure -> Text(
                        // Only one EstimateFailureReason exists today; the string already spells out
                        // what it means, so there's nothing to branch on yet.
                        stringResource(
                            R.string.estimate_failure_message,
                            result.failure.legIndex + 1,
                            result.failure.leg.lineShortName,
                            result.failure.leg.boardStopName,
                        ),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EstimateSuccess(estimate: RouteEstimate, lineColors: Map<String, String>, mapData: RouteMapData?) {
    // One scrollable column for everything (summary card, map, every leg) so a route with enough
    // legs to overflow the screen can still be scrolled all the way to the last one, instead of
    // only the leg list being its own cramped, easy-to-miss scroll region below a fixed map.
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            // Styled after the MVV-App's own trip-result summary: a colored card with the time
            // range + total duration, then a row of line badges giving an at-a-glance journey shape.
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val minutes = estimate.effectiveTotalDuration.toMinutes()
                    Text(
                        stringResource(
                            R.string.estimate_time_summary,
                            estimate.effectiveDeparture.format(timeFormatter),
                            estimate.effectiveArrival.format(timeFormatter),
                            minutes,
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    if (estimate.hasLiveData && estimate.effectiveTotalDuration != estimate.scheduledTotalDuration) {
                        Text(
                            stringResource(R.string.estimate_scheduled_duration, estimate.scheduledTotalDuration.toMinutes()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        for (legEstimate in estimate.legEstimates) {
                            LineBadge(legEstimate.leg.lineShortName, lineColors)
                        }
                    }
                }
            }
        }

        items(estimate.legEstimates) { legEstimate -> LegRow(legEstimate, lineColors) }

        if (mapData != null) {
            item { ExpandableMap(mapData, lineColors) }
        }
    }
}

/**
 * The map thumbnail, tappable to open a full-screen version. [RouteMapView] itself owns no
 * MapView state keyed to size, so swapping between the small and large instance on open/close is
 * just two independent compositions of the same composable at different sizes, not a resize.
 */
@Composable
private fun ExpandableMap(mapData: RouteMapData, lineColors: Map<String, String>) {
    var expanded by remember { mutableStateOf(false) }

    // A bounded, rounded-corner thumbnail rather than a full-bleed interactive map strip,
    // matching how the official app shows it: a small preview, not the focus - until tapped.
    // The expand button is a distinct overlay rather than making the whole card clickable: the
    // embedded MapView claims simple taps for its own gesture handling (pan/zoom), so a tap
    // directly on the map itself doesn't reliably reach an onClick on the Card around it.
    Card(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Box {
            RouteMapView(mapData, lineColors, modifier = Modifier.fillMaxWidth().height(120.dp))
            IconButton(
                onClick = { expanded = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                    .size(32.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_expand),
                    contentDescription = stringResource(R.string.cd_expand_map),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }

    if (expanded) {
        Dialog(
            onDismissRequest = { expanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                RouteMapView(mapData, lineColors, modifier = Modifier.fillMaxSize())
                IconButton(
                    onClick = { expanded = false },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close_map))
                }
            }
        }
    }
}

@Composable
private fun LegRow(leg: LegEstimate, lineColors: Map<String, String>) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                LineBadge(leg.leg.lineShortName, lineColors)
                Text(
                    stringResource(R.string.estimate_leg_arrow, leg.headsign.ifBlank { leg.leg.alightStopName }),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            Text(
                stringResource(
                    R.string.estimate_leg_times,
                    leg.leg.boardStopName,
                    leg.effectiveDeparture.format(timeFormatter),
                    leg.leg.alightStopName,
                    leg.effectiveArrival.format(timeFormatter),
                ),
                modifier = Modifier.padding(top = 4.dp),
            )
            if (leg.liveDelayMinutes != null) {
                val delay = leg.liveDelayMinutes
                Text(
                    if (delay > 0) stringResource(R.string.estimate_leg_delay, delay) else stringResource(R.string.estimate_leg_on_time),
                    color = if (delay > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(stringResource(R.string.estimate_leg_no_live_data), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
