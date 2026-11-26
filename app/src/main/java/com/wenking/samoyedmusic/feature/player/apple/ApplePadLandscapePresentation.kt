package com.wenking.samoyedmusic.feature.player.apple

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.broadPlayerDismissGesture
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState

/**
 * Stage C — Pad Apple C Sole Landscape Player.
 *
 * Implements Figma node 1300:6641 (2560x1600) as the authoritative single landscape player.
 * Architecture:
 * 1. Apple Music-style landscape ambient glow (Sunset on left, Cool on right, Depth in center).
 * 2. Full top bar with chevron return, safe dismiss handle, auxiliary lyric toggle ("音" / "译"), and more options.
 * 3. Two-column horizontal master-detail layout:
 *    - Left Column (width ~380-460dp, 740px in Figma):
 *      - Squircle album artwork with dual drop shadow.
 *      - Track title, artist, and favorite star button.
 *      - Interactive progress scrubber with elapsed and remaining timestamps.
 *      - Transport playback controls (previous, prominent play/pause, next).
 *      - Bottom actions (repeat mode, comment affordance pill, queue drawer button).
 *    - Right Column (remaining flex width, 1320px in Figma):
 *      - Full-height cascading lyrics viewport with word-by-word animation and seek timeline.
 */
@Composable
fun ApplePadLandscapePresentation(
    playerState: PlayerUiState,
    palette: ApplePalette,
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
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
    onLyricPlay: (Long) -> Unit = onSeek,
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
        // 1. Ambient Background Layer (Landscape orientation)
        AppleAmbientBackground(
            palette = palette,
            isLandscape = true,
        )

        // 2. Main Content
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        ) {
            // Top Navigation Bar
            AppleTopBar(
                onBack = onBack,
                onDismissPlayer = onDismissPlayer,
                onMore = onMore,
                trailingActions = {
                    AppleLyricsDisplayToggle(
                        capabilities = lyricsDisplayCapabilities,
                        currentMode = lyricsDisplayMode,
                        onToggle = onToggleLyricsDisplayMode,
                    )
                },
            )

            // Two-Column Body
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 48.dp, vertical = 12.dp),
            ) {
                val totalWidth = maxWidth
                val totalHeight = maxHeight

                // Left column width matches Figma 740/2560 (~29-34% of screen width)
                val leftColumnWidth = (totalWidth * 0.32f).coerceIn(360.dp, 480.dp)
                val artworkSize = minOf(
                    leftColumnWidth,
                    totalHeight * 0.48f,
                ).coerceIn(260.dp, 400.dp)

                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Left Column: Artwork + Info + Controls + Bottom Actions
                    Column(
                        modifier = Modifier
                            .width(leftColumnWidth)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        // Artwork Cover
                        AppleArtworkCover(
                            song = song,
                            size = artworkSize,
                            cornerRadius = (artworkSize.value * 0.08f).dp.coerceIn(20.dp, 28.dp),
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        // Track Info Row
                        AppleTrackInfoRow(
                            title = metadataTitleLabel(song?.title),
                            artist = metadataArtistLabel(song?.artist),
                            favoriteMembership = membership,
                            isFavoriteEnabled = favEnabled,
                            onFavorite = { canonicalSong?.let(onFavorite) },
                            onArtistClick = {
                                val primaryArtist = canonicalSong?.artistRef
                                if (primaryArtist != null) onArtistClick(primaryArtist)
                            },
                            titleSize = 22.dp,
                            artistSize = 14.dp,
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // Progress Section
                        AppleProgressSection(
                            state = playerState,
                            onSeek = onSeek,
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // Transport Controls
                        ApplePlaybackControls(
                            isPlaying = playerState.isPlaying,
                            hasPrevious = playerState.hasPrevious,
                            hasNext = playerState.hasNext,
                            onPrevious = onPrevious,
                            onPlayPause = onPlayPause,
                            onNext = onNext,
                            prominentSize = 68.dp,
                            secondarySize = 48.dp,
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        // Bottom Actions Row
                        AppleBottomActionsRow(
                            playbackMode = playerState.playbackMode,
                            onRepeat = onRepeat,
                            commentsEnabled = commentsEnabled,
                            onComments = onComments,
                            onQueue = onQueue,
                        )
                    }

                    // Right Column: Full Cascading Lyrics Viewport
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        AppleImmersiveLyricsView(
                            lyricsState = lyricsState,
                            playbackPositionMs = playerState.currentPositionMs,
                            playbackIsPlaying = playerState.isPlaying,
                            lyricTypography = lyricTypography,
                            onSeek = onSeek,
                            onLyricPlay = onLyricPlay,
                            textAlign = TextAlign.Start,
                            isLandscape = true,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}
