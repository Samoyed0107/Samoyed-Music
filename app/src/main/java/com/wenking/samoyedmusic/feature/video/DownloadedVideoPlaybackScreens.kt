package com.wenking.samoyedmusic.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import java.util.Locale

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

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onBack) { Text("返回") }
            Button(
                onClick = onFullscreen,
                enabled = operationId != null && owner.state.preparedSource is VideoPlaybackPreparedSource.Downloaded,
            ) { Text("全屏") }
        }
        DownloadedVideoPlaybackBody(operationId, owner)
    }
}

@Composable
fun DownloadedFullscreenVideoPlaybackScreen(
    operationId: VideoDownloadOperationId?,
    owner: VideoPlaybackSessionOwner,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(operationId, owner) {
        if (operationId != null && owner.state.downloadedOperationId != operationId) {
            owner.openDownloaded(DownloadedVideoPlaybackRequest(operationId))
        }
        owner.enterFullscreen()
    }
    DisposableEffect(owner) {
        onDispose { owner.enterSingle() }
    }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        if (
            operationId != null &&
            owner.state.downloadedOperationId == operationId &&
            owner.state.preparedSource is VideoPlaybackPreparedSource.Downloaded
        ) {
            VideoPlaybackSurface(owner, Modifier.fillMaxSize())
            Column(
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onBack) { Text("退出全屏") }
                    VideoPlaybackControls(owner)
                    DownloadedSeekControls(owner)
                }
                DownloadedProgress(owner, color = Color.White)
            }
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DownloadedVideoStatus(operationId, owner, color = Color.White)
                Button(onClick = onBack) { Text("退出全屏") }
            }
        }
    }
}

@Composable
private fun DownloadedVideoPlaybackBody(
    operationId: VideoDownloadOperationId?,
    owner: VideoPlaybackSessionOwner,
) {
    val state = owner.state
    when {
        operationId == null -> Text("下载视频标识无效。")
        state.downloadedOperationId != operationId || state.phase == VideoPlaybackPhase.ResolvingSource ->
            CircularProgressIndicator()
        state.failure != null -> DownloadedVideoStatus(operationId, owner)
        state.downloadedVideo == null || state.preparedSource !is VideoPlaybackPreparedSource.Downloaded ->
            Text("已下载视频暂时无法播放。")
        else -> {
            Text(state.downloadedVideo.title, style = MaterialTheme.typography.titleLarge)
            VideoPlaybackSurface(owner, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                VideoPlaybackControls(owner)
                DownloadedSeekControls(owner)
            }
            DownloadedProgress(owner)
        }
    }
}

@Composable
private fun DownloadedSeekControls(owner: VideoPlaybackSessionOwner) {
    val state = owner.state
    val durationMs = state.downloadedVideo?.durationMs
    Button(
        onClick = { owner.seekTo((state.positionMs - SEEK_STEP_MS).coerceAtLeast(0L)) },
        enabled = state.preparedSource is VideoPlaybackPreparedSource.Downloaded && state.failure == null,
    ) { Text("-10 秒") }
    Button(
        onClick = {
            val target = state.positionMs + SEEK_STEP_MS
            owner.seekTo(durationMs?.let { target.coerceAtMost(it) } ?: target)
        },
        enabled = state.preparedSource is VideoPlaybackPreparedSource.Downloaded && state.failure == null,
    ) { Text("+10 秒") }
}

@Composable
private fun DownloadedProgress(
    owner: VideoPlaybackSessionOwner,
    color: Color = Color.Unspecified,
) {
    val state = owner.state
    val duration = state.downloadedVideo?.durationMs
    Text(
        text = buildString {
            append(formatPlaybackTime(state.positionMs))
            duration?.let {
                append(" / ")
                append(formatPlaybackTime(it))
            }
        },
        color = color,
    )
}

@Composable
private fun DownloadedVideoStatus(
    operationId: VideoDownloadOperationId?,
    owner: VideoPlaybackSessionOwner,
    color: Color = Color.Unspecified,
) {
    val text = when {
        operationId == null -> "下载视频标识无效。"
        owner.state.downloadedOperationId != operationId -> "正在打开已下载视频…"
        owner.state.phase == VideoPlaybackPhase.ResolvingSource -> "正在检查本地视频…"
        else -> when (val failure = owner.state.failure) {
            is VideoPlaybackFailure.Downloaded -> failure.reason.userMessage()
            null -> "已下载视频暂时无法播放。"
            else -> "已下载视频暂时无法播放。"
        }
    }
    Text(text, color = color)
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

private fun formatPlaybackTime(positionMs: Long): String {
    val totalSeconds = positionMs.coerceAtLeast(0L) / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

private const val SEEK_STEP_MS = 10_000L
