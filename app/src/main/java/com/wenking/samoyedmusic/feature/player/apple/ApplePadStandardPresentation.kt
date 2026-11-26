package com.wenking.samoyedmusic.feature.player.apple

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.broadPlayerDismissGesture
import com.wenking.samoyedmusic.feature.player.standardPreview
import com.wenking.samoyedmusic.feature.player.withPageLyricsTypography
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState

/**
 * Stage A — Pad Apple A Portrait Standard Player.
 *
 * Implements Figma node 1297:6530 (1600x2560) as a high-fidelity Jetpack Compose presentation.
 * Features:
 * 1. Apple Music-style ambient glow & background gradient.
 * 2. Centered squircle artwork with dual drop shadow.
 * 3. Track title, artist, and glass favorite star button.
 * 4. 3-line lyric preview with glow on active line and tap to open immersive lyrics.
 * 5. Interactive progress scrubber with elapsed and remaining time.
 * 6. Apple transport controls (previous, prominent play/pause, next).
 * 7. Bottom action bar: repeat mode, comment affordance pill, queue drawer button.
 * 8. Two-anchor dismiss gesture and safe top handle.
 */
@Composable
fun ApplePadStandardPresentation(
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
        // 1. Ambient Background Layer
        AppleAmbientBackground(
            palette = palette,
            isLandscape = false,
        )

        // 2. Main Content
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top Navigation Bar
            AppleTopBar(
                onBack = onBack,
                onDismissPlayer = onDismissPlayer,
                onMore = onMore,
            )

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val availableWidth = maxWidth
                val availableHeight = maxHeight

                // Measure responsive artwork size based on Figma 1020/1600 (63.75%)
                val artworkSize = minOf(
                    availableWidth * 0.72f,
                    availableHeight * 0.44f,
                ).coerceIn(280.dp, 520.dp)

                Column(
                    modifier = Modifier
                        .widthIn(max = 580.dp)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // Artwork Cover
                    AppleArtworkCover(
                        song = song,
                        size = artworkSize,
                        cornerRadius = (artworkSize.value * 0.08f).dp.coerceIn(24.dp, 36.dp),
                    )

                    Spacer(modifier = Modifier.height(28.dp))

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
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    // 3-Line Lyric Preview Section
                    AppleStandardLyricPreview(
                        lyricsState = lyricsState,
                        playbackPositionMs = playerState.currentPositionMs,
                        lyricTypography = lyricTypography,
                        onOpenLyrics = onLyrics,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Spacer(modifier = Modifier.height(22.dp))

                    // Progress Bar & Time
                    AppleProgressSection(
                        state = playerState,
                        onSeek = onSeek,
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // Transport Controls
                    ApplePlaybackControls(
                        isPlaying = playerState.isPlaying,
                        hasPrevious = playerState.hasPrevious,
                        hasNext = playerState.hasNext,
                        onPrevious = onPrevious,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                    )

                    Spacer(modifier = Modifier.height(28.dp))

                    // Bottom Action Bar
                    AppleBottomActionsRow(
                        playbackMode = playerState.playbackMode,
                        onRepeat = onRepeat,
                        commentsEnabled = commentsEnabled,
                        onComments = onComments,
                        onQueue = onQueue,
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

/**
 * 3-line Lyric Preview matching Figma 1297:6563.
 * Tapping anywhere opens Immersive Lyrics.
 */
@Composable
private fun AppleStandardLyricPreview(
    lyricsState: PlayerLyricsLoadState,
    playbackPositionMs: Long,
    lyricTypography: PageLyricsTypographyPreference,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lyricsContent = (lyricsState as? PlayerLyricsLoadState.Content)?.lyrics

    val preview = remember(lyricsContent, playbackPositionMs) {
        if (lyricsContent != null && lyricsContent != LyricsContent.None) {
            lyricsContent.standardPreview(playbackPositionMs, 3)
        } else {
            null
        }
    }

    Column(
        modifier = modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onOpenLyrics,
            )
            .semantics {
                contentDescription = "歌词预览，点击展开沉浸式歌词"
                role = Role.Button
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (preview != null && preview.lines.isNotEmpty()) {
            val currentIndex = preview.currentLineIndex ?: 0
            preview.lines.forEachIndexed { index, line ->
                val isActive = index == currentIndex
                val textColor = if (isActive) Color.White else Color(0x73FFFFFF)
                val fontSize = if (isActive) 19.sp else 15.sp
                val fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal

                Text(
                    text = line.text,
                    color = textColor,
                    fontSize = fontSize,
                    fontWeight = fontWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isActive) {
                                Modifier.shadow(
                                    elevation = 8.dp,
                                    ambientColor = Color(0x40FFFFFF),
                                    spotColor = Color(0x40FFFFFF),
                                )
                            } else {
                                Modifier
                            },
                        ),
                )
            }
        } else {
            // Placeholder when no lyrics available
            Text(
                text = "纯音乐，请欣赏",
                color = Color(0x80FFFFFF),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        }
    }
}
