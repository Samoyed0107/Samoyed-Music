package com.wenking.samoyedmusic.feature.video

import android.view.SurfaceView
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductOwner
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductProgress
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionChooser
import java.util.Locale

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
                    autoPlay = false,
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

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onBack) { Text("返回") }
            if (ready != null) Button(onClick = onFullscreen) { Text("全屏") }
        }
        when (val current = resolution) {
            null -> CircularProgressIndicator()
            is RemoteVideoEntryResolution.Failure -> Text("视频加载失败：${current.error}")
            RemoteVideoEntryResolution.Unavailable -> Text("该视频暂时无法播放。")
            is RemoteVideoEntryResolution.Ready -> {
                Text(current.video.title, style = MaterialTheme.typography.titleLarge)
                VideoPlaybackSurface(owner, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    VideoPlaybackControls(owner)
                    VideoDownloadProductControls(downloadOwner, onVideoDownloadScheduled)
                }
            }
        }
    }
}

@Composable
fun RemoteFullscreenVideoPlaybackScreen(
    owner: VideoPlaybackSessionOwner,
    downloadOwner: VideoDownloadProductOwner,
    onBack: () -> Unit,
    onVideoDownloadScheduled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(owner) {
        owner.enterFullscreen()
        onDispose { owner.enterSingle() }
    }
    LaunchedEffect(downloadOwner, owner.state.video?.remoteRef) {
        downloadOwner.refresh().join()
    }
    Box(modifier.fillMaxSize().background(Color.Black)) {
        if (owner.state.video == null) {
            Text("该视频暂时无法播放。", color = Color.White, modifier = Modifier.align(Alignment.Center))
        } else {
            VideoPlaybackSurface(owner, Modifier.fillMaxSize())
            Row(
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(onClick = onBack) { Text("退出全屏") }
                VideoPlaybackControls(owner)
                VideoDownloadProductControls(downloadOwner, onVideoDownloadScheduled)
            }
        }
    }
}

@Composable
private fun VideoDownloadProductControls(
    owner: VideoDownloadProductOwner,
    onVideoDownloadScheduled: () -> Unit,
) {
    val state = owner.state
    when (state.phase) {
        VideoDownloadProductPhase.Unavailable -> Button(onClick = {}, enabled = false) { Text("不可下载") }
        VideoDownloadProductPhase.Available -> Button(onClick = { owner.download(onVideoDownloadScheduled) }) { Text("下载") }
        VideoDownloadProductPhase.ChoosingRendition -> {
            Button(onClick = {}, enabled = false) { Text("选择清晰度") }
            VideoDownloadRenditionChooser(
                options = state.options,
                onSelect = { owner.selectRendition(it, onVideoDownloadScheduled) },
                onDismiss = owner::dismissRenditionChooser,
            )
        }
        VideoDownloadProductPhase.Ready -> {
            DownloadStatusText("等待系统下载", state.progress)
            Button(onClick = { owner.pause() }) { Text("暂停下载") }
            Button(onClick = { owner.cancel() }) { Text("取消下载") }
        }
        VideoDownloadProductPhase.Resolving -> {
            DownloadStatusText("正在准备下载", state.progress)
            Button(onClick = { owner.pause() }) { Text("暂停下载") }
            Button(onClick = { owner.cancel() }) { Text("取消下载") }
        }
        VideoDownloadProductPhase.Downloading -> {
            DownloadStatusText("下载中", state.progress)
            Button(onClick = { owner.pause() }) { Text("暂停下载") }
            Button(onClick = { owner.cancel() }) { Text("取消下载") }
        }
        VideoDownloadProductPhase.Paused -> {
            Text("已暂停")
            Button(onClick = { owner.resume() }) { Text("恢复下载") }
            Button(onClick = { owner.cancel() }) { Text("取消下载") }
        }
        VideoDownloadProductPhase.ResumeScheduled -> {
            Text("等待系统恢复下载")
            Button(onClick = { owner.cancel() }) { Text("取消下载") }
        }
        VideoDownloadProductPhase.StartRejected -> {
            Text(state.detail ?: "系统暂时无法启动下载")
            Button(onClick = { owner.retryStart(onVideoDownloadScheduled) }) { Text("重试开始") }
            Button(onClick = { owner.cancel() }) { Text("取消下载") }
        }
        VideoDownloadProductPhase.ResumeRejected -> {
            Text(state.detail ?: "系统暂时无法恢复下载")
            Button(onClick = { owner.resume() }) { Text("重试恢复") }
            Button(onClick = { owner.cancel() }) { Text("取消下载") }
        }
        VideoDownloadProductPhase.CleanupRequired -> {
            Text(state.detail ?: "下载清理未完成")
            Button(onClick = { owner.cancel() }) { Text("取消下载") }
        }
        VideoDownloadProductPhase.Error -> {
            Text(state.detail ?: "下载暂时不可用")
            if (state.operationId != null) Button(onClick = { owner.cancel() }) { Text("取消下载") }
        }
        VideoDownloadProductPhase.Ambiguous -> Text(state.detail ?: "无法确定当前下载操作")
        VideoDownloadProductPhase.Downloaded -> Text("已下载")
    }
}

@Composable
private fun DownloadStatusText(label: String, progress: VideoDownloadProductProgress?) {
    val suffix = when {
        progress?.fraction != null -> " ${(progress.fraction * 100f).toInt().coerceIn(0, 100)}%"
        progress?.bytesStored != null -> " ${formatDownloadedBytes(progress.bytesStored)}"
        else -> ""
    }
    Text(label + suffix)
}

private fun formatDownloadedBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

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
