package com.wenking.samoyedmusic.feature.player.apple

import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * Stage B — Pad Apple B Portrait Immersive Lyrics Player.
 *
 * Implements Figma node 1300:6597 (1600x2560) as a high-fidelity Jetpack Compose presentation.
 * Features:
 * 1. Apple Music-style ambient glow & background gradient.
 * 2. Compact top header displaying mini album artwork, track title, artist, safe dismiss handle,
 *    mutually exclusive "音" / "译" lyric switches, and more options menu.
 * 3. Full-bleed cascading lyrics viewport:
 *    - Focal active line illuminated in bright white with text glow.
 *    - Continuous word-by-word highlight using exact TimedLyricWord durations.
 *    - Smooth scale, opacity, and soft blur gradation for surrounding lines.
 * 4. User manual scroll & seek state machine:
 *    - Manual scrolling pauses auto-tracking.
 *    - Candidate line reveals temporary horizontal timeline rule and seek play trigger.
 *    - Floating "返回实时歌词" pill to return to playback without seeking.
 *    - Inactivity timeout returns automatically.
 */
@Composable
fun ApplePadImmersivePresentation(
    playerState: PlayerUiState,
    palette: ApplePalette,
    lyricsState: PlayerLyricsLoadState,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities,
    lyricsDisplayMode: LyricsDisplayMode,
    onToggleLyricsDisplayMode: (LyricsDisplayMode) -> Unit,
    lyricTypography: PageLyricsTypographyPreference,
    onBack: () -> Unit,
    onDismissPlayer: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onLyricPlay: (Long) -> Unit = onSeek,
) {
    val song = playerState.currentPresentation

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
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        ) {
            // Top Bar with mini artwork and track info on left, auxiliary buttons on right
            AppleTopBar(
                onBack = onBack,
                onDismissPlayer = onDismissPlayer,
                onMore = onMore,
                leadingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Chevron back button
                        AppleGlassCircleButton(
                            onClick = onBack,
                            contentDescription = "返回标准播放器",
                            buttonSize = 40.dp,
                        ) {
                            KcpIcon(
                                graphic = KcpIconGraphic.Back,
                                tint = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(16.dp),
                            )
                        }

                        // Mini Cover Artwork
                        AppleArtworkCover(
                            song = song,
                            size = 42.dp,
                            cornerRadius = 8.dp,
                        )

                        // Title & Artist Text Stack
                        Column(
                            modifier = Modifier.widthIn(max = 240.dp),
                        ) {
                            Text(
                                text = metadataTitleLabel(song?.title),
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = metadataArtistLabel(song?.artist),
                                color = Color(0xB3FFFFFF),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                trailingActions = {
                    // Auxiliary Lyrics Toggle ("音" / "译")
                    AppleLyricsDisplayToggle(
                        capabilities = lyricsDisplayCapabilities,
                        currentMode = lyricsDisplayMode,
                        onToggle = onToggleLyricsDisplayMode,
                    )
                },
            )

            // 3. Full-bleed Cascading Lyrics Viewport
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                AppleImmersiveLyricsView(
                    lyricsState = lyricsState,
                    playbackPositionMs = playerState.currentPositionMs,
                    playbackIsPlaying = playerState.isPlaying,
                    lyricTypography = lyricTypography,
                    onSeek = onSeek,
                    onLyricPlay = onLyricPlay,
                    textAlign = TextAlign.Start,
                    isLandscape = false,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 800.dp)
                        .padding(horizontal = 32.dp),
                )
            }
        }
    }
}
