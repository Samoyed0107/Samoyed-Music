package com.wenking.samoyedmusic.feature.video

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId

fun parseDownloadedVideoOperationId(rawOperationId: String?): VideoDownloadOperationId? =
    rawOperationId?.let { runCatching { VideoDownloadOperationId(it) }.getOrNull() }

@Composable
fun DownloadedSingleVideoPlaybackScreen(
    operationId: VideoDownloadOperationId?,
    owner: VideoPlaybackSessionOwner,
    onBack: () -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(operationId, owner) {
        if (operationId != null && owner.state.downloadedOperationId != operationId) {
            owner.openDownloaded(DownloadedVideoPlaybackRequest(operationId), autoPlay = true)
        }
        owner.enterSingle()
    }

    val state = owner.state
    val presentation = state.downloadedVideo
    KcpPage(modifier, KcpContentLane.Default) {
        Column(
            modifier = Modifier.fillMaxSize().padding(vertical = KcpSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Box(Modifier.videoRouteChromeEntrance()) {
                LibraryCircleAction(
                    graphic = LibraryIconGraphic.Back,
                    contentDescription = "返回",
                    onClick = onBack,
                    glass = false,
                )
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val aspectRatio = downloadedVideoAspectRatio(presentation)
                val preferredFrameHeight = maxWidth / aspectRatio
                val verticalBudget = maxHeight * 0.70f
                val frameHeight = minOf(preferredFrameHeight, verticalBudget)
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
                ) {
                    DownloadedVideoPlayerFrame(
                        operationId = operationId,
                        owner = owner,
                        onFullscreen = onFullscreen,
                        modifier = Modifier.fillMaxWidth().height(frameHeight),
                    )
                    presentation?.let { downloaded ->
                        Column(Modifier.videoRouteChromeEntrance()) {
                        Text(
                            downloaded.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = KcpTheme.colors.textPrimary,
                        )
                        downloadedVideoRenditionLabel(downloaded)?.let { label ->
                            Text(
                                label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadedFullscreenVideoPlaybackScreen(
    operationId: VideoDownloadOperationId?,
    owner: VideoPlaybackSessionOwner,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    VideoFullscreenWindowEffect()
    LaunchedEffect(operationId, owner) {
        if (operationId != null && owner.state.downloadedOperationId != operationId) {
            owner.openDownloaded(DownloadedVideoPlaybackRequest(operationId))
        }
        owner.enterFullscreen()
    }
    DisposableEffect(owner) {
        onDispose { owner.enterSingle() }
    }

    val state = owner.state
    val presentation = state.downloadedVideo
    val ready = downloadedVideoReady(operationId, state)
    VideoPlaybackFullscreenPresentation(
        title = presentation?.title ?: "已下载视频",
        subtitle = presentation?.let(::downloadedVideoRenditionLabel),
        positionMs = state.positionMs,
        durationMs = presentation?.durationMs,
        phase = state.phase,
        userPlayIntent = state.userPlayIntent,
        transportEnabled = downloadedVideoTransportEnabled(state),
        aspectRatio = downloadedVideoAspectRatio(presentation),
        showTransport = ready,
        onBack = onBack,
        onPlay = owner::play,
        onPause = owner::pause,
        onSeek = owner::seekTo,
        surface = { surfaceModifier ->
            if (ready) VideoPlaybackSurface(owner, surfaceModifier)
        },
        modifier = modifier,
        overlay = {
            DownloadedVideoStatus(
                operationId = operationId,
                owner = owner,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        },
    )
}

@Composable
private fun DownloadedVideoPlayerFrame(
    operationId: VideoDownloadOperationId?,
    owner: VideoPlaybackSessionOwner,
    onFullscreen: () -> Unit,
    modifier: Modifier,
) {
    val state = owner.state
    val presentation = state.downloadedVideo
    val ready = downloadedVideoReady(operationId, state)
    VideoPlaybackFramePresentation(
        positionMs = state.positionMs,
        durationMs = presentation?.durationMs,
        phase = state.phase,
        userPlayIntent = state.userPlayIntent,
        transportEnabled = downloadedVideoTransportEnabled(state),
        aspectRatio = downloadedVideoAspectRatio(presentation),
        showTransport = ready,
        onPlay = owner::play,
        onPause = owner::pause,
        onSeek = owner::seekTo,
        onFullscreen = onFullscreen,
        surface = { surfaceModifier ->
            if (ready) VideoPlaybackSurface(owner, surfaceModifier)
        },
        modifier = modifier,
        overlay = {
            DownloadedVideoStatus(
                operationId = operationId,
                owner = owner,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        },
    )
}

@Composable
private fun DownloadedVideoStatus(
    operationId: VideoDownloadOperationId?,
    owner: VideoPlaybackSessionOwner,
    color: Color = Color.Unspecified,
    modifier: Modifier = Modifier,
) {
    val text = downloadedVideoStatusText(operationId, owner.state) ?: return
    val loading = owner.state.phase == VideoPlaybackPhase.ResolvingSource ||
        owner.state.phase == VideoPlaybackPhase.Buffering
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        if (loading) CircularProgressIndicator(color = color)
        Text(text, color = color)
    }
}

private fun downloadedVideoStatusText(
    operationId: VideoDownloadOperationId?,
    state: VideoPlaybackSessionState,
): String? {
    val failure = state.failure
    return when {
        operationId == null -> "下载视频标识无效。"
        state.downloadedOperationId != operationId -> "正在打开已下载视频…"
        state.phase == VideoPlaybackPhase.ResolvingSource -> "正在检查本地视频…"
        failure is VideoPlaybackFailure.Downloaded -> failure.reason.userMessage()
        failure != null -> "已下载视频暂时无法播放。"
        state.downloadedVideo == null || state.preparedSource !is VideoPlaybackPreparedSource.Downloaded ->
            "已下载视频暂时无法播放。"
        state.phase == VideoPlaybackPhase.Buffering -> "缓冲中…"
        state.phase == VideoPlaybackPhase.Error -> "已下载视频暂时无法播放。"
        else -> null
    }
}

private fun downloadedVideoReady(
    operationId: VideoDownloadOperationId?,
    state: VideoPlaybackSessionState,
): Boolean =
    operationId != null &&
        state.downloadedOperationId == operationId &&
        state.downloadedVideo != null &&
        state.preparedSource is VideoPlaybackPreparedSource.Downloaded &&
        state.failure == null

private fun downloadedVideoTransportEnabled(state: VideoPlaybackSessionState): Boolean =
    videoPlaybackTransportEnabled(
        prepared = state.preparedSource is VideoPlaybackPreparedSource.Downloaded,
        hasFailure = state.failure != null,
        phase = state.phase,
    )

private fun downloadedVideoAspectRatio(presentation: DownloadedVideoPlaybackPresentation?): Float {
    val width = presentation?.rendition?.width?.takeIf { it > 0 }
    val height = presentation?.rendition?.height?.takeIf { it > 0 }
    return if (width != null && height != null) {
        width.toFloat() / height.toFloat()
    } else {
        VIDEO_PLAYBACK_DEFAULT_ASPECT_RATIO
    }
}

private fun downloadedVideoRenditionLabel(presentation: DownloadedVideoPlaybackPresentation): String? {
    val rendition = presentation.rendition
    return rendition.height?.takeIf { it > 0 }?.let { "${it}P" }
}

private fun DownloadedVideoPlaybackFailure.userMessage(): String = when (this) {
    DownloadedVideoPlaybackFailure.CompletedRecordMissing -> "下载记录已不存在。"
    is DownloadedVideoPlaybackFailure.CompletedRecordFailure -> "无法读取下载记录。"
    DownloadedVideoPlaybackFailure.AssetMissing -> "本地视频文件已不存在。"
    is DownloadedVideoPlaybackFailure.AssetUnreadable -> "本地视频文件无法读取。"
    is DownloadedVideoPlaybackFailure.AssetInconsistent -> "本地视频文件与下载记录不一致。"
    is DownloadedVideoPlaybackFailure.AssetInspectionFailure -> "无法检查本地视频文件。"
    is DownloadedVideoPlaybackFailure.UnsupportedOrCorruptMedia -> "本地视频格式不受支持或文件已损坏。"
    is DownloadedVideoPlaybackFailure.PlayerFailure -> "本地视频播放失败。"
}
