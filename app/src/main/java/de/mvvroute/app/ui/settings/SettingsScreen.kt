package de.mvvroute.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.mvvroute.app.R
import de.mvvroute.app.ui.appViewModel
import de.mvvroute.app.ui.components.BottomTab
import de.mvvroute.app.ui.components.MvvBottomNavBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onNavigateToRoutes: () -> Unit) {
    val viewModel = appViewModel { container -> SettingsViewModel(container.gtfsSyncRepository) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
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
        bottomBar = {
            MvvBottomNavBar(selected = BottomTab.SETTINGS, onSelect = { if (it == BottomTab.ROUTES) onNavigateToRoutes() })
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxWidth().padding(padding).padding(16.dp)) {
            Text(stringResource(R.string.settings_timetable_data_header), style = MaterialTheme.typography.titleMedium)
            Text(viewModel.statusText, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))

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
