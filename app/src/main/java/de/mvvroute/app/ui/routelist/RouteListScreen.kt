package de.mvvroute.app.ui.routelist

import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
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
import androidx.compose.ui.res.painterResource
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
    val viewModel = appViewModel { container ->
        RouteListViewModel(
            container.routeRepository,
            container.gtfsSyncRepository,
            container.recentRoutePreferences,
            onFavouritesChanged = container.widgetUpdater,
        )
    }
    val routes by viewModel.routes.collectAsState()
    val recentRoutes by viewModel.recentRoutes.collectAsState()
    val hasTimetable by viewModel.hasTimetable.collectAsState()
    val lineColors by viewModel.lineColors.collectAsState()
    val pendingDeletion by viewModel.pendingDeletion.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val deletedFormat = stringResource(R.string.routes_deleted)
    val undoLabel = stringResource(R.string.routes_undo)

    // "Deleted 'Home to Work' · Undo" after a swipe; the route is only really deleted once the
    // undo window has passed.
    LaunchedEffect(pendingDeletion) {
        val route = pendingDeletion ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        val result = snackbarHostState.showSnackbar(
            message = deletedFormat.replace("%1\$s", route.name),
            actionLabel = undoLabel,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) viewModel.undoDelete()
    }

    val openRoute: (PreferredRoute) -> Unit = { route ->
        viewModel.markRouteOpened(route)
        onOpenRoute(route.id)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.routes_title)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.primary,
                ),
            )
        },
        bottomBar = {
            MvvBottomNavBar(selected = BottomTab.ROUTES, onSelect = { if (it == BottomTab.SETTINGS) onOpenSettings() })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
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
                // Bottom padding keeps the last route clear of the + button.
                LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    // Only worth a separate section once there's more than one route to choose
                    // between - otherwise it would just list the same single route twice.
                    if (recentRoutes.isNotEmpty() && routes.size > 1) {
                        item { SectionHeader(stringResource(R.string.routes_recent_header)) }
                        items(recentRoutes, key = { "recent-${it.id}" }) { route ->
                            RecentRouteRow(
                                route,
                                lineColors = lineColors,
                                onClick = { openRoute(route) },
                            )
                        }
                        item { SectionHeader(stringResource(R.string.routes_all_header)) }
                    }
                    item {
                        Text(
                            stringResource(R.string.routes_swipe_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    items(routes, key = { it.id }) { route ->
                        RouteRow(
                            route,
                            lineColors = lineColors,
                            onClick = { openRoute(route) },
                            onEdit = { onEditRoute(route.id) },
                            onDelete = { viewModel.requestDelete(route) },
                            onTogglePinned = { viewModel.togglePinned(route) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/**
 * A compact card for a recently-opened route: name and line badges only. No edit/delete here -
 * this section exists to get you straight back into a route you just used, and those actions stay
 * on the full list below.
 */
@Composable
private fun RecentRouteRow(route: PreferredRoute, lineColors: Map<String, String>, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(route.name, style = MaterialTheme.typography.titleSmall)
            if (route.legs.isNotEmpty()) {
                LineBadges(route, lineColors, Modifier.padding(top = 6.dp))
            }
        }
    }
}

/** A route's line badges, wrapping onto a second line rather than squeezing the last one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineBadges(route: PreferredRoute, lineColors: Map<String, String>, modifier: Modifier = Modifier) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier,
    ) {
        for (leg in route.legs) LineBadge(leg.lineShortName, lineColors)
    }
}

/**
 * A route in the full list: swipe right to edit it, left to delete it (with "Undo"). The star
 * stays as a button. Edit and delete are also offered as accessibility actions, so TalkBack users
 * don't depend on the swipe.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteRow(
    route: PreferredRoute,
    lineColors: Map<String, String>,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTogglePinned: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = rememberSwipeToDismissBoxState()
    val editLabel = stringResource(R.string.routes_edit_cd)
    val deleteLabel = stringResource(R.string.routes_delete_cd)
    SwipeToDismissBox(
        state = state,
        backgroundContent = { SwipeBackground(state.dismissDirection) },
        onDismiss = { direction ->
            when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    onEdit()
                    // Back in place for when the editor is closed again.
                    scope.launch { state.reset() }
                }
                SwipeToDismissBoxValue.EndToStart -> onDelete()
                SwipeToDismissBoxValue.Settled -> Unit
            }
        },
        modifier = Modifier.semantics {
            customActions = listOf(
                CustomAccessibilityAction(editLabel) { onEdit(); true },
                CustomAccessibilityAction(deleteLabel) { onDelete(); true },
            )
        },
    ) {
        ListItem(
            headlineContent = { Text(route.name) },
            supportingContent = {
                if (route.legs.isEmpty()) {
                    Text(stringResource(R.string.routes_no_legs))
                } else {
                    LineBadges(route, lineColors, Modifier.padding(top = 4.dp))
                }
            },
            trailingContent = {
                IconButton(onClick = onTogglePinned) {
                    Icon(
                        painterResource(if (route.pinned) R.drawable.ic_star else R.drawable.ic_star_border),
                        contentDescription = stringResource(if (route.pinned) R.string.routes_unpin_cd else R.string.routes_pin_cd),
                        tint = if (route.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        )
    }
}

/** Behind a row while it's swiped: blue with a pencil to the right (edit), red with a bin to the left (delete). */
@Composable
private fun SwipeBackground(direction: SwipeToDismissBoxValue) {
    val (color, icon, alignment) = when (direction) {
        SwipeToDismissBoxValue.StartToEnd -> Triple(MaterialTheme.colorScheme.primaryContainer, Icons.Filled.Edit, Alignment.CenterStart)
        SwipeToDismissBoxValue.EndToStart -> Triple(MaterialTheme.colorScheme.errorContainer, Icons.Filled.Delete, Alignment.CenterEnd)
        SwipeToDismissBoxValue.Settled -> Triple(Color.Transparent, null, Alignment.Center)
    }
    Box(
        contentAlignment = alignment,
        modifier = Modifier.fillMaxSize().background(color).padding(horizontal = 24.dp),
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (direction == SwipeToDismissBoxValue.EndToStart) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
            )
        }
    }
}
