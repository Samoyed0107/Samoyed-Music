package com.wenking.samoyedmusic.feature.video

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductOwner
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductProgress
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductState
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionChooser
import java.util.Locale
import kotlinx.coroutines.delay

data class RemoteVideoRouteRequest(
    val videoRef: RemoteCatalogRef,
    val relationSongRef: RemoteCatalogRef?,
)

fun parseRemoteVideoRouteRequest(
    videoRefCanonicalId: String?,
    relationSongRefCanonicalId: String?,
): RemoteVideoRouteRequest? {
    val videoRef = videoRefCanonicalId
        ?.let(RemoteCatalogRef::parseCanonicalId)
        ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Video }
        ?: return null
    val songRef = if (relationSongRefCanonicalId == null) {
        null
    } else {
        relationSongRefCanonicalId
            .let(RemoteCatalogRef::parseCanonicalId)
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
            ?: return null
    }
    return RemoteVideoRouteRequest(videoRef = videoRef, relationSongRef = songRef)
}

sealed interface RemoteVideoEntryResolution {
    data class Ready(
        val video: Video,
        val renditions: List<VideoRendition>,
    ) : RemoteVideoEntryResolution

    data class Failure(val error: RemoteDataError) : RemoteVideoEntryResolution
    data object Unavailable : RemoteVideoEntryResolution
}

suspend fun resolveRemoteVideoEntry(
    request: RemoteVideoRouteRequest,
    repository: VideoRelationRepository,
): RemoteVideoEntryResolution {
    val songRef = request.relationSongRef ?: return RemoteVideoEntryResolution.Unavailable
    return when (val result = repository.loadRelations(listOf(songRef))) {
        is RemoteDataResult.Failure -> RemoteVideoEntryResolution.Failure(result.error)
        is RemoteDataResult.Success -> {
            val batch = result.value
            val exactRelation = batch.relationsFor(songRef)
                .firstOrNull { relation -> relation.videoRef == request.videoRef }
                ?: return RemoteVideoEntryResolution.Unavailable
            val video = batch.videoFor(exactRelation.videoRef) ?: return RemoteVideoEntryResolution.Unavailable
            RemoteVideoEntryResolution.Ready(
                video = video,
                renditions = batch.renditionsFor(exactRelation.videoRef),
            )
        }
    }
}

@Composable
fun RemoteSingleVideoPlaybackScreen(
    request: RemoteVideoRouteRequest?,
    owner: VideoPlaybackSessionOwner,
    downloadOwner: VideoDownloadProductOwner,
    relationRepository: VideoRelationRepository,
    onBack: () -> Unit,
    onFullscreen: () -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    onShare: () -> Unit,
    onVideoDownloadScheduled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var resolution by remember(request) { mutableStateOf<RemoteVideoEntryResolution?>(null) }
    LaunchedEffect(request, relationRepository, owner) {
        resolution = when {
            request == null -> RemoteVideoEntryResolution.Unavailable
            owner.state.video?.remoteRef == request.videoRef -> RemoteVideoEntryResolution.Ready(
                video = requireNotNull(owner.state.video),
                renditions = owner.state.availableRenditions,
            )
            else -> resolveRemoteVideoEntry(request, relationRepository)
        }
    }
    val ready = resolution as? RemoteVideoEntryResolution.Ready
    LaunchedEffect(ready?.video?.remoteRef, ready?.renditions) {
        ready?.takeIf { owner.state.video?.remoteRef != it.video.remoteRef }
            ?.let {
                owner.open(
                    it.video,
                    it.renditions,
                    autoPlay = true,
                    relationSongRef = request?.relationSongRef,
                )
            }
    }
    LaunchedEffect(ready?.video?.remoteRef, request?.relationSongRef, downloadOwner) {
        ready?.let { downloadOwner.open(it.video, request?.relationSongRef).join() }
    }
    DisposableEffect(owner) {
        owner.enterSingle()
        onDispose { }
    }

    val displayVideo = ready?.video ?: owner.state.video?.takeIf { it.remoteRef == request?.videoRef }
    KcpPage(modifier, KcpContentLane.Default) {
        Column(
            modifier = Modifier.fillMaxSize().padding(vertical = KcpSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            LibraryCircleAction(
                graphic = LibraryIconGraphic.Back,
                contentDescription = "返回",
                onClick = onBack,
                glass = false,
            )
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val preferredFrameHeight = maxWidth / REMOTE_VIDEO_ASPECT_RATIO
                val verticalBudget = maxHeight * 0.70f
                val frameHeight = minOf(preferredFrameHeight, verticalBudget)
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
                ) {
                    RemoteVideoPlayerFrame(
                        owner = owner,
                        resolution = resolution,
                        displayVideo = displayVideo,
                        onFullscreen = onFullscreen,
                        modifier = Modifier.fillMaxWidth().height(frameHeight),
                    )
                    if (displayVideo != null) {
                        val downloadAction = compactDownloadAction(downloadOwner.state.phase)
                        RemoteVideoMetadataActions(
                            video = displayVideo,
                            isFavorite = isFavorite,
                            onFavoriteToggle = onFavoriteToggle,
                            downloadLabel = downloadAction.label,
                            downloadEnabled = downloadAction.enabled,
                            onDownload = {
                                if (downloadOwner.state.phase == VideoDownloadProductPhase.Available) {
                                    downloadOwner.download(onVideoDownloadScheduled)
                                }
                            },
                            onShare = onShare,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (downloadOwner.state.phase == VideoDownloadProductPhase.ChoosingRendition) {
                            VideoDownloadRenditionChooser(
                                options = downloadOwner.state.options,
                                onSelect = { downloadOwner.selectRendition(it, onVideoDownloadScheduled) },
                                onDismiss = downloadOwner::dismissRenditionChooser,
                            )
                        }
                        RemoteVideoDownloadStatusSurface(
                            state = downloadOwner.state,
                            onPause = { downloadOwner.pause() },
                            onResume = { downloadOwner.resume() },
                            onRetryStart = { downloadOwner.retryStart(onVideoDownloadScheduled) },
                            onCancel = { downloadOwner.cancel() },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RemoteFullscreenVideoPlaybackScreen(
    owner: VideoPlaybackSessionOwner,
    onBack: () -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(owner) {
        owner.enterFullscreen()
        onDispose { owner.enterSingle() }
    }
    var controlsVisible by remember(owner) { mutableStateOf(true) }
    var controlsInteractionEpoch by remember(owner) { mutableStateOf(0L) }
    var timelineInteractionActive by remember(owner) { mutableStateOf(false) }
    val state = owner.state
    val forceControlsVisible = !shouldAutoHideRemoteVideoControls(state.phase, state.userPlayIntent)
    val restartControlsInactivity = {
        controlsVisible = true
        controlsInteractionEpoch += 1L
    }
    LaunchedEffect(
        controlsVisible,
        state.phase,
        state.userPlayIntent,
        controlsInteractionEpoch,
        timelineInteractionActive,
    ) {
        if (
            shouldRunRemoteVideoControlsAutoHideTimer(
                phase = state.phase,
                userPlayIntent = state.userPlayIntent,
                controlsVisible = controlsVisible,
                timelineInteractionActive = timelineInteractionActive,
            )
        ) {
            delay(REMOTE_VIDEO_CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }
    Box(
        modifier.fillMaxSize().background(Color.Black).clickable {
            when {
                timelineInteractionActive -> restartControlsInactivity()
                shouldAutoHideRemoteVideoControls(state.phase, state.userPlayIntent) && controlsVisible ->
                    controlsVisible = false
                shouldAutoHideRemoteVideoControls(state.phase, state.userPlayIntent) -> restartControlsInactivity()
                else -> controlsVisible = true
            }
        }
            .semantics { contentDescription = "视频播放区域" },
    ) {
        val video = state.video
        if (video == null) {
            Text("该视频暂时无法播放。", color = Color.White, modifier = Modifier.align(Alignment.Center))
        } else {
            RemoteVideoAspectSurface(owner, Modifier.matchParentSize())
            if (controlsVisible || forceControlsVisible) {
                RemoteFullscreenChrome(
                    video = video,
                    state = state,
                    isFavorite = isFavorite,
                    onBack = onBack,
                    onFavoriteToggle = {
                        restartControlsInactivity()
                        onFavoriteToggle()
                    },
                    onPlayPause = {
                        restartControlsInactivity()
                        if (state.userPlayIntent) owner.pause() else owner.play()
                    },
                    onSeek = { positionMs ->
                        restartControlsInactivity()
                        owner.seekTo(positionMs)
                    },
                    onQualitySelected = { rendition ->
                        restartControlsInactivity()
                        owner.selectRendition(rendition)
                    },
                    onQualityMenuOpen = restartControlsInactivity,
                    onTimelineInteractionActiveChanged = { active ->
                        if (timelineInteractionActive != active) {
                            timelineInteractionActive = active
                            restartControlsInactivity()
                        }
                    },
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    }
}

@Composable
internal fun RemoteVideoPlayerFrame(
    owner: VideoPlaybackSessionOwner,
    resolution: RemoteVideoEntryResolution?,
    displayVideo: Video?,
    onFullscreen: () -> Unit,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(KcpRadii.lg)
    val state = owner.state
    var controlsVisible by remember(owner) { mutableStateOf(true) }
    var controlsInteractionEpoch by remember(owner) { mutableStateOf(0L) }
    var timelineInteractionActive by remember(owner) { mutableStateOf(false) }
    val forceControlsVisible = !shouldAutoHideRemoteVideoControls(state.phase, state.userPlayIntent)
    val restartControlsInactivity = {
        controlsVisible = true
        controlsInteractionEpoch += 1L
    }
    LaunchedEffect(
        controlsVisible,
        state.phase,
        state.userPlayIntent,
        controlsInteractionEpoch,
        timelineInteractionActive,
    ) {
        if (
            shouldRunRemoteVideoControlsAutoHideTimer(
                phase = state.phase,
                userPlayIntent = state.userPlayIntent,
                controlsVisible = controlsVisible,
                timelineInteractionActive = timelineInteractionActive,
            )
        ) {
            delay(REMOTE_VIDEO_CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }
    Box(
        modifier.clip(shape).background(Color(0xFF09121C)).clickable {
            when {
                timelineInteractionActive -> restartControlsInactivity()
                shouldAutoHideRemoteVideoControls(state.phase, state.userPlayIntent) && controlsVisible ->
                    controlsVisible = false
                shouldAutoHideRemoteVideoControls(state.phase, state.userPlayIntent) -> restartControlsInactivity()
                else -> controlsVisible = true
            }
        }.semantics { contentDescription = "视频播放区域" },
    ) {
        if (displayVideo != null && state.video?.remoteRef == displayVideo.remoteRef) {
            RemoteVideoAspectSurface(owner, Modifier.matchParentSize())
        }
        val resolutionFailure = when (resolution) {
            is RemoteVideoEntryResolution.Failure -> "视频加载失败"
            RemoteVideoEntryResolution.Unavailable -> "该视频暂时无法播放。"
            else -> null
        }
        val playbackFailure = state.failure?.let(::remoteVideoFailureLabel)
        val statusText = resolutionFailure ?: playbackFailure
        when {
            resolution == null || (displayVideo != null && state.phase == VideoPlaybackPhase.ResolvingSource) ->
                RemoteVideoLoadingOverlay("正在加载视频…")
            state.phase == VideoPlaybackPhase.Buffering -> RemoteVideoLoadingOverlay("缓冲中…")
            statusText != null -> Text(
                text = statusText,
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.align(Alignment.Center).padding(KcpSpacing.xl),
            )
        }
        if (displayVideo != null && (controlsVisible || forceControlsVisible)) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(104.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .82f)))),
            )
            RemoteVideoFrameControls(
                state = state,
                onPlay = {
                    restartControlsInactivity()
                    owner.play()
                },
                onPause = {
                    restartControlsInactivity()
                    owner.pause()
                },
                onSeek = { positionMs ->
                    restartControlsInactivity()
                    owner.seekTo(positionMs)
                },
                onFullscreen = {
                    restartControlsInactivity()
                    onFullscreen()
                },
                onTimelineInteractionActiveChanged = { active ->
                    if (timelineInteractionActive != active) {
                        timelineInteractionActive = active
                        restartControlsInactivity()
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.md),
            )
        }
    }
}

@Composable
private fun RemoteVideoLoadingOverlay(label: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = Color.White)
        Spacer(Modifier.height(KcpSpacing.sm))
        Text(label, color = Color.White.copy(alpha = .86f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun RemoteVideoMetadataActions(
    video: Video,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    downloadLabel: String,
    downloadEnabled: Boolean,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val compact = maxWidth < 820.dp
        val metadata: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(KcpRadii.md))
                        .background(KcpTheme.colors.glassStrong.copy(alpha = .78f))
                        .semantics { contentDescription = "视频封面不可用：${video.title}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("MV", color = KcpTheme.colors.textSecondary, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(KcpSpacing.md))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = video.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = KcpTheme.colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(KcpSpacing.xs))
                        Text(
                            text = "MV",
                            style = MaterialTheme.typography.labelMedium,
                            color = KcpTheme.colors.accent,
                            modifier = Modifier.clip(RoundedCornerShape(KcpRadii.sm))
                                .background(KcpTheme.colors.accentSoft)
                                .padding(horizontal = KcpSpacing.xs, vertical = KcpSpacing.xxs),
                        )
                    }
                    remoteVideoArtistLabel(video)?.let { artist ->
                        Text(
                            artist,
                            style = MaterialTheme.typography.titleMedium,
                            color = KcpTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        val actions: @Composable () -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
                RemoteVideoCompactAction(
                    label = if (isFavorite) "已收藏" else "收藏",
                    contentDescription = if (isFavorite) "已收藏视频" else "收藏视频",
                    graphic = LibraryIconGraphic.EmptyCollection,
                    emphasized = isFavorite,
                    onClick = onFavoriteToggle,
                )
                RemoteVideoCompactAction(
                    label = downloadLabel,
                    contentDescription = "下载视频",
                    graphic = LibraryIconGraphic.Download,
                    enabled = downloadEnabled,
                    onClick = onDownload,
                )
                RemoteVideoCompactAction(
                    label = "分享",
                    contentDescription = "分享视频",
                    graphic = LibraryIconGraphic.Share,
                    onClick = onShare,
                )
            }
        }
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
                metadata()
                actions()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { metadata() }
                Spacer(Modifier.width(KcpSpacing.lg))
                actions()
            }
        }
    }
}

@Composable
private fun RemoteVideoCompactAction(
    label: String,
    contentDescription: String,
    graphic: LibraryIconGraphic,
    onClick: () -> Unit,
    enabled: Boolean = true,
    emphasized: Boolean = false,
) {
    val foreground = when {
        !enabled -> KcpTheme.colors.textSecondary.copy(alpha = .52f)
        emphasized -> KcpTheme.colors.accent
        else -> KcpTheme.colors.textPrimary
    }
    Row(
        modifier = Modifier.height(44.dp).clip(RoundedCornerShape(KcpRadii.md))
            .background(if (emphasized) KcpTheme.colors.accentSoft else KcpTheme.colors.glassStrong.copy(alpha = .74f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            }
            .padding(horizontal = KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        LibraryIcon(graphic, foreground, Modifier.size(19.dp))
        Text(label, color = foreground, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun RemoteVideoFrameControls(
    state: VideoPlaybackSessionState,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    onTimelineInteractionActiveChanged: (Boolean) -> Unit = {},
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        RemoteVideoPlayPauseAction(
            state = state,
            onPlayPause = if (state.userPlayIntent) onPause else onPlay,
        )
        Spacer(Modifier.width(KcpSpacing.md))
        RemoteVideoTimeline(
            state,
            onSeek,
            Modifier.weight(1f),
            Color.White,
            onInteractionActiveChanged = onTimelineInteractionActiveChanged,
        )
        Spacer(Modifier.width(KcpSpacing.md))
        Box(
            Modifier.size(44.dp).clickable(role = Role.Button, onClick = onFullscreen)
                .semantics { role = Role.Button; contentDescription = "进入全屏" },
            contentAlignment = Alignment.Center,
        ) {
            Text("⛶", color = Color.White, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun RemoteVideoPlayPauseAction(state: VideoPlaybackSessionState, onPlayPause: () -> Unit) {
    val enabled = isRemoteVideoTransportActionEnabled(state)
    val playingIntent = state.userPlayIntent
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = .24f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onPlayPause)
            .semantics {
                role = Role.Button
                contentDescription = if (playingIntent) "暂停视频" else "播放视频"
            },
        contentAlignment = Alignment.Center,
    ) {
        LibraryIcon(
            if (playingIntent) LibraryIconGraphic.Pause else LibraryIconGraphic.Play,
            Color.White.copy(alpha = if (enabled) 1f else .48f),
            Modifier.size(26.dp),
        )
    }
}

internal class RemoteVideoTimelineDragState {
    private var dragPositionMs by mutableStateOf<Long?>(null)

    fun displayedPosition(ownerPositionMs: Long): Long = dragPositionMs ?: ownerPositionMs

    fun onDragValue(positionMs: Long) {
        dragPositionMs = positionMs
    }

    fun finishDrag() {
        dragPositionMs = null
    }
}

@Composable
internal fun RemoteVideoTimeline(
    state: VideoPlaybackSessionState,
    onSeek: (Long) -> Unit,
    modifier: Modifier,
    tint: Color,
    onInteractionActiveChanged: (Boolean) -> Unit = {},
) {
    val duration = state.video?.durationMs
    val current = duration?.let { state.positionMs.coerceIn(0L, it) } ?: state.positionMs.coerceAtLeast(0L)
    val dragState = remember(duration) { RemoteVideoTimelineDragState() }
    val sliderInteractionSource = remember(duration) { MutableInteractionSource() }
    val sliderDragging by sliderInteractionSource.collectIsDraggedAsState()
    LaunchedEffect(sliderDragging) {
        onInteractionActiveChanged(sliderDragging)
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(formatRemotePlaybackTime(current), color = tint, style = MaterialTheme.typography.bodyMedium)
        if (duration != null) {
            val displayedSliderPosition = dragState.displayedPosition(current).coerceIn(0L, duration)
            Spacer(Modifier.width(KcpSpacing.sm))
            Slider(
                value = displayedSliderPosition.toFloat(),
                onValueChange = {
                    val target = it.toLong().coerceIn(0L, duration)
                    dragState.onDragValue(target)
                    onSeek(target)
                },
                onValueChangeFinished = dragState::finishDrag,
                valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                enabled = state.preparedSource != null && state.failure == null,
                interactionSource = sliderInteractionSource,
                modifier = Modifier.weight(1f).semantics { contentDescription = "视频播放进度" },
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = KcpTheme.colors.accent,
                    inactiveTrackColor = tint.copy(alpha = .35f),
                ),
            )
            Spacer(Modifier.width(KcpSpacing.sm))
            Text(requireNotNull(remoteVideoDurationLabel(duration)), color = tint, style = MaterialTheme.typography.bodyMedium)
        } else {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
internal fun RemoteVideoDownloadStatusSurface(
    state: VideoDownloadProductState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetryStart: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = when (state.phase) {
        VideoDownloadProductPhase.Unavailable,
        VideoDownloadProductPhase.Available,
        VideoDownloadProductPhase.ChoosingRendition,
        -> null
        VideoDownloadProductPhase.Ready -> "等待下载"
        VideoDownloadProductPhase.Resolving -> "正在准备下载…"
        VideoDownloadProductPhase.Downloading -> "正在下载"
        VideoDownloadProductPhase.Paused -> "下载已暂停"
        VideoDownloadProductPhase.ResumeScheduled -> "正在恢复下载…"
        VideoDownloadProductPhase.StartRejected -> "下载未启动"
        VideoDownloadProductPhase.ResumeRejected -> "恢复下载失败"
        VideoDownloadProductPhase.CleanupRequired -> "下载需要清理"
        VideoDownloadProductPhase.Error -> "下载遇到问题"
        VideoDownloadProductPhase.Ambiguous -> "下载状态不可用"
        VideoDownloadProductPhase.Downloaded -> "已下载"
    } ?: return

    Column(
        modifier = modifier.clip(RoundedCornerShape(KcpRadii.md))
            .background(KcpTheme.colors.glassStrong.copy(alpha = .62f))
            .padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                color = KcpTheme.colors.textPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            if (state.phase != VideoDownloadProductPhase.Downloaded) {
                remoteVideoDownloadProgressLabel(state.progress)?.let { progressLabel ->
                    Text(progressLabel, color = KcpTheme.colors.textSecondary, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        state.detail?.takeIf { it.isNotBlank() }?.let { detail ->
            Text(detail, color = KcpTheme.colors.textSecondary, style = MaterialTheme.typography.labelMedium)
        }

        val fraction = state.progress?.fraction
        when {
            state.phase == VideoDownloadProductPhase.Downloaded -> Unit
            fraction != null -> LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = KcpTheme.colors.accent,
                trackColor = KcpTheme.colors.divider,
            )
            state.phase == VideoDownloadProductPhase.Downloading -> LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = KcpTheme.colors.accent,
                trackColor = KcpTheme.colors.divider,
            )
        }

        val showCancel = state.operationId != null && state.phase in setOf(
            VideoDownloadProductPhase.Downloading,
            VideoDownloadProductPhase.Paused,
            VideoDownloadProductPhase.ResumeScheduled,
            VideoDownloadProductPhase.StartRejected,
            VideoDownloadProductPhase.ResumeRejected,
        )
        val hasPrimaryControl = state.phase == VideoDownloadProductPhase.Downloading ||
            state.phase == VideoDownloadProductPhase.Paused ||
            state.phase == VideoDownloadProductPhase.StartRejected ||
            state.phase == VideoDownloadProductPhase.ResumeRejected
        if (hasPrimaryControl || showCancel) {
            Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
                when (state.phase) {
                    VideoDownloadProductPhase.Downloading -> TextButton(onClick = onPause) { Text("暂停") }
                    VideoDownloadProductPhase.Paused,
                    VideoDownloadProductPhase.ResumeRejected,
                    -> TextButton(onClick = onResume) { Text("继续") }
                    VideoDownloadProductPhase.StartRejected -> TextButton(onClick = onRetryStart) { Text("重试") }
                    else -> Unit
                }
                if (showCancel) TextButton(onClick = onCancel) { Text("取消") }
            }
        }
    }
}

internal fun remoteVideoDownloadProgressLabel(progress: VideoDownloadProductProgress?): String? {
    val stored = progress?.bytesStored ?: return null
    val total = progress.expectedTotalBytes
    return if (total != null) {
        "${formatVideoDownloadBytes(stored)} / ${formatVideoDownloadBytes(total)}"
    } else {
        formatVideoDownloadBytes(stored)
    }
}

private fun formatVideoDownloadBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val units = listOf(
        1024L * 1024L * 1024L to "GB",
        1024L * 1024L to "MB",
        1024L to "KB",
    )
    val unit = units.firstOrNull { safe >= it.first } ?: return "$safe B"
    val value = String.format(Locale.ROOT, "%.1f", safe.toDouble() / unit.first.toDouble()).removeSuffix(".0")
    return "$value ${unit.second}"
}

@Composable
private fun RemoteVideoAspectSurface(owner: VideoPlaybackSessionOwner, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        val videoAspect = remoteVideoAspectRatio(owner.state)
        val windowAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else videoAspect
        val surfaceModifier = if (windowAspect >= videoAspect) {
            Modifier.fillMaxHeight().aspectRatio(videoAspect)
        } else {
            Modifier.fillMaxWidth().aspectRatio(videoAspect)
        }
        VideoPlaybackSurface(owner, surfaceModifier)
    }
}

@Composable
internal fun RemoteFullscreenChrome(
    video: Video,
    state: VideoPlaybackSessionState,
    isFavorite: Boolean,
    onBack: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onQualitySelected: (VideoRendition) -> Unit,
    onQualityMenuOpen: () -> Unit = {},
    onTimelineInteractionActiveChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val playbackActionEnabled = isRemoteVideoTransportActionEnabled(state)
    Box(modifier) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(132.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .72f), Color.Transparent))),
        )
        Row(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(KcpSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteFullscreenCircleAction(LibraryIconGraphic.Back, "退出全屏", onBack)
            Spacer(Modifier.width(KcpSpacing.sm))
            Column(Modifier.weight(1f)) {
                Text(
                    video.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                remoteVideoArtistLabel(video)?.let { artist ->
                    Text(
                        artist,
                        color = Color.White.copy(alpha = .78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(KcpSpacing.sm))
            RemoteFullscreenCircleAction(
                graphic = LibraryIconGraphic.EmptyCollection,
                contentDescription = if (isFavorite) "已收藏视频" else "收藏视频",
                onClick = onFavoriteToggle,
                selected = isFavorite,
            )
            Spacer(Modifier.width(KcpSpacing.sm))
            RemoteVideoQualityControl(
                renditions = state.availableRenditions,
                selectedRendition = state.selectedRendition,
                onQualitySelected = onQualitySelected,
                onMenuOpen = onQualityMenuOpen,
            )
        }
        Box(
            Modifier.align(Alignment.Center).size(96.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = .28f))
                .clickable(enabled = playbackActionEnabled, role = Role.Button, onClick = onPlayPause)
                .semantics {
                    role = Role.Button
                    contentDescription = if (state.userPlayIntent) "暂停视频" else "播放视频"
                },
            contentAlignment = Alignment.Center,
        ) {
            LibraryIcon(
                if (state.userPlayIntent) LibraryIconGraphic.Pause else LibraryIconGraphic.Play,
                Color.White.copy(alpha = if (playbackActionEnabled) 1f else .48f),
                Modifier.size(42.dp),
            )
        }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(128.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .78f)))),
        )
        RemoteVideoTimeline(
            state = state,
            onSeek = onSeek,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(horizontal = KcpSpacing.xxl, vertical = KcpSpacing.lg),
            tint = Color.White,
            onInteractionActiveChanged = onTimelineInteractionActiveChanged,
        )
        if (state.phase == VideoPlaybackPhase.Buffering || state.phase == VideoPlaybackPhase.ResolvingSource) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(top = 148.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = Color.White)
                Spacer(Modifier.height(KcpSpacing.xs))
                Text(
                    if (state.phase == VideoPlaybackPhase.Buffering) "缓冲中…" else "正在加载视频…",
                    color = Color.White.copy(alpha = .86f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        state.failure?.let { failure ->
            Text(
                remoteVideoFailureLabel(failure),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(top = 144.dp),
            )
        }
    }
}

@Composable
private fun RemoteFullscreenCircleAction(
    graphic: LibraryIconGraphic,
    contentDescription: String,
    onClick: () -> Unit,
    selected: Boolean = false,
) {
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .background(if (selected) KcpTheme.colors.accent.copy(alpha = .32f) else Color.White.copy(alpha = .12f))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { role = Role.Button; this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        LibraryIcon(graphic, Color.White, Modifier.size(22.dp))
    }
}

@Composable
private fun RemoteVideoQualityControl(
    renditions: List<VideoRendition>,
    selectedRendition: VideoRendition?,
    onQualitySelected: (VideoRendition) -> Unit,
    onMenuOpen: () -> Unit = {},
) {
    val meaningful = renditions.mapNotNull { rendition ->
        remoteVideoRenditionLabel(rendition)?.let { label -> rendition to label }
    }
    if (meaningful.isEmpty()) return
    val selected = meaningful.firstOrNull { it.first == selectedRendition } ?: meaningful.first()
    var expanded by remember(renditions, selectedRendition) { mutableStateOf(false) }
    Box {
        val selectable = meaningful.size > 1
        Box(
            Modifier.height(40.dp).clip(RoundedCornerShape(KcpRadii.md))
                .background(Color.White.copy(alpha = .12f))
                .clickable(enabled = selectable, role = Role.Button) {
                    onMenuOpen()
                    expanded = true
                }
                .padding(horizontal = KcpSpacing.sm),
            contentAlignment = Alignment.Center,
        ) {
            Text(selected.second, color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
        DropdownMenu(expanded = expanded && selectable, onDismissRequest = { expanded = false }) {
            meaningful.forEach { (rendition, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        onQualitySelected(rendition)
                    },
                )
            }
        }
    }
}

internal fun remoteVideoArtistLabel(video: Video): String? =
    video.artistDisplayNames.filter(String::isNotBlank).joinToString(" / ").ifBlank {
        video.artistRefs.map { it.name }.filter(String::isNotBlank).joinToString(" / ")
    }.takeIf(String::isNotBlank)

internal fun remoteVideoDurationLabel(durationMs: Long?): String? =
    durationMs?.coerceAtLeast(0L)?.let(::formatRemotePlaybackTime)

internal fun remoteVideoRenditionLabel(rendition: VideoRendition): String? = when {
    rendition.height != null && rendition.height > 0 -> "${rendition.height}P"
    !rendition.providerTier.isNullOrBlank() -> rendition.providerTier
    else -> null
}

internal fun isRemoteVideoTransportActionEnabled(state: VideoPlaybackSessionState): Boolean =
    state.preparedSource != null &&
        state.failure == null &&
        state.phase != VideoPlaybackPhase.ResolvingSource &&
        state.phase != VideoPlaybackPhase.Ended

internal fun shouldAutoHideRemoteVideoControls(phase: VideoPlaybackPhase, userPlayIntent: Boolean): Boolean =
    phase == VideoPlaybackPhase.Playing && userPlayIntent

internal fun shouldRunRemoteVideoControlsAutoHideTimer(
    phase: VideoPlaybackPhase,
    userPlayIntent: Boolean,
    controlsVisible: Boolean,
    timelineInteractionActive: Boolean,
): Boolean =
    controlsVisible &&
        !timelineInteractionActive &&
        shouldAutoHideRemoteVideoControls(phase, userPlayIntent)

private fun formatRemotePlaybackTime(positionMs: Long): String {
    val totalSeconds = positionMs.coerceAtLeast(0L) / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

private fun remoteVideoAspectRatio(state: VideoPlaybackSessionState): Float {
    val rendition = state.selectedRendition
    val width = rendition?.width?.takeIf { it > 0 }
    val height = rendition?.height?.takeIf { it > 0 }
    return if (width != null && height != null) width.toFloat() / height.toFloat() else REMOTE_VIDEO_ASPECT_RATIO
}

internal fun remoteVideoFailureLabel(failure: VideoPlaybackFailure): String = when (failure) {
    is VideoPlaybackFailure.SourceResolution -> "视频源暂时不可用。"
    is VideoPlaybackFailure.PlayerFailure -> "视频播放失败。"
    is VideoPlaybackFailure.Downloaded -> "已下载视频播放失败。"
    VideoPlaybackFailure.NoSupportedRendition -> "没有可播放的视频清晰度。"
    VideoPlaybackFailure.TransportPolicyRejected -> "视频源未通过播放安全检查。"
}

private data class CompactDownloadAction(val label: String, val enabled: Boolean)

private fun compactDownloadAction(phase: VideoDownloadProductPhase): CompactDownloadAction = when (phase) {
    VideoDownloadProductPhase.Available -> CompactDownloadAction("下载", true)
    VideoDownloadProductPhase.ChoosingRendition -> CompactDownloadAction("选择清晰度", false)
    VideoDownloadProductPhase.Downloaded -> CompactDownloadAction("已下载", false)
    VideoDownloadProductPhase.Ready,
    VideoDownloadProductPhase.Resolving,
    VideoDownloadProductPhase.Downloading,
    VideoDownloadProductPhase.ResumeScheduled,
    -> CompactDownloadAction("下载中", false)
    VideoDownloadProductPhase.Paused -> CompactDownloadAction("已暂停", false)
    VideoDownloadProductPhase.Unavailable -> CompactDownloadAction("不可下载", false)
    VideoDownloadProductPhase.StartRejected,
    VideoDownloadProductPhase.ResumeRejected,
    VideoDownloadProductPhase.CleanupRequired,
    VideoDownloadProductPhase.Error,
    VideoDownloadProductPhase.Ambiguous,
    -> CompactDownloadAction("下载不可用", false)
}

private const val REMOTE_VIDEO_ASPECT_RATIO = 16f / 9f
private const val REMOTE_VIDEO_CONTROLS_AUTO_HIDE_MS = 2_800L

@Composable
internal fun VideoPlaybackControls(owner: VideoPlaybackSessionOwner) {
    val state = owner.state
    Button(
        onClick = {
            if (state.userPlayIntent) owner.pause() else owner.play()
        },
        enabled = (state.video != null || state.downloadedOperationId != null) && state.failure == null,
    ) {
        Text(if (state.userPlayIntent) "暂停" else "播放")
    }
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
