package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowOwner
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowOwnerState
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowRelationState
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowTarget
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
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
    favoriteOwner: ArtistFollowOwner?,
    favoriteContext: AuthenticatedRequestContext?,
    modifier: Modifier = Modifier,
    stateOwner: RemoteArtistStateOwner = viewModel(),
) {
    val favoriteTarget = remember(canonicalArtistId) {
        RemoteCatalogRef.parseCanonicalId(canonicalArtistId)?.let(ArtistFollowTarget::from)
    }
    LaunchedEffect(
        canonicalArtistId,
        favoriteContext?.accountIdentity,
        favoriteContext?.sessionGeneration,
        favoriteContext?.sessionNamespace,
    ) {
        favoriteOwner?.refreshAuthBinding()
        if (favoriteContext != null && favoriteTarget != null && favoriteOwner != null) {
            favoriteOwner.refresh(favoriteTarget)
        }
    }
    val favoritePresentation = artistFavoriteReadPresentation(
        hasReadAuthority = favoriteContext != null && favoriteOwner != null,
        target = favoriteTarget,
        ownerState = favoriteOwner?.state ?: ArtistFollowOwnerState.Idle,
    )
    // Explicit, target-bound confirmation for real account mutations in Debug only.
    // Release retains a read-only presentation until operation-specific live acceptance.
    var confirmFollow by remember(canonicalArtistId, favoriteContext?.accountIdentity,
        favoriteContext?.sessionGeneration) { mutableStateOf<ArtistFollowRelationState?>(null) }
    val debugCanInteract = com.wenking.samoyedmusic.BuildConfig.DEBUG &&
        favoriteContext != null && favoriteOwner != null && favoriteTarget != null
    if (debugCanInteract && confirmFollow != null) {
        val desired = confirmFollow
        AlertDialog(
            onDismissRequest = { confirmFollow = null },
            title = { Text(if (desired == ArtistFollowRelationState.NotFollowed) "确认关注歌手" else "确认取消关注") },
            text = { Text("Debug 受控实测：将真实修改当前 ${favoriteContext?.sessionNamespace} 账号的歌手关注关系。仅在明确授权测试该歌手时确认。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmFollow = null
                    val target = favoriteTarget ?: return@TextButton
                    if (desired == ArtistFollowRelationState.NotFollowed) favoriteOwner?.follow(target)
                    else if (desired == ArtistFollowRelationState.Followed) favoriteOwner?.unfollow(target)
                }) { Text("执行真实操作") }
            },
            dismissButton = { TextButton(onClick = { confirmFollow = null }) { Text("取消") } },
        )
    }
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
            isFavorite = favoritePresentation == ArtistFavoriteReadPresentation.Followed ||
                favoritePresentation == ArtistFavoriteReadPresentation.PendingFollow,
            onFavoriteToggle = if (!debugCanInteract ||
                favoriteOwner?.state is ArtistFollowOwnerState.Pending ||
                favoritePresentation == ArtistFavoriteReadPresentation.Loading
            ) null else {
                {
                    when (favoritePresentation) {
                        ArtistFavoriteReadPresentation.Followed ->
                            confirmFollow = ArtistFollowRelationState.Followed
                        ArtistFavoriteReadPresentation.NotFollowed ->
                            confirmFollow = ArtistFollowRelationState.NotFollowed
                        ArtistFavoriteReadPresentation.Unknown ->
                            favoriteTarget?.let { favoriteOwner?.refresh(it) }
                        else -> Unit
                    }
                }
            },
            favoriteStatusLabel = when (favoritePresentation) {
                ArtistFavoriteReadPresentation.Loading -> "读取中"
                ArtistFavoriteReadPresentation.Unknown ->
                    if (debugCanInteract) "状态未知·点此重试" else "状态未知"
                ArtistFavoriteReadPresentation.Unavailable -> "状态不可用"
                ArtistFavoriteReadPresentation.PendingFollow -> "关注中 · 待确认"
                ArtistFavoriteReadPresentation.PendingUnfollow -> "取消关注中 · 待确认"
                ArtistFavoriteReadPresentation.Followed,
                ArtistFavoriteReadPresentation.NotFollowed,
                -> null
            },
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

internal enum class ArtistFavoriteReadPresentation {
    Loading,
    PendingFollow,
    PendingUnfollow,
    Followed,
    NotFollowed,
    Unknown,
    Unavailable,
}

internal fun artistFavoriteReadPresentation(
    hasReadAuthority: Boolean,
    target: ArtistFollowTarget?,
    ownerState: ArtistFollowOwnerState,
): ArtistFavoriteReadPresentation {
    if (!hasReadAuthority || target == null) return ArtistFavoriteReadPresentation.Unavailable
    return when (ownerState) {
        ArtistFollowOwnerState.Idle -> ArtistFavoriteReadPresentation.Loading
        is ArtistFollowOwnerState.Pending -> if (ownerState.target != target) {
            ArtistFavoriteReadPresentation.Loading
        } else when (ownerState.desired) {
            ArtistFollowRelationState.Followed -> ArtistFavoriteReadPresentation.PendingFollow
            ArtistFollowRelationState.NotFollowed -> ArtistFavoriteReadPresentation.PendingUnfollow
            else -> ArtistFavoriteReadPresentation.Loading
        }
        is ArtistFollowOwnerState.Relation -> {
            if (ownerState.target != target) {
                ArtistFavoriteReadPresentation.Loading
            } else {
                when (ownerState.state) {
                    ArtistFollowRelationState.Followed -> ArtistFavoriteReadPresentation.Followed
                    ArtistFollowRelationState.NotFollowed -> ArtistFavoriteReadPresentation.NotFollowed
                    ArtistFollowRelationState.Unknown -> ArtistFavoriteReadPresentation.Unknown
                }
            }
        }
        is ArtistFollowOwnerState.Failed ->
            if (ownerState.target == target) ArtistFavoriteReadPresentation.Unknown
            else ArtistFavoriteReadPresentation.Loading
        is ArtistFollowOwnerState.Ambiguous ->
            if (ownerState.target == target) ArtistFavoriteReadPresentation.Unknown
            else ArtistFavoriteReadPresentation.Loading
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
