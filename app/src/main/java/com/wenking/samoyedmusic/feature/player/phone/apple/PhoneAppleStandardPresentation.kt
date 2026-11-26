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
import androidx.compose.ui.platform.LocalDensity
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
            val fontScale = LocalDensity.current.fontScale
            val compactVertical = maxHeight < 760.dp || fontScale >= 1.35f
            val extremeVertical = maxHeight < 680.dp || fontScale >= 1.8f
            val sectionGap = when {
                extremeVertical -> 6.dp
                compactVertical -> 10.dp
                else -> 14.dp
            }
            val lyricsBottomGap = when {
                extremeVertical -> 8.dp
                compactVertical -> 12.dp
                else -> 18.dp
            }
            val bottomPad = if (extremeVertical) 2.dp else 8.dp
            val reservedNonArtworkHeight = (
                223f +
                    sectionGap.value * 3f +
                    lyricsBottomGap.value +
                    bottomPad.value +
                    142f * fontScale +
                    20f
                ).dp
            val maxArtworkByWidth = (maxWidth - 68.dp).coerceAtLeast(88.dp)
            val maxArtworkByHeight = (maxHeight - reservedNonArtworkHeight).coerceAtLeast(88.dp)
            val artworkDimension = min(min(maxArtworkByWidth, maxArtworkByHeight), 325.dp)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = if (extremeVertical) 2.dp else 4.dp),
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

                // 2.3 Bottom Content Section (Track Info + Lyrics/Favorite + Progress + Transport + Actions)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Track Info (full-width; favorite star moved above progress bar)
                    PhoneAppleTrackInfoRow(
                        song = song,
                        canonicalSong = canonicalSong,
                        favoriteMembership = membership,
                        favEnabled = favEnabled,
                        onFavorite = onFavorite,
                        onArtistClick = onArtistClick,
                        showFavoriteButton = false,
                    )

                    Spacer(modifier = Modifier.height(sectionGap))

                    // 3-Line Lyric Preview + Favorite Star above progress scrubber
                    Box(modifier = Modifier.fillMaxWidth()) {
                        PhoneAppleLyricsPreview(
                            lyricsState = lyricsState,
                            playbackPositionMs = playerState.currentPositionMs,
                            lyricTypography = lyricTypography,
                            onLyrics = onLyrics,
                            compact = extremeVertical,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 48.dp),
                        )

                        PhoneAppleFavoriteButton(
                            favoriteMembership = membership,
                            enabled = favEnabled,
                            onFavorite = {
                                if (canonicalSong != null) {
                                    onFavorite(canonicalSong)
                                }
                            },
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }

                    Spacer(modifier = Modifier.height(lyricsBottomGap))

                    // Progress Scrubber
                    PhoneAppleProgressSection(
                        state = playerState,
                        onSeek = onSeek,
                    )

                    Spacer(modifier = Modifier.height(sectionGap))

                    // Main Playback Controls
                    PhoneApplePlaybackControls(
                        isPlaying = playerState.isPlaying,
                        onPrevious = onPrevious,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                    )

                    Spacer(modifier = Modifier.height(sectionGap))

                    // Bottom Action Bar (Repeat + Comment + Queue)
                    PhoneAppleBottomActionsRow(
                        playbackMode = playerState.playbackMode,
                        onRepeat = onRepeat,
                        commentsEnabled = commentsEnabled,
                        onComments = onComments,
                        onQueue = onQueue,
                    )

                    Spacer(modifier = Modifier.height(bottomPad))
                }
            }
        }
    }
}
