package de.mvvroute.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.filled.Delete
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.PopupProperties
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.mvvroute.app.Choice
import de.mvvroute.app.R
import de.mvvroute.app.SettingsGroup
import de.mvvroute.app.SettingsPage
import de.mvvroute.app.SwitchRow
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.setValue
import de.mvvroute.app.domain.model.WalkingPace
import de.mvvroute.app.ui.appViewModel

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val viewModel = appViewModel { container ->
        SettingsViewModel(
            container.gtfsSyncRepository,
            container.themePreferences,
            container.savedPlaceRepository,
            container.stopSearchRepository,
            container.backupRepository,
            container.widgetUpdater,
            container.walkingPreferences,
            container.strings,
        )
    }
    val context = LocalContext.current
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.exportTo(context.contentResolver, uri)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFrom(context.contentResolver, uri)
    }
    val inset = Modifier.padding(horizontal = 16.dp)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    SettingsPage(
        stringResource(R.string.app_name),
        onBack,
        Modifier.safeDrawingPadding(),
    ) {
        SettingsGroup(stringResource(R.string.settings_map_header)) {
            val darkMap by viewModel.darkMap.collectAsState()
            SwitchRow(stringResource(R.string.settings_dark_map), stringResource(R.string.settings_dark_map_description), darkMap, change = viewModel::setDarkMap)
        }

        viewModel.walkingPace?.let { paceFlow ->
            val pace by paceFlow.collectAsState()
            SettingsGroup(stringResource(R.string.settings_walking_header)) {
                Choice(
                    stringResource(R.string.settings_walking_title),
                    listOf(
                        WalkingPace.SLOW to stringResource(R.string.walking_pace_slow),
                        WalkingPace.RELAXED to stringResource(R.string.walking_pace_relaxed),
                        WalkingPace.NORMAL to stringResource(R.string.walking_pace_normal),
                        WalkingPace.BRISK to stringResource(R.string.walking_pace_brisk),
                    ),
                    pace,
                    stringResource(R.string.settings_walking_description),
                    viewModel::setWalkingPace,
                )
            }
        }

        SettingsGroup(stringResource(R.string.settings_places_header)) {
            Column(inset) { SavedPlacesSection(viewModel) }
        }

        SettingsGroup(stringResource(R.string.settings_timetable_data_header)) {
            Column(inset.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(viewModel.statusText)
                viewModel.ageText?.let { Text(it) }
                Button(onClick = viewModel::refresh, enabled = !viewModel.isRefreshing, modifier = Modifier.fillMaxWidth()) {
                    Text(if (viewModel.isRefreshing) viewModel.progressText else stringResource(R.string.settings_update_timetable))
                }
                viewModel.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text(stringResource(R.string.settings_timetable_description), style = MaterialTheme.typography.bodySmall, color = dim)
            }
        }

        SettingsGroup(stringResource(R.string.settings_backup_header)) {
            Column(inset.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.settings_backup_description), style = MaterialTheme.typography.bodySmall, color = dim)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { exportLauncher.launch(viewModel.backupFileName) },
                        enabled = !viewModel.isBackupBusy,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.settings_backup_export)) }
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                        enabled = !viewModel.isBackupBusy,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.settings_backup_import)) }
                }
                viewModel.backupMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }

        SettingsGroup(stringResource(R.string.settings_attribution_header)) {
            Text(stringResource(R.string.settings_attribution_body), inset.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = dim)
        }
    }
}

/** The user's saved places, each deletable, and a small form to add one. */
@Composable
private fun SavedPlacesSection(viewModel: SettingsViewModel) {
    if (viewModel.savedPlaces.isEmpty()) {
        Text(
            stringResource(R.string.settings_places_empty),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    for (place in viewModel.savedPlaces) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(place.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    place.address,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { viewModel.deletePlace(place) }) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.settings_places_delete_cd, place.name))
            }
        }
    }

    OutlinedTextField(
        value = viewModel.newPlaceName,
        onValueChange = { viewModel.newPlaceName = it },
        label = { Text(stringResource(R.string.saved_place_name_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    Column {
        OutlinedTextField(
            value = viewModel.newPlaceQuery,
            onValueChange = viewModel::onNewPlaceQueryChanged,
            label = { Text(stringResource(R.string.settings_places_address_label)) },
            supportingText = { Text(stringResource(R.string.settings_places_address_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
        DropdownMenu(
            expanded = viewModel.newPlaceResults.isNotEmpty(),
            onDismissRequest = { /* collapses once a selection narrows results to empty */ },
            properties = PopupProperties(focusable = false),
        ) {
            viewModel.newPlaceResults.forEach { suggestion ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(suggestion.endpoint.label)
                            suggestion.area?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    onClick = { viewModel.selectNewPlaceAddress(suggestion) },
                )
            }
        }
    }
    OutlinedButton(
        onClick = viewModel::addPlace,
        enabled = viewModel.canAddPlace,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
    ) { Text(stringResource(R.string.settings_places_add)) }
}
