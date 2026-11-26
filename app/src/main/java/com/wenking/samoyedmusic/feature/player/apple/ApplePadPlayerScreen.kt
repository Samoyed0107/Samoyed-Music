package com.wenking.samoyedmusic.feature.player.apple

import android.content.res.Configuration
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.PlayerSurface
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState

/**
 * Unified Apple Pad Player Dispatcher.
 *
 * Responsively selects the authoritative Figma layout:
 * - Pad Landscape: Pad Apple C (1300:6641, 2560x1600) — Single authoritative landscape layout.
 * - Pad Portrait Standard: Pad Apple A (1297:6530, 1600x2560).
 * - Pad Portrait Immersive: Pad Apple B (1300:6597, 1600x2560).
 *
 * Maintains continuous playback, queue state, progress monotonicity, and lyrics display mode
 * across orientation and mode changes without restarting audio sessions or state owners.
 */
@Composable
fun ApplePadPlayerScreen(
    surface: PlayerSurface,
    playerState: PlayerUiState,
    lyricsState: PlayerLyricsLoadState,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities,
    lyricsDisplayMode: LyricsDisplayMode,
    onToggleLyricsDisplayMode: (LyricsDisplayMode) -> Unit,
    favoriteMembership: (Song) -> AccountFavoriteMembership,
    isFavoriteActionEnabled: (Song) -> Boolean,
    onFavorite: (Song) -> Unit,
    lyricTypography: PageLyricsTypographyPreference,
    onBack: () -> Unit,
    onDismissPlayer: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
    onArtistClick: (ArtistRef) -> Unit,
    commentsEnabled: Boolean,
    onComments: () -> Unit,
    onLyrics: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
    onLyricPlay: (Long) -> Unit = onSeek,
) {
    val configuration = LocalConfiguration.current
    val isPhone = configuration.smallestScreenWidthDp < 600
    if (isPhone) {
        com.wenking.samoyedmusic.feature.player.phone.apple.PhoneApplePlayerScreen(
            surface = surface,
            playerState = playerState,
            lyricsState = lyricsState,
            lyricsDisplayCapabilities = lyricsDisplayCapabilities,
            lyricsDisplayMode = lyricsDisplayMode,
            onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
            favoriteMembership = favoriteMembership,
            isFavoriteActionEnabled = isFavoriteActionEnabled,
            onFavorite = onFavorite,
            lyricTypography = lyricTypography,
            onBack = onBack,
            onDismissPlayer = onDismissPlayer,
            onMore = onMore,
            onArtistClick = onArtistClick,
            commentsEnabled = commentsEnabled,
            onComments = onComments,
            onLyrics = onLyrics,
            onPlayPause = onPlayPause,
            onPrevious = onPrevious,
            onNext = onNext,
            onRepeat = onRepeat,
            onSeek = onSeek,
            onQueue = onQueue,
            modifier = modifier,
            onLyricPlay = onLyricPlay,
        )
        return
    }

    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val palette = rememberAppleArtworkPalette(playerState.currentPresentation)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val effectiveLandscape = isLandscape || (maxWidth > maxHeight && maxWidth >= 840.dp)

        if (effectiveLandscape) {
            // Stage C — Single Authoritative Landscape Artboard (Figma 1300:6641)
            ApplePadLandscapePresentation(
                playerState = playerState,
                palette = palette,
                lyricsState = lyricsState,
                lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                lyricsDisplayMode = lyricsDisplayMode,
                onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
                favoriteMembership = favoriteMembership,
                isFavoriteActionEnabled = isFavoriteActionEnabled,
                onFavorite = onFavorite,
                lyricTypography = lyricTypography,
                onBack = onBack,
                onDismissPlayer = onDismissPlayer,
                onMore = onMore,
                onArtistClick = onArtistClick,
                commentsEnabled = commentsEnabled,
                onComments = onComments,
                onPlayPause = onPlayPause,
                onPrevious = onPrevious,
                onNext = onNext,
                onRepeat = onRepeat,
                onSeek = onSeek,
                onLyricPlay = onLyricPlay,
                onQueue = onQueue,
            )
        } else {
            // Portrait
            when (surface) {
                PlayerSurface.Standard -> {
                    // Stage A — Pad Apple A Portrait Standard (Figma 1297:6530)
                    ApplePadStandardPresentation(
                        playerState = playerState,
                        palette = palette,
                        lyricsState = lyricsState,
                        favoriteMembership = favoriteMembership,
                        isFavoriteActionEnabled = isFavoriteActionEnabled,
                        onFavorite = onFavorite,
                        lyricTypography = lyricTypography,
                        onBack = onBack,
                        onDismissPlayer = onDismissPlayer,
                        onMore = onMore,
                        onArtistClick = onArtistClick,
                        commentsEnabled = commentsEnabled,
                        onComments = onComments,
                        onLyrics = onLyrics,
                        onPlayPause = onPlayPause,
                        onPrevious = onPrevious,
                        onNext = onNext,
                        onRepeat = onRepeat,
                        onSeek = onSeek,
                        onQueue = onQueue,
                    )
                }
                PlayerSurface.ImmersiveLyrics -> {
                    // Stage B — Pad Apple B Portrait Immersive (Figma 1300:6597)
                    ApplePadImmersivePresentation(
                        playerState = playerState,
                        palette = palette,
                        lyricsState = lyricsState,
                        lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                        lyricsDisplayMode = lyricsDisplayMode,
                        onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
                        lyricTypography = lyricTypography,
                        onBack = onBack,
                        onDismissPlayer = onDismissPlayer,
                        onMore = onMore,
                        onSeek = onSeek,
                        onLyricPlay = onLyricPlay,
                    )
                }
            }
        }
    }
}
