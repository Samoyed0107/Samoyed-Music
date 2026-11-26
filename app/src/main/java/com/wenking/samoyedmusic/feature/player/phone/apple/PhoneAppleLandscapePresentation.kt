package com.wenking.samoyedmusic.feature.player.phone.apple

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.R
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.PlayerSurface
import com.wenking.samoyedmusic.feature.player.apple.ApplePalette
import com.wenking.samoyedmusic.feature.player.broadPlayerDismissGesture
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlin.math.roundToInt

/**
 * Stage C — PHONE-I: Apple Music Style Phone Landscape Single Player.
 * Authoritative Figma Frame: 1295:6442 (852x393).
 *
 * Implements:
 * 1. Single authoritative landscape artboard for both Standard and Immersive entry points.
 * 2. Left side: 288x288dp Artwork Cover with dual diffused drop shadows.
 * 3. Right column:
 *    - Track info: 22sp bold title, 16sp artist, integrated 36dp glass back and more buttons.
 *    - Lyrics section: 3-line left-anchored preview (16sp/21sp/16sp) + "音"/"译" auxiliary toggle capsule.
 *    - Progress scrubber: 32dp row with 01:23 elapsed and -03:07 remaining time format.
 *    - Integrated 5-button main transport bar (58dp): Favorite (40dp) + Previous (44dp) +
 *      Play/Pause (58dp prominent) + Next (44dp) + Queue (40dp).
 * 4. Height-constrained safeguards: Ensures no controls are clipped or hidden on <=393dp displays.
 */
@Composable
fun PhoneAppleLandscapePresentation(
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
    @Suppress("UNUSED_PARAMETER") commentsEnabled: Boolean,
    @Suppress("UNUSED_PARAMETER") onComments: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    @Suppress("UNUSED_PARAMETER") onLyricPlay: (Long) -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") surface: PlayerSurface = PlayerSurface.ImmersiveLyrics,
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
        // 1. Dynamic Ambient Background Layer (Landscape Mode)
        PhoneAppleAmbientBackground(
            palette = palette,
            isLandscape = true,
        )

        // 2. Interactive Foreground Layer (Within Safe Insets)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            // 2.1 Main Content Row (Reserves space for top-left Back and top-right More)
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 64.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
            ) {
                val availableHeight = maxHeight
                val availableWidth = maxWidth
                val compactHeight = availableHeight < 340.dp
                val coverDimension = min(
                    min(288.dp, availableHeight - 16.dp),
                    availableWidth * 0.36f,
                ).coerceAtLeast(120.dp)
                val columnSpacing = if (availableWidth < 600.dp) 20.dp else 28.dp

                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(columnSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Left Artwork Cover Column
                    Box(
                        modifier = Modifier.size(coverDimension),
                        contentAlignment = Alignment.Center,
                    ) {
                        PhoneAppleArtworkCover(
                            song = song,
                            size = coverDimension,
                            cornerRadius = 20.dp,
                        )
                    }

                    // Right Content Column (Track Info + Lyrics Preview + Progress + Transport)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // Header: Track Info (reserves trailing space so top-right More never overlaps)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 52.dp),
                        ) {
                            Text(
                                text = metadataTitleLabel(song?.title),
                                fontSize = if (compactHeight) 18.sp else 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = PhoneAppleTokens.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            val artistRef = song?.artistRef
                            Text(
                                text = metadataArtistLabel(song?.artist),
                                fontSize = if (compactHeight) 13.sp else 14.sp,
                                fontWeight = FontWeight.Normal,
                                color = PhoneAppleTokens.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (artistRef != null) {
                                    Modifier.clickable(role = Role.Button, onClickLabel = "查看歌手") {
                                        onArtistClick(artistRef)
                                    }
                                } else {
                                    Modifier
                                },
                            )
                        }

                        // Lyrics Section: 3-line preview with auxiliary "音" / "译" toggle capsule
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                PhoneAppleLyricsPreview(
                                    lyricsState = lyricsState,
                                    playbackPositionMs = playerState.currentPositionMs,
                                    lyricTypography = lyricTypography,
                                    onLyrics = {}, // Stays in single landscape artboard
                                    compact = compactHeight,
                                )
                            }

                            // Auxiliary "音" / "译" capsule
                            PhoneAppleLyricsControlCapsule(
                                capabilities = lyricsDisplayCapabilities,
                                currentMode = lyricsDisplayMode,
                                onToggle = onToggleLyricsDisplayMode,
                            )
                        }

                        // Progress Section (Figma 1295:6453: 32dp height)
                        PhoneAppleProgressSection(
                            state = playerState,
                            onSeek = onSeek,
                        )

                        // Integrated Main Playback Transport Bar (Figma 1295:6459: 58dp height)
                        val transportHeight = if (compactHeight) 48.dp else 58.dp
                        val sideButtonSize = if (compactHeight) 36.dp else 40.dp
                        val skipButtonSize = if (compactHeight) 40.dp else 44.dp
                        val playPauseSize = if (compactHeight) 48.dp else 58.dp
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(transportHeight),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 1. Star Favorite Button
                            PhoneAppleFavoriteButton(
                                favoriteMembership = membership,
                                enabled = favEnabled,
                                onFavorite = {
                                    if (canonicalSong != null) {
                                        onFavorite(canonicalSong)
                                    }
                                },
                                size = sideButtonSize,
                            )

                            // 2. Previous Button
                            IconButton(
                                onClick = onPrevious,
                                modifier = Modifier
                                    .size(skipButtonSize)
                                    .semantics {
                                        contentDescription = "上一首"
                                        role = Role.Button
                                    },
                            ) {
                                Canvas(modifier = Modifier.size(if (compactHeight) 22.dp else 26.dp)) {
                                    val w = this.size.width
                                    val h = this.size.height
                                    val color = Color.White.copy(alpha = 0.88f)
                                    val stroke = 1.5.dp.toPx()

                                    drawLine(
                                        color = color,
                                        start = Offset(w * 0.15f, h * 0.18f),
                                        end = Offset(w * 0.15f, h * 0.82f),
                                        strokeWidth = stroke * 1.8f,
                                        cap = StrokeCap.Round,
                                    )

                                    val path = Path().apply {
                                        moveTo(w * 0.55f, h * 0.18f)
                                        lineTo(w * 0.18f, h * 0.50f)
                                        lineTo(w * 0.55f, h * 0.82f)
                                        close()
                                        moveTo(w * 0.90f, h * 0.18f)
                                        lineTo(w * 0.55f, h * 0.50f)
                                        lineTo(w * 0.90f, h * 0.82f)
                                        close()
                                    }
                                    drawPath(path = path, color = color)
                                }
                            }

                            // 3. Play / Pause Button
                            Surface(
                                onClick = onPlayPause,
                                shape = CircleShape,
                                color = Color.Transparent,
                                modifier = Modifier
                                    .size(playPauseSize)
                                    .semantics {
                                        contentDescription = if (playerState.isPlaying) "暂停" else "播放"
                                        role = Role.Button
                                    },
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Canvas(modifier = Modifier.size(if (compactHeight) 30.dp else 36.dp)) {
                                        val w = this.size.width
                                        val h = this.size.height

                                        if (playerState.isPlaying) {
                                            val barWidth = (if (compactHeight) 6.dp else 7.dp).toPx()
                                            val barHeight = (if (compactHeight) 24.dp else 28.dp).toPx()
                                            val barCorner = CornerRadius(barWidth / 2f, barWidth / 2f)
                                            val spacing = (if (compactHeight) 7.dp else 8.dp).toPx()
                                            val totalWidth = barWidth * 2 + spacing
                                            val startX = (w - totalWidth) / 2f
                                            val startY = (h - barHeight) / 2f

                                            drawRoundRect(
                                                color = Color.White,
                                                topLeft = Offset(startX, startY),
                                                size = Size(barWidth, barHeight),
                                                cornerRadius = barCorner,
                                            )
                                            drawRoundRect(
                                                color = Color.White,
                                                topLeft = Offset(startX + barWidth + spacing, startY),
                                                size = Size(barWidth, barHeight),
                                                cornerRadius = barCorner,
                                            )
                                        } else {
                                            val playPath = Path().apply {
                                                val padX = w * 0.20f
                                                val padY = h * 0.15f
                                                moveTo(padX, padY)
                                                lineTo(w * 0.88f, h * 0.50f)
                                                lineTo(padX, h - padY)
                                                close()
                                            }
                                            drawPath(path = playPath, color = Color.White)
                                        }
                                    }
                                }
                            }

                            // 4. Next Button
                            IconButton(
                                onClick = onNext,
                                modifier = Modifier
                                    .size(skipButtonSize)
                                    .semantics {
                                        contentDescription = "下一首"
                                        role = Role.Button
                                    },
                            ) {
                                Canvas(modifier = Modifier.size(if (compactHeight) 22.dp else 26.dp)) {
                                    val w = this.size.width
                                    val h = this.size.height
                                    val color = Color.White.copy(alpha = 0.88f)
                                    val stroke = 1.5.dp.toPx()

                                    drawLine(
                                        color = color,
                                        start = Offset(w * 0.85f, h * 0.18f),
                                        end = Offset(w * 0.85f, h * 0.82f),
                                        strokeWidth = stroke * 1.8f,
                                        cap = StrokeCap.Round,
                                    )

                                    val path = Path().apply {
                                        moveTo(w * 0.45f, h * 0.18f)
                                        lineTo(w * 0.82f, h * 0.50f)
                                        lineTo(w * 0.45f, h * 0.82f)
                                        close()
                                        moveTo(w * 0.10f, h * 0.18f)
                                        lineTo(w * 0.45f, h * 0.50f)
                                        lineTo(w * 0.10f, h * 0.82f)
                                        close()
                                    }
                                    drawPath(path = path, color = color)
                                }
                            }

                            // 5. Queue Button
                            PhoneAppleGlassCircleButton(
                                onClick = onQueue,
                                contentDescription = "播放队列",
                                size = sideButtonSize,
                            ) {
                                Canvas(modifier = Modifier.size(if (compactHeight) 16.dp else 18.dp)) {
                                    val w = this.size.width
                                    val h = this.size.height
                                    val color = Color.White.copy(alpha = 0.80f)
                                    val stroke = 2.dp.toPx()

                                    drawLine(color, Offset(w * 0.20f, h * 0.28f), Offset(w * 0.80f, h * 0.28f), stroke, StrokeCap.Round)
                                    drawLine(color, Offset(w * 0.20f, h * 0.50f), Offset(w * 0.80f, h * 0.50f), stroke, StrokeCap.Round)
                                    drawLine(color, Offset(w * 0.20f, h * 0.72f), Offset(w * 0.60f, h * 0.72f), stroke, StrokeCap.Round)
                                }
                            }
                        }
                    }
                }
            }

            // 2.2 Independent Top-Level Chrome Row (Top-left Back + Top-right More, shared center Y)
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PhoneAppleGlassCircleButton(
                    onClick = onBack,
                    contentDescription = "返回",
                    size = 40.dp,
                ) {
                    KcpIcon(
                        graphic = KcpIconGraphic.Back,
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(16.dp),
                    )
                }

                PhoneAppleGlassCircleButton(
                    onClick = { moreAnchor?.let(onMore) },
                    contentDescription = "更多",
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
                    Icon(
                        painter = painterResource(R.drawable.ic_native_more),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
