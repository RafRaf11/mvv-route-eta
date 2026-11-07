package de.mvvroute.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.filled.Delete
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.PopupProperties
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.mvvroute.app.R
import de.mvvroute.app.data.preferences.ThemeMode
import de.mvvroute.app.data.preferences.AppLanguage
import de.mvvroute.app.data.preferences.AppLocale
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import de.mvvroute.app.domain.model.WalkingPace
import de.mvvroute.app.ui.appViewModel
import de.mvvroute.app.ui.components.BottomTab
import de.mvvroute.app.ui.components.MvvBottomNavBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onNavigateToRoutes: () -> Unit) {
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
    val themeMode by viewModel.themeMode.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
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
        bottomBar = {
            MvvBottomNavBar(selected = BottomTab.SETTINGS, onSelect = { if (it == BottomTab.ROUTES) onNavigateToRoutes() })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            LanguageSection()

            Text(stringResource(R.string.settings_appearance_header), style = MaterialTheme.typography.titleMedium)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            ) {
                ThemeModeChip(ThemeMode.SYSTEM, stringResource(R.string.theme_mode_system), themeMode, viewModel::setThemeMode)
                ThemeModeChip(ThemeMode.LIGHT, stringResource(R.string.theme_mode_light), themeMode, viewModel::setThemeMode)
                ThemeModeChip(ThemeMode.DARK, stringResource(R.string.theme_mode_dark), themeMode, viewModel::setThemeMode)
            }
            val darkMap by viewModel.darkMap.collectAsState()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_dark_map))
                    Text(
                        stringResource(R.string.settings_dark_map_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                androidx.compose.material3.Switch(checked = darkMap, onCheckedChange = viewModel::setDarkMap)
            }

            viewModel.walkingPace?.let { paceFlow ->
                val pace by paceFlow.collectAsState()
                WalkingPaceSection(pace, viewModel::setWalkingPace)
            }

            SavedPlacesSection(viewModel)

            Text(stringResource(R.string.settings_timetable_data_header), style = MaterialTheme.typography.titleMedium)
            Text(viewModel.statusText, modifier = Modifier.padding(top = 4.dp, bottom = if (viewModel.ageText == null) 12.dp else 0.dp))
            viewModel.ageText?.let { Text(it, modifier = Modifier.padding(bottom = 12.dp)) }

            Button(onClick = viewModel::refresh, enabled = !viewModel.isRefreshing, modifier = Modifier.fillMaxWidth()) {
                Text(if (viewModel.isRefreshing) viewModel.progressText else stringResource(R.string.settings_update_timetable))
            }

            viewModel.errorMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }

            Text(
                stringResource(R.string.settings_timetable_description),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 16.dp),
            )

            Text(
                stringResource(R.string.settings_backup_header),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 24.dp),
            )
            Text(
                stringResource(R.string.settings_backup_description),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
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
            viewModel.backupMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }

            Text(
                stringResource(R.string.settings_attribution_header),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 24.dp),
            )
            Text(
                stringResource(R.string.settings_attribution_body),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * System / English / Deutsch. On Android 13+ the system switches the whole app; before that the
 * screen is redrawn at once and the rest follows at the next start.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageSection() {
    val context = LocalContext.current
    var language by remember { mutableStateOf(AppLocale.current(context)) }
    Text(stringResource(R.string.settings_language_header), style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        for ((option, label) in listOf(
            AppLanguage.SYSTEM to stringResource(R.string.language_system),
            AppLanguage.ENGLISH to stringResource(R.string.language_english),
            AppLanguage.GERMAN to stringResource(R.string.language_german),
        )) {
            FilterChip(
                selected = language == option,
                onClick = {
                    if (option != language) {
                        language = option
                        AppLocale.set(context, option)
                        // Android 13+ recreates the screen itself; before that it's done here.
                        if (!AppLocale.appliesEverywhereAtOnce) (context as? android.app.Activity)?.recreate()
                    }
                },
                label = { Text(label) },
            )
        }
    }
    Text(
        stringResource(if (AppLocale.appliesEverywhereAtOnce) R.string.settings_language_description else R.string.settings_language_description_restart),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 2.dp, bottom = 16.dp),
    )
}

/** Four pace chips; walks to stops and at changes are scaled by it. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun WalkingPaceSection(pace: WalkingPace, onSelect: (WalkingPace) -> Unit) {
    Text(stringResource(R.string.settings_walking_header), style = MaterialTheme.typography.titleMedium)
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        for ((option, label) in listOf(
            WalkingPace.SLOW to R.string.walking_pace_slow,
            WalkingPace.RELAXED to R.string.walking_pace_relaxed,
            WalkingPace.NORMAL to R.string.walking_pace_normal,
            WalkingPace.BRISK to R.string.walking_pace_brisk,
        )) {
            FilterChip(selected = pace == option, onClick = { onSelect(option) }, label = { Text(stringResource(label)) })
        }
    }
    Text(
        stringResource(R.string.settings_walking_description),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 2.dp, bottom = 16.dp),
    )
}

/** The user's saved places, each deletable, and a small form to add one. */
@Composable
private fun SavedPlacesSection(viewModel: SettingsViewModel) {
    Text(stringResource(R.string.settings_places_header), style = MaterialTheme.typography.titleMedium)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeModeChip(mode: ThemeMode, label: String, selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    FilterChip(
        selected = mode == selected,
        onClick = { onSelect(mode) },
        label = { Text(label) },
    )
}
