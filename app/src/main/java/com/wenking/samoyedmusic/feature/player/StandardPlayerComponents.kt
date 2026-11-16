package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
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
import android.view.MotionEvent
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.core.design.SoftSeekOrbThumb
import com.wenking.samoyedmusic.core.design.SoftSeekTrack
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.motion.LocalPlayerMotion
import com.wenking.samoyedmusic.feature.player.motion.LocalPlayerMotionTarget
import com.wenking.samoyedmusic.feature.player.motion.playerMotionArtwork
import com.wenking.samoyedmusic.feature.player.motion.rememberPlayerArtworkRequest
import com.wenking.samoyedmusic.feature.player.motion.rememberPlayerArtworkObserver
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
    palette: PlayerPalette?,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color(0x1400B2F5),
                    Color(0x0A4DBFF2),
                    Color(0x00FFFFFF),
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height * 0.85f),
            ),
        )
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0x0AFFBFA6),
                    Color(0x04FFD9CC),
                    Color(0x00FFFFFF),
                ),
                startY = 0f,
                endY = size.height * 0.55f,
            ),
        )
        if (palette != null) {
            drawCircle(
                color = palette.atmosphere.copy(alpha = 0.16f),
                radius = size.minDimension * 0.54f,
                center = Offset(size.width * 0.18f, size.height * 0.20f),
            )
            drawCircle(
                color = palette.horizon.copy(alpha = 0.13f),
                radius = size.minDimension * 0.46f,
                center = Offset(size.width * 0.88f, size.height * 0.58f),
            )
            drawCircle(
                color = palette.glow.copy(alpha = 0.10f),
                radius = size.minDimension * 0.28f,
                center = Offset(size.width * 0.68f, size.height * 0.22f),
            )
        }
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
            .playerMotionArtwork(artworkIdentity, cornerRadius, needsImage = artworkModel != null)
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
                    model = rememberPlayerArtworkRequest(artworkModel, artworkIdentity),
                    onState = rememberPlayerArtworkObserver(artworkIdentity),
                    contentDescription = "${metadataTitleLabel(song.title)}封面",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StandardPlayerProgress(
    state: PlayerUiState,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seekDraft = rememberPlayerSeekDraft(state)
    val displayPositionMs = seekDraft.displayedPositionMs(state)
    val seekInteraction = remember { MutableInteractionSource() }
    val isDragged by seekInteraction.collectIsDraggedAsState()
    val isPressed by seekInteraction.collectIsPressedAsState()
    val progressFraction = if (state.durationMs > 0L) {
        (displayPositionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    LaunchedEffect(seekInteraction) {
        seekInteraction.interactions.collect { if (it is DragInteraction.Cancel) seekDraft.cancel() }
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        Text(
            text = formatPlayerTime(displayPositionMs),
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
        Slider(
            interactionSource = seekInteraction,
            value = progressFraction,
            onValueChange = { progress ->
                seekDraft.preview(state, progress)
            },
            onValueChangeFinished = { seekDraft.finish(state)?.let(onSeek) },
            enabled = state.durationMs > 0L,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color(0xFF00B2FE),
                inactiveTrackColor = Color(0x99D9E3ED),
            ),
            thumb = {
                Box(
                    modifier = Modifier.size(22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    SoftSeekOrbThumb(
                        pressed = isDragged || isPressed,
                        enabled = state.durationMs > 0L,
                        orbSize = 15.dp,
                        modifier = Modifier.size(22.dp),
                    )
                }
            },
            track = {
                SoftSeekTrack(
                    fraction = progressFraction,
                    enabled = state.durationMs > 0L,
                    trackHeight = 4.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp),
                )
            },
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
    val interactionSource = remember { MutableInteractionSource() }
    val pillShape = RoundedCornerShape(KcpRadii.pill)
    SoftRaisedBox(
        shape = pillShape,
        level = SoftMaterialLevel.ControlPill,
        interactionSource = interactionSource,
        translucentOverlay = true,
        modifier = modifier
            .padding(top = 8.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onComments,
            )
            .semantics { contentDescription = "评论" },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val chevronColor = Color(0xD964748B)
            Canvas(modifier = Modifier.size(width = 10.dp, height = 6.dp)) {
                val path = Path().apply {
                    moveTo(0f, size.height)
                    lineTo(size.width / 2f, 0f)
                    lineTo(size.width, size.height)
                }
                drawPath(
                    path = path,
                    color = chevronColor,
                    style = Stroke(
                        width = 1.6.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
            Text(
                text = "评论",
                style = androidx.compose.material3.MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = chevronColor,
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
    val interactionSource = remember { MutableInteractionSource() }
    val isTransportSecondary = icon == StandardPlayerIcon.Previous || icon == StandardPlayerIcon.Next
    val shellLevel = when {
        prominent -> SoftMaterialLevel.PlayerPrimaryCircle
        isTransportSecondary -> SoftMaterialLevel.PlayerSecondaryCircle
        else -> SoftMaterialLevel.ControlCircle
    }
    val shellSize = when {
        prominent -> 70.dp
        isTransportSecondary -> 48.dp
        else -> 40.dp
    }
    val iconSize = when {
        prominent -> 32.dp
        isTransportSecondary -> 24.dp
        else -> 22.dp
    }

    IconButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .size(if (prominent) 72.dp else 56.dp)
            .alpha(if (enabled) 1f else 0.34f)
            .semantics {
                this.contentDescription = contentDescription
                selectedState?.let { this.selected = it }
                stateDescription?.let { this.stateDescription = it }
            },
    ) {
        SoftRaisedBox(
            shape = CircleShape,
            level = shellLevel,
            interactionSource = interactionSource,
            translucentOverlay = true,
            modifier = Modifier.size(shellSize),
            contentAlignment = Alignment.Center,
        ) {
            StandardPlayerIconGraphic(
                icon = icon,
                playbackMode = playbackMode,
                selected = selectedState == true,
                modifier = Modifier.size(iconSize),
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
    buttonSize: Dp = 44.dp,
) {
    val interactionSource = remember { MutableInteractionSource() }
    SoftRaisedBox(
        shape = CircleShape,
        level = SoftMaterialLevel.ControlCircle,
        interactionSource = interactionSource,
        translucentOverlay = true,
        modifier = modifier.size(buttonSize),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(
            onClick = onClick,
            interactionSource = interactionSource,
            modifier = Modifier
                .fillMaxSize()
                .semantics { this.contentDescription = contentDescription },
        ) {
            KcpIcon(
                graphic = graphic,
                tint = if (graphic == KcpIconGraphic.More) Color(0xFF64748B) else Color(0xFF111827),
                modifier = Modifier.size(20.dp),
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

private class PlayerDismissPointerSession { var releasedNormally = false }

/** Two-anchor Player drag. Scroll children consume first; only their remaining downward delta reaches this state. */
@Composable
internal fun Modifier.broadPlayerDismissGesture(onDismiss: () -> Unit): Modifier {
    val currentDismiss by rememberUpdatedState(onDismiss)
    val motion = LocalPlayerMotion.current.takeIf { LocalPlayerMotionTarget.current }
    val useExternalMotion = motion?.state?.ready == true
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismissState = remember { PlayerDismissDragState() }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    val dragInteractions = remember { MutableInteractionSource() }
    val pointerSession = remember { PlayerDismissPointerSession() }
    val observeMotionEvent = remember(pointerSession) {
        { event: MotionEvent ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL -> pointerSession.releasedNormally = false
                MotionEvent.ACTION_UP -> pointerSession.releasedNormally = true
                else -> Unit
            }
        }
    }
    LaunchedEffect(dragInteractions, motion) {
        dragInteractions.interactions.collect { interaction ->
            if (interaction is DragInteraction.Cancel) {
                settleJob?.cancel()
                motion?.state?.cancelDrag()
                dismissState.snapTo(PlayerDismissAnchor.Expanded)
            }
        }
    }
    DisposableEffect(motion) {
        onDispose { settleJob?.cancel(); motion?.state?.cancelDrag() }
    }
    val minimumVelocityPx = with(density) {
        PlayerDismissGestureContract.minimumDownwardVelocityDpPerSecond.dp.toPx()
    }
    val minimumFlingTravelPx = with(density) {
        PlayerDismissGestureContract.minimumFlingDistanceDp.dp.toPx()
    }

    fun settle(velocityYPxPerSecond: Float) {
        settleJob?.cancel()
        if (!pointerSession.releasedNormally) {
            motion?.state?.cancelDrag()
            dismissState.snapTo(PlayerDismissAnchor.Expanded)
            return
        }
        if (useExternalMotion) {
            if (motion!!.state.release(velocityYPxPerSecond, minimumVelocityPx, minimumFlingTravelPx)) currentDismiss()
            return
        }
        val target = dismissState.targetAnchor(
            velocityYPxPerSecond = velocityYPxPerSecond,
            minimumVelocityPxPerSecond = minimumVelocityPx,
            minimumFlingTravelPx = minimumFlingTravelPx,
        )
        if (target == PlayerDismissAnchor.Dismissed) {
            currentDismiss()
            return
        }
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
        if (useExternalMotion) {
            if (!motion!!.state.dragging) motion.captureFullFrame()
            motion.state.dragBy(deltaPx)
        } else dismissState.dragBy(deltaPx)
    }
    val childFirstConnection = remember(dismissState, motion, useExternalMotion, minimumVelocityPx, minimumFlingTravelPx) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                settleJob?.cancel()
                val consumedY = if (useExternalMotion) {
                    if (available.y > 0f || motion!!.state.dragging) {
                        if (!motion!!.state.dragging) motion.captureFullFrame()
                        motion.state.dragBy(available.y)
                    } else 0f
                } else dismissState.consumeRemainingDownwardDelta(available.y)
                return Offset(x = 0f, y = consumedY)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (useExternalMotion) {
                    if (!motion!!.state.dragging) return Velocity.Zero
                } else if (dismissState.offsetPx <= 0f) return Velocity.Zero
                settle(available.y)
                return if (available.y > 0f) Velocity(0f, available.y) else Velocity.Zero
            }
        }
    }

    return this
        .onSizeChanged { dismissState.updateDismissedOffset(it.height) }
        .offset { IntOffset(0, if (useExternalMotion) 0 else dismissState.offsetPx.roundToInt()) }
        // Observe real Android UP without consuming it. Scrollable also calls post-fling after CANCEL.
        .motionEventSpy(observeMotionEvent)
        .nestedScroll(childFirstConnection)
        .draggable(
            state = directDragState,
            orientation = Orientation.Vertical,
            interactionSource = dragInteractions,
            onDragStarted = {
                settleJob?.cancel()
                if (useExternalMotion) { motion!!.captureFullFrame(); motion.state.startDrag() }
            },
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
    val iconColor = when (icon) {
        StandardPlayerIcon.Previous, StandardPlayerIcon.Next -> Color(0xFF111827)
        StandardPlayerIcon.Repeat -> if (playbackMode != PlaybackMode.Sequential) Color(0xFF00B2FE) else Color(0xFF64748B)
        StandardPlayerIcon.Queue -> Color(0xFF64748B)
        StandardPlayerIcon.Favorite -> if (selected) Color(0xFF00B2FE) else Color(0xFF0F172A)
        StandardPlayerIcon.Play, StandardPlayerIcon.Pause -> Color(0xFF00A8F5)
    }
    val accentColor = Color(0xFF00A8F5)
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
                    drawLine(iconColor, Offset(w * 0.22f, h * 0.31f), Offset(w * 0.76f, h * 0.31f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.76f, h * 0.31f), Offset(w * 0.65f, h * 0.20f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.76f, h * 0.31f), Offset(w * 0.65f, h * 0.42f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.78f, h * 0.69f), Offset(w * 0.24f, h * 0.69f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.24f, h * 0.69f), Offset(w * 0.35f, h * 0.58f), strokeWidth, StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.24f, h * 0.69f), Offset(w * 0.35f, h * 0.80f), strokeWidth, StrokeCap.Round)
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
                style = androidx.compose.material3.MaterialTheme.typography.labelLarge.copy(
                    fontSize = 9.sp,
                    lineHeight = 9.sp,
                ),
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

@Composable
fun LyricsDisplayControl(
    capabilities: LyricsDisplayCapabilities,
    currentMode: LyricsDisplayMode,
    onToggle: (LyricsDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val showTranslation = capabilities.translation
    val showRomanization = capabilities.romanization
    if (!showTranslation && !showRomanization) return

    SoftRaisedBox(
        shape = RoundedCornerShape(20.dp),
        level = SoftMaterialLevel.ControlPill,
        translucentOverlay = true,
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(42.dp),
        ) {
            if (showRomanization) {
                val isRomActive = currentMode == LyricsDisplayMode.ROMANIZATION
                Box(
                    modifier = Modifier
                        .size(width = 42.dp, height = 38.dp)
                        .clip(
                            if (showTranslation) RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                            else RoundedCornerShape(20.dp)
                        )
                        .background(if (isRomActive) Color(0x2600A8FF) else Color.Transparent)
                        .clickable { onToggle(LyricsDisplayMode.ROMANIZATION) }
                        .semantics {
                            contentDescription = if (isRomActive) "取消音译歌词" else "显示音译歌词"
                            selected = isRomActive
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "音",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = if (isRomActive) Color(0xFF00A8FF) else Color(0xFF64748B),
                    )
                }
            }

            if (showRomanization && showTranslation) {
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(1.dp)
                        .background(Color(0x99BFD1E5)),
                )
            }

            if (showTranslation) {
                val isTransActive = currentMode == LyricsDisplayMode.TRANSLATION
                Box(
                    modifier = Modifier
                        .size(width = 42.dp, height = 38.dp)
                        .clip(
                            if (showRomanization) RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
                            else RoundedCornerShape(20.dp)
                        )
                        .background(if (isTransActive) Color(0x2600A8FF) else Color.Transparent)
                        .clickable { onToggle(LyricsDisplayMode.TRANSLATION) }
                        .semantics {
                            contentDescription = if (isTransActive) "取消翻译歌词" else "显示翻译歌词"
                            selected = isTransActive
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "译",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = if (isTransActive) Color(0xFF00A8FF) else Color(0xFF64748B),
                    )
                }
            }
        }
    }
}
