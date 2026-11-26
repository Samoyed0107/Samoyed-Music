package com.wenking.samoyedmusic.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.BottomOverlayLayout
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.navigation.AppDestination

@Composable
internal fun FloatingMiniPlayerLayout(
    visible: Boolean,
    videoMotion: Boolean,
    edgeToEdge: Boolean,
    commentsAboveMini: Boolean,
    scrollBehind: Boolean,
    mini: @Composable () -> Unit,
    content: @Composable (miniFootprint: Dp, viewportClearance: Dp) -> Unit,
) {
    val safeViewport = if (edgeToEdge) Modifier else Modifier.safeDrawingPadding()
    BottomOverlayLayout(
        modifier = Modifier.fillMaxSize().then(safeViewport),
        contentAboveOverlay = commentsAboveMini,
        overlay = {
            // Animated MV exit can still draw briefly after entering an edge-to-edge media route.
            val exitInsets = if (edgeToEdge) Modifier.navigationBarsPadding() else Modifier
            AnimatedVisibility(
                visible = visible,
                enter = if (videoMotion) slideInVertically(animationSpec = tween(200)) { it }
                    else EnterTransition.None,
                exit = if (videoMotion) slideOutVertically(animationSpec = tween(180)) { it }
                    else ExitTransition.None,
                modifier = exitInsets.padding(bottom = 8.dp),
            ) { mini() }
        },
    ) { overlayHeight ->
        val footprint = if (visible) overlayHeight else 0.dp
        val scrollClearance = if (scrollBehind) footprint else 0.dp
        val viewportClearance = if (!scrollBehind && !commentsAboveMini) footprint else 0.dp
        CompositionLocalProvider(LocalMiniPlayerClearance provides scrollClearance) {
            content(footprint, viewportClearance)
        }
    }
}

/** Only destinations with audited scroll owners and fixed controls opt into scroll-behind. */
internal fun usesMiniPlayerScrollBehind(destination: AppDestination?): Boolean = when (destination) {
    AppDestination.Discover,
    AppDestination.Library,
    AppDestination.DiscoverMore,
    AppDestination.DailyRecommendation,
    AppDestination.DiscoverRanking,
    AppDestination.DiscoverPlaylistRecommendations,
    AppDestination.DiscoverAlbumRecommendations,
    AppDestination.DiscoverNewSongRecommendations,
    AppDestination.Search,
    AppDestination.Favorites,
    AppDestination.RecentPlayback,
    AppDestination.LocalDownload,
    AppDestination.LocalArtistSongs,
    AppDestination.LocalAlbumSongs,
    AppDestination.DownloadArtistSongs,
    AppDestination.DownloadAlbumSongs,
    AppDestination.Profile,
    AppDestination.PlaylistDetail,
    AppDestination.AlbumDetail,
    AppDestination.ArtistDetail,
    AppDestination.ListeningRank,
    AppDestination.PrivateMusicCloud,
    AppDestination.PrivateMusicCloudSearch,
    AppDestination.PrivateMusicCloudUpload,
    AppDestination.PrivateMusicCloudUploads,
    -> true
    else -> false
}
