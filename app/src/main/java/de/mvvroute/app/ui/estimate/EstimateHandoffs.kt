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
 * Hands the itinerary to the system share sheet as plain text - readable in any messaging app,
 * with no link or app-specific format to go stale. Times are the effective (live where known) ones.
 */
internal fun Context.shareJourney(chooserTitle: String, routeName: String, estimate: RouteEstimate) {
    val door = DoorToDoor.times(estimate)
    val summary = buildString {
        if (routeName.isNotBlank()) appendLine(routeName)
        estimate.route.start?.let { start ->
            door.leaveBy?.let {
                appendLine(getString(R.string.share_leave, start.label, it.format(timeFormatter), door.startWalkMinutes ?: 0))
            }
        }
        appendLine(
            "${estimate.effectiveDeparture.format(timeFormatter)} - " +
                "${estimate.effectiveArrival.format(timeFormatter)} " +
                "(${estimate.effectiveTotalDuration.toMinutes()} min)",
        )
        for (leg in estimate.legEstimates) {
            appendLine()
            appendLine("${leg.leg.lineShortName} -> ${leg.headsign.ifBlank { leg.leg.alightStopName }}")
            appendLine(
                "  ${leg.leg.boardStopName} ${leg.effectiveDeparture.format(timeFormatter)}" +
                    " -> ${leg.leg.alightStopName} ${leg.effectiveArrival.format(timeFormatter)}",
            )
        }
        estimate.route.finish?.let { finish ->
            door.atDoor?.let {
                appendLine()
                appendLine(getString(R.string.share_walk_to, door.finishWalkMinutes ?: 0, finish.label, it.format(timeFormatter)))
            }
        }
    }

    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, summary.trim())
        if (routeName.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, routeName)
    }
    startActivity(Intent.createChooser(intent, chooserTitle))
}

/**
 * Opens the device calendar's own "new event" screen pre-filled with the journey. ACTION_INSERT
 * hands off to the calendar app rather than writing anything, so this needs no calendar
 * permission and the user confirms the event themselves.
 */
internal fun Context.addJourneyToCalendar(routeName: String, estimate: RouteEstimate) {
    // Door to door when the route has addresses: from leaving the start to reaching the finish.
    val door = DoorToDoor.times(estimate)
    val startMillis = (door.leaveBy ?: estimate.effectiveDeparture).atZone(MUNICH_ZONE).toInstant().toEpochMilli()
    val endMillis = (door.atDoor ?: estimate.effectiveArrival).atZone(MUNICH_ZONE).toInstant().toEpochMilli()
    val lines = estimate.legEstimates.joinToString(" → ") { it.leg.lineShortName }

    val intent = Intent(Intent.ACTION_INSERT).apply {
        data = CalendarContract.Events.CONTENT_URI
        putExtra(CalendarContract.Events.TITLE, routeName.ifBlank { lines })
        putExtra(CalendarContract.Events.DESCRIPTION, lines)
        putExtra(
            CalendarContract.Events.EVENT_LOCATION,
            estimate.route.start?.label ?: estimate.legEstimates.firstOrNull()?.leg?.boardStopName.orEmpty(),
        )
        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
    }
    // A device with no calendar app at all would otherwise crash on startActivity.
    if (intent.resolveActivity(packageManager) != null) startActivity(intent)
}
