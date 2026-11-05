package de.mvvroute.app.ui.routelist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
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
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.ui.appViewModel
import de.mvvroute.app.ui.components.BottomTab
import de.mvvroute.app.ui.components.LineBadge
import de.mvvroute.app.ui.components.MvvBottomNavBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteListScreen(
    onAddRoute: () -> Unit,
    onOpenRoute: (Long) -> Unit,
    onEditRoute: (Long) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val viewModel = appViewModel { container -> RouteListViewModel(container.routeRepository, container.gtfsSyncRepository) }
    val routes by viewModel.routes.collectAsState()
    val hasTimetable by viewModel.hasTimetable.collectAsState()
    val lineColors by viewModel.lineColors.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.routes_title)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
        bottomBar = {
            MvvBottomNavBar(selected = BottomTab.ROUTES, onSelect = { if (it == BottomTab.SETTINGS) onOpenSettings() })
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddRoute) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.routes_add_cd))
            }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (!hasTimetable) {
                Card(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        stringResource(R.string.routes_no_timetable),
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            if (routes.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(stringResource(R.string.routes_empty))
                }
            } else {
                LazyColumn {
                    items(routes, key = { it.id }) { route ->
                        RouteRow(
                            route,
                            lineColors = lineColors,
                            onClick = { onOpenRoute(route.id) },
                            onEdit = { onEditRoute(route.id) },
                            onDelete = { viewModel.deleteRoute(route) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteRow(
    route: PreferredRoute,
    lineColors: Map<String, String>,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(route.name) },
        supportingContent = {
            if (route.legs.isEmpty()) {
                Text(stringResource(R.string.routes_no_legs))
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (leg in route.legs) {
                        LineBadge(leg.lineShortName, lineColors)
                    }
                }
            }
        },
        trailingContent = {
            Row {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.routes_edit_cd))
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.routes_delete_cd))
                }
            }
        },
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    )
}
