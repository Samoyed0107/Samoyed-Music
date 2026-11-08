package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playback.PlaybackMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import coil3.compose.AsyncImage

internal data class PlayerPalette(
    val sky: Color,
    val horizon: Color,
    val water: Color,
    val glow: Color,
    val atmosphere: Color,
)

internal fun playerPaletteFor(song: Song): PlayerPalette = playerPaletteFor(PlaybackPresentation.from(song))

internal fun playerPaletteFor(song: PlaybackPresentation): PlayerPalette {
    val palettes = listOf(
        PlayerPalette(
            sky = Color(0xFFAFD9FA),
            horizon = Color(0xFFF8D9E4),
            water = Color(0xFF9DBEEB),
            glow = Color(0xFFFFF1CB),
            atmosphere = Color(0xFFC8E9FF),
        ),
        PlayerPalette(
            sky = Color(0xFFC5DDF2),
            horizon = Color(0xFFE6D8F1),
            water = Color(0xFFA7C8DC),
            glow = Color(0xFFFFE4D3),
            atmosphere = Color(0xFFD7E8F8),
        ),
        PlayerPalette(
            sky = Color(0xFFBFDDE8),
            horizon = Color(0xFFE7E2D1),
            water = Color(0xFFA8CFCB),
            glow = Color(0xFFFFE8C0),
            atmosphere = Color(0xFFD4EEF0),
        ),
        PlayerPalette(
            sky = Color(0xFFC7CFF0),
            horizon = Color(0xFFF1D7E4),
            water = Color(0xFF9EB4D9),
            glow = Color(0xFFFFE2C7),
            atmosphere = Color(0xFFDDDDF7),
        ),
    )
    return palettes[(song.artworkSeed.hashCode() and Int.MAX_VALUE) % palettes.size]
}

@Composable
internal fun PlayerAmbientBackground(
    palette: PlayerPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color(0xFFF8FBFF),
                    palette.atmosphere.copy(alpha = 0.26f),
                    Color(0xFFFFFAFC),
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
        )
        drawCircle(
            color = palette.atmosphere.copy(alpha = 0.18f),
            radius = size.minDimension * 0.56f,
            center = Offset(size.width * 0.18f, size.height * 0.20f),
        )
        drawCircle(
            color = palette.horizon.copy(alpha = 0.15f),
            radius = size.minDimension * 0.48f,
            center = Offset(size.width * 0.88f, size.height * 0.58f),
        )
        drawCircle(
            color = palette.glow.copy(alpha = 0.12f),
            radius = size.minDimension * 0.30f,
            center = Offset(size.width * 0.68f, size.height * 0.22f),
        )
    }
}

@Composable
internal fun StandardPlayerArtwork(
    song: PlaybackPresentation,
    size: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = KcpRadii.xl,
) {
    val palette = playerPaletteFor(song)
    val shape = RoundedCornerShape(cornerRadius)
    val artworkModel = metadataArtworkModel(song.artworkUrl)
    val artworkIdentity = metadataArtworkIdentity(song.artworkSeed, song.artworkUrl)
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = 14.dp,
                shape = shape,
                ambientColor = palette.water.copy(alpha = 0.20f),
                spotColor = palette.water.copy(alpha = 0.24f),
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(palette.sky, palette.horizon, palette.water),
                ),
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val horizonY = this.size.height * 0.67f
            val seed = (song.artworkSeed.hashCode() and Int.MAX_VALUE) % 7

            drawCircle(
                color = palette.glow.copy(alpha = 0.92f),
                radius = this.size.minDimension * 0.026f,
                center = Offset(this.size.width * 0.50f, horizonY - this.size.height * 0.035f),
            )

            repeat(8) { index ->
                val x = this.size.width * (0.10f + index * 0.115f)
                val y = this.size.height * (0.16f + ((index + seed) % 3) * 0.055f)
                val cloudRadius = this.size.minDimension * (0.055f + (index % 2) * 0.018f)
                drawCircle(
                    color = Color.White.copy(alpha = 0.20f),
                    radius = cloudRadius,
                    center = Offset(x, y),
                )
                drawCircle(
                    color = palette.horizon.copy(alpha = 0.18f),
                    radius = cloudRadius * 0.78f,
                    center = Offset(x + cloudRadius * 0.72f, y + cloudRadius * 0.10f),
                )
            }

            drawPath(
                path = Path().apply {
                    moveTo(0f, horizonY + this@Canvas.size.height * 0.035f)
                    lineTo(this@Canvas.size.width * 0.18f, horizonY - this@Canvas.size.height * 0.015f)
                    lineTo(this@Canvas.size.width * 0.36f, horizonY + this@Canvas.size.height * 0.018f)
                    lineTo(this@Canvas.size.width * 0.54f, horizonY - this@Canvas.size.height * 0.006f)
                    lineTo(this@Canvas.size.width, horizonY + this@Canvas.size.height * 0.035f)
                    lineTo(this@Canvas.size.width, horizonY + this@Canvas.size.height * 0.10f)
                    lineTo(0f, horizonY + this@Canvas.size.height * 0.10f)
                    close()
                },
                color = Color(0xFF7E9BC4).copy(alpha = 0.20f),
            )

            repeat(13) { index ->
                val y = horizonY + this.size.height * (0.045f + index * 0.022f)
                val inset = this.size.width * ((index + seed) % 4) * 0.025f
                drawLine(
                    color = Color.White.copy(alpha = 0.18f + (index % 3) * 0.035f),
                    start = Offset(inset, y),
                    end = Offset(this.size.width - inset * 0.6f, y),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        if (artworkModel != null) {
            key(artworkIdentity) {
                AsyncImage(
                    model = artworkModel,
                    contentDescription = "${metadataTitleLabel(song.title)}封面",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
    }
}

@Composable
internal fun StandardPlayerProgress(
    state: PlayerUiState,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        Text(
            text = formatPlayerTime(state.currentPositionMs),
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
        Slider(
            value = state.progress,
            onValueChange = { progress ->
                onSeek((state.durationMs * progress.coerceIn(0f, 1f)).toLong())
            },
            enabled = state.durationMs > 0L,
            modifier = Modifier
                .weight(1f)
                .height(32.dp),
        )
        Text(
            text = formatPlayerDurationTime(state.durationMs),
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

@Composable
internal fun StandardPlayerControls(
    state: PlayerUiState,
    favoriteMembership: AccountFavoriteMembership,
    favoriteEnabled: Boolean = true,
    onRepeat: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onFavorite: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 760.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        StandardPlayerControlButton(
            icon = StandardPlayerIcon.Repeat,
            contentDescription = "切换播放模式",
            stateDescription = state.playbackMode.displayLabel,
            playbackMode = state.playbackMode,
            onClick = onRepeat,
        )
        StandardPlayerControlButton(
            icon = StandardPlayerIcon.Previous,
            contentDescription = "上一首",
            enabled = state.hasPrevious,
            onClick = onPrevious,
        )
        StandardPlayerControlButton(
            icon = if (state.isPlaying) StandardPlayerIcon.Pause else StandardPlayerIcon.Play,
            contentDescription = if (state.isPlaying) "暂停" else "播放",
            stateDescription = if (state.isPlaying) "正在播放" else "已暂停",
            prominent = true,
            onClick = onPlayPause,
        )
        StandardPlayerControlButton(
            icon = StandardPlayerIcon.Next,
            contentDescription = "下一首",
            enabled = state.hasNext,
            onClick = onNext,
        )
        StandardPlayerControlButton(
            icon = StandardPlayerIcon.Favorite,
            contentDescription = when (favoriteMembership) {
                AccountFavoriteMembership.Favorite -> "取消收藏"
                AccountFavoriteMembership.NotFavorite -> "收藏"
                AccountFavoriteMembership.PendingFavorite -> "收藏中 · 待确认"
                AccountFavoriteMembership.PendingUnfavorite -> "取消收藏中 · 待确认"
                AccountFavoriteMembership.Unknown -> "收藏状态未知"
            },
            stateDescription = when (favoriteMembership) {
                AccountFavoriteMembership.Favorite -> "已收藏"
                AccountFavoriteMembership.NotFavorite -> "未收藏"
                AccountFavoriteMembership.PendingFavorite -> "正在收藏，尚未确认"
                AccountFavoriteMembership.PendingUnfavorite -> "正在取消收藏，尚未确认"
                AccountFavoriteMembership.Unknown -> "收藏状态未知"
            },
            selectedState = when (favoriteMembership) {
                AccountFavoriteMembership.Favorite -> true
                AccountFavoriteMembership.NotFavorite -> false
                AccountFavoriteMembership.PendingFavorite -> true
                AccountFavoriteMembership.PendingUnfavorite -> false
                AccountFavoriteMembership.Unknown -> null
            },
            // Unknown alone is not a disable reason: App owns admission/preflight safety.
            enabled = favoriteEnabled &&
                favoriteMembership != AccountFavoriteMembership.PendingFavorite &&
                favoriteMembership != AccountFavoriteMembership.PendingUnfavorite,
            onClick = onFavorite,
        )
        StandardPlayerControlButton(
            icon = StandardPlayerIcon.Queue,
            contentDescription = "播放队列",
            onClick = onQueue,
        )
    }
}

@Composable
internal fun PlayerCommentsSecondaryAction(
    enabled: Boolean,
    onComments: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // G04 Golden: a low-profile pill below the central transport control.
    Surface(
        modifier = modifier.padding(top = 4.dp),
        shape = RoundedCornerShape(KcpRadii.pill),
        color = KcpTheme.colors.glassSubtle,
        shadowElevation = 1.dp,
    ) {
        TextButton(
            enabled = enabled,
            onClick = onComments,
            modifier = Modifier.height(32.dp).semantics { contentDescription = "评论" },
        ) {
            Text(
                text = "⌃ 评论",
                style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                color = if (enabled) {
                    KcpTheme.colors.textSecondary
                } else {
                    KcpTheme.colors.textSecondary.copy(alpha = 0.34f)
                },
            )
        }
    }
}

@Composable
internal fun PlayerPrimaryAndSecondaryControls(
    state: PlayerUiState,
    favoriteMembership: AccountFavoriteMembership,
    favoriteEnabled: Boolean = true,
    commentsEnabled: Boolean,
    onRepeat: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onFavorite: () -> Unit,
    onQueue: () -> Unit,
    onComments: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StandardPlayerControls(
            state = state,
            favoriteMembership = favoriteMembership,
            favoriteEnabled = favoriteEnabled,
            onRepeat = onRepeat,
            onPrevious = onPrevious,
            onPlayPause = onPlayPause,
            onNext = onNext,
            onFavorite = onFavorite,
            onQueue = onQueue,
        )
        PlayerCommentsSecondaryAction(
            enabled = commentsEnabled,
            onComments = onComments,
        )
    }
}

@Composable
private fun StandardPlayerControlButton(
    icon: StandardPlayerIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    prominent: Boolean = false,
    selectedState: Boolean? = null,
    stateDescription: String? = null,
    playbackMode: PlaybackMode = PlaybackMode.Sequential,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .size(if (prominent) 72.dp else 56.dp)
            .alpha(if (enabled) 1f else 0.34f)
            .semantics {
                this.contentDescription = contentDescription
                selectedState?.let { this.selected = it }
                stateDescription?.let { this.stateDescription = it }
            },
    ) {
        if (prominent) {
            Surface(
                modifier = Modifier.size(68.dp),
                shape = CircleShape,
                color = KcpTheme.colors.glassStrong,
                shadowElevation = 4.dp,
                tonalElevation = 1.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    StandardPlayerIconGraphic(
                        icon = icon,
                        playbackMode = playbackMode,
                        selected = selectedState == true,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
        } else {
            StandardPlayerIconGraphic(
                icon = icon,
                playbackMode = playbackMode,
                selected = selectedState == true,
                modifier = Modifier.size(27.dp),
            )
        }
    }
}

@Composable
internal fun PlayerTopAction(
    graphic: KcpIconGraphic,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 52.dp,
) {
    Surface(
        modifier = modifier.size(buttonSize),
        shape = CircleShape,
        color = KcpTheme.colors.glassSubtle,
        shadowElevation = 2.dp,
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .fillMaxSize()
                .semantics { this.contentDescription = contentDescription },
        ) {
            KcpIcon(
                graphic = graphic,
                tint = KcpTheme.colors.textPrimary,
                modifier = Modifier.size(23.dp),
            )
        }
    }
}

@Composable
internal fun SafePlayerDismissHandle(
    @Suppress("UNUSED_PARAMETER") onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(PlayerDismissGestureContract.safeHandleHeightDp.dp)
            .semantics {
                contentDescription = "播放器下滑退出安全区域"
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 4.dp)
                .clip(RoundedCornerShape(KcpRadii.pill))
                .background(KcpTheme.colors.textSecondary.copy(alpha = 0.18f)),
        )
    }
}

/** Two-anchor Player drag. Scroll children consume first; only their remaining downward delta reaches this state. */
@Composable
internal fun Modifier.broadPlayerDismissGesture(onDismiss: () -> Unit): Modifier {
    val currentDismiss by rememberUpdatedState(onDismiss)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismissState = remember { PlayerDismissDragState() }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    val minimumVelocityPx = with(density) {
        PlayerDismissGestureContract.minimumDownwardVelocityDpPerSecond.dp.toPx()
    }
    val minimumFlingTravelPx = with(density) {
        PlayerDismissGestureContract.minimumFlingDistanceDp.dp.toPx()
    }

    fun settle(velocityYPxPerSecond: Float) {
        settleJob?.cancel()
        val target = dismissState.targetAnchor(
            velocityYPxPerSecond = velocityYPxPerSecond,
            minimumVelocityPxPerSecond = minimumVelocityPx,
            minimumFlingTravelPx = minimumFlingTravelPx,
        )
        val targetOffset = when (target) {
            PlayerDismissAnchor.Expanded -> 0f
            PlayerDismissAnchor.Dismissed -> dismissState.dismissedOffsetPx
        }
        settleJob = scope.launch {
            animate(
                initialValue = dismissState.offsetPx,
                targetValue = targetOffset,
                animationSpec = if (target == PlayerDismissAnchor.Dismissed) {
                    tween(durationMillis = 170)
                } else {
                    spring(dampingRatio = 0.82f, stiffness = 560f)
                },
            ) { value, _ -> dismissState.updateAnimatedOffset(value) }
            dismissState.snapTo(target)
            dismissState.dispatchDismissReached(currentDismiss)
        }
    }

    val directDragState = rememberDraggableState { deltaPx ->
        settleJob?.cancel()
        dismissState.dragBy(deltaPx)
    }
    val childFirstConnection = remember(dismissState, minimumVelocityPx, minimumFlingTravelPx) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                settleJob?.cancel()
                val consumedY = dismissState.consumeRemainingDownwardDelta(available.y)
                return Offset(x = 0f, y = consumedY)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (dismissState.offsetPx <= 0f) return Velocity.Zero
                settle(available.y)
                return if (available.y > 0f) Velocity(0f, available.y) else Velocity.Zero
            }
        }
    }

    return this
        .onSizeChanged { dismissState.updateDismissedOffset(it.height) }
        .offset { IntOffset(0, dismissState.offsetPx.roundToInt()) }
        .nestedScroll(childFirstConnection)
        .draggable(
            state = directDragState,
            orientation = Orientation.Vertical,
            onDragStarted = { settleJob?.cancel() },
            onDragStopped = { velocityYPxPerSecond -> settle(velocityYPxPerSecond) },
        )
}

private enum class StandardPlayerIcon {
    Repeat,
    Previous,
    Play,
    Pause,
    Next,
    Favorite,
    Queue,
}

@Composable
private fun StandardPlayerIconGraphic(
    icon: StandardPlayerIcon,
    playbackMode: PlaybackMode,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val iconColor = if (selected) KcpTheme.colors.accent else KcpTheme.colors.textPrimary
    val accentColor = KcpTheme.colors.accent
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val strokeWidth = 2.2.dp.toPx()

            when (icon) {
                StandardPlayerIcon.Repeat -> if (playbackMode == PlaybackMode.Shuffle) {
                    drawLine(iconColor, Offset(w * .22f, h * .28f), Offset(w * .78f, h * .72f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * .22f, h * .72f), Offset(w * .78f, h * .28f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * .78f, h * .28f), Offset(w * .66f, h * .20f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * .78f, h * .28f), Offset(w * .70f, h * .40f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * .78f, h * .72f), Offset(w * .66f, h * .80f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * .78f, h * .72f), Offset(w * .70f, h * .60f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                } else {
                    drawLine(iconColor, Offset(w * 0.22f, h * 0.34f), Offset(w * 0.75f, h * 0.34f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.75f, h * 0.34f), Offset(w * 0.64f, h * 0.23f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.75f, h * 0.34f), Offset(w * 0.64f, h * 0.45f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.78f, h * 0.66f), Offset(w * 0.25f, h * 0.66f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.25f, h * 0.66f), Offset(w * 0.36f, h * 0.55f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.25f, h * 0.66f), Offset(w * 0.36f, h * 0.77f), strokeWidth, StrokeCap.Round)
                }

                StandardPlayerIcon.Previous -> {
                    drawLine(iconColor, Offset(w * 0.23f, h * 0.22f), Offset(w * 0.23f, h * 0.78f), strokeWidth, StrokeCap.Round)
                    drawPath(
                        Path().apply {
                            moveTo(w * 0.74f, h * 0.22f)
                            lineTo(w * 0.31f, h * 0.50f)
                            lineTo(w * 0.74f, h * 0.78f)
                            close()
                        },
                        color = iconColor,
                    )
                }

                StandardPlayerIcon.Play -> drawPath(
                    Path().apply {
                        moveTo(w * 0.31f, h * 0.20f)
                        lineTo(w * 0.80f, h * 0.50f)
                        lineTo(w * 0.31f, h * 0.80f)
                        close()
                    },
                    color = accentColor,
                )

                StandardPlayerIcon.Pause -> {
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(w * 0.29f, h * 0.20f),
                        size = Size(w * 0.15f, h * 0.60f),
                        cornerRadius = CornerRadius(w * 0.05f),
                    )
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(w * 0.57f, h * 0.20f),
                        size = Size(w * 0.15f, h * 0.60f),
                        cornerRadius = CornerRadius(w * 0.05f),
                    )
                }

                StandardPlayerIcon.Next -> {
                    drawPath(
                        Path().apply {
                            moveTo(w * 0.26f, h * 0.22f)
                            lineTo(w * 0.69f, h * 0.50f)
                            lineTo(w * 0.26f, h * 0.78f)
                            close()
                        },
                        color = iconColor,
                    )
                    drawLine(iconColor, Offset(w * 0.77f, h * 0.22f), Offset(w * 0.77f, h * 0.78f), strokeWidth, StrokeCap.Round)
                }

                StandardPlayerIcon.Favorite -> {
                    val heart = Path().apply {
                        moveTo(w * 0.50f, h * 0.82f)
                        cubicTo(w * 0.43f, h * 0.75f, w * 0.17f, h * 0.58f, w * 0.17f, h * 0.34f)
                        cubicTo(w * 0.17f, h * 0.17f, w * 0.38f, h * 0.10f, w * 0.50f, h * 0.29f)
                        cubicTo(w * 0.62f, h * 0.10f, w * 0.83f, h * 0.17f, w * 0.83f, h * 0.34f)
                        cubicTo(w * 0.83f, h * 0.58f, w * 0.57f, h * 0.75f, w * 0.50f, h * 0.82f)
                        close()
                    }
                    drawPath(
                        path = heart,
                        color = iconColor,
                        style = if (selected) androidx.compose.ui.graphics.drawscope.Fill else Stroke(width = strokeWidth),
                    )
                }

                StandardPlayerIcon.Queue -> {
                    listOf(0.28f, 0.50f, 0.72f).forEach { y ->
                        drawLine(
                            color = iconColor,
                            start = Offset(w * 0.22f, h * y),
                            end = Offset(w * 0.80f, h * y),
                            strokeWidth = strokeWidth,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }

        if (icon == StandardPlayerIcon.Repeat && playbackMode == PlaybackMode.SingleRepeat) {
            Text(
                text = "1",
                color = iconColor,
                fontWeight = FontWeight.Bold,
                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
            )
        }
    }
}

internal fun formatPlayerTime(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1_000L
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

internal fun formatPlayerDurationTime(milliseconds: Long): String =
    if (milliseconds <= 0L) "--:--" else formatPlayerTime(milliseconds)
