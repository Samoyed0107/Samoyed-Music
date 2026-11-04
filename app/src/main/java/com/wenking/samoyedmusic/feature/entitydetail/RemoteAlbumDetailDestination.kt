package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.playback.PlayerUiState

@Composable
internal fun RemoteAlbumDetailDestination(
    canonicalAlbumId: String,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onEnqueueNext: (List<Song>) -> Unit,
    onPlayQueueWithDetail: ((AlbumDetail, List<Song>, Int) -> Unit)? = null,
    onEnqueueNextWithDetail: ((AlbumDetail, List<Song>) -> Unit)? = null,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)? = null,
    isFavorite: Boolean,
    onFavoriteToggle: ((AlbumDetail) -> Unit)?,
    accountContext: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext? = null,
    onArtistClick: (ArtistRef) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    modifier: Modifier = Modifier,
    stateOwner: RemoteAlbumStateOwner = viewModel(),
) {
    LaunchedEffect(canonicalAlbumId) {
        stateOwner.ensureAlbum(canonicalAlbumId)
    }
    val catalogAlbum = androidx.compose.runtime.remember(canonicalAlbumId) {
        com.wenking.samoyedmusic.core.model.RemoteCatalogRef.parseCanonicalId(canonicalAlbumId)
    }
    val relation by androidx.compose.runtime.produceState<
        com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation
    >(
        initialValue = com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.Unknown(
            com.wenking.samoyedmusic.feature.account.albumcollect.AlbumRelationUnknownReason.SourceIdentityUnverified,
        ),
        key1 = catalogAlbum,
        key2 = accountContext?.accountIdentity,
        key3 = accountContext?.sessionGeneration,
    ) {
        if (accountContext != null && catalogAlbum != null) {
            value = com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionReadResolver(
                com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRepository(),
            ).resolve(accountContext, catalogAlbum)
        }
    }

    when (val state = stateOwner.state) {
        RemoteAlbumState.Idle -> RemoteAlbumStatus("正在加载专辑…", onBack, modifier)
        is RemoteAlbumState.Loading -> RemoteAlbumStatus("正在加载专辑…", onBack, modifier)
        is RemoteAlbumState.Empty -> RemoteAlbumStatus("这个专辑暂时没有可用内容。", onBack, modifier)
        is RemoteAlbumState.Error -> RemoteAlbumStatus(
            message = remoteAlbumErrorMessage(state.error),
            onBack = onBack,
            modifier = modifier,
            actionLabel = "重试",
            onAction = { stateOwner.retry(canonicalAlbumId) },
        )
        is RemoteAlbumState.Content -> AlbumDetailScreen(
            detail = state.album,
            playerState = playerState,
            onBack = onBack,
            onPlayQueue = { songs, startIndex ->
                onPlayQueueWithDetail?.invoke(state.album, songs, startIndex) ?: onPlayQueue(songs, startIndex)
            },
            onEnqueueNext = { songs ->
                onEnqueueNextWithDetail?.invoke(state.album, songs) ?: onEnqueueNext(songs)
            },
            onPlayPause = onPlayPause,
            onSongActionRequest = onSongActionRequest,
            onVideoClick = onVideoClick,
            onRemoteVideoClick = onRemoteVideoClick,
            isFavorite = false,
            onFavoriteToggle = null, // unknown Album Catalog ID <-> Membership mapping: fail closed
            favoriteStatusLabel = when (relation) {
                is com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.Unknown ->
                    "收藏状态待验证"
            },
            onArtistClick = onArtistClick,
            onAddToPlaylist = onAddToPlaylist,
            modifier = modifier,
        )
    }
}

@Composable
private fun RemoteAlbumStatus(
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

private fun remoteAlbumErrorMessage(error: RemoteDataError): String = when (error) {
    RemoteDataError.Network -> "网络连接失败。"
    RemoteDataError.Timeout -> "请求超时。"
    RemoteDataError.AuthRequired -> "当前专辑资料需要登录后访问。"
    RemoteDataError.AccessDenied -> "当前专辑资料不可访问。"
    RemoteDataError.NotFound -> "专辑不存在或已下架。"
    RemoteDataError.RateLimited -> "请求过于频繁，请稍后重试。"
    RemoteDataError.InvalidResponse -> "专辑数据暂时无法解析。"
    is RemoteDataError.ProviderFailure -> "服务暂时无法返回专辑资料。"
    is RemoteDataError.Unknown -> "专辑暂时无法加载。"
}
