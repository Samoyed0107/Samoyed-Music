package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState
import com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.BuildConfig
import android.util.Log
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
    onCollectAlbum: ((AlbumDetail, AlbumCollectionRelation.NotCollected) -> Unit)? = null,
    onUncollectAlbum: ((AlbumDetail, AlbumCollectionRelation.Collected) -> Unit)? = null,
    accountWritePending: Boolean = false,
    accountWriteState: AccountWriteState = AccountWriteState.Idle,
    accountContext: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext? = null,
    accountBackend: KugouBackend = KugouBackend.STANDARD,
    onArtistClick: (ArtistRef) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    modifier: Modifier = Modifier,
    stateOwner: RemoteAlbumStateOwner = viewModel(),
) {
    LaunchedEffect(canonicalAlbumId) {
        stateOwner.ensureAlbum(canonicalAlbumId)
    }
    val albumAuthorityKey = "${accountBackend.name}:" + (accountContext?.let {
        "${it.accountIdentity}:${it.sessionGeneration}:${it.sessionNamespace}"
    } ?: "NO_AUTHORITY")
    var pendingCollectConfirm by remember(canonicalAlbumId, albumAuthorityKey) {
        mutableStateOf<AlbumCollectionRelation.NotCollected?>(null)
    }
    var pendingUncollectConfirm by remember(canonicalAlbumId, albumAuthorityKey) {
        mutableStateOf<AlbumCollectionRelation.Collected?>(null)
    }
    val catalogAlbum = androidx.compose.runtime.remember(canonicalAlbumId) {
        com.wenking.samoyedmusic.core.model.RemoteCatalogRef.parseCanonicalId(canonicalAlbumId)
    }
    val loadedAlbum = (stateOwner.state as? RemoteAlbumState.Content)
        ?.takeIf { it.canonicalAlbumId == canonicalAlbumId }?.album
    val isSingleVerifiedAlbumArtist = loadedAlbum?.artistRefs?.let { refs ->
        refs.size == 1 && refs.single().id.let { raw ->
            com.wenking.samoyedmusic.core.model.RemoteCatalogRef.parseCanonicalId(raw)
                ?.let { ref ->
                    ref.provider == com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou &&
                        ref.entityKind == com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Artist &&
                        ref.nativeId.toLongOrNull()?.let { it > 0L } == true
                } == true
        }
    } == true
    // Keep the last confirmed Album relation through unrelated account writes.
    var optimisticAlbumDesired by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf<Boolean?>(null)
    }
    var ownMutationObserved by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf(false)
    }
    var albumReconcileRevision by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf(0)
    }
    LaunchedEffect(accountWriteState, optimisticAlbumDesired) {
        if (optimisticAlbumDesired != null) {
            if (accountWriteState is AccountWriteState.Pending) {
                ownMutationObserved = true
            } else if (ownMutationObserved) {
                ownMutationObserved = false
                if (accountWriteState is AccountWriteState.Failed ||
                    accountWriteState is AccountWriteState.Ambiguous ||
                    accountWriteState is AccountWriteState.Partial
                ) optimisticAlbumDesired = null
                albumReconcileRevision++
            }
        }
    }
    var relation by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf<com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation>(
            com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.Unknown(
                com.wenking.samoyedmusic.feature.account.albumcollect.AlbumRelationUnknownReason.SourceIdentityUnverified,
            ),
        )
    }
    LaunchedEffect(catalogAlbum, albumAuthorityKey, loadedAlbum?.id, albumReconcileRevision) {
        if (accountBackend == KugouBackend.STANDARD &&
            accountContext != null && catalogAlbum != null && loadedAlbum?.id == canonicalAlbumId
        ) {
            val independentAlbumRepository = defaultRemoteAlbumRepository()
            val resolved = com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionReadResolver(
                com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRepository(),
                verifyCatalogSource = { candidateRef, expectedTitle ->
                    val independentlyLoaded = if (candidateRef == catalogAlbum) loadedAlbum else {
                        val candidate = independentAlbumRepository.loadAlbum(candidateRef.canonicalId())
                        ((candidate as? RemoteDataResult.Success)?.value as? RemoteAlbumLoad.Content)?.album
                    }
                    independentlyLoaded?.id == candidateRef.canonicalId() &&
                        independentlyLoaded.title.trim().equals(expectedTitle.trim(), ignoreCase = true)
                },
            ).resolve(accountContext, catalogAlbum)
            relation = resolved
            if (albumReconcileRevision > 0 && accountWriteState !is AccountWriteState.Pending) {
                optimisticAlbumDesired = null
            }
            if (BuildConfig.DEBUG) {
                Log.i("Code4AlbumBridge", "state=${when (resolved) {
                    is com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.Collected -> "MATCHED"
                    is com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.NotCollected -> "VERIFIED_ABSENT"
                    is com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.Unknown -> "UNVERIFIED"
                }}")
            }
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
            isFavorite = optimisticAlbumDesired ?: (relation is AlbumCollectionRelation.Collected),
            onFavoriteToggle = when {
                BuildConfig.DEBUG && relation is AlbumCollectionRelation.Collected &&
                    onUncollectAlbum != null && !accountWritePending ->
                    ({ pendingUncollectConfirm = relation as AlbumCollectionRelation.Collected })
                BuildConfig.DEBUG && relation is AlbumCollectionRelation.NotCollected &&
                    onCollectAlbum != null && !accountWritePending && isSingleVerifiedAlbumArtist ->
                    ({ pendingCollectConfirm = relation as AlbumCollectionRelation.NotCollected })
                else -> null
            },
            favoriteStatusLabel = if (optimisticAlbumDesired != null) {
                if (optimisticAlbumDesired == true) "收藏中 · 待确认"
                else "取消收藏中 · 待确认"
            } else when (relation) {
                is AlbumCollectionRelation.Collected -> "已收藏"
                is AlbumCollectionRelation.NotCollected ->
                    if (BuildConfig.DEBUG && onCollectAlbum != null && !accountWritePending && isSingleVerifiedAlbumArtist) "收藏"
                    else "尚未收藏 · 写入待验收"
                is AlbumCollectionRelation.Unknown -> "收藏状态待验证"
            },
            onArtistClick = onArtistClick,
            onAddToPlaylist = onAddToPlaylist,
            modifier = modifier,
        )
    }
    val pending = pendingCollectConfirm
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { pendingCollectConfirm = null },
            title = { Text("确认收藏专辑") },
            text = { Text("即将向 Standard 账号收藏此专辑。只会提交一次；若结果未核对，请刷新账号收藏，不要重复操作。") },
            confirmButton = {
                TextButton(onClick = {
                    if (pending == relation && accountBackend == KugouBackend.STANDARD &&
                        accountContext != null && !accountWritePending &&
                        loadedAlbum?.id == canonicalAlbumId
                    ) {
                        optimisticAlbumDesired = true
                        onCollectAlbum?.invoke(loadedAlbum, pending)
                    }
                    pendingCollectConfirm = null
                }) { Text("执行真实收藏") }
            },
            dismissButton = {
                TextButton(onClick = { pendingCollectConfirm = null }) { Text("取消") }
            },
        )
    }
    val pendingRemove = pendingUncollectConfirm
    if (pendingRemove != null) {
        AlertDialog(
            onDismissRequest = { pendingUncollectConfirm = null },
            title = { Text("确认取消专辑收藏") },
            text = { Text("Debug 受控操作：将删除 Standard 账号中已核对的专辑收藏关系。只执行一次，结果不明确时不要重复。") },
            confirmButton = {
                TextButton(onClick = {
                    val album = loadedAlbum
                    if (pendingRemove == relation && accountBackend == KugouBackend.STANDARD &&
                        accountContext != null && !accountWritePending &&
                        album != null && album.id == canonicalAlbumId
                    ) {
                        optimisticAlbumDesired = false
                        onUncollectAlbum?.invoke(album, pendingRemove)
                    }
                    pendingUncollectConfirm = null
                }) { Text("执行真实取消收藏") }
            },
            dismissButton = { TextButton(onClick = { pendingUncollectConfirm = null }) { Text("取消") } },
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
