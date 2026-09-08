package com.wenking.samoyedmusic

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Root-owned route-local presentation state; it never owns or mutates playback. */
@Stable
internal class CollectionSearchPresentationState {
    private var activeRoute by mutableStateOf<String?>(null)

    fun report(currentRoute: String?, isActive: Boolean) {
        activeRoute = currentRoute.takeIf { isActive }
    }

    fun onRouteChanged(currentRoute: String?) {
        if (activeRoute != currentRoute) activeRoute = null
    }

    fun isActiveFor(currentRoute: String?): Boolean =
        currentRoute != null && activeRoute == currentRoute
}
