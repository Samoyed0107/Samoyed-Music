package com.wenking.samoyedmusic.feature.player.phone.apple

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.apple.ApplePalette
import com.wenking.samoyedmusic.feature.player.broadPlayerDismissGesture
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState

/**
 * Stage A — PHONE-G: Apple Music Style Phone Portrait Standard Player.
 * Authoritative Figma Frame: 1273:6371 (393x852).
 *
 * Implements:
 * 1. Apple-style dynamic ambient background with multi-stop vertical gradient and warm/cool diffused glows.
 * 2. Top bar: 40dp glass circle back button + 40dp glass circle more button.
 * 3. 325x325 squircle cover art with dual diffused drop shadows (36dp / 16dp y, 12dp / 4dp y).
 * 4. Track metadata row: 22sp bold title, 16sp artist (clickable for artist page), 38dp glass star favorite button.
 * 5. 3-line lyric preview: left-anchored, 16sp regular / 21sp bold (glowing) / 16sp regular. Tap opens immersive lyrics.
 * 6. Interactive progress scrubber: 6dp track, 01:23 elapsed / -03:07 remaining time format.
 * 7. Prominent playback transport: 52dp previous, 70dp play/pause, 52dp next.
 * 8. Bottom actions: 40dp repeat, 92x34dp glass comment pill, 40dp queue drawer.
 * 9. Safe edge-to-edge system bar traversal and dismiss gestures.
 */
@Composable
fun PhoneAppleStandardPresentation(
    playerState: PlayerUiState,
    palette: ApplePalette,
    lyricsState: PlayerLyricsLoadState,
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
) {
    val song = playerState.currentPresentation
    val canonicalSong = playerState.currentSong
    val membership = if (canonicalSong != null) {
        favoriteMembership(canonicalSong)
    } else {
        AccountFavoriteMembership.NotFavorite
    }
    val favEnabled = canonicalSong != null && isFavoriteActionEnabled(canonicalSong)

    Box(
        modifier = modifier
            .fillMaxSize()
            .broadPlayerDismissGesture(onDismissPlayer),
    ) {
        // 1. Dynamic Ambient Background Layer (Behind System Bars)
        PhoneAppleAmbientBackground(
            palette = palette,
            isLandscape = false,
        )

        // 2. Interactive Foreground Layer (Within Safe Insets)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            val contentWidth = min(maxWidth - 48.dp, 345.dp)
            val artworkDimension = min(maxWidth - 68.dp, 325.dp)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // 2.1 Top Bar (Back + More)
                PhoneAppleTopBar(
                    onBack = onBack,
                    onMore = onMore,
                )

                // 2.2 Cover Artwork
                PhoneAppleArtworkCover(
                    song = song,
                    size = artworkDimension,
                    cornerRadius = 20.dp,
                )

                // 2.3 Bottom Content Section (Track Info + Lyrics + Progress + Transport + Actions)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Track Info & Favorite Star
                    PhoneAppleTrackInfoRow(
                        song = song,
                        canonicalSong = canonicalSong,
                        favoriteMembership = membership,
                        favEnabled = favEnabled,
                        onFavorite = onFavorite,
                        onArtistClick = onArtistClick,
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // 3-Line Lyric Preview
                    PhoneAppleLyricsPreview(
                        lyricsState = lyricsState,
                        playbackPositionMs = playerState.currentPositionMs,
                        lyricTypography = lyricTypography,
                        onLyrics = onLyrics,
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    // Progress Scrubber
                    PhoneAppleProgressSection(
                        currentPositionMs = playerState.currentPositionMs,
                        durationMs = playerState.durationMs,
                        onSeek = onSeek,
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Main Playback Controls
                    PhoneApplePlaybackControls(
                        isPlaying = playerState.isPlaying,
                        onPrevious = onPrevious,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Bottom Action Bar (Repeat + Comment + Queue)
                    PhoneAppleBottomActionsRow(
                        playbackMode = playerState.playbackMode,
                        onRepeat = onRepeat,
                        commentsEnabled = commentsEnabled,
                        onComments = onComments,
                        onQueue = onQueue,
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}
