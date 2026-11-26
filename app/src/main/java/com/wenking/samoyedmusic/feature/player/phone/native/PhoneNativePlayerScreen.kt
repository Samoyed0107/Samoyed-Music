package com.wenking.samoyedmusic.feature.player.phone.nativeui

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
 * Unified Phone Native Player Presentation Dispatcher.
 *
 * Responsively routes between:
 * - Stage A: PHONE-D Portrait Standard (1210:6101, 393x852)
 * - Stage B: PHONE-F Portrait Immersive Lyrics (1259:6217, 393x852)
 * - Stage C: PHONE-E Single Authoritative Landscape Artboard (1259:6207, 852x393)
 *
 * Maintains continuous playback, queue state, progress monotonicity, and lyrics display mode
 * across orientation and mode changes without restarting audio sessions or state owners.
 */
@Composable
fun PhoneNativePlayerScreen(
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
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val effectiveLandscape = isLandscape || (maxWidth > maxHeight && maxWidth >= 480.dp)

        if (effectiveLandscape) {
            // Stage C — PHONE-E Single Authoritative Landscape Artboard (1259:6207)
            PhoneNativeLandscapePresentation(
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
                onPlayPause = onPlayPause,
                onPrevious = onPrevious,
                onNext = onNext,
                onRepeat = onRepeat,
                onSeek = onSeek,
                onLyricPlay = onLyricPlay,
                onQueue = onQueue,
                surface = surface,
            )
        } else {
            when (surface) {
                PlayerSurface.Standard -> {
                    // Stage A — PHONE-D Native Portrait Standard (1210:6101)
                    PhoneNativeStandardPresentation(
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
                    )
                }

                PlayerSurface.ImmersiveLyrics -> {
                    // Stage B — PHONE-F Native Portrait Immersive Lyrics (1259:6217)
                    PhoneNativeImmersivePresentation(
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
                        onPlayPause = onPlayPause,
                        onPrevious = onPrevious,
                        onNext = onNext,
                        onRepeat = onRepeat,
                        onSeek = onSeek,
                        onLyricPlay = onLyricPlay,
                        onQueue = onQueue,
                    )
                }
            }
        }
    }
}
