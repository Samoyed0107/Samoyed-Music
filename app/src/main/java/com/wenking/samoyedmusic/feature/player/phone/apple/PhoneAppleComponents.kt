package com.wenking.samoyedmusic.feature.player.phone.apple

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.SafePlayerDismissHandle
import com.wenking.samoyedmusic.feature.player.apple.ApplePalette
import com.wenking.samoyedmusic.feature.player.formatPlayerTime
import com.wenking.samoyedmusic.feature.player.presentationMessage
import com.wenking.samoyedmusic.feature.player.standardPreview
import com.wenking.samoyedmusic.feature.player.withPageLyricsTypography
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Design tokens for Apple Music style Phone player screens.
 * Directly derived from authoritative Figma frames:
 * - PHONE-G: 1273:6371 (393x852)
 * - PHONE-H: 1297:6486 (393x852)
 * - PHONE-I: 1295:6442 (852x393)
 */
object PhoneAppleTokens {
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xA6FFFFFF) // 65% opacity
    val TextSubtle = Color(0x73FFFFFF)    // 45% opacity
    val TextDim = Color(0x4DFFFFFF)       // 30% opacity

    val GlassBackground = Color(0x1FFFFFFF) // 12% white fill
    val GlassBorder = Color(0x2EFFFFFF)     // 18% white border
    val GlassBlurRadius = 20.dp
    val GlassShadowElevation = 8.dp

    val ProgressInactive = Color(0x33FFFFFF) // 20% white track
    val ProgressActive = Color(0xE6FFFFFF)   // 90% white active track

    val AccentGold = Color(0xFFFFD54F)
}

/**
 * Multi-layer ambient background for Phone Apple Player.
 * High-fidelity rendering replicating Figma gradient stops and diffused ambient glow:
 * - Top-to-bottom 4-stop primary gradient
 * - Ambient glow depth layer
 * - Ambient glow sunset layer (warm pink / coral)
 * - Ambient glow cool layer (soft cyan / blue)
 * Runs efficiently on mobile devices with smooth color transitions.
 */
@Composable
fun PhoneAppleAmbientBackground(
    palette: ApplePalette,
    modifier: Modifier = Modifier,
    isLandscape: Boolean = false,
) {
    val animDuration = 600
    val animSpec = tween<Color>(animDuration)

    val c0 by animateColorAsState(palette.backgroundStops[0].second, animSpec, label = "pBg0")
    val c1 by animateColorAsState(palette.backgroundStops[1].second, animSpec, label = "pBg1")
    val c2 by animateColorAsState(palette.backgroundStops[2].second, animSpec, label = "pBg2")
    val c3 by animateColorAsState(palette.backgroundStops[3].second, animSpec, label = "pBg3")

    val glowDepth by animateColorAsState(palette.glowDepth, animSpec, label = "pGlowDepth")
    val glowSunset by animateColorAsState(palette.glowSunset, animSpec, label = "pGlowSunset")
    val glowCool by animateColorAsState(palette.glowCool, animSpec, label = "pGlowCool")

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        // 1. Primary multi-stop linear gradient
        val primaryBrush = Brush.verticalGradient(
            0.00f to c0,
            0.30f to c1,
            0.65f to c2,
            1.00f to c3,
            startY = 0f,
            endY = h,
        )
        drawRect(brush = primaryBrush, size = size)

        if (isLandscape) {
            // Landscape ambient glow positioning (Figma 1295:6443 / 6444 / 6445)
            // Sunset glow (top left behind artwork)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to glowSunset.copy(alpha = 0.50f),
                    0.6f to glowSunset.copy(alpha = 0.20f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.22f, h * 0.40f),
                    radius = w * 0.35f,
                ),
                radius = w * 0.35f,
                center = Offset(w * 0.22f, h * 0.40f),
            )
            // Cool glow (top right)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to glowCool.copy(alpha = 0.40f),
                    0.6f to glowCool.copy(alpha = 0.15f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.70f, h * 0.25f),
                    radius = w * 0.45f,
                ),
                radius = w * 0.45f,
                center = Offset(w * 0.70f, h * 0.25f),
            )
            // Depth glow (bottom right)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to glowDepth.copy(alpha = 0.35f),
                    0.7f to glowDepth.copy(alpha = 0.10f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.80f, h * 0.75f),
                    radius = w * 0.40f,
                ),
                radius = w * 0.40f,
                center = Offset(w * 0.80f, h * 0.75f),
            )
        } else {
            // Portrait ambient glow positioning (Figma 1273:6373 / 1278:6405 / 1278:6406)
            // Sunset glow (top center / right)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to glowSunset.copy(alpha = 0.55f),
                    0.5f to glowSunset.copy(alpha = 0.25f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.65f, h * 0.22f),
                    radius = w * 0.60f,
                ),
                radius = w * 0.60f,
                center = Offset(w * 0.65f, h * 0.22f),
            )
            // Cool glow (top left)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to glowCool.copy(alpha = 0.45f),
                    0.6f to glowCool.copy(alpha = 0.18f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.25f, h * 0.18f),
                    radius = w * 0.55f,
                ),
                radius = w * 0.55f,
                center = Offset(w * 0.25f, h * 0.18f),
            )
            // Depth glow (mid-lower center)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to glowDepth.copy(alpha = 0.40f),
                    0.7f to glowDepth.copy(alpha = 0.12f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.50f, h * 0.48f),
                    radius = w * 0.65f,
                ),
                radius = w * 0.65f,
                center = Offset(w * 0.50f, h * 0.48f),
            )
        }
    }
}

/**
 * Apple Glass Circle Button.
 * Replicates the frosted glass pill circular buttons in Figma 1273:6380 / 1287:6436 / 1287:6438.
 */
@Composable
fun PhoneAppleGlassCircleButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = PhoneAppleTokens.GlassBackground,
        border = BorderStroke(1.dp, PhoneAppleTokens.GlassBorder),
        shadowElevation = 4.dp,
        modifier = modifier
            .size(size)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
            },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize(),
        ) {
            content()
        }
    }
}

/**
 * Phone Apple Artwork Cover with dual diffused drop shadows.
 * Figma 1273:6374:
 * - Squircle corner radius 20dp
 * - Drop shadow 1: radius 36dp, y: 16dp, 45% black
 * - Drop shadow 2: radius 12dp, y: 4dp, 25% black
 */
@Composable
fun PhoneAppleArtworkCover(
    song: PlaybackPresentation?,
    modifier: Modifier = Modifier,
    size: Dp = 325.dp,
    cornerRadius: Dp = 20.dp,
) {
    val artworkModel = metadataArtworkModel(song?.artworkUrl)
    val artworkKey = metadataArtworkIdentity(song?.artworkSeed.orEmpty(), song?.artworkUrl)

    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = 24.dp,
                shape = RoundedCornerShape(cornerRadius),
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.25f),
                spotColor = Color.Black.copy(alpha = 0.45f),
            ),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = artworkModel,
            contentDescription = metadataTitleLabel(song?.title),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(cornerRadius)),
        )
    }
}

/**
 * Top navigation bar for PHONE-G Apple Standard Player.
 * Figma 1287:6436 / 1287:6438:
 * - Left: Back button (40x40dp glass circle)
 * - Right: More button (40x40dp glass circle) with SongOverflowAnchor positioning
 */
@Composable
fun PhoneAppleTopBar(
    onBack: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
    modifier: Modifier = Modifier,
) {
    var moreAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Back Button
        PhoneAppleGlassCircleButton(
            onClick = onBack,
            contentDescription = "返回",
            size = 40.dp,
        ) {
            Canvas(modifier = Modifier.size(16.dp)) {
                val w = this.size.width
                val h = this.size.height
                val stroke = 2.2.dp.toPx()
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
}

/**
 * Track Information and Favorite Star Button for PHONE-G.
 * Figma 1273:6376:
 * - Left: Track Title (22sp Bold) + Artist (16sp Regular 65%)
 * - Right: Star Favorite Button (38x38dp glass circle)
 */
@Composable
fun PhoneAppleTrackInfoRow(
    song: PlaybackPresentation?,
    canonicalSong: Song?,
    favoriteMembership: AccountFavoriteMembership,
    favEnabled: Boolean,
    onFavorite: (Song) -> Unit,
    onArtistClick: (ArtistRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
        ) {
            Text(
                text = metadataTitleLabel(song?.title),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = PhoneAppleTokens.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            val artistRef = song?.artistRef
            Text(
                text = metadataArtistLabel(song?.artist),
                fontSize = 16.sp,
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

        // Star Favorite Button (Figma 1273:6380)
        val isFavorite = favoriteMembership == AccountFavoriteMembership.Favorite
        PhoneAppleGlassCircleButton(
            onClick = {
                if (favEnabled && canonicalSong != null) {
                    onFavorite(canonicalSong)
                }
            },
            contentDescription = if (isFavorite) "取消收藏" else "收藏",
            size = 38.dp,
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
    }
}

/**
 * 3-line Lyric Preview for PHONE-G / PHONE-I.
 * Figma 1287:6432:
 * - Line 1: Previous (16sp Regular, 45% white)
 * - Line 2: Active (21sp Bold, 100% white, subtle glow shadow)
 * - Line 3: Next (16sp Regular, 45% white)
 * - Text alignment: Left (Start)
 * - Clickable to open full immersive lyrics
 */
@Composable
fun PhoneAppleLyricsPreview(
    lyricsState: PlayerLyricsLoadState,
    playbackPositionMs: Long,
    lyricTypography: PageLyricsTypographyPreference,
    onLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val preview = remember(lyricsState, playbackPositionMs) {
        val content = (lyricsState as? PlayerLyricsLoadState.Content)?.lyrics
        when (content) {
            is LyricsContent.Timed -> content.standardPreview(playbackPositionMs, 3)
            is LyricsContent.PlainText -> {
                val lines = content.lines.take(3).mapIndexed { idx, txt ->
                    com.wenking.samoyedmusic.feature.player.PresentedLyricLine(sourceIndex = idx, text = txt)
                }
                com.wenking.samoyedmusic.feature.player.LyricPresentation(lines = lines, currentLineIndex = 0)
            }
            else -> null
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = "打开沉浸歌词",
                onClick = onLyrics,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (preview != null && preview.lines.isNotEmpty()) {
            val lines = preview.lines
            val currentIndex = preview.currentLineIndex ?: 0
            val prevLine = lines.getOrNull(currentIndex - 1)
            val currentLine = lines.getOrNull(currentIndex) ?: lines.first()
            val nextLine = lines.getOrNull(currentIndex + 1)

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                // Line 1: Previous
                Text(
                    text = prevLine?.text ?: " ",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Normal,
                    color = PhoneAppleTokens.TextSubtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.alpha(if (prevLine != null) 1f else 0f),
                )

                // Line 2: Active Line (21sp Bold with glow)
                Text(
                    text = currentLine.text,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = PhoneAppleTokens.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.shadow(
                        elevation = 8.dp,
                        ambientColor = Color.White.copy(alpha = 0.20f),
                        spotColor = Color.White.copy(alpha = 0.20f),
                    ),
                )

                // Line 3: Next
                Text(
                    text = nextLine?.text ?: " ",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Normal,
                    color = PhoneAppleTokens.TextSubtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.alpha(if (nextLine != null) 1f else 0f),
                )
            }
        } else {
            val message = lyricsState.presentationMessage() ?: "暂无歌词"
            Text(
                text = message,
                fontSize = 16.sp,
                fontWeight = FontWeight.Normal,
                color = PhoneAppleTokens.TextSecondary,
                textAlign = TextAlign.Start,
            )
        }
    }
}

/**
 * Progress Scrubber Section for Phone Apple Player.
 * Figma 1273:6382 / 1297:6497 / 1295:6453:
 * - 6dp height rounded track (active 90% white, inactive 20% white)
 * - Elapsed time and remaining time (-mm:ss format)
 * - Interactive draggable scrubbing
 */
@Composable
fun PhoneAppleProgressSection(
    currentPositionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = max(1L, durationMs)
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val effectiveFraction = if (isDragging) dragFraction else (currentPositionMs.toFloat() / duration).coerceIn(0f, 1f)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Track Bar
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        // dragging
                    },
                    onDragStarted = { offset ->
                        isDragging = true
                    },
                    onDragStopped = {
                        isDragging = false
                        onSeek((dragFraction * duration).toLong())
                    },
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { /* click handled via pointer */ },
            contentAlignment = Alignment.CenterStart,
        ) {
            val trackWidthPx = constraints.maxWidth.toFloat()

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            val currentWidth = if (trackWidthPx > 0) trackWidthPx else 1f
                            dragFraction = (dragFraction + delta / currentWidth).coerceIn(0f, 1f)
                        },
                        onDragStarted = { offset ->
                            isDragging = true
                            val currentWidth = if (trackWidthPx > 0) trackWidthPx else 1f
                            dragFraction = (offset.x / currentWidth).coerceIn(0f, 1f)
                        },
                        onDragStopped = {
                            isDragging = false
                            onSeek((dragFraction * duration).toLong())
                        },
                    ),
            ) {
                val h = size.height
                val w = size.width
                val corner = CornerRadius(h / 2f, h / 2f)

                // Background track (20% white)
                drawRoundRect(
                    color = PhoneAppleTokens.ProgressInactive,
                    size = size,
                    cornerRadius = corner,
                )

                // Active track (90% white)
                val activeWidth = (w * effectiveFraction).coerceIn(0f, w)
                drawRoundRect(
                    color = PhoneAppleTokens.ProgressActive,
                    size = Size(activeWidth, h),
                    cornerRadius = corner,
                )
            }
        }

        // Time Row (Figma 1273:6386: 01:23 / -03:07)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val displayPosMs = if (isDragging) (dragFraction * duration).toLong() else currentPositionMs
            val elapsedText = formatPlayerTime(displayPosMs)
            val remainingMs = max(0L, duration - displayPosMs)
            val remainingText = "-${formatPlayerTime(remainingMs)}"

            Text(
                text = elapsedText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = PhoneAppleTokens.TextSecondary,
            )
            Text(
                text = remainingText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = PhoneAppleTokens.TextSecondary,
            )
        }
    }
}

/**
 * Main Playback Controls for PHONE-G / PHONE-H.
 * Figma 1273:6389:
 * - Previous button: 52x52dp circle
 * - Play/Pause button: 70x70dp circle
 * - Next button: 52x52dp circle
 */
@Composable
fun PhoneApplePlaybackControls(
    isPlaying: Boolean,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Previous (52x52dp)
        IconButton(
            onClick = onPrevious,
            modifier = Modifier
                .size(52.dp)
                .semantics {
                    contentDescription = "上一首"
                    role = Role.Button
                },
        ) {
            Canvas(modifier = Modifier.size(30.dp)) {
                val w = this.size.width
                val h = this.size.height
                val color = Color.White.copy(alpha = 0.88f)
                val stroke = 1.5.dp.toPx()

                // Left vertical bar
                drawLine(
                    color = color,
                    start = Offset(w * 0.15f, h * 0.18f),
                    end = Offset(w * 0.15f, h * 0.82f),
                    strokeWidth = stroke * 1.8f,
                    cap = StrokeCap.Round,
                )

                // Two left-pointing triangles
                val path = Path().apply {
                    // Triangle 1
                    moveTo(w * 0.55f, h * 0.18f)
                    lineTo(w * 0.18f, h * 0.50f)
                    lineTo(w * 0.55f, h * 0.82f)
                    close()
                    // Triangle 2
                    moveTo(w * 0.90f, h * 0.18f)
                    lineTo(w * 0.55f, h * 0.50f)
                    lineTo(w * 0.90f, h * 0.82f)
                    close()
                }
                drawPath(path = path, color = color)
            }
        }

        // Prominent Play/Pause Button (70x70dp)
        Surface(
            onClick = onPlayPause,
            shape = CircleShape,
            color = Color.Transparent,
            modifier = Modifier
                .size(70.dp)
                .semantics {
                    contentDescription = if (isPlaying) "暂停" else "播放"
                    role = Role.Button
                },
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize(),
            ) {
                Canvas(modifier = Modifier.size(42.dp)) {
                    val w = this.size.width
                    val h = this.size.height

                    if (isPlaying) {
                        // Pause bars (Figma 1273:6393 / 6394: 8.5x34dp rounded 4.25dp, spacing 10dp)
                        val barWidth = 8.5.dp.toPx()
                        val barHeight = 34.dp.toPx()
                        val barCorner = CornerRadius(4.25.dp.toPx(), 4.25.dp.toPx())
                        val spacing = 10.dp.toPx()
                        val totalWidth = barWidth * 2 + spacing
                        val startX = (w - totalWidth) / 2f
                        val startY = (h - barHeight) / 2f

                        // Bar 1
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(startX, startY),
                            size = Size(barWidth, barHeight),
                            cornerRadius = barCorner,
                        )
                        // Bar 2
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(startX + barWidth + spacing, startY),
                            size = Size(barWidth, barHeight),
                            cornerRadius = barCorner,
                        )
                    } else {
                        // Play triangle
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

        // Next (52x52dp)
        IconButton(
            onClick = onNext,
            modifier = Modifier
                .size(52.dp)
                .semantics {
                    contentDescription = "下一首"
                    role = Role.Button
                },
        ) {
            Canvas(modifier = Modifier.size(30.dp)) {
                val w = this.size.width
                val h = this.size.height
                val color = Color.White.copy(alpha = 0.88f)
                val stroke = 1.5.dp.toPx()

                // Right vertical bar
                drawLine(
                    color = color,
                    start = Offset(w * 0.85f, h * 0.18f),
                    end = Offset(w * 0.85f, h * 0.82f),
                    strokeWidth = stroke * 1.8f,
                    cap = StrokeCap.Round,
                )

                // Two right-pointing triangles
                val path = Path().apply {
                    // Triangle 1
                    moveTo(w * 0.45f, h * 0.18f)
                    lineTo(w * 0.82f, h * 0.50f)
                    lineTo(w * 0.45f, h * 0.82f)
                    close()
                    // Triangle 2
                    moveTo(w * 0.10f, h * 0.18f)
                    lineTo(w * 0.45f, h * 0.50f)
                    lineTo(w * 0.10f, h * 0.82f)
                    close()
                }
                drawPath(path = path, color = color)
            }
        }
    }
}

/**
 * Bottom Actions Row for PHONE-G / PHONE-H.
 * Figma 1273:6397:
 * - Left: Repeat button (40x40dp circle)
 * - Center: Comment affordance pill (92x34dp glass pill with "评论")
 * - Right: Queue button (40x40dp circle)
 */
@Composable
fun PhoneAppleBottomActionsRow(
    playbackMode: PlaybackMode,
    onRepeat: () -> Unit,
    commentsEnabled: Boolean,
    onComments: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Repeat Button (40x40dp)
        PhoneAppleGlassCircleButton(
            onClick = onRepeat,
            contentDescription = playbackMode.displayLabel,
            size = 40.dp,
        ) {
            Canvas(modifier = Modifier.size(20.dp)) {
                val w = this.size.width
                val h = this.size.height
                val color = Color.White.copy(alpha = 0.80f)
                val stroke = 1.8.dp.toPx()

                when (playbackMode) {
                    PlaybackMode.SingleRepeat -> {
                        // Loop arrow with "1" in center
                        drawArc(
                            color = color,
                            startAngle = 45f,
                            sweepAngle = 270f,
                            useCenter = false,
                            style = Stroke(stroke, cap = StrokeCap.Round),
                            topLeft = Offset(w * 0.15f, h * 0.15f),
                            size = Size(w * 0.70f, h * 0.70f),
                        )
                    }
                    PlaybackMode.Shuffle -> {
                        // Crossed arrows
                        drawLine(color, Offset(w * 0.2f, h * 0.3f), Offset(w * 0.8f, h * 0.7f), stroke, StrokeCap.Round)
                        drawLine(color, Offset(w * 0.2f, h * 0.7f), Offset(w * 0.8f, h * 0.3f), stroke, StrokeCap.Round)
                    }
                    PlaybackMode.Sequential -> {
                        // Normal repeat loop
                        drawArc(
                            color = color,
                            startAngle = 30f,
                            sweepAngle = 300f,
                            useCenter = false,
                            style = Stroke(stroke, cap = StrokeCap.Round),
                            topLeft = Offset(w * 0.15f, h * 0.15f),
                            size = Size(w * 0.70f, h * 0.70f),
                        )
                    }
                }
            }
        }

        // Comment Affordance Pill (Figma 1273:6400: 92x34dp rounded 17dp)
        Surface(
            onClick = onComments,
            shape = RoundedCornerShape(17.dp),
            color = PhoneAppleTokens.GlassBackground,
            border = BorderStroke(1.dp, PhoneAppleTokens.GlassBorder),
            shadowElevation = 4.dp,
            modifier = Modifier
                .size(width = 92.dp, height = 34.dp)
                .semantics {
                    contentDescription = "查看评论"
                    role = Role.Button
                },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxSize(),
            ) {
                // Comment speech bubble icon
                Canvas(modifier = Modifier.size(16.dp)) {
                    val w = this.size.width
                    val h = this.size.height
                    val bubblePath = Path().apply {
                        moveTo(w * 0.20f, h * 0.20f)
                        lineTo(w * 0.80f, h * 0.20f)
                        quadraticTo(w * 0.90f, h * 0.20f, w * 0.90f, h * 0.35f)
                        lineTo(w * 0.90f, h * 0.65f)
                        quadraticTo(w * 0.90f, h * 0.80f, w * 0.80f, h * 0.80f)
                        lineTo(w * 0.45f, h * 0.80f)
                        lineTo(w * 0.25f, h * 0.95f)
                        lineTo(w * 0.25f, h * 0.80f)
                        lineTo(w * 0.20f, h * 0.80f)
                        quadraticTo(w * 0.10f, h * 0.80f, w * 0.10f, h * 0.65f)
                        lineTo(w * 0.10f, h * 0.35f)
                        quadraticTo(w * 0.10f, h * 0.20f, w * 0.20f, h * 0.20f)
                        close()
                    }
                    drawPath(
                        path = bubblePath,
                        color = Color.White.copy(alpha = 0.90f),
                        style = Stroke(1.4.dp.toPx(), join = StrokeJoin.Round),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "评论",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.90f),
                )
            }
        }

        // Queue Button (40x40dp)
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

                // Three horizontal queue bars
                drawLine(color, Offset(w * 0.20f, h * 0.28f), Offset(w * 0.80f, h * 0.28f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.20f, h * 0.50f), Offset(w * 0.80f, h * 0.50f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.20f, h * 0.72f), Offset(w * 0.60f, h * 0.72f), stroke, StrokeCap.Round)
            }
        }
    }
}

/**
 * Vertical Lyrics Control Capsule for PHONE-H / PHONE-I.
 * Implements mutually exclusive "音" / "译" buttons in a 38x66dp vertical glass capsule.
 * Figma 1297:6589:
 * - Size: 38x66dp, rounded 19dp
 * - Segment Phonetic ("音") on top
 * - 1dp horizontal divider
 * - Segment Translation ("译") on bottom
 */
@Composable
fun PhoneAppleLyricsControlCapsule(
    capabilities: LyricsDisplayCapabilities,
    currentMode: LyricsDisplayMode,
    onToggle: (LyricsDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val showTranslation = capabilities.translation
    val showRomanization = capabilities.romanization
    if (!showTranslation && !showRomanization) return

    Surface(
        shape = RoundedCornerShape(19.dp),
        color = PhoneAppleTokens.GlassBackground,
        border = BorderStroke(1.dp, PhoneAppleTokens.GlassBorder),
        shadowElevation = 4.dp,
        modifier = modifier
            .size(width = 38.dp, height = if (showTranslation && showRomanization) 66.dp else 38.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (showRomanization) {
                val isActive = currentMode == LyricsDisplayMode.ROMANIZATION
                Box(
                    modifier = Modifier
                        .size(width = 38.dp, height = if (showTranslation) 32.dp else 38.dp)
                        .clip(if (showTranslation) RoundedCornerShape(topStart = 19.dp, topEnd = 19.dp) else CircleShape)
                        .background(if (isActive) Color(0x38FFFFFF) else Color.Transparent)
                        .clickable { onToggle(LyricsDisplayMode.ROMANIZATION) }
                        .semantics {
                            contentDescription = if (isActive) "关闭音译歌词" else "显示音译歌词"
                            selected = isActive
                            role = Role.Button
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "音",
                        color = if (isActive) Color.White else Color(0xB3FFFFFF),
                        fontSize = 13.sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }

            if (showTranslation && showRomanization) {
                // Divider
                Box(
                    modifier = Modifier
                        .width(22.dp)
                        .height(1.dp)
                        .background(Color(0x26FFFFFF)),
                )
            }

            if (showTranslation) {
                val isActive = currentMode == LyricsDisplayMode.TRANSLATION
                Box(
                    modifier = Modifier
                        .size(width = 38.dp, height = if (showRomanization) 32.dp else 38.dp)
                        .clip(if (showRomanization) RoundedCornerShape(bottomStart = 19.dp, bottomEnd = 19.dp) else CircleShape)
                        .background(if (isActive) Color(0x38FFFFFF) else Color.Transparent)
                        .clickable { onToggle(LyricsDisplayMode.TRANSLATION) }
                        .semantics {
                            contentDescription = if (isActive) "关闭翻译歌词" else "显示翻译歌词"
                            selected = isActive
                            role = Role.Button
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "译",
                        color = if (isActive) Color.White else Color(0xB3FFFFFF),
                        fontSize = 13.sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}
