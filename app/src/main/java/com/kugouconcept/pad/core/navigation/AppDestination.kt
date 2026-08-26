package com.kugouconcept.pad.core.navigation

sealed interface AppDestination {
    val route: String
    val label: String
    val isTopLevel: Boolean

    data object Discover : AppDestination {
        override val route = "discover"
        override val label = "发现"
        override val isTopLevel = true
    }

    data object Library : AppDestination {
        override val route = "my"
        override val label = "我的"
        override val isTopLevel = true
    }

    companion object {
        val topLevelDestinations = listOf(Discover, Library)

        fun fromRoute(route: String?): AppDestination? =
            topLevelDestinations.firstOrNull { it.route == route }
    }
}
