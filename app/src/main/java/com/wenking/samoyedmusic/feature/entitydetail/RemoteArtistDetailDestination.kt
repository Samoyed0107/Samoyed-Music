package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.playback.PlayerUiState

@Composable
internal fun RemoteArtistDetailDestination(
    canonicalArtistId: String,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAlbumClick: (String) -> Unit,
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)? = null,
    isFavorite: Boolean,
    onFavoriteToggle: (ArtistDetail) -> Unit,
    modifier: Modifier = Modifier,
    stateOwner: RemoteArtistStateOwner = viewModel(),
) {
    DisposableEffect(stateOwner, canonicalArtistId) {
        onDispose {
            stateOwner.cancelPlayAllForPresentationExit()
        }
    }
    LaunchedEffect(canonicalArtistId) {
        stateOwner.ensureArtist(canonicalArtistId)
    }
    val ready = stateOwner.playAllReady
    LaunchedEffect(ready?.token) {
        val event = ready ?: return@LaunchedEffect
        if (event.canonicalArtistId != canonicalArtistId) return@LaunchedEffect
        onPlayQueue(event.songs, 0)
        stateOwner.consumePlayAllReady(event.token)
    }

    when (val state = stateOwner.state) {
        RemoteArtistState.Idle -> RemoteArtistStatus("正在加载歌手…", onBack, modifier)
        is RemoteArtistState.Loading -> RemoteArtistStatus("正在加载歌手…", onBack, modifier)
        is RemoteArtistState.Empty -> RemoteArtistStatus("这个歌手暂时没有可用资料。", onBack, modifier)
        is RemoteArtistState.Error -> RemoteArtistStatus(
            message = remoteArtistErrorMessage(state.error),
            onBack = onBack,
            modifier = modifier,
            actionLabel = "重试",
            onAction = { stateOwner.retry(canonicalArtistId) },
        )
        is RemoteArtistState.Content -> ArtistDetailScreen(
            detail = state.artist,
            playerState = playerState,
            onBack = onBack,
            onPlayQueue = onPlayQueue,
            onPlayPause = onPlayPause,
            onSongActionRequest = onSongActionRequest,
            onAlbumClick = onAlbumClick,
            onVideoClick = {},
            onRemoteVideoClick = onRemoteVideoClick,
            isFavorite = isFavorite,
            onFavoriteToggle = { onFavoriteToggle(state.artist) },
            modifier = modifier,
            songTotal = state.songTotal,
            songsHasMore = state.songsHasMore,
            songsLoadingMore = state.songsLoadingMore,
            songLoadMoreError = state.songLoadMoreError,
            albumTotal = state.albumTotal,
            albumsHasMore = state.albumsHasMore,
            albumsLoadingMore = state.albumsLoadingMore,
            albumLoadMoreError = state.albumLoadMoreError,
            playAllStatus = stateOwner.playAllStatus,
            useNeutralDetailsArtworkFallback = true,
            onPlayAllRequest = { stateOwner.requestPlayAll(canonicalArtistId) },
            onLoadMoreSongs = { stateOwner.loadMoreSongs(canonicalArtistId) },
            onLoadMoreAlbums = { stateOwner.loadMoreAlbums(canonicalArtistId) },
        )
    }
}

@Composable
private fun RemoteArtistStatus(
    message: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    KcpPage(modifier) {
        Column(
            Modifier.fillMaxSize().padding(vertical = KcpSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(message, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textSecondary)
            if (actionLabel != null && onAction != null) TextButton(onClick = onAction) { Text(actionLabel) }
            TextButton(onClick = onBack) { Text("返回") }
        }
    }
}

private fun remoteArtistErrorMessage(error: RemoteDataError): String = when (error) {
    RemoteDataError.Network -> "网络连接失败。"
    RemoteDataError.Timeout -> "请求超时。"
    RemoteDataError.AuthRequired -> "当前歌手资料需要登录后访问。"
    RemoteDataError.AccessDenied -> "当前歌手资料不可访问。"
    RemoteDataError.NotFound -> "歌手不存在或已下架。"
    RemoteDataError.RateLimited -> "请求过于频繁，请稍后重试。"
    RemoteDataError.InvalidResponse -> "歌手数据暂时无法解析。"
    is RemoteDataError.ProviderFailure -> "服务暂时无法返回歌手资料。"
    is RemoteDataError.Unknown -> "歌手暂时无法加载。"
}
