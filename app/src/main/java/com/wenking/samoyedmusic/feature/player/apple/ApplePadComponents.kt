package com.wenking.samoyedmusic.feature.player.apple

import com.wenking.samoyedmusic.feature.player.motion.playerMotionArtwork
import com.wenking.samoyedmusic.feature.player.motion.rememberPlayerArtworkRequest
import com.wenking.samoyedmusic.feature.player.motion.rememberPlayerArtworkObserver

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
import androidx.compose.runtime.key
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
import com.wenking.samoyedmusic.feature.player.SafePlayerDismissHandle
import com.wenking.samoyedmusic.feature.player.formatPlayerTime
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlin.math.roundToInt

/**
 * Apple Music Style Multi-Layer Ambient Background with smooth color animations.
 */
@Composable
fun AppleAmbientBackground(
    palette: ApplePalette,
    modifier: Modifier = Modifier,
    isLandscape: Boolean = false,
) {
    val animDuration = 600
    val animSpec = tween<Color>(animDuration)

    val c0 by animateColorAsState(palette.backgroundStops[0].second, animSpec, label = "bg0")
    val c1 by animateColorAsState(palette.backgroundStops[1].second, animSpec, label = "bg1")
    val c2 by animateColorAsState(palette.backgroundStops[2].second, animSpec, label = "bg2")
    val c3 by animateColorAsState(palette.backgroundStops[3].second, animSpec, label = "bg3")

    val glowDepth by animateColorAsState(palette.glowDepth, animSpec, label = "glowDepth")
    val glowSunset by animateColorAsState(palette.glowSunset, animSpec, label = "glowSunset")
    val glowCool by animateColorAsState(palette.glowCool, animSpec, label = "glowCool")

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        // 1. Base Multi-stop Linear Gradient
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to c0,
                    0.30f to c1,
                    0.65f to c2,
                    1.00f to c3,
                ),
                startY = 0f,
                endY = h,
            ),
        )

        // 2. Full-viewport radial glow rectangles; never clip a gradient to
        // a default drawCircle boundary (which produced a giant hard oval).
        if (isLandscape) {
            // Landscape Glow: Sunset on left, Cool on right, Depth in center
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowSunset.copy(alpha = 0.55f),
                        glowSunset.copy(alpha = 0.28f),
                        glowSunset.copy(alpha = 0.0f),
                    ),
                    center = Offset(w * 0.25f, h * 0.35f),
                    radius = w * 0.45f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowCool.copy(alpha = 0.48f),
                        glowCool.copy(alpha = 0.22f),
                        glowCool.copy(alpha = 0.0f),
                    ),
                    center = Offset(w * 0.72f, h * 0.40f),
                    radius = w * 0.42f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowDepth.copy(alpha = 0.40f),
                        glowDepth.copy(alpha = 0.15f),
                        glowDepth.copy(alpha = 0.0f),
                    ),
                    center = Offset(w * 0.48f, h * 0.65f),
                    radius = w * 0.50f,
                ),
            )
        } else {
            // Portrait Glow: Sunset top-right, Cool top-left, Depth mid-bottom
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowSunset.copy(alpha = 0.60f),
                        glowSunset.copy(alpha = 0.30f),
                        glowSunset.copy(alpha = 0.0f),
                    ),
                    center = Offset(w * 0.75f, h * 0.22f),
                    radius = w * 0.65f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowCool.copy(alpha = 0.50f),
                        glowCool.copy(alpha = 0.25f),
                        glowCool.copy(alpha = 0.0f),
                    ),
                    center = Offset(w * 0.22f, h * 0.18f),
                    radius = w * 0.60f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowDepth.copy(alpha = 0.45f),
                        glowDepth.copy(alpha = 0.18f),
                        glowDepth.copy(alpha = 0.0f),
                    ),
                    center = Offset(w * 0.50f, h * 0.52f),
                    radius = w * 0.70f,
                ),
            )
        }
    }
}

/**
 * Apple Music Style Artwork Cover with squircle rounding and dual drop shadow.
 */
@Composable
fun AppleArtworkCover(
    song: PlaybackPresentation?,
    size: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 28.dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val artworkModel = metadataArtworkModel(song?.artworkUrl)
    val artworkIdentity = metadataArtworkIdentity(song?.artworkSeed ?: "", song?.artworkUrl)

    Box(
        modifier = modifier
            .size(size)
            .playerMotionArtwork(artworkIdentity, cornerRadius, needsImage = artworkModel != null)
            .shadow(
                elevation = 24.dp,
                shape = shape,
                ambientColor = Color(0x66000000),
                spotColor = Color(0x80000000),
            )
            .shadow(
                elevation = 8.dp,
                shape = shape,
                ambientColor = Color(0x33000000),
                spotColor = Color(0x40000000),
            )
            .clip(shape)
            .background(Color(0xFF2A2234)),
        contentAlignment = Alignment.Center,
    ) {
        if (artworkModel != null) {
            key(artworkIdentity) {
                AsyncImage(
                    model = rememberPlayerArtworkRequest(artworkModel, artworkIdentity),
                    onState = rememberPlayerArtworkObserver(artworkIdentity),
                    contentDescription = "${metadataTitleLabel(song?.title)}封面",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        } else {
            // Elegant placeholder when artwork is absent
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF4B5872), Color(0xFF684B5E), Color(0xFF382C3E)),
                    ),
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.12f),
                    radius = this.size.minDimension * 0.32f,
                    center = center,
                )
            }
            Text(
                text = (song?.title?.take(1) ?: "♪").uppercase(),
                color = Color.White.copy(alpha = 0.75f),
                fontSize = (size.value * 0.28f).sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * Circular Apple Glass Button with subtle border and blur backdrop.
 */
@Composable
fun AppleGlassCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    buttonSize: Dp = 44.dp,
    contentDescription: String? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = Color(0x1FFFFFFF),
        border = BorderStroke(1.dp, Color(0x2EFFFFFF)),
        shadowElevation = 2.dp,
        modifier = modifier
            .size(buttonSize)
            .alpha(if (enabled) 1f else 0.40f)
            .semantics {
                contentDescription?.let { this.contentDescription = it }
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
 * Pill-shaped Apple Glass Button.
 */
@Composable
fun AppleGlassPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(percent = 50),
        color = Color(0x1FFFFFFF),
        border = BorderStroke(1.dp, Color(0x2EFFFFFF)),
        shadowElevation = 2.dp,
        modifier = modifier
            .alpha(if (enabled) 1f else 0.40f)
            .semantics {
                contentDescription?.let { this.contentDescription = it }
            },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            content()
        }
    }
}

/**
 * Apple Music Top Navigation Bar.
 */
@Composable
fun AppleTopBar(
    onBack: () -> Unit,
    onDismissPlayer: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
    modifier: Modifier = Modifier,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingActions: (@Composable () -> Unit)? = null,
) {
    var moreAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (leadingContent != null) {
            leadingContent()
        } else {
            AppleGlassCircleButton(
                onClick = onBack,
                contentDescription = "返回",
            ) {
                // Chevron back icon
                Canvas(modifier = Modifier.size(14.dp, 16.dp)) {
                    val path = Path().apply {
                        moveTo(size.width * 0.75f, 0f)
                        lineTo(size.width * 0.25f, size.height * 0.5f)
                        lineTo(size.width * 0.75f, size.height)
                    }
                    drawPath(
                        path = path,
                        color = Color.White,
                        style = Stroke(
                            width = 2.5.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }
        }

        SafePlayerDismissHandle(
            onDismiss = onDismissPlayer,
            modifier = Modifier.width(120.dp),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            trailingActions?.invoke()

            AppleGlassCircleButton(
                onClick = { moreAnchor?.let(onMore) },
                contentDescription = "更多选项",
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
                // Three horizontal dots
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(Color(0xEBFFFFFF)),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Track Info Row: Title, Artist, and Favorite button.
 */
@Composable
fun AppleTrackInfoRow(
    title: String,
    artist: String,
    favoriteMembership: AccountFavoriteMembership,
    isFavoriteEnabled: Boolean,
    onFavorite: () -> Unit,
    onArtistClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    titleSize: Dp = 24.dp,
    artistSize: Dp = 15.dp,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = titleSize.value.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = artist,
                color = Color(0xBDFFFFFF),
                fontSize = artistSize.value.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(
                    enabled = onArtistClick != null,
                    onClick = { onArtistClick?.invoke() },
                ),
            )
        }

        // Favorite Button
        val isFav = favoriteMembership == AccountFavoriteMembership.Favorite ||
            favoriteMembership == AccountFavoriteMembership.PendingFavorite
        AppleGlassCircleButton(
            onClick = onFavorite,
            enabled = isFavoriteEnabled,
            buttonSize = 44.dp,
            contentDescription = if (isFav) "取消收藏" else "添加收藏",
        ) {
            // Star icon
            Canvas(modifier = Modifier.size(20.dp)) {
                val w = size.width
                val h = size.height
                val starPath = Path().apply {
                    val cx = w / 2f
                    val cy = h / 2f
                    val outerR = w * 0.48f
                    val innerR = outerR * 0.45f
                    for (i in 0 until 10) {
                        val angle = (i * 36.0 - 90.0) * (Math.PI / 180.0)
                        val r = if (i % 2 == 0) outerR else innerR
                        val px = cx + (r * Math.cos(angle)).toFloat()
                        val py = cy + (r * Math.sin(angle)).toFloat()
                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                    }
                    close()
                }
                if (isFav) {
                    drawPath(
                        path = starPath,
                        color = Color(0xFFFFD54F),
                    )
                } else {
                    drawPath(
                        path = starPath,
                        color = Color(0xEBFFFFFF),
                        style = Stroke(
                            width = 1.6.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * Apple Music Style Progress Section with custom interactive scrubber.
 */
@Composable
fun AppleProgressSection(
    state: PlayerUiState,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val durationMs = state.durationMs.coerceAtLeast(0L)
    val currentPositionMs = state.currentPositionMs.coerceIn(0L, durationMs.coerceAtLeast(1L))
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var trackWidthPx by remember { mutableFloatStateOf(1f) }

    val effectiveFraction = if (isDragging) {
        dragFraction
    } else if (durationMs > 0L) {
        (currentPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        if (durationMs > 0L) {
                            dragFraction = (dragFraction + delta / trackWidthPx).coerceIn(0f, 1f)
                        }
                    },
                    onDragStarted = { offset ->
                        if (durationMs > 0L) {
                            isDragging = true
                            dragFraction = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                        }
                    },
                    onDragStopped = {
                        if (isDragging && durationMs > 0L) {
                            onSeek((durationMs * dragFraction).toLong())
                            isDragging = false
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            val trackHeight = 4.dp
            Canvas(modifier = Modifier.fillMaxWidth().height(trackHeight)) {
                val w = size.width
                val h = size.height
                val r = CornerRadius(h / 2f, h / 2f)

                // Background track
                drawRoundRect(
                    color = Color(0x33FFFFFF),
                    size = Size(w, h),
                    cornerRadius = r,
                )

                // Active track
                val activeWidth = w * effectiveFraction
                if (activeWidth > 0f) {
                    drawRoundRect(
                        color = Color(0xE5FFFFFF),
                        size = Size(activeWidth, h),
                        cornerRadius = r,
                    )
                }

                // Thumb on active head
                if (isDragging) {
                    drawCircle(
                        color = Color.White,
                        radius = 6.dp.toPx(),
                        center = Offset(activeWidth.coerceIn(0f, w), h / 2f),
                    )
                }
            }
        }

        // Time text row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val elapsedMs = if (isDragging) (durationMs * dragFraction).toLong() else currentPositionMs
            val remainingMs = (durationMs - elapsedMs).coerceAtLeast(0L)

            Text(
                text = formatPlayerTime(elapsedMs),
                color = Color(0x99FFFFFF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "-${formatPlayerTime(remainingMs)}",
                color = Color(0x99FFFFFF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * Apple Music Main Transport Controls: Previous, Play/Pause, Next.
 */
@Composable
fun ApplePlaybackControls(
    isPlaying: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    prominentSize: Dp = 76.dp,
    secondarySize: Dp = 56.dp,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        // Previous Button
        IconButton(
            onClick = onPrevious,
            enabled = hasPrevious,
            modifier = Modifier
                .size(secondarySize)
                .alpha(if (hasPrevious) 1f else 0.35f)
                .semantics {
                    contentDescription = "上一首"
                    role = Role.Button
                },
        ) {
            Canvas(modifier = Modifier.size(28.dp, 22.dp)) {
                val w = size.width
                val h = size.height
                val barW = 2.8.dp.toPx()

                // Left vertical bar
                drawLine(
                    color = Color(0xE0FFFFFF),
                    start = Offset(barW / 2f, 0f),
                    end = Offset(barW / 2f, h),
                    strokeWidth = barW,
                    cap = StrokeCap.Round,
                )

                // Left-pointing triangle
                val path = Path().apply {
                    moveTo(w, 0f)
                    lineTo(barW * 1.5f, h * 0.5f)
                    lineTo(w, h)
                    close()
                }
                drawPath(path = path, color = Color(0xE0FFFFFF))
            }
        }

        Spacer(modifier = Modifier.width(40.dp))

        // Play / Pause Button
        IconButton(
            onClick = onPlayPause,
            modifier = Modifier
                .size(prominentSize)
                .semantics {
                    contentDescription = if (isPlaying) "暂停" else "播放"
                    role = Role.Button
                },
        ) {
            Canvas(modifier = Modifier.size(38.dp)) {
                val w = size.width
                val h = size.height
                if (isPlaying) {
                    val barWidth = w * 0.26f
                    val barRadius = CornerRadius(barWidth / 2f)
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.16f, 0f),
                        size = Size(barWidth, h),
                        cornerRadius = barRadius,
                    )
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.58f, 0f),
                        size = Size(barWidth, h),
                        cornerRadius = barRadius,
                    )
                } else {
                    val path = Path().apply {
                        moveTo(w * 0.15f, 0f)
                        lineTo(w * 0.92f, h * 0.5f)
                        lineTo(w * 0.15f, h)
                        close()
                    }
                    drawPath(path = path, color = Color.White)
                }
            }
        }

        Spacer(modifier = Modifier.width(40.dp))

        // Next Button
        IconButton(
            onClick = onNext,
            enabled = hasNext,
            modifier = Modifier
                .size(secondarySize)
                .alpha(if (hasNext) 1f else 0.35f)
                .semantics {
                    contentDescription = "下一首"
                    role = Role.Button
                },
        ) {
            Canvas(modifier = Modifier.size(28.dp, 22.dp)) {
                val w = size.width
                val h = size.height
                val barW = 2.8.dp.toPx()

                // Right-pointing triangle
                val path = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(w - barW * 1.5f, h * 0.5f)
                    lineTo(0f, h)
                    close()
                }
                drawPath(path = path, color = Color(0xE0FFFFFF))

                // Right vertical bar
                drawLine(
                    color = Color(0xE0FFFFFF),
                    start = Offset(w - barW / 2f, 0f),
                    end = Offset(w - barW / 2f, h),
                    strokeWidth = barW,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/**
 * Apple Bottom Actions: Repeat, Comment Affordance Pill, Queue Button.
 */
@Composable
fun AppleBottomActionsRow(
    playbackMode: PlaybackMode,
    onRepeat: () -> Unit,
    commentsEnabled: Boolean,
    onComments: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Repeat Button
        val repeatActive = playbackMode != PlaybackMode.Sequential
        AppleGlassCircleButton(
            onClick = onRepeat,
            buttonSize = 44.dp,
            contentDescription = "播放模式：${playbackMode.displayLabel}",
        ) {
            Canvas(modifier = Modifier.size(22.dp, 18.dp)) {
                val w = size.width
                val h = size.height
                val strokeW = 1.8.dp.toPx()
                val iconColor = if (repeatActive) Color(0xFFFFD54F) else Color(0xCCFFFFFF)

                if (playbackMode == PlaybackMode.Shuffle) {
                    // Shuffle crossed arrows
                    drawLine(iconColor, Offset(w * 0.1f, h * 0.25f), Offset(w * 0.9f, h * 0.75f), strokeW, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.1f, h * 0.75f), Offset(w * 0.9f, h * 0.25f), strokeW, StrokeCap.Round)
                } else {
                    // Loop arrows
                    drawLine(iconColor, Offset(w * 0.2f, h * 0.25f), Offset(w * 0.8f, h * 0.25f), strokeW, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.8f, h * 0.25f), Offset(w * 0.65f, h * 0.05f), strokeW, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.8f, h * 0.75f), Offset(w * 0.2f, h * 0.75f), strokeW, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.2f, h * 0.75f), Offset(w * 0.35f, h * 0.95f), strokeW, StrokeCap.Round)
                }
            }
        }

        // Comment Affordance Pill
        AppleGlassPill(
            onClick = onComments,
            enabled = commentsEnabled,
            contentDescription = "查看评论",
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Comment bubble icon
                Canvas(modifier = Modifier.size(16.dp, 14.dp)) {
                    val path = Path().apply {
                        val w = size.width
                        val h = size.height
                        moveTo(w * 0.15f, h * 0.1f)
                        lineTo(w * 0.85f, h * 0.1f)
                        quadraticTo(w, h * 0.1f, w, h * 0.35f)
                        lineTo(w, h * 0.65f)
                        quadraticTo(w, h * 0.9f, w * 0.85f, h * 0.9f)
                        lineTo(w * 0.45f, h * 0.9f)
                        lineTo(w * 0.25f, h)
                        lineTo(w * 0.25f, h * 0.9f)
                        lineTo(w * 0.15f, h * 0.9f)
                        quadraticTo(0f, h * 0.9f, 0f, h * 0.65f)
                        lineTo(0f, h * 0.35f)
                        quadraticTo(0f, h * 0.1f, w * 0.15f, h * 0.1f)
                        close()
                    }
                    drawPath(
                        path = path,
                        color = Color(0xE5FFFFFF),
                        style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                Text(
                    text = "评论",
                    color = Color(0xE5FFFFFF),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // Queue Button
        AppleGlassCircleButton(
            onClick = onQueue,
            buttonSize = 44.dp,
            contentDescription = "播放队列",
        ) {
            Canvas(modifier = Modifier.size(20.dp, 16.dp)) {
                val w = size.width
                val h = size.height
                val strokeW = 1.8.dp.toPx()
                listOf(0.2f, 0.5f, 0.8f).forEach { yRatio ->
                    drawLine(
                        color = Color(0xCCFFFFFF),
                        start = Offset(0f, h * yRatio),
                        end = Offset(w, h * yRatio),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}
