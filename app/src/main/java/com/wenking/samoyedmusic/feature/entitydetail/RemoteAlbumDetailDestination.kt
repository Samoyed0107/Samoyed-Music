package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome
import com.wenking.samoyedmusic.feature.account.write.operationScopeOrNull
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
    onCollectAlbum: ((AlbumDetail) -> Unit)? = null,
    onUncollectAlbum: ((AlbumDetail, AlbumCollectionRelation.Collected) -> Unit)? = null,
    accountWritePending: Boolean = false,
    accountWriteState: AccountWriteState = AccountWriteState.Idle,
    accountContext: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext? = null,
    accountBackend: KugouBackend = KugouBackend.STANDARD,
    onArtistClick: (ArtistRef) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    modifier: Modifier = Modifier,
    stateOwner: RemoteAlbumStateOwner = viewModel(),
    collectionReadRepository: com.wenking.samoyedmusic.feature.account.library.AccountReadRepository? = null,
) {
    LaunchedEffect(canonicalAlbumId) {
        stateOwner.ensureAlbum(canonicalAlbumId)
    }
    val albumAuthorityKey = "${accountBackend.name}:" + (accountContext?.let {
        "${it.accountIdentity}:${it.sessionGeneration}:${it.sessionNamespace}"
    } ?: "NO_AUTHORITY")
    val catalogAlbum = androidx.compose.runtime.remember(canonicalAlbumId) {
        com.wenking.samoyedmusic.core.model.RemoteCatalogRef.parseCanonicalId(canonicalAlbumId)
    }
    val loadedAlbum = (stateOwner.state as? RemoteAlbumState.Content)
        ?.takeIf { it.canonicalAlbumId == canonicalAlbumId }?.album
    // Keep the last confirmed Album relation through unrelated account writes.
    var optimisticAlbumDesired by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf<Boolean?>(null)
    }
    var writeAfterGeneration by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf(-1L)
    }
    var collectionOutcome by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf<AccountWriteOutcome?>(null)
    }
    var relationRefreshPending by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf(false)
    }
    var albumReconcileRevision by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf(0)
    }
    var uncollectAfterRefresh by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf(false)
    }
    fun beginCollectionIntent(desired: Boolean) {
        writeAfterGeneration = accountWriteState.operationScopeOrNull?.operationGeneration ?: -1L
        collectionOutcome = null
        optimisticAlbumDesired = desired
        albumReconcileRevision++
    }
    var relation by remember(catalogAlbum, albumAuthorityKey, loadedAlbum?.id) {
        mutableStateOf<com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation>(
            com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.Unknown(
                com.wenking.samoyedmusic.feature.account.albumcollect.AlbumRelationUnknownReason.SourceIdentityUnverified,
            ),
        )
    }
    LaunchedEffect(accountWriteState, optimisticAlbumDesired) {
        val desired = optimisticAlbumDesired ?: return@LaunchedEffect
        val outcome = albumCollectionWriteOutcome(
            accountWriteState, accountContext, catalogAlbum, writeAfterGeneration, desired,
        ) ?: return@LaunchedEffect
        if (outcome == collectionOutcome) return@LaunchedEffect
        collectionOutcome = outcome
        when {
            outcome is AccountWriteOutcome.Succeeded && !desired -> {
                relation = AlbumCollectionRelation.NotCollected(0L)
                optimisticAlbumDesired = null
            }
            outcome is AccountWriteOutcome.Succeeded && desired &&
                outcome.providerListId?.toLongOrNull()?.let { it > 0L } == true -> {
                // The ACK assigns this exact Album membership.
                relation = AlbumCollectionRelation.Collected(requireNotNull(outcome.providerListId))
                optimisticAlbumDesired = null
            }
            outcome is AccountWriteOutcome.Failed -> {
                optimisticAlbumDesired = null
            }
            outcome is AccountWriteOutcome.Succeeded -> Unit
            else -> albumReconcileRevision++
        }
    }
    val relationReadOutcome = collectionOutcome
    LaunchedEffect(catalogAlbum, albumAuthorityKey, loadedAlbum?.id, albumReconcileRevision,
        relationReadOutcome) {
        // A fast terminal ACK may arrive before this older effect is dispatched.
        if (collectionOutcome != relationReadOutcome) return@LaunchedEffect
        if (collectionOutcome != null &&
            optimisticAlbumDesired == null) return@LaunchedEffect
        if (optimisticAlbumDesired != null && collectionOutcome == null && !uncollectAfterRefresh) return@LaunchedEffect
        if (accountBackend == KugouBackend.STANDARD &&
            accountContext != null && catalogAlbum != null && loadedAlbum?.id == canonicalAlbumId
        ) {
            relationRefreshPending = albumReconcileRevision > 0
            try {
                val resolved = com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionReadResolver(
                    collectionReadRepository ?: com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRepository(),
                ).resolve(accountContext, catalogAlbum)
                // A lagging Root cannot erase this target's accepted collect ACK.
                if (collectionOutcome !is AccountWriteOutcome.Succeeded || optimisticAlbumDesired != true ||
                    resolved is AlbumCollectionRelation.Collected) relation = resolved
                if (uncollectAfterRefresh) {
                    uncollectAfterRefresh = false
                    if (resolved is AlbumCollectionRelation.Collected && onUncollectAlbum != null) {
                        collectionOutcome = null
                        onUncollectAlbum.invoke(loadedAlbum, resolved)
                    } else {
                        // No real membership: do not substitute the Catalog ID or replay collect.
                        optimisticAlbumDesired = true
                    }
                }
                val confirmed = when (resolved) {
                    is AlbumCollectionRelation.Collected -> true
                    is AlbumCollectionRelation.NotCollected -> false
                    is AlbumCollectionRelation.Unknown -> null
                }
                if (optimisticAlbumDesired != null && confirmed == optimisticAlbumDesired) {
                    optimisticAlbumDesired = null
                }
                if (BuildConfig.DEBUG) {
                    Log.i("Code4AlbumBridge", "state=${when (resolved) {
                        is com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.Collected -> "MATCHED"
                        is com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.NotCollected -> "VERIFIED_ABSENT"
                        is com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.Unknown -> "UNVERIFIED"
                    }}")
                }
            } finally {
                relationRefreshPending = false
            }
        }
    }
    val collectionVisuals = albumCollectionVisuals(
        confirmedCollected = when (relation) {
            is AlbumCollectionRelation.Collected -> true
            is AlbumCollectionRelation.NotCollected -> false
            is AlbumCollectionRelation.Unknown -> null
        },
        desired = optimisticAlbumDesired,
        outcome = collectionOutcome,
        refreshing = relationRefreshPending,
    )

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
            isFavorite = collectionVisuals.selected,
            onFavoriteToggle = when {
                accountBackend != KugouBackend.STANDARD || accountContext == null ||
                    accountContext.sessionNamespace != com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.STANDARD ||
                    accountContext.sessionGeneration.namespace != accountContext.sessionNamespace ||
                    accountWritePending || relationRefreshPending || loadedAlbum?.id != canonicalAlbumId -> null
                collectionVisuals.refreshOnly -> ({ collectionOutcome = AccountWriteOutcome.Ambiguous; albumReconcileRevision++ })
                !collectionVisuals.canSubmit -> null
                optimisticAlbumDesired == true && collectionOutcome is AccountWriteOutcome.Succeeded &&
                    onUncollectAlbum != null -> ({
                    writeAfterGeneration = accountWriteState.operationScopeOrNull?.operationGeneration ?: -1L
                    optimisticAlbumDesired = false
                    uncollectAfterRefresh = true
                    albumReconcileRevision++
                })
                relation is AlbumCollectionRelation.Collected && onUncollectAlbum != null -> ({
                    if (optimisticAlbumDesired == null) {
                        beginCollectionIntent(false)
                        onUncollectAlbum.invoke(state.album, relation as AlbumCollectionRelation.Collected)
                    }
                })
                (relation is AlbumCollectionRelation.NotCollected || relation is AlbumCollectionRelation.Unknown) &&
                    onCollectAlbum != null -> ({
                    // Unknown is not a two-click refresh gate. The write repository pre-reads
                    // the relationship and becomes a no-op when it is already satisfied.
                    if (optimisticAlbumDesired == null) {
                        beginCollectionIntent(true)
                        onCollectAlbum.invoke(state.album)
                    }
                })
                else -> null
            },
            favoriteStatusLabel = collectionVisuals.label,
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
    val isPhone = com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy.isPhoneCompact(
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp,
    )
    KcpPage(
        modifier = modifier,
        compactHorizontalPadding = if (isPhone) com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy.PhoneHorizontalPadding else null,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(bottom = LocalMiniPlayerClearance.current)
                .verticalScroll(rememberScrollState())
                .padding(vertical = KcpSpacing.xl),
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
