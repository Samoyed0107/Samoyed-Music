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

    data object FullPlayer : AppDestination {
        override val route = "player/full"
        override val label = "完整播放器"
        override val isTopLevel = false
    }

    data object Search : AppDestination {
        override val route = "search"
        override val label = "搜索"
        override val isTopLevel = false
    }

    companion object {
        val topLevelDestinations = listOf(Discover, Library)
        private val destinations = topLevelDestinations + listOf(FullPlayer, Search)

        fun fromRoute(route: String?): AppDestination? =
            destinations.firstOrNull { it.route == route }
    }
}
