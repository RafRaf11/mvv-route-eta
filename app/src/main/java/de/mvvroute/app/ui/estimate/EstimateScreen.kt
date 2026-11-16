package de.mvvroute.app.ui.estimate

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.mvvroute.app.R
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import java.util.Locale
import java.time.format.TextStyle
import java.time.LocalDate
import java.time.DayOfWeek
import de.mvvroute.app.data.repository.LegStopDetail
import de.mvvroute.app.data.repository.LegLiveDetail
import de.mvvroute.app.data.location.DeviceLocationProvider
import de.mvvroute.app.data.repository.MUNICH_ZONE
import de.mvvroute.app.domain.model.LegEstimate
import de.mvvroute.app.domain.model.LegTransfer
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.DoorToDoor
import de.mvvroute.app.domain.model.RouteEndpoint
import de.mvvroute.app.domain.model.RouteEstimate
import de.mvvroute.app.domain.model.RouteEstimateResult
import de.mvvroute.app.domain.model.RouteMapData
import de.mvvroute.app.ui.appViewModel
import de.mvvroute.app.ui.components.LineBadge
import de.mvvroute.app.ui.components.RouteMapView
import de.mvvroute.app.ui.components.resolveLineColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import de.mvvroute.app.ui.theme.MvvOnTime
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** How often the "departs in N min" countdown re-reads the clock. */
private const val COUNTDOWN_TICK_MILLIS = 30_000L

/** Live MVG detail per leg (notices, platforms, arrival delay), aligned with the shown legs. */
internal val LocalLegLiveDetails = androidx.compose.runtime.compositionLocalOf<List<LegLiveDetail?>> { emptyList() }

/** The estimate screen's ViewModel, for the walk-from-here card deep in the list. */
internal val LocalEstimateViewModel = androidx.compose.runtime.compositionLocalOf<EstimateViewModel?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstimateScreen(
    routeId: Long,
    onBack: () -> Unit,
    onPlanAgain: () -> Unit = {},
    onOpenDelayHistory: () -> Unit = {},
) {
    val viewModel = appViewModel { container ->
        EstimateViewModel(
            routeId,
            container.routeRepository,
            container.estimationRepository,
            container.gtfsSyncRepository,
            container.departureAlertStore,
            container.liveTripTracker,
            container.widgetUpdater,
            container.strings,
        )
    }
    var showAlertDialog by remember { mutableStateOf(false) }
    var showArriveByDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.estimate_share_title)
    val successResult = viewModel.displayResult as? RouteEstimateResult.Success

    androidx.compose.runtime.CompositionLocalProvider(
        LocalLegLiveDetails provides viewModel.liveLegDetails,
        LocalEstimateViewModel provides viewModel,
    ) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    // Long names ("Martinsried, Kopernikusweg to Alte Heide") would otherwise wrap
                    // over five lines next to the four action icons.
                    Text(
                        viewModel.route?.name ?: stringResource(R.string.estimate_title_fallback),
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                actions = {
                    viewModel.route?.let { route ->
                        IconButton(onClick = viewModel::togglePinned) {
                            Icon(
                                painterResource(if (route.pinned) R.drawable.ic_star else R.drawable.ic_star_border),
                                contentDescription = stringResource(if (route.pinned) R.string.estimate_unpin_cd else R.string.estimate_pin_cd),
                            )
                        }
                    }
                    if (successResult != null || viewModel.currentAlert != null) {
                        IconButton(onClick = { showAlertDialog = true }) {
                            Icon(
                                painterResource(if (viewModel.currentAlert != null) R.drawable.ic_bell_active else R.drawable.ic_bell),
                                contentDescription = stringResource(R.string.alert_set_cd),
                            )
                        }
                    }
                    if (successResult != null) {
                        LiveTripButton(viewModel.route?.id, successResult.estimate)
                    }
                    // Only offer sharing once there's an actual itinerary to describe.
                    if (successResult != null) {
                        val routeName = viewModel.route?.name.orEmpty()
                        IconButton(
                            onClick = {
                                context.shareJourney(shareTitle, routeName, successResult.estimate)
                            },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_share),
                                contentDescription = stringResource(R.string.cd_share_route),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.primary,
                    actionIconContentColor = MaterialTheme.colorScheme.primary,
                ),
            )
        },
    ) { padding ->
        if (showAlertDialog) {
            DepartureAlertDialog(viewModel, successResult, onDismiss = { showAlertDialog = false })
        }
        if (showArriveByDialog) {
            ArriveByDialog(
                initial = viewModel.arriveBy,
                onConfirm = {
                    showArriveByDialog = false
                    viewModel.planArrivingBy(it)
                },
                onDismiss = { showArriveByDialog = false },
            )
        }
        viewModel.alternatives?.let { state ->
            AlternativesDialog(
                state,
                lineColors = viewModel.lineColors,
                onUse = viewModel::useAlternative,
                onEarlier = viewModel::showEarlierAlternatives,
                onLater = viewModel::showLaterAlternatives,
                onDismiss = viewModel::dismissAlternatives,
            )
        }
        // Everything below the title bar is one list, so controls, notices, the times, every leg
        // and the map scroll together - nothing stays pinned and takes up half the screen.
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.estimate_live_delay_label))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Next to the live-data switch because that is what it re-fetches, and
                        // because the Earlier/Now/Later row is about choosing a *different*
                        // connection - this one keeps the one you are already looking at.
                        if (viewModel.useLiveData) {
                            IconButton(
                                onClick = viewModel::refresh,
                                enabled = !viewModel.isLoading && successResult != null,
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_refresh),
                                    contentDescription = stringResource(R.string.estimate_refresh_cd),
                                )
                            }
                        }
                        Switch(checked = viewModel.useLiveData, onCheckedChange = viewModel::toggleLiveData)
                    }
                }
            }
            viewModel.timetableAge?.let { age ->
                if (age.status != de.mvvroute.app.domain.model.TimetableAge.Status.CURRENT) {
                    item { TimetableWarning(age) }
                }
            }
            item {
                // Earlier / Now / Later in one row: "Now" goes back to the next connection from
                // the present, the other two step through the timetable.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
                ) {
                    OutlinedButton(
                        onClick = viewModel::showEarlier,
                        enabled = !viewModel.isLoading && successResult != null,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.estimate_earlier), maxLines = 1) }
                    Button(
                        onClick = viewModel::estimateNow,
                        enabled = !viewModel.isLoading,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.estimate_now), maxLines = 1) }
                    OutlinedButton(
                        onClick = viewModel::showLater,
                        enabled = !viewModel.isLoading && successResult != null,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.estimate_later), maxLines = 1) }
                }
                if (viewModel.noEarlierConnection) {
                    Text(
                        stringResource(R.string.estimate_no_earlier),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                if (viewModel.isLoading) {
                    androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                }
            }
            item {
                ArriveByBar(
                    arriveBy = viewModel.arriveBy,
                    outcome = viewModel.arriveByOutcome,
                    hasConnection = successResult != null,
                    countedAtDoor = viewModel.route?.finish != null,
                    enabled = !viewModel.isLoading,
                    onOpen = { showArriveByDialog = true },
                    onClear = viewModel::clearArriveBy,
                )
            }
            item {
                ServiceNoticesCard(
                    viewModel.serviceNotices,
                    noConnection = viewModel.displayResult is RouteEstimateResult.Failure,
                    onPlanAgain = onPlanAgain,
                )
            }
            when (val result = viewModel.displayResult) {
                null -> Unit
                is RouteEstimateResult.Success ->
                    estimateSuccessItems(
                        result.estimate,
                        viewModel.lineColors,
                        viewModel.mapDataWithWalk,
                        viewModel.legStopDetails,
                        viewModel.legTransfers,
                        viewModel.isLoadingDetails,
                    )
                is RouteEstimateResult.Failure -> item {
                    Text(
                        // Only one EstimateFailureReason exists today; the string already spells
                        // out what it means, so there's nothing to branch on yet.
                        stringResource(
                            R.string.estimate_failure_message,
                            result.failure.legIndex + 1,
                            result.failure.leg.lineLabel,
                            result.failure.leg.boardStopName,
                        ),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }
            item {
                androidx.compose.material3.TextButton(
                    onClick = onOpenDelayHistory,
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text(stringResource(R.string.estimate_delay_history)) }
            }
        }
    }
    }
}

/** The result's items: summary, walks, every leg and the map - part of the screen's one list. */
internal fun LazyListScope.estimateSuccessItems(
    estimate: RouteEstimate,
    lineColors: Map<String, String>,
    mapData: RouteMapData?,
    stopDetails: List<LegStopDetail?>,
    transfers: List<LegTransfer>,
    isLoadingDetails: Boolean,
) {
    item { AlternativeInUseBanner() }
    item { RouteSummaryCard(estimate, lineColors) }
    item { WalkFromHereCard(estimate) }

    val door = DoorToDoor.times(estimate)
    estimate.route.start?.let { start ->
        door.startWalkMinutes?.let { minutes ->
            item { EndpointWalkRow(start, minutes, estimate.legEstimates.first().leg.boardStopName, towardsStop = true) }
        }
    }

    itemsIndexed(estimate.legEstimates) { index, legEstimate ->
        // The transfer belongs to the gap before this leg, so it renders above it.
        if (index > 0) transfers.getOrNull(index - 1)?.let { TransferRow(it, legIndex = index) }
        LegRow(legEstimate, lineColors, stopDetails.getOrNull(index), LocalLegLiveDetails.current.getOrNull(index))
    }

    estimate.route.finish?.let { finish ->
        door.finishWalkMinutes?.let { minutes ->
            item { EndpointWalkRow(finish, minutes, estimate.legEstimates.last().leg.alightStopName, towardsStop = false) }
        }
    }

    if (isLoadingDetails && mapData == null) {
        item {
            // The times are already usable; this is the map and stop lists still resolving.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    stringResource(R.string.estimate_loading_details),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
    }

    if (mapData != null) {
        item {
            ExpandableMap(
                mapData = mapData,
                lineColors = lineColors,
                estimate = estimate,
                stopDetails = stopDetails,
                transfers = transfers,
            )
        }
    }
}

/**
 * One leg as a timeline card: board stop and alight stop on their own rows with times aligned
 * right, joined by a vertical rail in the line's own color, with the line badge and direction in
 * a boxed row between them - the itinerary-detail layout the reference trip planners use, rather
 * than one run-on "A 10:00 → B 10:15" line.
 */
@Composable
internal fun LegRow(leg: LegEstimate, lineColors: Map<String, String>, stopDetail: LegStopDetail?, liveDetail: LegLiveDetail? = null) {
    val lineColor = resolveLineColor(leg.line, lineColors)
    val durationMinutes = Duration.between(leg.effectiveDeparture, leg.effectiveArrival).toMinutes()
    val intermediateStops = stopDetail?.intermediateStops.orEmpty()
    var expanded by remember { mutableStateOf(false) }

    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        // The rail is drawn per row rather than as one full-height column, so an expanded
        // intermediate stop gets its own dot sitting *on* the line, like the reference apps.
        Column(modifier = Modifier.padding(12.dp)) {
            RailRow(lineColor, lineAbove = false, lineBelow = true, dot = RailDot.LARGE) {
                StopTimeRow(
                    stopName = leg.leg.boardStopName,
                    effective = leg.effectiveDeparture,
                    scheduled = leg.scheduledDeparture,
                    delayMinutes = leg.liveDelayMinutes,
                    platform = liveDetail?.boardPlatform,
                    platformChanged = liveDetail?.boardPlatformChanged == true,
                )
            }

            // The train the timetable would have given you doesn't run; say so plainly.
            for (cancelled in leg.cancelledDeparturesSkipped) {
                RailRow(lineColor, lineAbove = true, lineBelow = true, dot = RailDot.NONE) {
                    Text(
                        stringResource(R.string.estimate_leg_cancelled, leg.line, cancelled.format(timeFormatter)),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            RailRow(lineColor, lineAbove = true, lineBelow = true, dot = RailDot.NONE) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline), RoundedCornerShape(8.dp))
                        .padding(8.dp),
                ) {
                    LineBadge(leg.line, lineColors)
                    Text(
                        leg.headsign.ifBlank { leg.leg.alightStopName },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }

            for (notice in liveDetail?.notices.orEmpty()) {
                RailRow(lineColor, lineAbove = true, lineBelow = true, dot = RailDot.NONE) {
                    NoticeChip(notice)
                }
            }

            RailRow(lineColor, lineAbove = true, lineBelow = true, dot = RailDot.NONE) {
                val summary = if (stopDetail != null) {
                    stringResource(
                        R.string.estimate_leg_stops_and_duration,
                        pluralStringResource(R.plurals.estimate_leg_stops, stopDetail.stopsTravelled, stopDetail.stopsTravelled),
                        durationMinutes,
                    )
                } else {
                    stringResource(R.string.estimate_leg_duration_only, durationMinutes)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (intermediateStops.isEmpty()) Modifier else Modifier.clickable { expanded = !expanded })
                        .padding(vertical = 8.dp),
                ) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (intermediateStops.isNotEmpty()) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_down),
                            contentDescription = stringResource(
                                if (expanded) R.string.cd_collapse_stops else R.string.cd_expand_stops,
                            ),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(18.dp)
                                .rotate(if (expanded) 180f else 0f),
                        )
                    }
                }
            }

            if (expanded) {
                for (stop in intermediateStops) {
                    RailRow(lineColor, lineAbove = true, lineBelow = true, dot = RailDot.SMALL) {
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(
                                stop.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            Text(
                                timeWithDelay(stop.time, stop.delayMinutes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            RailRow(lineColor, lineAbove = true, lineBelow = false, dot = RailDot.LARGE) {
                StopTimeRow(
                    stopName = leg.leg.alightStopName,
                    effective = leg.effectiveArrival,
                    scheduled = leg.scheduledArrival,
                    // The delay *at* the alight stop where MVG knows it - a train can lose or
                    // make up time on the way.
                    delayMinutes = liveDetail?.arrivalDelayMinutes ?: leg.liveDelayMinutes,
                    platform = liveDetail?.alightPlatform,
                )
            }

            if (leg.liveDelayMinutes == null) {
                Text(
                    stringResource(R.string.estimate_leg_no_live_data),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 28.dp, top = 4.dp),
                )
            }
        }
    }
}

/**
 * The journey at a glance, styled after the MVV-App's own trip-result summary: time range and
 * total duration, then a badge per leg. Shared by the estimate list and the expanded map's sheet.
 */
@Composable
internal fun RouteSummaryCard(estimate: RouteEstimate, lineColors: Map<String, String>) {
    // Re-read the clock periodically so "departs in N min" counts down while the screen is open,
    // rather than freezing at whatever it said when the estimate was produced.
    var now by remember { mutableStateOf(LocalDateTime.now(MUNICH_ZONE)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(COUNTDOWN_TICK_MILLIS)
            now = LocalDateTime.now(MUNICH_ZONE)
        }
    }
    val minutesUntilDeparture = Duration.between(now, estimate.effectiveDeparture).toMinutes()
    val liveDetails = LocalLegLiveDetails.current
    val arrivalDelay = liveDetails.getOrNull(estimate.legEstimates.lastIndex)?.arrivalDelayMinutes
        ?: estimate.legEstimates.last().liveDelayMinutes
    val arrival = estimate.scheduledArrival.plusMinutes((arrivalDelay ?: 0).toLong())
    val door = DoorToDoor.times(estimate)
    // At the finish address: the live arrival at the last stop (which can differ from the
    // boarding delay) plus the walk.
    val atDoor = door.finishWalkMinutes?.let { arrival.plusMinutes(it.toLong()) }
    val minutesUntilLeaving = door.leaveBy?.let { Duration.between(now, it).toMinutes() }
    val cancellations = estimate.legEstimates.flatMap { leg -> leg.cancelledDeparturesSkipped.map { leg.line to it } }

    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                buildAnnotatedString {
                    append(timeWithDelay(estimate.scheduledDeparture, estimate.legEstimates.first().liveDelayMinutes))
                    append(" – ")
                    append(timeWithDelay(estimate.scheduledArrival, arrivalDelay))
                    append(" · ")
                    append(stringResource(R.string.estimate_duration_minutes, Duration.between(estimate.effectiveDeparture, arrival).toMinutes()))
                },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            val start = estimate.route.start
            if (door.leaveBy != null && minutesUntilLeaving != null && start != null) {
                // With a start address, the time to leave home replaces "departs in".
                Text(
                    when {
                        minutesUntilLeaving > 0 -> stringResource(
                            R.string.estimate_leave_address_by,
                            start.label,
                            door.leaveBy.format(timeFormatter),
                            minutesUntilLeaving,
                        )
                        minutesUntilLeaving == 0L -> stringResource(R.string.estimate_leave_address_now, start.label)
                        else -> stringResource(R.string.estimate_leave_address_late, door.leaveBy.format(timeFormatter))
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (minutesUntilLeaving >= 0) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 2.dp),
                )
            } else {
                Text(
                    when {
                        minutesUntilDeparture > 0 -> stringResource(R.string.estimate_departs_in, minutesUntilDeparture)
                        minutesUntilDeparture == 0L -> stringResource(R.string.estimate_departs_now)
                        else -> stringResource(R.string.estimate_departed)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            val finish = estimate.route.finish
            if (atDoor != null && finish != null) {
                Text(
                    stringResource(R.string.estimate_at_address, finish.label, atDoor.format(timeFormatter)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            if (door.leaveBy != null || atDoor != null) {
                val from = door.leaveBy ?: estimate.effectiveDeparture
                val to = atDoor ?: arrival
                Text(
                    stringResource(
                        R.string.estimate_door_to_door,
                        from.format(timeFormatter),
                        to.format(timeFormatter),
                        Duration.between(from, to).toMinutes(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            for ((line, time) in cancellations) {
                Text(
                    stringResource(R.string.estimate_leg_cancelled, line, time.format(timeFormatter)),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (estimate.hasLiveData && estimate.effectiveTotalDuration != estimate.scheduledTotalDuration) {
                Text(
                    stringResource(R.string.estimate_scheduled_duration, estimate.scheduledTotalDuration.toMinutes()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                estimate.legEstimates.forEachIndexed { index, legEstimate ->
                    // A walking figure stands in for each change, so the strip reads as the whole
                    // journey - ride, change, ride - rather than just a row of disconnected lines.
                    if (index > 0) {
                        Icon(
                            painter = painterResource(R.drawable.ic_walk),
                            contentDescription = stringResource(R.string.cd_change),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    LineBadge(legEstimate.line, lineColors)
                }
            }
        }
    }
}

/**
 * The gap between two legs: where you change, and whether there's time to do it. Sits between leg
 * cards rather than inside one, since it belongs to neither - the same place the reference apps
 * put their "N min walk · M min buffer" strip.
 */
@Composable
internal fun TransferRow(transfer: LegTransfer, legIndex: Int = -1) {
    val viewModel = LocalEstimateViewModel.current
    val detailColor = if (transfer.isTight) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_walk),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(
                stringResource(
                    if (transfer.samePlace) R.string.estimate_transfer_change_at else R.string.estimate_transfer_walk_to,
                    transfer.toStopName,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                if (transfer.walkMeters != null) {
                    stringResource(
                        R.string.estimate_transfer_walk_detail,
                        transfer.walkMinutes,
                        transfer.walkMeters,
                        transfer.slackMinutes,
                    )
                } else {
                    stringResource(R.string.estimate_transfer_gap, transfer.gapMinutes)
                },
                style = MaterialTheme.typography.bodySmall,
                color = detailColor,
            )
            if (transfer.isTight) {
                Text(
                    stringResource(
                        if (transfer.isImpossible) {
                            R.string.estimate_transfer_impossible
                        } else {
                            R.string.estimate_transfer_tight
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (viewModel != null && legIndex > 0) {
                androidx.compose.material3.TextButton(
                    onClick = { viewModel.showAlternatives(legIndex) },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                ) {
                    Text(stringResource(R.string.alternatives_button), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

internal enum class RailDot { LARGE, SMALL, NONE }

/**
 * One row of a leg card: its slice of the timeline rail on the left, the row's own content on the
 * right. The rail is two half-height segments so a row can carry the line above, below, or both,
 * with an optional dot centred on top - which is what lets a dot sit exactly on the line at any
 * row height without hard-coding positions.
 */
@Composable
internal fun RailRow(
    color: Color,
    lineAbove: Boolean,
    lineBelow: Boolean,
    dot: RailDot,
    content: @Composable () -> Unit,
) {
    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
        Box(
            modifier = Modifier.width(16.dp).fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxHeight(),
            ) {
                Box(
                    modifier = Modifier.width(4.dp).weight(1f)
                        .background(if (lineAbove) color else Color.Transparent),
                )
                Box(
                    modifier = Modifier.width(4.dp).weight(1f)
                        .background(if (lineBelow) color else Color.Transparent),
                )
            }
            when (dot) {
                RailDot.LARGE -> Box(
                    modifier = Modifier
                        .size(13.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape)
                        .border(3.dp, color, CircleShape),
                )
                RailDot.SMALL -> Box(modifier = Modifier.size(7.dp).background(color, CircleShape))
                RailDot.NONE -> Unit
            }
        }
        Box(modifier = Modifier.weight(1f).padding(start = 12.dp)) { content() }
    }
}

/**
 * A stop's name with its timetable time aligned right, followed by the live difference: a red
 * "+N" when late, a green "−N" when early, nothing when on time or without live data.
 */
@Composable
internal fun StopTimeRow(
    stopName: String,
    effective: LocalDateTime,
    scheduled: LocalDateTime,
    delayMinutes: Int?,
    platform: String? = null,
    platformChanged: Boolean = false,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(stopName, style = MaterialTheme.typography.titleSmall)
            if (platform != null) {
                Text(
                    stringResource(if (platformChanged) R.string.estimate_platform_changed else R.string.estimate_platform, platform),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (platformChanged) FontWeight.Bold else null,
                    color = if (platformChanged) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            timeWithDelay(scheduled, delayMinutes),
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

/** "23:09 +3" with the "+3" red, or "23:09 −1" with the "−1" green; just the time when on time. */
@Composable
internal fun timeWithDelay(scheduled: LocalDateTime, delayMinutes: Int?): AnnotatedString {
    val late = MaterialTheme.colorScheme.error
    return buildAnnotatedString {
        append(scheduled.format(timeFormatter))
        if (delayMinutes != null && delayMinutes != 0) {
            append(" ")
            withStyle(SpanStyle(color = if (delayMinutes > 0) late else MvvOnTime, fontWeight = FontWeight.Bold)) {
                append(if (delayMinutes > 0) "+$delayMinutes" else "\u2212${-delayMinutes}")
            }
        }
    }
}

/**
 * "Line U (Goetheplatz – Implerstraße) runs only until 26 Nov · hardly on Sat, Fri" with a
 * "Plan again" button - also shown, with just the button, when the route finds no connection.
 */
@Composable
internal fun ServiceNoticesCard(
    notices: List<de.mvvroute.app.domain.model.LegServiceNotice>,
    noConnection: Boolean,
    onPlanAgain: () -> Unit,
) {
    if (notices.isEmpty() && !noConnection) return
    val locale = currentLocale()
    val dateFormat = remember(locale) { DateTimeFormatter.ofPattern("d MMM", locale) }
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            for (notice in notices) {
                val what = stringResource(R.string.service_notice_leg, notice.line, notice.boardStopName, notice.alightStopName)
                val parts = buildList {
                    when {
                        notice.noTrips -> add(stringResource(R.string.service_notice_no_trips))
                        notice.endsOn != null -> add(stringResource(R.string.service_notice_ends, notice.endsOn.format(dateFormat)))
                    }
                    if (notice.thinDays.isNotEmpty()) {
                        val days = notice.thinDays.joinToString(", ") { it.dayOfWeek.getDisplayName(TextStyle.SHORT, locale) }
                        add(stringResource(R.string.service_notice_thin, days))
                    }
                }
                Text(
                    "$what ${parts.joinToString(" · ")}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(end = 8.dp, bottom = 4.dp),
                )
            }
            if (notices.isEmpty()) {
                Text(
                    stringResource(R.string.service_notice_no_connection),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            androidx.compose.material3.TextButton(onClick = onPlanAgain, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.service_notice_plan_again))
            }
        }
    }
}

/** An amber disruption note, like the official app's: two lines, tap to read it all. */
@Composable
internal fun NoticeChip(text: String) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(de.mvvroute.app.ui.theme.MvvWarningContainer, RoundedCornerShape(8.dp))
            .border(BorderStroke(1.dp, de.mvvroute.app.ui.theme.MvvWarningBorder), RoundedCornerShape(8.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            "!",
            fontWeight = FontWeight.Bold,
            color = de.mvvroute.app.ui.theme.MvvWarningContainer,
            modifier = Modifier
                .background(de.mvvroute.app.ui.theme.MvvWarning, androidx.compose.foundation.shape.CircleShape)
                .padding(horizontal = 8.dp),
        )
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = de.mvvroute.app.ui.theme.MvvOnWarningContainer,
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/**
 * The walk between a saved address and the route's first or last stop:
 * "4 min walk (259 m) from Musterstraße 12 to Laim".
 */
@Composable
internal fun EndpointWalkRow(endpoint: RouteEndpoint, minutes: Int, stopName: String, towardsStop: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_walk),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.padding(start = 8.dp)) {
            val metres = endpoint.walkMetres ?: 0
            Text(
                if (towardsStop) {
                    stringResource(R.string.estimate_walk_from_address, minutes, metres, endpoint.label, stopName)
                } else {
                    stringResource(R.string.estimate_walk_to_address, minutes, metres, stopName, endpoint.label)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!endpoint.walkRouted) {
                Text(
                    stringResource(R.string.walk_straight_line_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * "6 min walk (377 m) from Oberanger 9 · leave by 23:03" - the walk from the user's position to
 * the first stop. Location is read only when the button is tapped.
 */
@Composable
internal fun WalkFromHereCard(estimate: RouteEstimate) {
    val viewModel = LocalEstimateViewModel.current ?: return
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val locationProvider = remember(context) { DeviceLocationProvider(context) }
    val locate: () -> Unit = {
        scope.launch { viewModel.loadWalkFromHere(locationProvider.currentLocation()) }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.any { it }) locate() else viewModel.loadWalkFromHere(null)
    }

    val walk = viewModel.walkFromHere
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_walk),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
            when {
                walk != null -> {
                    // The same rule as "leave by" for a start address: the walk plus the boarding buffer.
                    val buffer = estimate.legEstimates.first().leg.minTransferMinutes
                    val leaveBy = estimate.effectiveDeparture.minusMinutes((walk.minutes + buffer).toLong())
                    val minutesLeft = Duration.between(LocalDateTime.now(MUNICH_ZONE), leaveBy).toMinutes()
                    Text(
                        if (walk.fromLabel != null) {
                            stringResource(R.string.walk_from_here_named, walk.minutes, walk.metres, walk.fromLabel)
                        } else {
                            stringResource(R.string.walk_from_here, walk.minutes, walk.metres)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        when {
                            minutesLeft > 0 -> stringResource(R.string.walk_leave_by, leaveBy.format(timeFormatter), minutesLeft)
                            minutesLeft == 0L -> stringResource(R.string.walk_leave_now)
                            else -> stringResource(R.string.walk_too_late, leaveBy.format(timeFormatter))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = if (minutesLeft >= 0) MvvOnTime else MaterialTheme.colorScheme.error,
                    )
                    Text(
                        stringResource(R.string.walk_from_here_applied),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!walk.routed) {
                        Text(
                            stringResource(R.string.walk_straight_line_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                viewModel.walkLocationUnavailable -> Text(
                    stringResource(R.string.walk_no_location),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Text(
                    stringResource(R.string.walk_from_here_prompt, estimate.legEstimates.first().leg.boardStopName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (viewModel.isLoadingWalk) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            androidx.compose.material3.TextButton(
                onClick = {
                    if (locationProvider.hasPermission()) locate()
                    else permissionLauncher.launch(DeviceLocationProvider.PERMISSIONS)
                },
            ) { Text(stringResource(if (walk == null) R.string.walk_from_here_button else R.string.walk_update_button)) }
        }
    }
}

/** Starts or stops following the shown connection in an ongoing Live Update notification. */
@Composable
private fun LiveTripButton(routeId: Long?, estimate: de.mvvroute.app.domain.model.RouteEstimate) {
    val context = LocalContext.current
    val tracker = (context.applicationContext as de.mvvroute.app.MvvRouteApplication).container.liveTripTracker
    val followed by tracker.followedRouteId.collectAsState()
    val following = routeId != null && followed == routeId
    val started = stringResource(R.string.live_started)
    val denied = stringResource(R.string.live_permission_denied)
    val switchedOff = stringResource(R.string.live_promotion_off)
    val notPromotable = stringResource(R.string.live_not_promotable)
    val start = {
        tracker.start(estimate)
        when (tracker.promotionBlocker()) {
            de.mvvroute.app.alerts.LiveTripTracker.PromotionBlocker.SWITCHED_OFF -> {
                // Android 16+: the user (or the phone's default) turned Live Updates off for us.
                android.widget.Toast.makeText(context, switchedOff, android.widget.Toast.LENGTH_LONG).show()
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.BAKLAVA) runCatching {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                }
            }
            de.mvvroute.app.alerts.LiveTripTracker.PromotionBlocker.NOT_PROMOTABLE ->
                android.widget.Toast.makeText(context, notPromotable, android.widget.Toast.LENGTH_LONG).show()
            null -> android.widget.Toast.makeText(context, started, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) start() else android.widget.Toast.makeText(context, denied, android.widget.Toast.LENGTH_SHORT).show()
    }
    IconButton(
        onClick = {
            when {
                following -> tracker.stop()
                de.mvvroute.app.alerts.DepartureNotifications.canPost(context) -> start()
                else -> permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        },
    ) {
        Icon(
            painterResource(R.drawable.ic_live_trip),
            contentDescription = stringResource(if (following) R.string.live_stop_cd else R.string.live_follow_cd),
            tint = if (following) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
        )
    }
}

/** "Timetable runs out in 3 days" / "has run out" - estimates past that day find no trains. */
@Composable
private fun TimetableWarning(age: de.mvvroute.app.domain.model.TimetableAge) {
    val text = if (age.status == de.mvvroute.app.domain.model.TimetableAge.Status.EXPIRED) {
        stringResource(R.string.timetable_expired, age.endDate.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.")))
    } else {
        androidx.compose.ui.res.pluralStringResource(R.plurals.timetable_ending, age.daysLeft.toInt() + 1, age.daysLeft.toInt() + 1)
    }
    Text(
        text,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    )
}
