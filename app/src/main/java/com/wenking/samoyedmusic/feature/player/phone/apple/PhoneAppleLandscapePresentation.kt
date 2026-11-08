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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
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
        // 1. Dynamic Ambient Background Layer (Landscape Mode)
        PhoneAppleAmbientBackground(
            palette = palette,
            isLandscape = true,
        )

        // 2. Content Row (Within Safe Insets)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
        ) {
            val availableHeight = maxHeight
            val coverDimension = min(288.dp, availableHeight - 16.dp)

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 2.1 Left Artwork Cover Column
                Box(
                    modifier = Modifier
                        .size(coverDimension),
                    contentAlignment = Alignment.Center,
                ) {
                    PhoneAppleArtworkCover(
                        song = song,
                        size = coverDimension,
                        cornerRadius = 20.dp,
                    )
                }

                // 2.2 Right Content Column (Track Info + Lyrics Preview + Progress + Transport)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Header: Track Info + Navigation Actions (Back / More)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                        ) {
                            Text(
                                text = metadataTitleLabel(song?.title),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = PhoneAppleTokens.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            val artistRef = song?.artistRef
                            Text(
                                text = metadataArtistLabel(song?.artist),
                                fontSize = 14.sp,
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

                        // Top Action Buttons (Back + More)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PhoneAppleGlassCircleButton(
                                onClick = onBack,
                                contentDescription = "返回",
                                size = 36.dp,
                            ) {
                                Canvas(modifier = Modifier.size(14.dp)) {
                                    val w = this.size.width
                                    val h = this.size.height
                                    val stroke = 2.dp.toPx()
                                    drawLine(
                                        color = Color.White.copy(alpha = 0.92f),
                                        start = Offset(w * 0.65f, h * 0.15f),
                                        end = Offset(w * 0.35f, h * 0.50f),
                                        strokeWidth = stroke,
                                        cap = StrokeCap.Round,
                                    )
                                    drawLine(
                                        color = Color.White.copy(alpha = 0.92f),
                                        start = Offset(w * 0.35f, h * 0.50f),
                                        end = Offset(w * 0.65f, h * 0.85f),
                                        strokeWidth = stroke,
                                        cap = StrokeCap.Round,
                                    )
                                }
                            }

                            PhoneAppleGlassCircleButton(
                                onClick = { moreAnchor?.let(onMore) },
                                contentDescription = "更多",
                                size = 36.dp,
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
                                Canvas(modifier = Modifier.size(18.dp)) {
                                    val w = this.size.width
                                    val h = this.size.height
                                    val radius = 1.6.dp.toPx()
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
                        currentPositionMs = playerState.currentPositionMs,
                        durationMs = playerState.durationMs,
                        onSeek = onSeek,
                    )

                    // Integrated Main Playback Transport Bar (Figma 1295:6459: 58dp height)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 1. Star Favorite Button (40dp)
                        val isFavorite = membership == AccountFavoriteMembership.Favorite
                        PhoneAppleGlassCircleButton(
                            onClick = {
                                if (canonicalSong != null && favEnabled) {
                                    onFavorite(canonicalSong)
                                }
                            },
                            contentDescription = if (isFavorite) "取消收藏" else "收藏",
                            size = 40.dp,
                        ) {
                            Canvas(modifier = Modifier.size(18.dp)) {
                                val w = this.size.width
                                val h = this.size.height
                                val starPath = Path().apply {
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
                                        style = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round),
                                    )
                                }
                            }
                        }

                        // 2. Previous Button (44dp)
                        IconButton(
                            onClick = onPrevious,
                            modifier = Modifier
                                .size(44.dp)
                                .semantics {
                                    contentDescription = "上一首"
                                    role = Role.Button
                                },
                        ) {
                            Canvas(modifier = Modifier.size(26.dp)) {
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

                        // 3. Play / Pause Button (58dp Prominent)
                        Surface(
                            onClick = onPlayPause,
                            shape = CircleShape,
                            color = Color.Transparent,
                            modifier = Modifier
                                .size(58.dp)
                                .semantics {
                                    contentDescription = if (playerState.isPlaying) "暂停" else "播放"
                                    role = Role.Button
                                },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Canvas(modifier = Modifier.size(36.dp)) {
                                    val w = this.size.width
                                    val h = this.size.height

                                    if (playerState.isPlaying) {
                                        val barWidth = 7.dp.toPx()
                                        val barHeight = 28.dp.toPx()
                                        val barCorner = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx())
                                        val spacing = 8.dp.toPx()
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

                        // 4. Next Button (44dp)
                        IconButton(
                            onClick = onNext,
                            modifier = Modifier
                                .size(44.dp)
                                .semantics {
                                    contentDescription = "下一首"
                                    role = Role.Button
                                },
                        ) {
                            Canvas(modifier = Modifier.size(26.dp)) {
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

                        // 5. Queue Button (40dp)
                        PhoneAppleGlassCircleButton(
                            onClick = onQueue,
                            contentDescription = "播放队列",
                            size = 40.dp,
                        ) {
                            Canvas(modifier = Modifier.size(18.dp)) {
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
    }
}
