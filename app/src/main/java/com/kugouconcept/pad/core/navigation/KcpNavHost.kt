package com.kugouconcept.pad.core.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.kugouconcept.pad.feature.discover.DiscoverScreen
import com.kugouconcept.pad.feature.library.LibraryScreen
import com.kugouconcept.pad.feature.player.FullPlayerPlaceholderScreen
import com.kugouconcept.pad.feature.search.SearchPlaceholderScreen
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun KcpNavHost(
    navController: NavHostController,
    playerState: PlayerUiState,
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
        composable(AppDestination.Search.route) {
            SearchPlaceholderScreen(onBack = navController::navigateUp)
        }
        composable(AppDestination.FullPlayer.route) {
            FullPlayerPlaceholderScreen(
                playerState = playerState,
                onBack = navController::navigateUp,
            )
        }
    }
}

fun NavHostController.navigateToFullPlayer() {
    navigate(AppDestination.FullPlayer.route) {
        launchSingleTop = true
    }
}

fun NavHostController.navigateToSearch() {
    navigate(AppDestination.Search.route) {
        launchSingleTop = true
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
