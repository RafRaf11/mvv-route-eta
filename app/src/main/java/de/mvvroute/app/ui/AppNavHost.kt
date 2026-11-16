package de.mvvroute.app.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.mvvroute.app.ui.delays.DelayHistoryScreen
import de.mvvroute.app.ui.estimate.EstimateScreen
import de.mvvroute.app.ui.routeedit.RouteEditScreen
import de.mvvroute.app.ui.routelist.RouteListScreen
import de.mvvroute.app.ui.settings.SettingsScreen

private const val ROUTE_LIST = "routeList"
private const val ROUTE_EDIT = "routeEdit/{routeId}?replan={replan}"
private const val ESTIMATE = "estimate/{routeId}"
private const val DELAY_HISTORY = "delayHistory/{routeId}"
private const val SETTINGS = "settings"
private const val NEW_ROUTE_ARG = -1L

@Composable
fun AppNavHost(routeToOpen: Long? = null, onRouteOpened: () -> Unit = {}) {
    val navController = rememberNavController()

    // A tapped alert or widget opens that route's estimate on top of the route list.
    androidx.compose.runtime.LaunchedEffect(routeToOpen) {
        if (routeToOpen != null) {
            navController.navigate("estimate/$routeToOpen") { launchSingleTop = true }
            onRouteOpened()
        }
    }

    NavHost(navController = navController, startDestination = ROUTE_LIST) {
        composable(ROUTE_LIST) {
            RouteListScreen(
                onAddRoute = { navController.navigate("routeEdit/$NEW_ROUTE_ARG") },
                onOpenRoute = { routeId -> navController.navigate("estimate/$routeId") },
                onEditRoute = { routeId -> navController.navigate("routeEdit/$routeId") },
                onOpenSettings = { navController.navigate(SETTINGS) },
            )
        }
        composable(
            ROUTE_EDIT,
            arguments = listOf(
                navArgument("routeId") { type = NavType.LongType },
                navArgument("replan") {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { backStackEntry ->
            val routeIdArg = backStackEntry.arguments?.getLong("routeId") ?: NEW_ROUTE_ARG
            RouteEditScreen(
                routeId = if (routeIdArg == NEW_ROUTE_ARG) null else routeIdArg,
                replan = backStackEntry.arguments?.getBoolean("replan") ?: false,
                onDone = { navController.popBackStack() },
                onBack = { navController.popBackStack() },
                onGoToSettings = { navController.navigate(SETTINGS) },
            )
        }
        composable(
            ESTIMATE,
            arguments = listOf(navArgument("routeId") { type = NavType.LongType }),
        ) { backStackEntry ->
            val routeId = backStackEntry.arguments?.getLong("routeId") ?: return@composable
            EstimateScreen(
                routeId = routeId,
                onBack = { navController.popBackStack() },
                onPlanAgain = { navController.navigate("routeEdit/$routeId?replan=true") },
                onOpenDelayHistory = { navController.navigate("delayHistory/$routeId") },
            )
        }
        composable(
            DELAY_HISTORY,
            arguments = listOf(navArgument("routeId") { type = NavType.LongType }),
        ) { backStackEntry ->
            val routeId = backStackEntry.arguments?.getLong("routeId") ?: return@composable
            DelayHistoryScreen(routeId = routeId, onBack = { navController.popBackStack() })
        }
        composable(SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onNavigateToRoutes = {
                    navController.navigate(ROUTE_LIST) {
                        popUpTo(ROUTE_LIST) { inclusive = false }
                        launchSingleTop = true
                    }
                },
            )
        }
    }
}
