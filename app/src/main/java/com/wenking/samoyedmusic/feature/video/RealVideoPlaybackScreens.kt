package com.wenking.samoyedmusic.feature.video

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.softRaisedRelief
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
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionChooser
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
    detailRepository: VideoDetailRepository? = null,
): RemoteVideoEntryResolution {
    val songRef = request.relationSongRef
    if (songRef != null) {
        return when (val result = repository.loadRelations(listOf(songRef))) {
            is RemoteDataResult.Failure -> RemoteVideoEntryResolution.Failure(result.error)
            is RemoteDataResult.Success -> {
                val batch = result.value
                val exactRelation = batch.relationsFor(songRef)
                    .firstOrNull { relation -> relation.videoRef == request.videoRef }
                    ?: return RemoteVideoEntryResolution.Unavailable
                val video = batch.videoFor(exactRelation.videoRef) ?: return RemoteVideoEntryResolution.Unavailable
                val candidates = batch.renditionCandidatesFor(exactRelation.videoRef)
                val standardProductRenditions =
                    projectStandardMvPlaybackRenditions(exactRelation.videoRef, candidates)
                RemoteVideoEntryResolution.Ready(
                    video = video,
                    renditions = standardProductRenditions ?: batch.renditionsFor(exactRelation.videoRef),
                )
            }
        }
    }
    val nativeDetails = detailRepository ?: return RemoteVideoEntryResolution.Unavailable
    return when (val result = nativeDetails.loadDetail(request.videoRef)) {
        is RemoteDataResult.Failure -> if (result.error == RemoteDataError.NotFound) {
            RemoteVideoEntryResolution.Unavailable
        } else {
            RemoteVideoEntryResolution.Failure(result.error)
        }
        is RemoteDataResult.Success -> {
            val detail = result.value
            val standardProductRenditions =
                projectStandardMvPlaybackRenditions(detail.video.remoteRef, detail.renditionCandidates)
            RemoteVideoEntryResolution.Ready(
                video = detail.video,
                renditions = standardProductRenditions ?: detail.renditionCandidates,
            )
        }
    }
}

@Composable
fun RemoteSingleVideoPlaybackScreen(
    request: RemoteVideoRouteRequest?,
    owner: VideoPlaybackSessionOwner,
    downloadOwner: VideoDownloadProductOwner?,
    relationRepository: VideoRelationRepository,
    entryResolutionOverride: RemoteVideoEntryResolution? = null,
    onBack: () -> Unit,
    onFullscreen: () -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    favoriteLabel: String? = null,
    favoriteEnabled: Boolean = true,
    onShare: () -> Unit,
    onVideoDownloadScheduled: () -> Unit,
    modifier: Modifier = Modifier,
    detailRepository: VideoDetailRepository = remember { defaultVideoDetailRepository() },
) {
    var resolution by remember(request) { mutableStateOf<RemoteVideoEntryResolution?>(null) }
    LaunchedEffect(request, relationRepository, detailRepository, owner) {
        resolution = when {
            entryResolutionOverride != null -> entryResolutionOverride
            request == null -> RemoteVideoEntryResolution.Unavailable
            owner.state.video?.remoteRef == request.videoRef -> RemoteVideoEntryResolution.Ready(
                video = requireNotNull(owner.state.video),
                renditions = owner.state.availableRenditions,
            )
            else -> resolveRemoteVideoEntry(request, relationRepository, detailRepository)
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
        val downloads = downloadOwner ?: return@LaunchedEffect
        ready?.let { downloads.open(it.video, request?.relationSongRef).join() }
    }
    DisposableEffect(owner) {
        owner.enterSingle()
        onDispose { }
    }

    val displayVideo = ready?.video ?: owner.state.video?.takeIf { it.remoteRef == request?.videoRef }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    val isPhoneStandardVideo = isPhoneStandardVideoLayout(LocalConfiguration.current.smallestScreenWidthDp)
    KcpPage(
        modifier = modifier,
        contentLane = KcpContentLane.Default,
        compactHorizontalPadding = if (isPhoneStandardVideo) CompactPageVisualPolicy.PhoneHorizontalPadding else null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = if (isPhoneStandardVideo) KcpSpacing.xs else KcpSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(if (isPhoneStandardVideo) KcpSpacing.xs else KcpSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().videoRouteChromeEntrance(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LibraryCircleAction(
                    graphic = LibraryIconGraphic.Back,
                    contentDescription = "返回",
                    onClick = onBack,
                    glass = false,
                    raisedMaterial = isPhoneStandardVideo,
                    compactRaisedFace = isPhoneStandardVideo,
                )
                if (displayVideo != null) {
                    Box {
                        LibraryCircleAction(
                            graphic = LibraryIconGraphic.More,
                            contentDescription = "视频更多操作",
                            onClick = { moreMenuExpanded = true },
                            glass = false,
                            raisedMaterial = isPhoneStandardVideo,
                            compactRaisedFace = isPhoneStandardVideo,
                        )
                        DropdownMenu(
                            expanded = moreMenuExpanded,
                            onDismissRequest = { moreMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("分享视频") },
                                onClick = {
                                    moreMenuExpanded = false
                                    onShare()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (isFavorite) "取消收藏" else "收藏视频") },
                                enabled = favoriteEnabled,
                                onClick = {
                                    moreMenuExpanded = false
                                    onFavoriteToggle()
                                },
                            )
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val preferredFrameHeight = maxWidth / REMOTE_VIDEO_ASPECT_RATIO
                val verticalBudget = maxHeight * if (isPhoneStandardVideo) 0.56f else 0.70f
                val frameHeight = minOf(preferredFrameHeight, verticalBudget)
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(if (isPhoneStandardVideo) KcpSpacing.md else KcpSpacing.md),
                ) {
                    RemoteVideoPlayerFrame(
                        owner = owner,
                        resolution = resolution,
                        displayVideo = displayVideo,
                        onFullscreen = onFullscreen,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(frameHeight)
                            .testTag("remote_single_video_frame"),
                    )
                    if (displayVideo != null) {
                        val downloadAction = downloadOwner?.let {
                            when {
                                it.canRetryOptions -> CompactDownloadAction("重试下载", true)
                                it.canRetryActiveFailure -> CompactDownloadAction("重试下载", true)
                                else -> compactDownloadAction(it.state.phase)
                            }
                        }
                        val detailContent: @Composable () -> Unit = {
                            RemoteVideoMetadataActions(
                                video = displayVideo,
                                isFavorite = isFavorite,
                                onFavoriteToggle = onFavoriteToggle,
                                favoriteLabel = favoriteLabel,
                                favoriteEnabled = favoriteEnabled,
                                downloadLabel = downloadAction?.label ?: "下载暂不可用",
                                downloadEnabled = downloadAction?.enabled == true,
                                onDownload = {
                                    when {
                                        downloadOwner?.canRetryOptions == true ->
                                            downloadOwner.refresh()
                                        downloadOwner?.state?.phase == VideoDownloadProductPhase.Available ->
                                            downloadOwner.download(onVideoDownloadScheduled)
                                        downloadOwner?.canRetryActiveFailure == true ->
                                            downloadOwner.retryActiveFailure()
                                    }
                                },
                                onShare = onShare,
                                isPhoneLayout = isPhoneStandardVideo,
                                modifier = Modifier.fillMaxWidth().videoRouteChromeEntrance(),
                            )
                            if (downloadOwner?.state?.phase == VideoDownloadProductPhase.ChoosingRendition) {
                                VideoDownloadRenditionChooser(
                                    options = downloadOwner.state.options,
                                    onSelect = { downloadOwner.selectRendition(it, onVideoDownloadScheduled) },
                                    onDismiss = downloadOwner::dismissRenditionChooser,
                                )
                            }
                        }
                        if (isPhoneStandardVideo) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState())
                                    .padding(bottom = KcpSpacing.md),
                                verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                            ) {
                                detailContent()
                            }
                        } else {
                            detailContent()
                        }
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
    favoriteLabel: String? = null,
    favoriteEnabled: Boolean = true,
    showPlaybackQualityControl: Boolean = true,
    modifier: Modifier = Modifier,
) {
    VideoFullscreenWindowEffect()
    DisposableEffect(owner) {
        owner.enterFullscreen()
        onDispose { owner.enterSingle() }
    }
    val state = owner.state
    val video = state.video
    if (video == null) {
        Box(modifier.fillMaxSize().background(Color.Black)) {
            Text("该视频暂时无法播放。", color = Color.White, modifier = Modifier.align(Alignment.Center))
        }
        return
    }
    VideoPlaybackFullscreenPresentation(
        title = video.title,
        subtitle = remoteVideoArtistLabel(video),
        positionMs = state.positionMs,
        durationMs = video.durationMs,
        phase = state.phase,
        userPlayIntent = state.userPlayIntent,
        transportEnabled = isRemoteVideoTransportActionEnabled(state),
        aspectRatio = remoteVideoAspectRatio(state),
        showTransport = true,
        onBack = onBack,
        onPlay = owner::play,
        onPause = owner::pause,
        onSeek = owner::seekTo,
        surface = { surfaceModifier -> VideoPlaybackSurface(owner, surfaceModifier) },
        modifier = modifier,
        topActions = { restartControlsInactivity ->
            VideoFullscreenCircleAction(
                graphic = LibraryIconGraphic.EmptyCollection,
                contentDescription = favoriteLabel ?: if (isFavorite) "已收藏视频" else "收藏视频",
                onClick = {
                    restartControlsInactivity()
                    onFavoriteToggle()
                },
                selected = isFavorite,
                enabled = favoriteEnabled,
            )
            if (showPlaybackQualityControl && state.availableRenditions.none {
                    it.backend == com.wenking.samoyedmusic.core.remote.KugouBackend.LITE
                }) {
                Spacer(Modifier.width(KcpSpacing.sm))
                RemoteVideoQualityControl(
                    renditions = state.availableRenditions,
                    qualityOptions = state.qualityOptions,
                    selectedRendition = state.selectedRendition,
                    onQualitySelected = { rendition ->
                        restartControlsInactivity()
                        owner.selectRendition(rendition)
                    },
                    onMenuOpen = restartControlsInactivity,
                )
            }
        },
        overlay = {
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
        },
    )
}

@Composable
internal fun RemoteVideoPlayerFrame(
    owner: VideoPlaybackSessionOwner,
    resolution: RemoteVideoEntryResolution?,
    displayVideo: Video?,
    onFullscreen: () -> Unit,
    modifier: Modifier,
) {
    val state = owner.state
    val hasSurface = displayVideo != null && state.video?.remoteRef == displayVideo.remoteRef
    VideoPlaybackFramePresentation(
        positionMs = state.positionMs,
        durationMs = displayVideo?.durationMs,
        phase = state.phase,
        userPlayIntent = state.userPlayIntent,
        transportEnabled = isRemoteVideoTransportActionEnabled(state),
        aspectRatio = remoteVideoAspectRatio(state),
        showTransport = displayVideo != null,
        onPlay = owner::play,
        onPause = owner::pause,
        onSeek = owner::seekTo,
        onFullscreen = onFullscreen,
        surface = { surfaceModifier ->
            if (hasSurface) VideoPlaybackSurface(owner, surfaceModifier)
        },
        modifier = modifier,
        overlay = {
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
        },
    )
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

internal fun isPhoneStandardVideoLayout(smallestScreenWidthDp: Int): Boolean =
    smallestScreenWidthDp < 600

@Composable
internal fun RemoteVideoMetadataActions(
    video: Video,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    favoriteLabel: String? = null,
    favoriteEnabled: Boolean = true,
    downloadLabel: String,
    downloadEnabled: Boolean,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    isPhoneLayout: Boolean = false,
) {
    BoxWithConstraints(modifier) {
        val configuration = LocalConfiguration.current
        val resolvedFavoriteLabel = favoriteLabel ?: if (isFavorite) "已收藏" else "收藏"
        if (isPhoneLayout) {
            val useEqualRow = configuration.fontScale <= 1.2f &&
                maxWidth >= 300.dp &&
                resolvedFavoriteLabel.length <= 4 &&
                downloadLabel.length <= 4
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFD6E5F5))
                            .border(1.dp, Color(0xFFE7F0FA), RoundedCornerShape(14.dp))
                            .semantics { contentDescription = "视频封面不可用：${video.title}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "MV",
                            color = Color(0xFF4F6B8E),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = video.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = KcpTheme.colors.textPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "MV",
                                style = MaterialTheme.typography.labelSmall,
                                color = KcpTheme.colors.accent,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(KcpTheme.colors.accentSoft)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        remoteVideoArtistLabel(video)?.let { artist ->
                            Text(
                                text = artist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KcpTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (useEqualRow) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PhoneVideoCapsuleAction(
                            label = resolvedFavoriteLabel,
                            contentDescription = favoriteLabel ?: if (isFavorite) "已收藏视频" else "收藏视频",
                            graphic = LibraryIconGraphic.EmptyCollection,
                            emphasized = isFavorite,
                            enabled = favoriteEnabled,
                            onClick = onFavoriteToggle,
                            fillWidth = true,
                            modifier = Modifier.weight(1f),
                        )
                        PhoneVideoCapsuleAction(
                            label = downloadLabel,
                            contentDescription = "下载视频",
                            graphic = LibraryIconGraphic.Download,
                            enabled = downloadEnabled,
                            onClick = onDownload,
                            fillWidth = true,
                            modifier = Modifier.weight(1f),
                        )
                        PhoneVideoCapsuleAction(
                            label = "分享",
                            contentDescription = "分享视频",
                            graphic = LibraryIconGraphic.Share,
                            onClick = onShare,
                            fillWidth = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PhoneVideoCapsuleAction(
                            label = resolvedFavoriteLabel,
                            contentDescription = favoriteLabel ?: if (isFavorite) "已收藏视频" else "收藏视频",
                            graphic = LibraryIconGraphic.EmptyCollection,
                            emphasized = isFavorite,
                            enabled = favoriteEnabled,
                            onClick = onFavoriteToggle,
                        )
                        PhoneVideoCapsuleAction(
                            label = downloadLabel,
                            contentDescription = "下载视频",
                            graphic = LibraryIconGraphic.Download,
                            enabled = downloadEnabled,
                            onClick = onDownload,
                        )
                        PhoneVideoCapsuleAction(
                            label = "分享",
                            contentDescription = "分享视频",
                            graphic = LibraryIconGraphic.Share,
                            onClick = onShare,
                        )
                    }
                }
            }
            return@BoxWithConstraints
        }
        val compact = maxWidth < 820.dp
        val metadata: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(80.dp).clip(RoundedCornerShape(KcpRadii.md))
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
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                VideoMetadataPillAction(
                    label = resolvedFavoriteLabel,
                    contentDescription = favoriteLabel ?: if (isFavorite) "已收藏视频" else "收藏视频",
                    graphic = LibraryIconGraphic.EmptyCollection,
                    emphasized = isFavorite,
                    enabled = favoriteEnabled,
                    onClick = onFavoriteToggle,
                )
                VideoMetadataPillAction(
                    label = downloadLabel,
                    contentDescription = "下载视频",
                    graphic = LibraryIconGraphic.Download,
                    enabled = downloadEnabled,
                    onClick = onDownload,
                )
                VideoMetadataPillAction(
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
private fun PhoneVideoCapsuleAction(
    label: String,
    contentDescription: String,
    graphic: LibraryIconGraphic,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    fillWidth: Boolean = false,
) {
    val pillShape = RoundedCornerShape(999.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val foreground = when {
        emphasized && graphic == LibraryIconGraphic.EmptyCollection -> Color(0xFFE84C64)
        !enabled -> KcpTheme.colors.textSecondary.copy(alpha = .52f)
        emphasized -> KcpTheme.colors.accent
        else -> KcpTheme.colors.textPrimary
    }
    val surfaceModifier = if (emphasized) {
        val accentBg = if (graphic == LibraryIconGraphic.EmptyCollection) {
            Color(0xFFFFEEF1)
        } else {
            KcpTheme.colors.accentSoft
        }
        val accentBorder = if (graphic == LibraryIconGraphic.EmptyCollection) {
            Color(0x38E84C64)
        } else {
            Color(0x400385C7)
        }
        Modifier
            .clip(pillShape)
            .background(accentBg)
            .border(1.dp, accentBorder, pillShape)
    } else {
        Modifier.softRaisedRelief(
            shape = pillShape,
            level = SoftMaterialLevel.ControlPill,
            interactionSource = interactionSource,
            compactShadow = true,
        )
    }
    Row(
        modifier = modifier
            .heightIn(min = 42.dp)
            .then(surfaceModifier)
            .clip(pillShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            }
            .padding(horizontal = if (fillWidth) 10.dp else 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        LibraryIcon(graphic, foreground, Modifier.size(18.dp))
        Text(
            text = label,
            color = foreground,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun VideoMetadataPillAction(
    label: String,
    contentDescription: String,
    graphic: LibraryIconGraphic,
    onClick: () -> Unit,
    enabled: Boolean = true,
    emphasized: Boolean = false,
) {
    val foreground = when {
        emphasized && graphic == LibraryIconGraphic.EmptyCollection -> Color(0xFFE84C64)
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
    VideoPlaybackFrameControls(
        positionMs = state.positionMs,
        durationMs = state.video?.durationMs,
        userPlayIntent = state.userPlayIntent,
        transportEnabled = isRemoteVideoTransportActionEnabled(state),
        onPlay = onPlay,
        onPause = onPause,
        onSeek = onSeek,
        onFullscreen = onFullscreen,
        modifier = modifier,
        onTimelineInteractionActiveChanged = onTimelineInteractionActiveChanged,
    )
}

internal typealias RemoteVideoTimelineDragState = VideoPlaybackTimelineDragState

@Composable
internal fun RemoteVideoTimeline(
    state: VideoPlaybackSessionState,
    onSeek: (Long) -> Unit,
    modifier: Modifier,
    tint: Color,
    onInteractionActiveChanged: (Boolean) -> Unit = {},
) {
    VideoPlaybackTimeline(
        positionMs = state.positionMs,
        durationMs = state.video?.durationMs,
        transportEnabled = isRemoteVideoTransportActionEnabled(state),
        onSeek = onSeek,
        modifier = modifier,
        tint = tint,
        onInteractionActiveChanged = onInteractionActiveChanged,
    )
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
    showPlaybackQualityControl: Boolean = true,
    modifier: Modifier = Modifier,
) {
    VideoPlaybackFullscreenChrome(
        title = video.title,
        subtitle = remoteVideoArtistLabel(video),
        positionMs = state.positionMs,
        durationMs = video.durationMs,
        userPlayIntent = state.userPlayIntent,
        transportEnabled = isRemoteVideoTransportActionEnabled(state),
        showTransport = true,
        onBack = onBack,
        onPlayPause = onPlayPause,
        onSeek = onSeek,
        onTimelineInteractionActiveChanged = onTimelineInteractionActiveChanged,
        topActions = { restartControlsInactivity ->
            VideoFullscreenCircleAction(
                graphic = LibraryIconGraphic.EmptyCollection,
                contentDescription = if (isFavorite) "已收藏视频" else "收藏视频",
                onClick = {
                    restartControlsInactivity()
                    onFavoriteToggle()
                },
                selected = isFavorite,
            )
            if (showPlaybackQualityControl && state.availableRenditions.none {
                    it.backend == com.wenking.samoyedmusic.core.remote.KugouBackend.LITE
                }) {
                Spacer(Modifier.width(KcpSpacing.sm))
                RemoteVideoQualityControl(
                    renditions = state.availableRenditions,
                    qualityOptions = state.qualityOptions,
                    selectedRendition = state.selectedRendition,
                    onQualitySelected = { rendition ->
                        restartControlsInactivity()
                        onQualitySelected(rendition)
                    },
                    onMenuOpen = {
                        restartControlsInactivity()
                        onQualityMenuOpen()
                    },
                )
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun RemoteVideoQualityControl(
    renditions: List<VideoRendition>,
    visible: Boolean = true,
    qualityOptions: List<VideoPlaybackQualityOption> = emptyList(),
    selectedRendition: VideoRendition?,
    onQualitySelected: (VideoRendition) -> Unit,
    onMenuOpen: () -> Unit = {},
) {
    if (!visible || renditions.any { it.backend == com.wenking.samoyedmusic.core.remote.KugouBackend.LITE }) return
    val meaningful = if (qualityOptions.isNotEmpty()) {
        qualityOptions
    } else {
        renditions.mapNotNull { rendition ->
            remoteVideoRenditionLabel(rendition)?.let { label ->
                VideoPlaybackQualityOption(label = label, rendition = rendition, enabled = true)
            }
        }
    }
    if (meaningful.isEmpty()) return
    val selected = meaningful.firstOrNull { it.rendition == selectedRendition }
        ?: meaningful.firstOrNull { it.enabled }
        ?: meaningful.first()
    var expanded by remember(renditions, qualityOptions, selectedRendition) { mutableStateOf(false) }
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
            Text(selected.label, color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
        DropdownMenu(expanded = expanded && selectable, onDismissRequest = { expanded = false }) {
            meaningful.forEach { option ->
                val rendition = option.rendition
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(option.label)
                            option.disabledReason?.let { reason ->
                                Text(
                                    reason,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    enabled = option.enabled && rendition != null,
                    onClick = {
                        if (rendition != null) {
                            expanded = false
                            onQualitySelected(rendition)
                        }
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
    durationMs?.coerceAtLeast(0L)?.let(::formatVideoPlaybackTime)

internal fun remoteVideoRenditionLabel(rendition: VideoRendition): String? =
    standardMvRoleFor(rendition)?.productLabel ?: when {
    rendition.height != null && rendition.height > 0 -> "${rendition.height}P"
    !rendition.providerTier.isNullOrBlank() -> rendition.providerTier
    else -> null
}

internal fun isRemoteVideoTransportActionEnabled(state: VideoPlaybackSessionState): Boolean =
    videoPlaybackTransportEnabled(
        prepared = state.preparedSource != null,
        hasFailure = state.failure != null,
        phase = state.phase,
    )

internal fun shouldAutoHideRemoteVideoControls(phase: VideoPlaybackPhase, userPlayIntent: Boolean): Boolean =
    shouldAutoHideVideoControls(phase, userPlayIntent)

internal fun shouldRunRemoteVideoControlsAutoHideTimer(
    phase: VideoPlaybackPhase,
    userPlayIntent: Boolean,
    controlsVisible: Boolean,
    timelineInteractionActive: Boolean,
): Boolean = shouldRunVideoControlsAutoHideTimer(
    phase = phase,
    userPlayIntent = userPlayIntent,
    controlsVisible = controlsVisible,
    timelineInteractionActive = timelineInteractionActive,
)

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
