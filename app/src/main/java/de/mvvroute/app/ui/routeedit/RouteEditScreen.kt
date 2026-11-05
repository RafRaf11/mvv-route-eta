package de.mvvroute.app.ui.routeedit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.mvvroute.app.data.gtfs.StationStop
import de.mvvroute.app.ui.appViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteEditScreen(
    routeId: Long?,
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
        )
    }

    LaunchedEffect(viewModel.saved) {
        if (viewModel.saved) onDone()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (routeId == null) "New route" else "Edit route") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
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
        if (!viewModel.isLoading && !viewModel.hasTimetable) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("No timetable downloaded yet", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Text(
                    "Stop names can't be matched until the MVV timetable is downloaded once. Go to Settings and tap \"Update timetable\", then come back.",
                    modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                )
                Button(onClick = onGoToSettings) { Text("Go to Settings") }
                TextButton(onClick = viewModel::recheckTimetable, modifier = Modifier.padding(top = 8.dp)) {
                    Text("I've updated it - check again")
                }
            }
            return@Scaffold
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().padding(padding).padding(16.dp)) {
            item {
                OutlinedTextField(
                    value = viewModel.routeName,
                    onValueChange = { viewModel.routeName = it },
                    label = { Text("Route name (e.g. \"Home to Work\")") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item { FindFastestRouteCard(viewModel) }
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
                    onTransferChanged = { leg.minTransferMinutes = it.toIntOrNull() ?: 0 },
                    onRemove = { viewModel.removeLeg(leg) },
                )
            }
            item {
                OutlinedButton(onClick = viewModel::addLeg, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("Add leg")
                }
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
                    Text(if (viewModel.isSaving) "Saving…" else "Save route")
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
            Text("Don't know the route?", style = MaterialTheme.typography.titleMedium)
            Text(
                "Pick a start and end stop and the app will search the whole timetable for the fastest connection right now, " +
                    "then fill in the legs below for you to review before saving.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
            )

            StopAutocompleteField(
                label = "From",
                query = viewModel.planOriginQuery,
                results = viewModel.planOriginResults,
                onQueryChanged = viewModel::onPlanOriginQueryChanged,
                onSelected = viewModel::selectPlanOrigin,
            )
            StopAutocompleteField(
                label = "To",
                query = viewModel.planDestinationQuery,
                results = viewModel.planDestinationResults,
                onQueryChanged = viewModel::onPlanDestinationQueryChanged,
                onSelected = viewModel::selectPlanDestination,
            )

            Button(
                onClick = viewModel::findFastestRoute,
                enabled = !viewModel.isPlanning,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Text(if (viewModel.isPlanning) "Searching timetable…" else "Find fastest route")
            }
            if (viewModel.isPlanning) {
                Text(
                    "This can take up to a minute - it's searching the whole network, not just your usual lines.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                CircularProgressIndicator(modifier = Modifier.padding(top = 8.dp))
            }
            viewModel.planError?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }
            Text(
                "This replaces any legs you've already entered below.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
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
                    Text("Leg $index", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                    IconButton(onClick = onRemove) {
                        Icon(Icons.Filled.Delete, contentDescription = "Remove leg")
                    }
                }
            }

            StopAutocompleteField(
                label = "Board at",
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

            StopAutocompleteField(
                label = "Alight at",
                query = leg.alightQuery,
                results = leg.alightResults,
                onQueryChanged = onAlightQueryChanged,
                onSelected = onAlightSelected,
            )

            OutlinedTextField(
                value = if (leg.minTransferMinutes == 0) "" else leg.minTransferMinutes.toString(),
                onValueChange = onTransferChanged,
                label = { Text("Min. minutes to make this connection (optional)") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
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
            label = { Text("Line (e.g. U3, S1, 19, 100)") },
            supportingText = if (!hasBoardStop) {
                { Text("Pick a board stop first to see which lines actually serve it") }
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
