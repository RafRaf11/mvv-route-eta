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
 * Pick how long before departure to be reminded, or cancel the existing reminder. Asks for the
 * notification permission (Android 13+) when setting one.
 */
@Composable
internal fun DepartureAlertDialog(
    viewModel: EstimateViewModel,
    successResult: RouteEstimateResult.Success?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val existing = viewModel.currentAlert
    var pendingLead by remember { mutableStateOf<Int?>(null) }
    var repeatDays by remember { mutableStateOf(existing?.repeatDaysOfWeek ?: emptySet()) }
    // Resolved during composition, so the confirmation follows the app's own configuration.
    val confirmationFormat = stringResource(R.string.alert_set_confirmation)
    val locale = currentLocale()
    val confirmationDateFormat = remember(locale) { DateTimeFormatter.ofPattern("EEE HH:mm", locale) }
    val confirm: (Int) -> Unit = { lead ->
        val at = viewModel.setAlert(lead, repeatDays)
        if (at != null) {
            // A repeating alert's first time can be another day, so that names the day.
            val text = if (at.toLocalDate() == LocalDate.now(MUNICH_ZONE)) at.format(timeFormatter) else at.format(confirmationDateFormat)
            android.widget.Toast.makeText(
                context,
                confirmationFormat.replace("%1\$s", text),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
        onDismiss()
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            android.widget.Toast.makeText(context, R.string.alert_notifications_blocked, android.widget.Toast.LENGTH_LONG).show()
        }
        pendingLead?.let(confirm)
    }
    val choose: (Int) -> Unit = { lead ->
        if (de.mvvroute.app.alerts.DepartureNotifications.canPost(context)) {
            confirm(lead)
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            pendingLead = lead
            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            confirm(lead)
        }
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.alert_dialog_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                if (existing != null) {
                    val lead = if (existing.leadMinutes == 0) stringResource(R.string.alert_at_departure)
                    else stringResource(R.string.alert_minutes_before, existing.leadMinutes)
                    Text(
                        if (existing.isRepeating) {
                            stringResource(
                                R.string.alert_existing_repeating,
                                describeDays(existing.repeatDaysOfWeek),
                                existing.repeatAt.orEmpty(),
                                lead,
                            )
                        } else {
                            stringResource(R.string.alert_existing, existing.departure.format(timeFormatter), lead)
                        },
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                val first = successResult?.estimate?.legEstimates?.firstOrNull()
                if (first != null) {
                    Text(
                        stringResource(R.string.alert_dialog_text, first.scheduledDeparture.format(timeFormatter), first.leg.boardStopName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    successResult.estimate.route.start?.let { start ->
                        Text(
                            stringResource(R.string.alert_dialog_address_note, start.label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    RepeatDaysPicker(repeatDays, onChange = { repeatDays = it })
                    Text(
                        if (repeatDays.isEmpty()) {
                            stringResource(R.string.alert_repeat_once)
                        } else {
                            stringResource(R.string.alert_repeat_summary, describeDays(repeatDays), first.scheduledDeparture.format(timeFormatter))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    )
                    val last = viewModel.lastLeadMinutes
                    val options = (listOf(last) + listOf(0, 5, 10, 15, 20, 30)).distinct()
                    for (lead in options) {
                        androidx.compose.material3.TextButton(onClick = { choose(lead) }) {
                            Text(
                                if (lead == 0) stringResource(R.string.alert_at_departure)
                                else stringResource(R.string.alert_minutes_before, lead),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (existing != null) {
                androidx.compose.material3.TextButton(onClick = { viewModel.cancelAlert(); onDismiss() }) {
                    Text(stringResource(R.string.alert_cancel))
                }
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.alert_close)) }
        },
    )
}

/** The app's current language, read so Compose notices when it changes. */
@Composable
internal fun currentLocale(): Locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]

/** "Mon–Fri" in the device's language. */
@Composable
internal fun describeDays(days: Set<DayOfWeek>): String {
    val everyDay = stringResource(R.string.alert_repeat_every_day)
    val locale = currentLocale()
    return de.mvvroute.app.alerts.CommuteSchedule.describeDays(days, { it.getDisplayName(TextStyle.SHORT, locale) }, everyDay)
}

/** Seven day chips, Monday first, plus a "Weekdays" shortcut; none chosen means a one-off alert. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RepeatDaysPicker(days: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    val weekdays = remember { (1..5).map { DayOfWeek.of(it) }.toSet() }
    val locale = currentLocale()
    Text(stringResource(R.string.alert_repeat_label), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.compose.material3.FilterChip(
            selected = days == weekdays,
            onClick = { onChange(if (days == weekdays) emptySet() else weekdays) },
            label = { Text(stringResource(R.string.alert_repeat_weekdays)) },
        )
        for (day in DayOfWeek.entries) {
            androidx.compose.material3.FilterChip(
                selected = day in days,
                onClick = { onChange(if (day in days) days - day else days + day) },
                label = { Text(day.getDisplayName(TextStyle.SHORT, locale)) },
            )
        }
    }
}
