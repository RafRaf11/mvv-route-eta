package de.mvvroute.app.ui.routeedit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.mvvroute.app.R
import de.mvvroute.app.data.gtfs.StationStop
import de.mvvroute.app.data.repository.JourneyOption
import de.mvvroute.app.data.repository.PlanPlace
import de.mvvroute.app.domain.model.AddressSuggestion
import de.mvvroute.app.domain.model.RouteEndpoint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import de.mvvroute.app.ui.appViewModel
import de.mvvroute.app.ui.components.LineBadge
import java.time.format.DateTimeFormatter

private val optionTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteEditScreen(
    routeId: Long?,
    replan: Boolean = false,
    onDone: () -> Unit,
    onBack: () -> Unit,
    onGoToSettings: () -> Unit,
) {
    val viewModel = appViewModel { container ->
        RouteEditViewModel(
            routeId,
            container.routeRepository,
            container.stopSearchRepository,
            container.gtfsSyncRepository,
            container.routePlanningRepository,
            endpointWalks = { route -> container.estimationRepository.withEndpointWalks(route) },
            savedPlaceRepository = container.savedPlaceRepository,
            replanOnOpen = replan,
            strings = container.strings,
        )
    }

    LaunchedEffect(viewModel.saved) {
        if (viewModel.saved) onDone()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(if (routeId == null) R.string.route_edit_title_new else R.string.route_edit_title_edit))
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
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
        if (!viewModel.isLoading && !viewModel.hasTimetable) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.route_edit_no_timetable_title),
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(R.string.route_edit_no_timetable_body),
                    modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                )
                Button(onClick = onGoToSettings) { Text(stringResource(R.string.route_edit_go_to_settings)) }
                TextButton(onClick = viewModel::recheckTimetable, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.route_edit_recheck))
                }
            }
            return@Scaffold
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().padding(padding).padding(16.dp)) {
            item {
                OutlinedTextField(
                    value = viewModel.routeName,
                    onValueChange = { viewModel.routeName = it },
                    label = { Text(stringResource(R.string.route_edit_name_label)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item { FindFastestRouteCard(viewModel) }
            item {
                AddressField(
                    label = stringResource(R.string.route_edit_start_address_label),
                    hint = stringResource(R.string.route_edit_start_address_hint),
                    query = viewModel.startQuery,
                    results = viewModel.startResults,
                    onQueryChanged = viewModel::onStartQueryChanged,
                    onSelected = { viewModel.selectStart(it.endpoint, it.fullAddress) },
                    onClear = viewModel::clearStart,
                    selected = viewModel.startEndpoint,
                    isSaved = viewModel.isSavedPlace(viewModel.startEndpoint),
                    suggestedName = stringResource(R.string.saved_place_default_home),
                    onSaveAsPlace = viewModel::saveAsPlace,
                    addressOf = viewModel::fullAddressOf,
                )
            }
            items(viewModel.legs, key = { System.identityHashCode(it) }) { leg ->
                LegEditor(
                    index = viewModel.legs.indexOf(leg) + 1,
                    leg = leg,
                    onBoardQueryChanged = { viewModel.onBoardQueryChanged(leg, it) },
                    onAlightQueryChanged = { viewModel.onAlightQueryChanged(leg, it) },
                    onBoardSelected = { viewModel.selectBoardStop(leg, it) },
                    onAlightSelected = { viewModel.selectAlightStop(leg, it) },
                    onLineChanged = { viewModel.onLineQueryChanged(leg, it) },
                    onLineSelected = { viewModel.selectLine(leg, it) },
                    onAddExtraLine = { viewModel.startAddingExtraLine(leg) },
                    onExtraLineChanged = { viewModel.onExtraLineQueryChanged(leg, it) },
                    onExtraLineCommitted = { viewModel.commitExtraLine(leg, it) },
                    onExtraLineCancelled = { viewModel.cancelAddingExtraLine(leg) },
                    onExtraLineRemoved = { viewModel.removeExtraLine(leg, it) },
                    onTransferChanged = { leg.minTransferMinutes = it.toIntOrNull() ?: 0 },
                    onRemove = { viewModel.removeLeg(leg) },
                )
            }
            item {
                OutlinedButton(onClick = viewModel::addLeg, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(stringResource(R.string.route_edit_add_leg))
                }
            }
            item {
                AddressField(
                    label = stringResource(R.string.route_edit_finish_address_label),
                    hint = stringResource(R.string.route_edit_finish_address_hint),
                    query = viewModel.finishQuery,
                    results = viewModel.finishResults,
                    onQueryChanged = viewModel::onFinishQueryChanged,
                    onSelected = { viewModel.selectFinish(it.endpoint, it.fullAddress) },
                    onClear = viewModel::clearFinish,
                    selected = viewModel.finishEndpoint,
                    isSaved = viewModel.isSavedPlace(viewModel.finishEndpoint),
                    suggestedName = stringResource(R.string.saved_place_default_work),
                    onSaveAsPlace = viewModel::saveAsPlace,
                    addressOf = viewModel::fullAddressOf,
                )
            }
            viewModel.errorMessage?.let { message ->
                item {
                    Text(message, color = androidx.compose.material3.MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
            }
            item {
                TextButton(
                    onClick = viewModel::save,
                    enabled = !viewModel.isSaving,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                ) {
                    Text(stringResource(if (viewModel.isSaving) R.string.route_edit_saving else R.string.route_edit_save))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FindFastestRouteCard(viewModel: RouteEditViewModel) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(stringResource(R.string.route_edit_find_header), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.route_edit_find_body),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
            )

            SwappableStopSearchBox(
                originQuery = viewModel.planOriginQuery,
                originResults = viewModel.planOriginResults,
                onOriginQueryChanged = viewModel::onPlanOriginQueryChanged,
                onOriginSelected = viewModel::selectPlanOrigin,
                destinationQuery = viewModel.planDestinationQuery,
                destinationResults = viewModel.planDestinationResults,
                onDestinationQueryChanged = viewModel::onPlanDestinationQueryChanged,
                onDestinationSelected = viewModel::selectPlanDestination,
                onSwap = viewModel::swapPlanStops,
            )

            Button(
                onClick = viewModel::findFastestRoute,
                enabled = !viewModel.isPlanning,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Text(stringResource(if (viewModel.isPlanning) R.string.route_edit_searching else R.string.route_edit_find_fastest))
            }
            if (viewModel.isPlanning) {
                Text(
                    stringResource(R.string.route_edit_find_wait_note),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                CircularProgressIndicator(modifier = Modifier.padding(top = 8.dp))
            }
            viewModel.planError?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }

            if (viewModel.planOptions.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                ) {
                    Text(
                        stringResource(R.string.route_edit_options_header),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    androidx.compose.material3.TextButton(
                        onClick = viewModel::showEarlierPlanOptions,
                        enabled = !viewModel.isPagingPlan,
                    ) { Text(stringResource(R.string.route_edit_earlier)) }
                }
                viewModel.planOptions.forEachIndexed { index, option ->
                    JourneyOptionRow(
                        option = option,
                        lineColors = viewModel.lineColors,
                        selected = index == viewModel.selectedPlanOption,
                        onClick = { viewModel.applyPlanOption(index) },
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (viewModel.isPagingPlan) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                    androidx.compose.material3.TextButton(
                        onClick = viewModel::showLaterPlanOptions,
                        enabled = !viewModel.isPagingPlan,
                    ) { Text(stringResource(R.string.route_edit_later)) }
                }
            }

            Text(
                stringResource(R.string.route_edit_find_replaces_note),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * One departure option in the results list: its clock window and duration, with a badge per leg
 * giving the journey's shape at a glance. Tapping it fills the legs below in, so the list works
 * as a picker between successive departures rather than a static readout.
 */
@Composable
private fun JourneyOptionRow(
    option: JourneyOption,
    lineColors: Map<String, String>,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                stringResource(
                    R.string.route_edit_option_times,
                    option.departure.format(optionTimeFormatter),
                    option.arrival.format(optionTimeFormatter),
                    option.durationMinutes,
                ),
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 6.dp),
            ) {
                for (leg in option.legs) {
                    LineBadge(leg.lineShortName, lineColors)
                }
            }
        }
    }
}

/**
 * A single bordered box holding both the origin and destination search fields (divided by a thin
 * line) with a circular swap button anchored to the trailing edge, spanning both rows - the
 * trip-planner "from/to with swap" input style, instead of two separately-bordered text fields.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwappableStopSearchBox(
    originQuery: String,
    originResults: List<PlanPlace>,
    onOriginQueryChanged: (String) -> Unit,
    onOriginSelected: (PlanPlace) -> Unit,
    destinationQuery: String,
    destinationResults: List<PlanPlace>,
    onDestinationQueryChanged: (String) -> Unit,
    onDestinationSelected: (PlanPlace) -> Unit,
    onSwap: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline), RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp)),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(end = 48.dp)) {
            StopSearchRow(
                markerColor = MaterialTheme.colorScheme.outline,
                placeholder = stringResource(R.string.route_edit_from_label),
                query = originQuery,
                results = originResults,
                onQueryChanged = onOriginQueryChanged,
                onSelected = onOriginSelected,
            )
            HorizontalDivider()
            StopSearchRow(
                markerColor = MaterialTheme.colorScheme.primary,
                placeholder = stringResource(R.string.route_edit_to_label),
                query = destinationQuery,
                results = destinationResults,
                onQueryChanged = onDestinationQueryChanged,
                onSelected = onDestinationSelected,
            )
        }
        IconButton(
            onClick = onSwap,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 6.dp)
                .size(36.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_swap_vert),
                contentDescription = stringResource(R.string.route_edit_swap_cd),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopSearchRow(
    markerColor: androidx.compose.ui.graphics.Color,
    placeholder: String,
    query: String,
    results: List<PlanPlace>,
    onQueryChanged: (String) -> Unit,
    onSelected: (PlanPlace) -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .padding(start = 14.dp)
                    .size(10.dp)
                    .background(markerColor, CircleShape),
            )
            TextField(
                value = query,
                onValueChange = onQueryChanged,
                placeholder = { Text(placeholder) },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        DropdownMenu(
            expanded = results.isNotEmpty(),
            onDismissRequest = { /* collapses once a selection narrows results to empty */ },
            properties = androidx.compose.ui.window.PopupProperties(focusable = false),
        ) {
            results.forEach { place ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(place.name)
                            if (place is PlanPlace.Address) {
                                val kind = stringResource(
                                    if (place.isSavedPlace) R.string.route_edit_saved_place_suggestion else R.string.route_edit_address_suggestion,
                                )
                                Text(
                                    // "Address · 80687 München", "Saved place · Musterstraße 12, ...".
                                    place.detail?.let { "$kind · $it" } ?: kind,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    onClick = { onSelected(place) },
                )
            }
        }
    }
}

/**
 * An optional street address at one end of the route, searched at MVG. Cleared with the
 * trailing button; [hint] says what it's used for.
 */
@Composable
private fun AddressField(
    label: String,
    hint: String,
    query: String,
    results: List<AddressSuggestion>,
    onQueryChanged: (String) -> Unit,
    onSelected: (AddressSuggestion) -> Unit,
    onClear: () -> Unit,
    selected: RouteEndpoint?,
    isSaved: Boolean,
    suggestedName: String,
    onSaveAsPlace: (RouteEndpoint, String) -> Unit,
    addressOf: (RouteEndpoint) -> String,
) {
    var naming by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChanged,
            label = { Text(label) },
            supportingText = { Text(hint) },
            singleLine = true,
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = onClear) {
                        Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.route_edit_clear_address_cd))
                    }
                }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(
            expanded = results.isNotEmpty(),
            onDismissRequest = { /* collapses once a selection narrows results to empty */ },
            properties = androidx.compose.ui.window.PopupProperties(focusable = false),
        ) {
            results.forEach { suggestion ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(suggestion.endpoint.label)
                            suggestion.detail?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    leadingIcon = if (suggestion.savedPlace != null) {
                        { Icon(painterResource(R.drawable.ic_star), contentDescription = null, modifier = Modifier.size(18.dp)) }
                    } else {
                        null
                    },
                    onClick = { onSelected(suggestion) },
                )
            }
        }
        // An address picked from MVG can be kept as a named place for next time.
        if (selected != null && !isSaved) {
            TextButton(onClick = { naming = true }) { Text(stringResource(R.string.saved_place_save_button)) }
        }
    }
    if (naming && selected != null) {
        SavePlaceDialog(
            address = addressOf(selected),
            suggestedName = suggestedName,
            onSave = { name ->
                onSaveAsPlace(selected, name)
                naming = false
            },
            onDismiss = { naming = false },
        )
    }
}

@Composable
private fun SavePlaceDialog(address: String, suggestedName: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(suggestedName) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.saved_place_dialog_title)) },
        text = {
            Column {
                Text(address, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.saved_place_name_label)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.saved_place_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.alert_close)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LegEditor(
    index: Int,
    leg: LegDraft,
    onBoardQueryChanged: (String) -> Unit,
    onAlightQueryChanged: (String) -> Unit,
    onBoardSelected: (StationStop) -> Unit,
    onAlightSelected: (StationStop) -> Unit,
    onLineChanged: (String) -> Unit,
    onLineSelected: (String) -> Unit,
    onAddExtraLine: () -> Unit,
    onExtraLineChanged: (String) -> Unit,
    onExtraLineCommitted: (String) -> Unit,
    onExtraLineCancelled: () -> Unit,
    onExtraLineRemoved: (String) -> Unit,
    onTransferChanged: (String) -> Unit,
    onRemove: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Column(modifier = Modifier.fillMaxWidth()) {
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.route_edit_leg_number, index),
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    )
                    IconButton(onClick = onRemove) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.route_edit_remove_leg_cd))
                    }
                }
            }

            StopAutocompleteField(
                label = stringResource(R.string.route_edit_board_label),
                query = leg.boardQuery,
                results = leg.boardResults,
                onQueryChanged = onBoardQueryChanged,
                onSelected = onBoardSelected,
            )

            LineAutocompleteField(
                query = leg.lineShortName,
                results = leg.lineResults,
                hasBoardStop = leg.boardStopId.isNotBlank(),
                onQueryChanged = onLineChanged,
                onSelected = onLineSelected,
            )

            ExtraLinesSection(
                leg = leg,
                onAdd = onAddExtraLine,
                onQueryChanged = onExtraLineChanged,
                onCommitted = onExtraLineCommitted,
                onCancelled = onExtraLineCancelled,
                onRemoved = onExtraLineRemoved,
            )

            StopAutocompleteField(
                label = stringResource(R.string.route_edit_alight_label),
                query = leg.alightQuery,
                results = leg.alightResults,
                onQueryChanged = onAlightQueryChanged,
                onSelected = onAlightSelected,
            )

            OutlinedTextField(
                value = if (leg.minTransferMinutes == 0) "" else leg.minTransferMinutes.toString(),
                onValueChange = onTransferChanged,
                label = { Text(stringResource(R.string.route_edit_transfer_label)) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

/**
 * The "also take" part of a leg: any further lines that serve the same hop, each removable, and
 * a field to add one more. Hidden behind a text button until it is wanted, because most legs
 * have exactly one line and the row would otherwise be clutter on every single leg.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExtraLinesSection(
    leg: LegDraft,
    onAdd: () -> Unit,
    onQueryChanged: (String) -> Unit,
    onCommitted: (String) -> Unit,
    onCancelled: () -> Unit,
    onRemoved: (String) -> Unit,
) {
    val query = leg.extraLineQuery
    Column(modifier = Modifier.fillMaxWidth()) {
        if (leg.extraLines.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                for (line in leg.extraLines.toList()) {
                    InputChip(
                        selected = false,
                        onClick = { onRemoved(line) },
                        label = { Text(line) },
                        trailingIcon = {
                            Icon(
                                Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.route_edit_extra_line_remove_cd, line),
                            )
                        },
                    )
                }
            }
        }
        if (query == null) {
            TextButton(onClick = onAdd, modifier = Modifier.padding(top = 4.dp)) {
                Text(stringResource(R.string.route_edit_add_extra_line))
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChanged,
                    label = { Text(stringResource(R.string.route_edit_extra_line_label)) },
                    supportingText = { Text(stringResource(R.string.route_edit_extra_line_hint)) },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onCommitted(query) }),
                    trailingIcon = {
                        IconButton(onClick = onCancelled) {
                            Icon(
                                Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.route_edit_extra_line_cancel_cd),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                DropdownMenu(
                    expanded = leg.extraLineResults.isNotEmpty(),
                    onDismissRequest = { /* collapses once a selection narrows results to empty */ },
                    properties = androidx.compose.ui.window.PopupProperties(focusable = false),
                ) {
                    leg.extraLineResults.forEach { line ->
                        DropdownMenuItem(text = { Text(line) }, onClick = { onCommitted(line) })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LineAutocompleteField(
    query: String,
    results: List<String>,
    hasBoardStop: Boolean,
    onQueryChanged: (String) -> Unit,
    onSelected: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChanged,
            label = { Text(stringResource(R.string.route_edit_line_label)) },
            supportingText = if (!hasBoardStop) {
                { Text(stringResource(R.string.route_edit_line_hint)) }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(
            expanded = results.isNotEmpty(),
            onDismissRequest = { /* collapses once a selection narrows results to empty */ },
            properties = androidx.compose.ui.window.PopupProperties(focusable = false),
        ) {
            results.forEach { line ->
                DropdownMenuItem(
                    text = { Text(line) },
                    onClick = { onSelected(line) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopAutocompleteField(
    label: String,
    query: String,
    results: List<StationStop>,
    onQueryChanged: (String) -> Unit,
    onSelected: (StationStop) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChanged,
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(
            expanded = results.isNotEmpty(),
            onDismissRequest = { /* collapses once a selection narrows results to empty */ },
            properties = androidx.compose.ui.window.PopupProperties(focusable = false),
        ) {
            results.forEach { stop ->
                DropdownMenuItem(
                    text = { Text(stop.name) },
                    onClick = { onSelected(stop) },
                )
            }
        }
    }
}
