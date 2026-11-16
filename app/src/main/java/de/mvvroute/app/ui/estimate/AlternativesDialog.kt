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

/** "Following an alternative from Marienplatz" with a way back, while one is in use. */
@Composable
internal fun AlternativeInUseBanner() {
    val viewModel = LocalEstimateViewModel.current ?: return
    val from = viewModel.alternativeInUseFrom ?: return
    var naming by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            Text(
                stringResource(R.string.alternatives_in_use, from),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.padding(end = 8.dp),
            )
            viewModel.savedAlternativeMessage?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(top = 4.dp, end = 8.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (viewModel.savedAlternativeMessage == null) {
                    androidx.compose.material3.TextButton(
                        onClick = { naming = true },
                        enabled = !viewModel.isSavingAlternative,
                    ) { Text(stringResource(R.string.alternatives_save_as_route)) }
                }
                androidx.compose.material3.TextButton(onClick = viewModel::backToSavedRoute) {
                    Text(stringResource(R.string.alternatives_back))
                }
            }
        }
    }
    if (naming) {
        var name by remember { mutableStateOf(viewModel.suggestedAlternativeName) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.alternatives_save_title)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.alternatives_save_text),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.route_edit_name_label)) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        viewModel.saveAlternativeAsRoute(name)
                        naming = false
                    },
                    enabled = name.isNotBlank(),
                ) { Text(stringResource(R.string.saved_place_save)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { naming = false }) { Text(stringResource(R.string.alert_close)) }
            },
        )
    }
}

/**
 * One alternative, as a single tap target.
 *
 * The whole row is the button: a list of connections is read by scanning the times and lines,
 * and having to come back down to a separate "Use for this trip" link to act on the one you
 * just picked is a step for nothing. The label stays as the affordance - without it a tappable
 * row looks like a list entry - but it is no longer a click target of its own.
 *
 * A cancelled connection, or one the planner gave no rides for, isn't offered: there would be
 * nothing to put on screen in its place.
 */
@Composable
private fun AlternativeOptionRow(
    option: de.mvvroute.app.data.repository.AlternativeConnection,
    lineColors: Map<String, String>,
    onUse: (de.mvvroute.app.data.repository.AlternativeConnection) -> Unit,
) {
    val usable = option.rides.isNotEmpty() && !option.cancelled
    val useLabel = stringResource(R.string.alternatives_use)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (usable) {
                    Modifier.clickable(onClickLabel = useLabel) { onUse(option) }
                } else {
                    Modifier
                },
            )
            .padding(vertical = 6.dp),
    ) {
        Text(
            buildAnnotatedString {
                append(timeWithDelay(option.departure, option.departureDelayMinutes))
                append(" – ")
                append(timeWithDelay(option.arrival, option.arrivalDelayMinutes))
            },
            style = MaterialTheme.typography.titleSmall,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            if (option.lines.isEmpty()) {
                Icon(painterResource(R.drawable.ic_walk), contentDescription = null, modifier = Modifier.size(18.dp))
            }
            for (line in option.lines) LineBadge(line, lineColors)
            if (option.cancelled) {
                Text(
                    stringResource(R.string.alternatives_cancelled),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (usable) {
            Text(
                useLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Other ways on to the destination from a change point, earliest arrival first. */
@Composable
internal fun AlternativesDialog(
    state: EstimateViewModel.AlternativesState,
    lineColors: Map<String, String>,
    onUse: (de.mvvroute.app.data.repository.AlternativeConnection) -> Unit,
    onEarlier: () -> Unit,
    onLater: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.alternatives_title, state.fromStopName)) },
        text = {
            Column {
                when {
                    // Only the very first load takes over the sheet. Paging keeps the page you
                    // are on underneath, so the list doesn't blink out and back on every step.
                    state.isLoading && state.options.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.alternatives_loading), modifier = Modifier.padding(start = 12.dp))
                    }
                    state.failed -> Text(stringResource(R.string.alternatives_failed))
                    state.options.isEmpty() -> Text(stringResource(R.string.alternatives_none))
                    else -> Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    ) {
                        for (option in state.options) {
                            AlternativeOptionRow(option, lineColors, onUse)
                        }
                    }
                }
                if (state.isLoading && state.options.isNotEmpty()) {
                    androidx.compose.material3.LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                }
                if (!state.failed) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onEarlier,
                            enabled = state.canGoEarlier && !state.isLoading,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.estimate_earlier), maxLines = 1) }
                        OutlinedButton(
                            onClick = onLater,
                            enabled = state.options.isNotEmpty() && !state.isLoading,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.estimate_later), maxLines = 1) }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.alert_close)) }
        },
    )
}
