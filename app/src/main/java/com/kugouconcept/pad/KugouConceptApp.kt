package com.kugouconcept.pad

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import com.kugouconcept.pad.core.navigation.navigateToTopLevel
import com.kugouconcept.pad.core.model.FakeMusicData
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.discover.DiscoverTarget
import com.kugouconcept.pad.feature.account.session.AccountSessionController
import com.kugouconcept.pad.feature.account.session.LoginRequest
import com.kugouconcept.pad.feature.localmusic.LocalDownloadTrack
import com.kugouconcept.pad.feature.localmusic.LocalPageAction
import com.kugouconcept.pad.feature.player.CanonicalMiniPlayer
import com.kugouconcept.pad.feature.player.rememberFakeFavoriteUiState
import com.kugouconcept.pad.playback.FakePlayerController

@Composable
fun KugouConceptApp(
    onLoginRequested: (LoginRequest) -> Unit = {},
    onQueueRequested: () -> Unit = {},
    onPlayerMoreRequested: () -> Unit = {},
    onSongOverflowRequested: (Song) -> Unit = {},
    onLocalTrackOverflowRequested: (LocalDownloadTrack) -> Unit = {},
    onLocalPageMoreRequested: (List<LocalPageAction>) -> Unit = {},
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
    val favoriteState = rememberFakeFavoriteUiState()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val currentDestination = AppDestination.fromRoute(currentRoute)
    val showTopLevelNavigation = currentRoute == null || currentDestination?.isTopLevel == true
    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showMiniPlayer = shouldShowMiniPlayer(
        hasCurrentSong = playerState.currentSong != null,
        destination = currentDestination,
        isImeVisible = isImeVisible,
    )

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = KcpTheme.colors.background,
    ) {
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
                        onQueue = onQueueRequested,
                    )
                }
            },
        ) { contentPadding ->
            KcpNavHost(
                navController = navController,
                accountSessionState = accountSessionController.state,
                playerState = playerState,
                favoriteState = favoriteState,
                onPlayerPlayQueue = playerController::playQueue,
                onPlayerPlayPause = playerController::togglePlayPause,
                onPlayerPrevious = playerController::playPrevious,
                onPlayerNext = playerController::playNext,
                onPlayerRepeat = playerController::cycleRepeatMode,
                onPlayerQueue = onQueueRequested,
                onPlayerMore = onPlayerMoreRequested,
                onSongOverflow = onSongOverflowRequested,
                onLocalTrackOverflow = onLocalTrackOverflowRequested,
                onLocalPageMore = onLocalPageMoreRequested,
                onDiscoverHeroTarget = onDiscoverHeroTargetRequested,
                onLoginRequested = onLoginRequested,
                onLoginSuccess = onLoginSuccess,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
            )
        }
    }
}

internal fun shouldShowMiniPlayer(
    hasCurrentSong: Boolean,
    destination: AppDestination?,
    isImeVisible: Boolean,
): Boolean = hasCurrentSong &&
    destination != AppDestination.FullPlayer &&
    destination != AppDestination.ImmersiveLyrics &&
    destination != AppDestination.Login &&
    !(destination == AppDestination.Search && isImeVisible)
