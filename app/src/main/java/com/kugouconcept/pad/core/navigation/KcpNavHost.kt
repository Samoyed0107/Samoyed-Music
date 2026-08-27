package com.kugouconcept.pad.core.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.kugouconcept.pad.core.model.FakePlaylistCatalog
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.discover.DiscoverTarget
import com.kugouconcept.pad.feature.discover.DiscoverScreen
import com.kugouconcept.pad.feature.discover.FakeDiscoverData
import com.kugouconcept.pad.feature.library.LibraryScreen
import com.kugouconcept.pad.feature.library.MySecondaryPlaceholderScreen
import com.kugouconcept.pad.feature.player.FakeFavoriteUiState
import com.kugouconcept.pad.feature.player.ImmersiveLyricsScreen
import com.kugouconcept.pad.feature.player.StandardPlayerScreen
import com.kugouconcept.pad.feature.search.SearchScreen
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun KcpNavHost(
    navController: NavHostController,
    playerState: PlayerUiState,
    favoriteState: FakeFavoriteUiState,
    onPlayerPlayQueue: (List<Song>, Int) -> Unit,
    onPlayerPlayPause: () -> Unit,
    onPlayerPrevious: () -> Unit,
    onPlayerNext: () -> Unit,
    onPlayerRepeat: () -> Unit,
    onPlayerQueue: () -> Unit,
    onPlayerMore: () -> Unit,
    onSongOverflow: (Song) -> Unit,
    onDiscoverHeroTarget: (DiscoverTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = AppDestination.Discover.route,
        modifier = modifier,
    ) {
        composable(AppDestination.Discover.route) {
            DiscoverScreen(
                onHeroClick = onDiscoverHeroTarget,
                onRecommendedSongClick = { startIndex ->
                    onPlayerPlayQueue(FakeDiscoverData.todaySongs, startIndex)
                },
                onSongOverflow = onSongOverflow,
                onPlaylistClick = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.id))
                },
            )
        }
        composable(AppDestination.Library.route) {
            LibraryScreen(
                onMusicEntryClick = { destination -> navController.navigate(destination.route) },
                onListeningRankClick = { navController.navigate(AppDestination.ListeningRank.route) },
                onPlaylistClick = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.id))
                },
            )
        }
        composable(AppDestination.Search.route) {
            SearchScreen(
                onBack = navController::navigateUp,
                onCancel = navController::navigateUp,
                playerState = playerState,
                onPlayQueue = onPlayerPlayQueue,
                onPlayPause = onPlayerPlayPause,
                onSongOverflow = onSongOverflow,
                onPlaylistClick = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.id))
                },
            )
        }
        composable(AppDestination.FullPlayer.route) {
            StandardPlayerScreen(
                playerState = playerState,
                favoriteState = favoriteState,
                onBack = navController::navigateUp,
                onMore = onPlayerMore,
                onLyrics = navController::navigateToImmersiveLyrics,
                onPlayPause = onPlayerPlayPause,
                onPrevious = onPlayerPrevious,
                onNext = onPlayerNext,
                onRepeat = onPlayerRepeat,
                onQueue = onPlayerQueue,
            )
        }
        composable(AppDestination.ImmersiveLyrics.route) {
            ImmersiveLyricsScreen(
                playerState = playerState,
                favoriteState = favoriteState,
                onBack = navController::navigateUp,
                onMore = onPlayerMore,
                onPlayPause = onPlayerPlayPause,
                onPrevious = onPlayerPrevious,
                onNext = onPlayerNext,
                onRepeat = onPlayerRepeat,
                onQueue = onPlayerQueue,
            )
        }
        listOf(
            AppDestination.Favorites to "账号收藏的音乐会在这里展示。",
            AppDestination.RecentPlayback to "本设备的播放历史会在这里展示。",
            AppDestination.LocalDownload to "本设备的本地音乐与下载内容会在这里展示。",
            AppDestination.PrivateMusicCloud to "账号私人音乐云盘内容会在这里展示。",
            AppDestination.ListeningRank to "账号最近7天与全部时间的听歌统计会在这里展示。",
        ).forEach { (destination, message) ->
            composable(destination.route) {
                MySecondaryPlaceholderScreen(
                    title = destination.label,
                    message = message,
                    onBack = navController::navigateUp,
                )
            }
        }
        composable(AppDestination.PlaylistDetail.route) { entry ->
            val playlist = FakePlaylistCatalog.playlist(
                entry.arguments?.getString(AppDestination.PlaylistDetail.playlistIdArgument),
            )
            MySecondaryPlaceholderScreen(
                title = playlist?.title ?: AppDestination.PlaylistDetail.label,
                message = "临时歌单详情 · 最终页面将在后续任务实现。",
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

fun NavHostController.navigateToImmersiveLyrics() {
    navigate(AppDestination.ImmersiveLyrics.route) {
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
