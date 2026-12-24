package com.wenking.samoyedmusic.core.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.wenking.samoyedmusic.core.design.KcpTheme

/** Ordinary pages that borrow the app background must carry it when NavHost moves the entry. */
internal class SecondaryPageDestinations(private val graph: NavGraphBuilder) {
    fun composable(route: String, content: @Composable (NavBackStackEntry) -> Unit) {
        graph.composable(route) { entry ->
            Box(
                modifier = Modifier.fillMaxSize().background(KcpTheme.colors.background),
                propagateMinConstraints = true,
            ) {
                content(entry)
            }
        }
    }
}
