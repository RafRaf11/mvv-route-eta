package de.mvvroute.app.ui.estimate

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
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

/**
 * The map thumbnail, tappable to open a full-screen version. [RouteMapView] itself owns no
 * MapView state keyed to size, so swapping between the small and large instance on open/close is
 * just two independent compositions of the same composable at different sizes, not a resize.
 */
@Composable
internal fun ExpandableMap(
    mapData: RouteMapData,
    lineColors: Map<String, String>,
    estimate: RouteEstimate,
    stopDetails: List<LegStopDetail?>,
    transfers: List<LegTransfer>,
) {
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
            FullScreenRouteMap(
                mapData = mapData,
                lineColors = lineColors,
                estimate = estimate,
                stopDetails = stopDetails,
                transfers = transfers,
                onClose = { expanded = false },
            )
        }
    }
}

/**
 * The expanded map: the route filling the screen, with the itinerary in a sheet that drags up
 * over it. The sheet peeks by default so the map stays the focus until you pull the details up.
 *
 * Location is only ever read when the locate button is tapped, and only then is permission asked
 * for - the map is fully usable without it, just without the "you are here" dot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FullScreenRouteMap(
    mapData: RouteMapData,
    lineColors: Map<String, String>,
    estimate: RouteEstimate,
    stopDetails: List<LegStopDetail?>,
    transfers: List<LegTransfer>,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val locationProvider = remember(context) { DeviceLocationProvider(context) }
    var userLocation by remember { mutableStateOf<MapPoint?>(null) }
    var centerRequest by remember { mutableIntStateOf(0) }
    var locationUnavailable by remember { mutableStateOf(false) }

    fun locateUser() {
        val location = locationProvider.lastKnownLocation()
        userLocation = location
        locationUnavailable = location == null
        if (location != null) centerRequest++
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        // Either permission is enough - coarse is plenty to place a dot on a city map.
        if (granted.values.any { it }) locateUser() else locationUnavailable = true
    }

    val scaffoldState = rememberBottomSheetScaffoldState()

    BottomSheetScaffold(
        scaffoldState = scaffoldState,
        sheetPeekHeight = 140.dp,
        sheetContent = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            ) {
                item { AlternativeInUseBanner() }
        item { RouteSummaryCard(estimate, lineColors) }
                itemsIndexed(estimate.legEstimates) { index, legEstimate ->
                    if (index > 0) transfers.getOrNull(index - 1)?.let { TransferRow(it, legIndex = index) }
                    LegRow(legEstimate, lineColors, stopDetails.getOrNull(index), LocalLegLiveDetails.current.getOrNull(index))
                }
            }
        },
    ) { sheetPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(sheetPadding)) {
            RouteMapView(
                mapData = mapData,
                lineColors = lineColors,
                modifier = Modifier.fillMaxSize(),
                userLocation = userLocation,
                centerOnUserRequest = centerRequest,
            )

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape),
            ) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close_map))
            }

            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            ) {
                if (locationUnavailable) {
                    Text(
                        stringResource(R.string.map_location_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .padding(bottom = 8.dp)
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                IconButton(
                    onClick = {
                        locationUnavailable = false
                        if (locationProvider.hasPermission()) {
                            locateUser()
                        } else {
                            permissionLauncher.launch(DeviceLocationProvider.PERMISSIONS)
                        }
                    },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surface, CircleShape),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_my_location),
                        contentDescription = stringResource(R.string.cd_show_my_location),
                    )
                }
            }
        }
    }
}
