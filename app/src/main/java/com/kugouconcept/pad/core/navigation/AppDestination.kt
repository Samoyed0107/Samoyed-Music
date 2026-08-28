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

    data object ImmersiveLyrics : AppDestination {
        override val route = "player/lyrics"
        override val label = "沉浸歌词播放器"
        override val isTopLevel = false
    }

    data object Search : AppDestination {
        override val route = "search"
        override val label = "搜索"
        override val isTopLevel = false
    }

    data object Favorites : AppDestination {
        override val route = "my/favorites"
        override val label = "收藏"
        override val isTopLevel = false
    }

    data object RecentPlayback : AppDestination {
        override val route = "my/recent"
        override val label = "最近播放"
        override val isTopLevel = false
    }

    data object LocalDownload : AppDestination {
        override val route = "my/local"
        override val label = "本地 / 下载"
        override val isTopLevel = false
    }

    data object PrivateMusicCloud : AppDestination {
        override val route = "my/cloud"
        override val label = "私人音乐云盘"
        override val isTopLevel = false
    }

    data object ListeningRank : AppDestination {
        override val route = "my/listening-rank"
        override val label = "听歌排行"
        override val isTopLevel = false
    }

    data object Login : AppDestination {
        override val route = "login"
        override val label = "登录"
        override val isTopLevel = false
    }

    data object Settings : AppDestination {
        override val route = "settings"
        override val label = "设置"
        override val isTopLevel = false
    }

    data object PlaylistDetail : AppDestination {
        const val playlistIdArgument = "playlistId"
        const val routePrefix = "playlist/"

        override val route = "$routePrefix{$playlistIdArgument}"
        override val label = "歌单详情"
        override val isTopLevel = false

        fun routeFor(playlistId: String): String {
            require(playlistId.isNotBlank() && '/' !in playlistId) {
                "Playlist ID must be a non-blank route segment"
            }
            return "$routePrefix$playlistId"
        }

        fun playlistIdFromRoute(route: String?): String? {
            if (route == null || !route.startsWith(routePrefix)) return null
            return route.removePrefix(routePrefix)
                .takeIf { it.isNotBlank() && '/' !in it && it != "{$playlistIdArgument}" }
        }
    }

    companion object {
        val topLevelDestinations = listOf(Discover, Library)
        private val destinations = topLevelDestinations + listOf(
            FullPlayer,
            ImmersiveLyrics,
            Search,
            Favorites,
            RecentPlayback,
            LocalDownload,
            PrivateMusicCloud,
            ListeningRank,
            Login,
            Settings,
            PlaylistDetail,
        )

        fun fromRoute(route: String?): AppDestination? {
            if (route == null) return null
            return destinations.firstOrNull { destination ->
                destination.route == route ||
                    destination == PlaylistDetail &&
                    PlaylistDetail.playlistIdFromRoute(route) != null
            }
        }
    }
}
