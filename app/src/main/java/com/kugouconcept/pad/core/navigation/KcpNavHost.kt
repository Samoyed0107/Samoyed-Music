package com.kugouconcept.pad.core.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.kugouconcept.pad.feature.discover.DiscoverScreen
import com.kugouconcept.pad.feature.library.LibraryScreen

@Composable
fun KcpNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = AppDestination.Discover.route,
        modifier = modifier,
    ) {
        composable(AppDestination.Discover.route) {
            DiscoverScreen()
        }
        composable(AppDestination.Library.route) {
            LibraryScreen()
        }
    }
}

fun NavHostController.navigateToTopLevel(destination: AppDestination) {
    require(destination.isTopLevel) { "Destination must be top-level: ${destination.route}" }

    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}
