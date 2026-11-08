package com.wenking.samoyedmusic.feature.player.phone.apple

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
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
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.apple.AppleImmersiveLyricsView
import com.wenking.samoyedmusic.feature.player.apple.ApplePalette
import com.wenking.samoyedmusic.feature.player.broadPlayerDismissGesture
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlin.math.roundToInt

/**
 * Stage B — PHONE-H: Apple Music Style Phone Portrait Immersive Lyrics Player.
 * Authoritative Figma Frame: 1297:6486 (393x852).
 * Higher-authority Lyrics Layout & Interaction: Pad Apple 1300:6641.
 *
 * Implements:
 * 1. Compact top bar: 44x44dp artwork squircle + 16sp title & 13sp artist (click to collapse back to Standard),
 *    and 40dp glass circle more button.
 * 2. Full cascading lyrics viewport inheriting verified Pad Apple rules:
 *    - Left-anchored shared horizontal text start (TextAlign.Start), no per-line center scaling.
 *    - Center-based candidate line selection via focusedLyricIndex.
 *    - Overlay timestamp + fine line + ▶ play button (AnchoredLyricRow) without shifting lyric baseline or expanding row height.
 *    - Clicking ▶ activates candidate and starts playback (onLyricPlay), resuming if paused, preserving queue.
 *    - Floating "返回实时歌词" pill to return to realtime follow without seeking.
 *    - Smooth followLyricLine tracking with 5s idle timeout.
 *    - StableKaraokeText for word-by-word highlight.
 * 3. Right floating auxiliary stack:
 *    - 38x66dp vertical glass capsule for mutually exclusive "音" / "译" auxiliary lyrics.
 *    - 38x38dp star favorite button.
 * 4. Lower transport section:
 *    - Scrubber progress bar with elapsed & -remaining time.
 *    - 52dp / 70dp / 52dp main playback controls.
 *    - 40dp repeat, 92x34dp comment pill, 40dp queue drawer.
 * 5. Full edge-to-edge ambient background behind system bars.
 */
@Composable
fun PhoneAppleImmersivePresentation(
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
    onLyricPlay: (Long) -> Unit,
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
    var moreAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }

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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // 2.1 Top Bar (Figma 1297:6574: Small Artwork + Title/Artist + More)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Track Identity Stack (Clickable to collapse back to Standard Player)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClickLabel = "收起沉浸歌词",
                            onClick = onBack,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Small Squircle Cover (44x44dp)
                    PhoneAppleArtworkCover(
                        song = song,
                        size = 44.dp,
                        cornerRadius = 12.dp,
                    )

                    // Track Title & Artist
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = metadataTitleLabel(song?.title),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = PhoneAppleTokens.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = metadataArtistLabel(song?.artist),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Normal,
                            color = PhoneAppleTokens.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // More Button
                PhoneAppleGlassCircleButton(
                    onClick = { moreAnchor?.let(onMore) },
                    contentDescription = "更多操作",
                    size = 40.dp,
                    modifier = Modifier.onGloballyPositioned { coordinates ->
                        val bounds = coordinates.boundsInWindow()
                        moreAnchor = SongOverflowAnchor(
                            bounds.left.roundToInt(),
                            bounds.top.roundToInt(),
                            bounds.right.roundToInt(),
                            bounds.bottom.roundToInt(),
                        )
                    },
                ) {
                    Canvas(modifier = Modifier.size(20.dp)) {
                        val w = this.size.width
                        val h = this.size.height
                        val radius = 1.75.dp.toPx()
                        listOf(0.25f, 0.50f, 0.75f).forEach { xFraction ->
                            drawCircle(
                                color = Color.White.copy(alpha = 0.92f),
                                radius = radius,
                                center = Offset(w * xFraction, h * 0.50f),
                            )
                        }
                    }
                }
            }

            // 2.2 Cascading Lyrics Viewport with Floating Controls Stack
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                // Full scrolling lyrics inheriting Pad Apple authority rules
                AppleImmersiveLyricsView(
                    lyricsState = lyricsState,
                    playbackPositionMs = playerState.currentPositionMs,
                    playbackIsPlaying = playerState.isPlaying,
                    lyricTypography = lyricTypography,
                    onSeek = onLyricPlay,
                    onLyricPlay = onLyricPlay,
                    textAlign = TextAlign.Start,
                    isLandscape = false,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(end = 56.dp), // Leaves clearance for right floating stack
                )

                // Right Floating Stack (Figma 1297:6588: Lyrics Capsule + Star Favorite)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // "音" / "译" Auxiliary Lyrics Capsule
                    PhoneAppleLyricsControlCapsule(
                        capabilities = lyricsDisplayCapabilities,
                        currentMode = lyricsDisplayMode,
                        onToggle = onToggleLyricsDisplayMode,
                    )

                    // Star Favorite Button
                    val isFavorite = membership == AccountFavoriteMembership.Favorite
                    PhoneAppleGlassCircleButton(
                        onClick = {
                            if (canonicalSong != null && favEnabled) {
                                onFavorite(canonicalSong)
                            }
                        },
                        contentDescription = if (isFavorite) "取消收藏" else "收藏",
                        size = 38.dp,
                    ) {
                        Canvas(modifier = Modifier.size(18.dp)) {
                            val w = this.size.width
                            val h = this.size.height
                            val starPath = androidx.compose.ui.graphics.Path().apply {
                                val cx = w / 2f
                                val cy = h / 2f
                                val outerRadius = w * 0.44f
                                val innerRadius = outerRadius * 0.42f
                                for (i in 0 until 10) {
                                    val angle = (i * 36 - 90) * (Math.PI / 180.0)
                                    val r = if (i % 2 == 0) outerRadius else innerRadius
                                    val x = cx + (r * Math.cos(angle)).toFloat()
                                    val y = cy + (r * Math.sin(angle)).toFloat()
                                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                                }
                                close()
                            }

                            if (isFavorite) {
                                drawPath(path = starPath, color = PhoneAppleTokens.AccentGold)
                            } else {
                                drawPath(
                                    path = starPath,
                                    color = Color.White.copy(alpha = 0.90f),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                                        width = 1.5.dp.toPx(),
                                        join = androidx.compose.ui.graphics.StrokeJoin.Round,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            // 2.3 Lower Section (Progress + Main Playback + Bottom Actions)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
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
