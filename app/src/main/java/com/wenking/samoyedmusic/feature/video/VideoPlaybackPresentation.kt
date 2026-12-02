package com.wenking.samoyedmusic.feature.video

import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftSeekOrbThumb
import com.wenking.samoyedmusic.core.design.SoftSeekTrack
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import kotlinx.coroutines.delay

internal const val VIDEO_PLAYBACK_CONTROLS_AUTO_HIDE_MS = 2_800L
internal const val VIDEO_PLAYBACK_DEFAULT_ASPECT_RATIO = 16f / 9f

/** Animate route chrome without transforming a live SurfaceView between navigation hosts. */
@Composable
internal fun Modifier.videoRouteChromeEntrance(): Modifier {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val reveal by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "videoRouteChrome",
    )
    val offset = with(LocalDensity.current) { 10.dp.toPx() }
    return graphicsLayer {
        alpha = .86f + .14f * reveal
        translationY = (1f - reveal) * offset
    }
}


internal fun shouldAutoHideVideoControls(
    phase: VideoPlaybackPhase,
    userPlayIntent: Boolean,
): Boolean = phase == VideoPlaybackPhase.Playing && userPlayIntent

internal fun shouldRunVideoControlsAutoHideTimer(
    phase: VideoPlaybackPhase,
    userPlayIntent: Boolean,
    controlsVisible: Boolean,
    timelineInteractionActive: Boolean,
): Boolean =
    controlsVisible &&
        !timelineInteractionActive &&
        shouldAutoHideVideoControls(phase, userPlayIntent)

internal fun videoPlaybackTransportEnabled(
    prepared: Boolean,
    hasFailure: Boolean,
    phase: VideoPlaybackPhase,
): Boolean =
    prepared &&
        !hasFailure &&
        phase != VideoPlaybackPhase.ResolvingSource &&
        phase != VideoPlaybackPhase.Ended

internal class VideoPlaybackTimelineDragState {
    private var dragPositionMs by mutableStateOf<Long?>(null)

    fun displayedPosition(ownerPositionMs: Long): Long = dragPositionMs ?: ownerPositionMs

    fun onDragValue(positionMs: Long) {
        dragPositionMs = positionMs
    }

    fun finishDrag() {
        dragPositionMs = null
    }
}

internal class VideoPlaybackControlsVisibilityState {
    var controlsVisible by mutableStateOf(true)
        private set
    var interactionEpoch by mutableStateOf(0L)
        private set
    var timelineInteractionActive by mutableStateOf(false)
        private set

    fun restartInactivity() {
        controlsVisible = true
        interactionEpoch += 1L
    }

    fun hide() {
        controlsVisible = false
    }

    fun onBareFrameTap(phase: VideoPlaybackPhase, userPlayIntent: Boolean) {
        when {
            timelineInteractionActive -> restartInactivity()
            shouldAutoHideVideoControls(phase, userPlayIntent) && controlsVisible -> hide()
            shouldAutoHideVideoControls(phase, userPlayIntent) -> restartInactivity()
            else -> controlsVisible = true
        }
    }

    fun onTimelineInteractionActiveChanged(active: Boolean) {
        if (timelineInteractionActive == active) return
        timelineInteractionActive = active
        restartInactivity()
    }
}

@Composable
internal fun rememberVideoPlaybackControlsVisibility(
    phase: VideoPlaybackPhase,
    userPlayIntent: Boolean,
): VideoPlaybackControlsVisibilityState {
    val visibility = remember { VideoPlaybackControlsVisibilityState() }
    LaunchedEffect(
        visibility.controlsVisible,
        phase,
        userPlayIntent,
        visibility.interactionEpoch,
        visibility.timelineInteractionActive,
    ) {
        if (
            shouldRunVideoControlsAutoHideTimer(
                phase = phase,
                userPlayIntent = userPlayIntent,
                controlsVisible = visibility.controlsVisible,
                timelineInteractionActive = visibility.timelineInteractionActive,
            )
        ) {
            delay(VIDEO_PLAYBACK_CONTROLS_AUTO_HIDE_MS)
            visibility.hide()
        }
    }
    return visibility
}

@Composable
internal fun VideoPlaybackFramePresentation(
    positionMs: Long,
    durationMs: Long?,
    phase: VideoPlaybackPhase,
    userPlayIntent: Boolean,
    transportEnabled: Boolean,
    aspectRatio: Float,
    showTransport: Boolean,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onFullscreen: () -> Unit,
    surface: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val shape = RoundedCornerShape(KcpRadii.lg)
    val visibility = rememberVideoPlaybackControlsVisibility(phase, userPlayIntent)
    val forceControlsVisible = !shouldAutoHideVideoControls(phase, userPlayIntent)
    Box(
        modifier
            .shadow(
                elevation = 6.dp,
                shape = shape,
                spotColor = Color(0x1A0D1A33),
                ambientColor = Color(0x0F0D1A33),
            )
            .clip(shape)
            .background(Color(0xFF0F141F))
            .clickable {
                visibility.onBareFrameTap(phase, userPlayIntent)
            }.semantics { contentDescription = "视频播放区域" },
    ) {
        VideoPlaybackAspectSurface(
            aspectRatio = aspectRatio,
            modifier = Modifier.matchParentSize(),
            surface = surface,
        )
        overlay()
        AnimatedVisibility(
            visible = showTransport && (visibility.controlsVisible || forceControlsVisible),
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 7 },
            exit = fadeOut(tween(115)),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            Box(Modifier.fillMaxWidth().height(104.dp)) {
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .82f))),
                    ),
                )
                VideoPlaybackFrameControls(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    userPlayIntent = userPlayIntent,
                    transportEnabled = transportEnabled,
                    onPlay = {
                        visibility.restartInactivity()
                        onPlay()
                    },
                    onPause = {
                        visibility.restartInactivity()
                        onPause()
                    },
                    onSeek = { target ->
                        visibility.restartInactivity()
                        onSeek(target)
                    },
                    onFullscreen = {
                        visibility.restartInactivity()
                        onFullscreen()
                    },
                    onTimelineInteractionActiveChanged = visibility::onTimelineInteractionActiveChanged,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .padding(horizontal = KcpSpacing.sm, vertical = KcpSpacing.sm),
                )
            }
        }
    }
}

@Composable
internal fun VideoPlaybackFullscreenPresentation(
    title: String,
    subtitle: String?,
    positionMs: Long,
    durationMs: Long?,
    phase: VideoPlaybackPhase,
    userPlayIntent: Boolean,
    transportEnabled: Boolean,
    aspectRatio: Float,
    showTransport: Boolean,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onSeek: (Long) -> Unit,
    surface: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    topActions: @Composable RowScope.(() -> Unit) -> Unit = {},
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val visibility = rememberVideoPlaybackControlsVisibility(phase, userPlayIntent)
    val forceControlsVisible = !shouldAutoHideVideoControls(phase, userPlayIntent)
    Box(
        modifier.fillMaxSize().background(Color.Black).clickable {
            visibility.onBareFrameTap(phase, userPlayIntent)
        }.semantics { contentDescription = "视频播放区域" },
    ) {
        VideoPlaybackAspectSurface(
            aspectRatio = aspectRatio,
            modifier = Modifier.matchParentSize(),
            surface = surface,
        )
        AnimatedVisibility(
            visible = visibility.controlsVisible || forceControlsVisible,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 35 },
            exit = fadeOut(tween(115)),
            modifier = Modifier.matchParentSize(),
        ) {
            VideoPlaybackFullscreenChrome(
                title = title,
                subtitle = subtitle,
                positionMs = positionMs,
                durationMs = durationMs,
                userPlayIntent = userPlayIntent,
                transportEnabled = transportEnabled,
                showTransport = showTransport,
                onBack = onBack,
                onPlayPause = {
                    visibility.restartInactivity()
                    if (userPlayIntent) onPause() else onPlay()
                },
                onSeek = { target ->
                    visibility.restartInactivity()
                    onSeek(target)
                },
                onTimelineInteractionActiveChanged = visibility::onTimelineInteractionActiveChanged,
                topActions = topActions,
                restartControlsInactivity = visibility::restartInactivity,
                modifier = Modifier.matchParentSize(),
            )
        }
        overlay()
    }
}

@Composable
internal fun VideoPlaybackFrameControls(
    positionMs: Long,
    durationMs: Long?,
    userPlayIntent: Boolean,
    transportEnabled: Boolean,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    onTimelineInteractionActiveChanged: (Boolean) -> Unit = {},
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        VideoPlaybackPlayPauseAction(
            userPlayIntent = userPlayIntent,
            enabled = transportEnabled,
            onPlayPause = if (userPlayIntent) onPause else onPlay,
        )
        Spacer(Modifier.width(KcpSpacing.xs))
        VideoPlaybackTimeline(
            positionMs = positionMs,
            durationMs = durationMs,
            transportEnabled = transportEnabled,
            onSeek = onSeek,
            modifier = Modifier.weight(1f),
            tint = Color.White,
            onInteractionActiveChanged = onTimelineInteractionActiveChanged,
        )
        Spacer(Modifier.width(KcpSpacing.xs))
        Box(
            Modifier.size(44.dp).clickable(role = Role.Button, onClick = onFullscreen)
                .semantics { role = Role.Button; contentDescription = "进入全屏" },
            contentAlignment = Alignment.Center,
        ) {
            Text("⛶", color = Color.White, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoPlaybackTimeline(
    positionMs: Long,
    durationMs: Long?,
    transportEnabled: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier,
    tint: Color,
    onInteractionActiveChanged: (Boolean) -> Unit = {},
) {
    val duration = durationMs?.coerceAtLeast(0L)
    val current = duration?.let { positionMs.coerceIn(0L, it) } ?: positionMs.coerceAtLeast(0L)
    val dragState = remember(duration) { VideoPlaybackTimelineDragState() }
    val sliderInteractionSource = remember(duration) { MutableInteractionSource() }
    val sliderDragging by sliderInteractionSource.collectIsDraggedAsState()
    val sliderPressed by sliderInteractionSource.collectIsPressedAsState()
    LaunchedEffect(sliderDragging) {
        onInteractionActiveChanged(sliderDragging)
    }
    val timeLabel: @Composable (Long) -> Unit = { time ->
        Text(
            formatVideoPlaybackTime(time), color = tint, style = MaterialTheme.typography.bodyMedium,
            maxLines = 1, softWrap = false,
        )
    }
    val progress: @Composable (Modifier) -> Unit = { sliderModifier ->
        if (duration != null) {
            val displayedSliderPosition = dragState.displayedPosition(current).coerceIn(0L, duration)
            Slider(
                value = displayedSliderPosition.toFloat(),
                onValueChange = {
                    val target = it.toLong().coerceIn(0L, duration)
                    dragState.onDragValue(target)
                    onSeek(target)
                },
                onValueChangeFinished = dragState::finishDrag,
                valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                enabled = transportEnabled,
                interactionSource = sliderInteractionSource,
                modifier = sliderModifier.semantics { contentDescription = "视频播放进度" },
                thumb = {
                    // Retain the old 44dp thumb slot; only its visible material changes.
                    Box(Modifier.size(width = 22.dp, height = 44.dp), contentAlignment = Alignment.Center) {
                        SoftSeekOrbThumb(
                            pressed = sliderDragging || sliderPressed,
                            enabled = transportEnabled,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                track = {
                    SoftSeekTrack(
                        fraction = displayedSliderPosition.toFloat() / duration.coerceAtLeast(1L).toFloat(),
                        enabled = transportEnabled,
                        inactiveColor = tint.copy(alpha = .35f),
                        modifier = Modifier.fillMaxWidth().height(10.dp),
                    )
                },
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = KcpTheme.colors.accent,
                    inactiveTrackColor = tint.copy(alpha = .35f),
                ),
            )
        }
    }
    BoxWithConstraints(modifier) {
        // On a Phone the frame's two actions leave little horizontal space for
        // the timeline. Give the slider its own row rather than squeezing time.
        val stacked = duration != null && maxWidth < 320.dp * LocalDensity.current.fontScale
        if (stacked) {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    timeLabel(current)
                    timeLabel(requireNotNull(duration))
                }
                progress(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                timeLabel(current)
                if (duration != null) {
                    Spacer(Modifier.width(KcpSpacing.sm))
                    progress(Modifier.weight(1f))
                    Spacer(Modifier.width(KcpSpacing.sm))
                    timeLabel(duration)
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun VideoPlaybackFullscreenChrome(
    title: String,
    subtitle: String?,
    positionMs: Long,
    durationMs: Long?,
    userPlayIntent: Boolean,
    transportEnabled: Boolean,
    showTransport: Boolean,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onTimelineInteractionActiveChanged: (Boolean) -> Unit = {},
    topActions: @Composable RowScope.(() -> Unit) -> Unit = {},
    restartControlsInactivity: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Box(modifier.safeDrawingPadding()) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(132.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .72f), Color.Transparent))),
        )
        Row(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(KcpSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VideoFullscreenCircleAction(LibraryIconGraphic.Back, "退出全屏", onBack)
            Spacer(Modifier.width(KcpSpacing.sm))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.takeIf(String::isNotBlank)?.let { label ->
                    Text(
                        label,
                        color = Color.White.copy(alpha = .78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(KcpSpacing.sm))
            topActions(restartControlsInactivity)
        }
        if (showTransport) {
            VideoGlassCenterPlayPauseButton(
                userPlayIntent = userPlayIntent,
                transportEnabled = transportEnabled,
                onPlayPause = onPlayPause,
                modifier = Modifier.align(Alignment.Center),
            )
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(128.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .78f)))),
            )
            VideoPlaybackTimeline(
                positionMs = positionMs,
                durationMs = durationMs,
                transportEnabled = transportEnabled,
                onSeek = onSeek,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(horizontal = KcpSpacing.xxl, vertical = KcpSpacing.lg),
                tint = Color.White,
                onInteractionActiveChanged = onTimelineInteractionActiveChanged,
            )
        }
    }
}

@Composable
internal fun VideoFullscreenCircleAction(
    graphic: LibraryIconGraphic,
    contentDescription: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .background(if (selected) KcpTheme.colors.accent.copy(alpha = .32f) else Color.White.copy(alpha = .12f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { role = Role.Button; this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        LibraryIcon(graphic, if (selected && graphic == LibraryIconGraphic.EmptyCollection) Color(0xFFE84C64) else Color.White, Modifier.size(22.dp))
    }
}

@Composable
internal fun VideoPlaybackAspectSurface(
    aspectRatio: Float,
    modifier: Modifier = Modifier,
    surface: @Composable (Modifier) -> Unit,
) {
    val safeAspectRatio = aspectRatio.takeIf { it > 0f } ?: VIDEO_PLAYBACK_DEFAULT_ASPECT_RATIO
    BoxWithConstraints(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        val windowAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else safeAspectRatio
        val surfaceModifier = if (windowAspect >= safeAspectRatio) {
            Modifier.fillMaxHeight().aspectRatio(safeAspectRatio)
        } else {
            Modifier.fillMaxWidth().aspectRatio(safeAspectRatio)
        }
        surface(surfaceModifier)
    }
}

@Composable
private fun VideoPlaybackPlayPauseAction(
    userPlayIntent: Boolean,
    enabled: Boolean,
    onPlayPause: () -> Unit,
) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = .24f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onPlayPause)
            .semantics {
                role = Role.Button
                contentDescription = if (userPlayIntent) "暂停视频" else "播放视频"
            },
        contentAlignment = Alignment.Center,
    ) {
        LibraryIcon(
            if (userPlayIntent) LibraryIconGraphic.Pause else LibraryIconGraphic.Play,
            Color.White.copy(alpha = if (enabled) 1f else .48f),
            Modifier.size(26.dp),
        )
    }
}

internal fun formatVideoPlaybackTime(positionMs: Long): String {
    val totalSeconds = positionMs.coerceAtLeast(0L) / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

@Composable
internal fun VideoPlaybackSurface(owner: VideoPlaybackSessionOwner, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val surfaceView = remember(context) { SurfaceView(context) }
    DisposableEffect(owner, surfaceView) {
        owner.attachVideoSurface(surfaceView)
        onDispose { owner.detachVideoSurface(surfaceView) }
    }
    AndroidView(factory = { surfaceView }, modifier = modifier)
}
