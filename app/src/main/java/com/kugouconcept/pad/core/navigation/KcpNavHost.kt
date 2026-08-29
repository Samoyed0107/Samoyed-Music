package com.kugouconcept.pad.core.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.account.login.LoginScreen
import com.kugouconcept.pad.feature.discover.DiscoverTarget
import com.kugouconcept.pad.feature.discover.DiscoverScreen
import com.kugouconcept.pad.feature.discover.FakeDiscoverData
import com.kugouconcept.pad.feature.account.session.AccountSessionState
import com.kugouconcept.pad.feature.account.session.LoginRequest
import com.kugouconcept.pad.feature.favorite.FavoritesScreen
import com.kugouconcept.pad.feature.library.LibraryScreen
import com.kugouconcept.pad.feature.library.MySecondaryPlaceholderScreen
import com.kugouconcept.pad.feature.localmusic.LocalDownloadScreen
import com.kugouconcept.pad.feature.localmusic.LocalDownloadTrack
import com.kugouconcept.pad.feature.localmusic.LocalPageAction
import com.kugouconcept.pad.feature.player.FakeFavoriteUiState
import com.kugouconcept.pad.feature.player.ImmersiveLyricsScreen
import com.kugouconcept.pad.feature.player.StandardPlayerScreen
import com.kugouconcept.pad.feature.playlist.FakePlaylistDetailData
import com.kugouconcept.pad.feature.playlist.PlaylistDetailScreen
import com.kugouconcept.pad.feature.recent.FakeRecentPlaybackData
import com.kugouconcept.pad.feature.recent.RecentPlaybackScreen
import com.kugouconcept.pad.feature.search.SearchScreen
import com.kugouconcept.pad.feature.settings.SettingsScreen
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun KcpNavHost(
    navController: NavHostController,
    accountSessionState: AccountSessionState,
    playerState: PlayerUiState,
    favoriteState: FakeFavoriteUiState,
    onPlayerPlayQueue: (List<Song>, Int) -> Unit,
    onPlayerQueueNext: (List<Song>) -> Unit,
    onPlayerPlayPause: () -> Unit,
    onPlayerPrevious: () -> Unit,
    onPlayerNext: () -> Unit,
    onPlayerRepeat: () -> Unit,
    onPlayerQueue: () -> Unit,
    onPlayerMore: () -> Unit,
    onSongOverflow: (Song) -> Unit,
    onLocalTrackOverflow: (LocalDownloadTrack) -> Unit,
    onLocalPageMore: (List<LocalPageAction>) -> Unit,
    onDiscoverHeroTarget: (DiscoverTarget) -> Unit,
    onLoginRequested: (LoginRequest) -> Unit,
    onLoginCancelled: () -> Unit,
    onLoginSuccess: () -> Unit,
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
                sessionState = accountSessionState,
                onMusicEntryClick = { destination -> navController.navigate(destination.route) },
                onListeningRankClick = { navController.navigate(AppDestination.ListeningRank.route) },
                onPlaylistClick = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.id))
                },
                onLoginRequested = onLoginRequested,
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
        composable(AppDestination.RecentPlayback.route) {
            RecentPlaybackScreen(
                playerState = playerState,
                onBack = navController::navigateUp,
                onPlayQueue = onPlayerPlayQueue,
                onQueueNext = onPlayerQueueNext,
                onPlayPause = onPlayerPlayPause,
                onSongOverflow = onSongOverflow,
                onPlaylistSelected = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.id))
                },
                entries = FakeRecentPlaybackData.songEntries,
            )
        }
        composable(AppDestination.Favorites.route) {
            FavoritesScreen(
                playerState = playerState,
                onBack = navController::navigateUp,
                onPlayQueue = onPlayerPlayQueue,
                onQueueNext = onPlayerQueueNext,
                onPlayPause = onPlayerPlayPause,
                onSongOverflow = onSongOverflow,
            )
        }
        composable(AppDestination.LocalDownload.route) {
            LocalDownloadScreen(
                playerState = playerState,
                onBack = navController::navigateUp,
                onPlayQueue = onPlayerPlayQueue,
                onPlayPause = onPlayerPlayPause,
                onTrackOverflow = onLocalTrackOverflow,
                onPageMore = onLocalPageMore,
            )
        }
        composable(AppDestination.Login.route) {
            LoginScreen(
                onBack = {
                    onLoginCancelled()
                    navController.navigateUp()
                },
                onLoginSuccess = onLoginSuccess,
            )
        }
        composable(AppDestination.Settings.route) {
            SettingsScreen(
                onBack = navController::navigateUp,
            )
        }
        listOf(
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
            val detail = FakePlaylistDetailData.detail(
                entry.arguments?.getString(AppDestination.PlaylistDetail.playlistIdArgument),
            )
            if (detail != null) {
                PlaylistDetailScreen(
                    detail = detail,
                    playerState = playerState,
                    onBack = navController::navigateUp,
                    onPlayQueue = onPlayerPlayQueue,
                    onPlayPause = onPlayerPlayPause,
                    onSongOverflow = onSongOverflow,
                )
            } else {
                MySecondaryPlaceholderScreen(
                    title = AppDestination.PlaylistDetail.label,
                    message = "歌单不存在或暂时无法访问。",
                    onBack = navController::navigateUp,
                )
            }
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

fun NavHostController.navigateToLogin() {
    navigate(AppDestination.Login.route) {
        launchSingleTop = true
    }
}

fun NavHostController.navigateToSettings() {
    navigate(AppDestination.Settings.route) {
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
