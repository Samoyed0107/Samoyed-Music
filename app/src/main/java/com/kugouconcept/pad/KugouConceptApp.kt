package com.kugouconcept.pad

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.navigation.AppDestination
import com.kugouconcept.pad.core.navigation.KcpNavHost
import com.kugouconcept.pad.core.navigation.TopLevelNavigation
import com.kugouconcept.pad.core.navigation.navigateToFullPlayer
import com.kugouconcept.pad.core.navigation.navigateToSearch
import com.kugouconcept.pad.core.navigation.navigateToSettings
import com.kugouconcept.pad.core.navigation.navigateToLogin
import com.kugouconcept.pad.core.navigation.navigateToTopLevel
import com.kugouconcept.pad.core.navigation.restoreAfterLogin
import com.kugouconcept.pad.core.model.FakeMusicData
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.discover.DiscoverTarget
import com.kugouconcept.pad.feature.account.session.AccountSessionController
import com.kugouconcept.pad.feature.account.session.LoginRequest
import com.kugouconcept.pad.feature.player.CanonicalMiniPlayer
import com.kugouconcept.pad.feature.entitydetail.FakeVideoPlaybackController
import com.kugouconcept.pad.feature.favorite.FakeFavoritesData
import com.kugouconcept.pad.feature.localmusic.LocalDownloadTrack
import com.kugouconcept.pad.feature.player.queue.PlaybackQueueOverlay
import com.kugouconcept.pad.feature.player.rememberFakeFavoriteUiState
import com.kugouconcept.pad.playback.FakePlayerController

@Composable
fun KugouConceptApp(
    onLoginRequested: (LoginRequest) -> Unit = {},
    onQueueRequested: () -> Unit = {},
    onPlayerMoreRequested: () -> Unit = {},
    onSongOverflowRequested: (Song) -> Unit = {},
    onLocalTrackOverflowRequested: (LocalDownloadTrack) -> Unit = {},
    onDiscoverHeroTargetRequested: (DiscoverTarget) -> Unit = {},
    onLoginSuccess: () -> Unit = {},
) {
    val navController = rememberNavController()
    val accountSessionController = remember { AccountSessionController() }
    val playerController = remember {
        FakePlayerController(
            queue = FakeMusicData.songs,
            initialPositionMs = 92_000L,
            initiallyPlaying = true,
        )
    }
    val playerState = playerController.state
    var isQueueOpen by rememberSaveable { mutableStateOf(false) }
    val openQueue: () -> Unit = {
        isQueueOpen = true
        onQueueRequested()
    }
    val favoriteState = rememberFakeFavoriteUiState(
        initialFavoriteSongs = FakeFavoritesData.songs,
        initialFavoriteArtists = FakeFavoritesData.artists,
        initialFavoriteAlbums = FakeFavoritesData.albums,
        initialFavoriteVideos = FakeFavoritesData.videos,
    )
    val videoController = remember { FakeVideoPlaybackController() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val currentDestination = AppDestination.fromRoute(currentRoute)
    val collectionSearchPresentation = remember { CollectionSearchPresentationState() }
    LaunchedEffect(currentRoute) {
        collectionSearchPresentation.onRouteChanged(currentRoute)
    }
    val showTopLevelNavigation = currentRoute == null || currentDestination?.isTopLevel == true
    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showMiniPlayer = shouldShowMiniPlayer(
        currentRoute = currentRoute,
        destination = currentDestination,
        isImeVisible = isImeVisible,
        isCollectionSearchActive = collectionSearchPresentation.isActiveFor(currentRoute),
    )

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = KcpTheme.colors.background,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                modifier = Modifier.safeDrawingPadding(),
                containerColor = KcpTheme.colors.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    if (showTopLevelNavigation) {
                        TopLevelNavigation(
                            currentDestination = currentDestination,
                            onDestinationSelected = navController::navigateToTopLevel,
                            onSearch = navController::navigateToSearch,
                            onSettings = navController::navigateToSettings,
                        )
                    }
                },
                bottomBar = {
                    if (showMiniPlayer) {
                        CanonicalMiniPlayer(
                            state = playerState,
                            onOpenFullPlayer = navController::navigateToFullPlayer,
                            onPlayPause = playerController::togglePlayPause,
                            onPrevious = playerController::playPrevious,
                            onNext = playerController::playNext,
                            onRepeat = playerController::cycleRepeatMode,
                            onQueue = openQueue,
                        )
                    }
                },
            ) { contentPadding ->
                KcpNavHost(
                    navController = navController,
                    accountSessionState = accountSessionController.state,
                    playerState = playerState,
                    favoriteState = favoriteState,
                    videoController = videoController,
                    onPlayerPlayQueue = playerController::playQueue,
                    onPlayerQueueNext = playerController::enqueueNext,
                    onPlayerPlayPause = playerController::togglePlayPause,
                    onPlayerPrevious = playerController::playPrevious,
                    onPlayerNext = playerController::playNext,
                    onPlayerRepeat = playerController::cycleRepeatMode,
                    onPlayerQueue = openQueue,
                    onPlayerMore = onPlayerMoreRequested,
                    onSongOverflow = onSongOverflowRequested,
                    onLocalTrackOverflow = onLocalTrackOverflowRequested,
                    onCollectionSearchActiveChange = { active ->
                        collectionSearchPresentation.report(currentRoute, active)
                    },
                    onDiscoverHeroTarget = onDiscoverHeroTargetRequested,
                    onLoginRequested = { request ->
                        accountSessionController.requestLogin(request)
                        onLoginRequested(request)
                        navController.navigateToLogin()
                    },
                    onLoginCancelled = accountSessionController::cancelLogin,
                    onLoginSuccess = {
                        val completedRequest = accountSessionController.completeLogin()
                        onLoginSuccess()
                        navController.restoreAfterLogin(completedRequest)
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding),
                )
            }

            PlaybackQueueOverlay(
                isOpen = isQueueOpen,
                state = playerState,
                onDismiss = { isQueueOpen = false },
                onPlayIndex = playerController::playQueueIndex,
                onRemoveIndex = playerController::removeQueueItem,
                onClearQueue = playerController::clearQueue,
                onCycleRepeatMode = playerController::cycleRepeatMode,
            )
        }
    }
}

internal fun shouldShowMiniPlayer(
    currentRoute: String?,
    destination: AppDestination?,
    isImeVisible: Boolean,
    isCollectionSearchActive: Boolean = false,
): Boolean = !isLoginRoute(currentRoute) &&
    destination != AppDestination.FullPlayer &&
    destination != AppDestination.ImmersiveLyrics &&
    destination != AppDestination.Settings &&
    destination != AppDestination.VideoPlayback &&
    destination != AppDestination.FullscreenVideoPlayback &&
    !isCollectionSearchActive &&
    !(destination == AppDestination.Search && isImeVisible)

private fun isLoginRoute(route: String?): Boolean =
    route == "login" || route?.startsWith("login/") == true
