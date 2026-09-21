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
    relationRepository: VideoRelationRepository,
    onBack: () -> Unit,
    onFullscreen: () -> Unit,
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
                RemoteVideoSurface(owner, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                RemoteVideoControls(owner)
            }
        }
    }
}

@Composable
fun RemoteFullscreenVideoPlaybackScreen(
    owner: VideoPlaybackSessionOwner,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(owner) {
        owner.enterFullscreen()
        onDispose { owner.enterSingle() }
    }
    Box(modifier.fillMaxSize().background(Color.Black)) {
        if (owner.state.video == null) {
            Text("该视频暂时无法播放。", color = Color.White, modifier = Modifier.align(Alignment.Center))
        } else {
            RemoteVideoSurface(owner, Modifier.fillMaxSize())
            Row(
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(onClick = onBack) { Text("退出全屏") }
                RemoteVideoControls(owner)
            }
        }
    }
}

@Composable
private fun RemoteVideoControls(owner: VideoPlaybackSessionOwner) {
    val state = owner.state
    Button(
        onClick = {
            if (state.userPlayIntent) owner.pause() else owner.play()
        },
        enabled = state.video != null && state.failure == null,
    ) {
        Text(if (state.userPlayIntent) "暂停" else "播放")
    }
}

@Composable
private fun RemoteVideoSurface(owner: VideoPlaybackSessionOwner, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val surfaceView = remember(context) { SurfaceView(context) }
    DisposableEffect(owner, surfaceView) {
        owner.attachVideoSurface(surfaceView)
        onDispose { owner.detachVideoSurface(surfaceView) }
    }
    AndroidView(factory = { surfaceView }, modifier = modifier)
}
