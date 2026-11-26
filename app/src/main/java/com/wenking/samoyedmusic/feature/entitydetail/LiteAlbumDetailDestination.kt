package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumCollectionReadResolver
import com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumCollectionRelation
import com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome
import com.wenking.samoyedmusic.feature.account.write.operationScopeOrNull
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongMember
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouDownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadBatchResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.ActiveManagedDownload
import com.wenking.samoyedmusic.feature.download.ManagedDownloadActiveAction
import com.wenking.samoyedmusic.feature.download.ManagedDownloadActivePhase
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.asPlaybackQueueEntry
import com.wenking.samoyedmusic.feature.metadata.metadataDurationLabel
import com.wenking.samoyedmusic.feature.songaction.*
import com.wenking.samoyedmusic.core.sharing.launchSystemShare
import com.wenking.samoyedmusic.core.sharing.textSharePayload

private data class PendingLiteAlbumProviderNativeAction(
    val request: ProviderNativeSongActionRequest,
    val candidate: LiteAlbumDownloadCandidate?,
)

private data class PendingLiteAlbumActionConfirmation(
    val action: SongAction,
    val songTitle: String,
    val onConfirmed: () -> Unit,
)

@Composable
internal fun LiteAlbumDetailDestination(
    albumId: LiteAlbumId,
    onBack: () -> Unit,
    playerState: PlayerUiState,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onDownloadsAdmitted: suspend (Collection<LiteAlbumDownloadCandidate>) -> LiteAlbumDownloadBatchResult,
    downloadCapabilities: DownloadQualityCapabilityRepository = KugouDownloadQualityCapabilityRepository(),
    onDownloadsAdmittedAtQuality:
        (suspend (Collection<LiteAlbumDownloadCandidate>, AudioQuality) -> LiteAlbumDownloadBatchResult)? = null,
    resolveProviderNativeDownloadState: (LiteAlbumDownloadCandidate) -> SongDownloadState = { SongDownloadState.Unsupported },
    onQueueNextEntry: (PlaybackQueueEntry) -> Unit = {},
    onShareEntry: (PlaybackQueueEntry) -> Unit = {},
    onShowInformation: (SongInformation) -> Unit = {},
    activeDownloads: List<ActiveManagedDownload> = emptyList(),
    completedDownloads: List<DownloadedKugouTrack> = emptyList(),
    onActiveDownloadAction: (String, ManagedDownloadActiveAction) -> Boolean = { _, _ -> false },
    onReconcileDownloads: () -> Unit = {},
    accountContext: AuthenticatedRequestContext? = null,
    accountWritePending: Boolean = false,
    accountWriteState: AccountWriteState = AccountWriteState.Idle,
    onCollectAlbum: (LiteAlbumSource2Candidate) -> Unit = {},
    onUncollectAlbum: (RemoteCatalogRef, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    stateOwner: LiteAlbumStateOwner = viewModel(),
    collectionReadRepository: com.wenking.samoyedmusic.feature.account.library.AccountReadRepository? = null,
) {
    LaunchedEffect(albumId) {
        onReconcileDownloads()
        stateOwner.ensureAlbum(albumId)
    }

    val activeDetail = when (val loaded = stateOwner.state) {
        is LiteAlbumState.Content -> loaded.detail
        is LiteAlbumState.DetailOnly -> loaded.detail
        else -> null
    }
    val source = remember(albumId, activeDetail) {
        activeDetail?.let { LiteAlbumSource2Candidate.fromQualifiedDetail(albumId, it) }
    }
    val resolver = remember(collectionReadRepository) { LiteAlbumCollectionReadResolver(
        collectionReadRepository ?: com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRepository(),
    ) }
    val latestAccountWriteState by rememberUpdatedState(accountWriteState)
    var relationRefreshPending by remember(
        albumId,
        accountContext?.accountIdentity,
        accountContext?.sessionGeneration,
    ) { mutableStateOf(false) }
    var collection by remember(albumId, accountContext?.accountIdentity, accountContext?.sessionGeneration) {
        mutableStateOf<LiteAlbumCollectionRelation>(LiteAlbumCollectionRelation.Unknown)
    }
    // Album-scoped pending overlay: unrelated account mutations must not reset
    // this relation to Unknown or trigger a full Root read.
    var optimisticDesired by remember(albumId, accountContext?.accountIdentity,
        accountContext?.sessionGeneration) { mutableStateOf<Boolean?>(null) }
    var writeAfterGeneration by remember(albumId, accountContext?.accountIdentity,
        accountContext?.sessionGeneration) { mutableStateOf(-1L) }
    var collectionOutcome by remember(albumId, accountContext?.accountIdentity,
        accountContext?.sessionGeneration) { mutableStateOf<AccountWriteOutcome?>(null) }
    var reconcileRevision by remember(albumId, accountContext?.accountIdentity,
        accountContext?.sessionGeneration) { mutableStateOf(0) }
    var uncollectAfterRefresh by remember(albumId, accountContext?.accountIdentity,
        accountContext?.sessionGeneration) { mutableStateOf(false) }
    val catalogAlbum = source?.let {
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, it.nativeAlbumId.toString())
    }
    fun beginCollectionIntent(desired: Boolean) {
        writeAfterGeneration = latestAccountWriteState.operationScopeOrNull?.operationGeneration ?: -1L
        collectionOutcome = null
        optimisticDesired = desired
        reconcileRevision++
    }
    LaunchedEffect(accountWriteState, optimisticDesired) {
        val desired = optimisticDesired ?: return@LaunchedEffect
        val outcome = albumCollectionWriteOutcome(
            accountWriteState, accountContext, catalogAlbum, writeAfterGeneration, desired,
        ) ?: return@LaunchedEffect
        if (outcome == collectionOutcome) return@LaunchedEffect
        collectionOutcome = outcome
        when {
            outcome is AccountWriteOutcome.Succeeded && !desired -> {
                collection = LiteAlbumCollectionRelation.NotCollected
                optimisticDesired = null
            }
            outcome is AccountWriteOutcome.Succeeded &&
                outcome.providerListId?.toLongOrNull()?.let { it > 0L } == true -> {
                // The ACK assigns the exact membership for the next uncollect.
                collection = LiteAlbumCollectionRelation.Collected(requireNotNull(outcome.providerListId))
                optimisticDesired = null
            }
            outcome is AccountWriteOutcome.Failed -> {
                optimisticDesired = null
            }
            outcome is AccountWriteOutcome.Succeeded -> Unit
            else -> reconcileRevision++
        }
    }
    val relationReadOutcome = collectionOutcome
    LaunchedEffect(source, accountContext, reconcileRevision, relationReadOutcome) {
        if (collectionOutcome != relationReadOutcome) return@LaunchedEffect
        if (collectionOutcome != null &&
            optimisticDesired == null) return@LaunchedEffect
        if (optimisticDesired != null && collectionOutcome == null && !uncollectAfterRefresh) return@LaunchedEffect
        if (source != null && accountContext != null) {
            relationRefreshPending = reconcileRevision > 0
            try {
                val resolved = resolver.resolve(accountContext, source)
                // Accepted target ACK survives a lagging Root until its real membership arrives.
                if (collectionOutcome !is AccountWriteOutcome.Succeeded || optimisticDesired != true ||
                    resolved is LiteAlbumCollectionRelation.Collected) collection = resolved
                if (uncollectAfterRefresh) {
                    uncollectAfterRefresh = false
                    if (resolved is LiteAlbumCollectionRelation.Collected) {
                        collectionOutcome = null
                        onUncollectAlbum(requireNotNull(catalogAlbum), resolved.membershipListId)
                    } else {
                        optimisticDesired = true
                    }
                }
                val confirmed = when (resolved) {
                    is LiteAlbumCollectionRelation.Collected -> true
                    LiteAlbumCollectionRelation.NotCollected -> false
                    LiteAlbumCollectionRelation.Unknown -> null
                }
                if (optimisticDesired != null && confirmed == optimisticDesired) {
                    optimisticDesired = null
                }
            } finally {
                relationRefreshPending = false
            }
        }
    }
    val permitted = !accountWritePending &&
        accountContext?.sessionNamespace == KugouSessionNamespace.LITE &&
        accountContext.sessionGeneration.namespace == KugouSessionNamespace.LITE
    val collectionVisuals = albumCollectionVisuals(
        confirmedCollected = when (collection) {
            is LiteAlbumCollectionRelation.Collected -> true
            LiteAlbumCollectionRelation.NotCollected -> false
            LiteAlbumCollectionRelation.Unknown -> null
        },
        desired = optimisticDesired,
        outcome = collectionOutcome,
        refreshing = relationRefreshPending,
    )
    val collectionLabel = collectionVisuals.label
    val collectionAction: (() -> Unit)? = if (
        permitted && source != null && !relationRefreshPending
    ) {
        if (collectionVisuals.refreshOnly) ({ collectionOutcome = AccountWriteOutcome.Ambiguous; reconcileRevision++ })
        else if (!collectionVisuals.canSubmit) null
        else if (optimisticDesired == true && collectionOutcome is AccountWriteOutcome.Succeeded) ({
            writeAfterGeneration = latestAccountWriteState.operationScopeOrNull?.operationGeneration ?: -1L
            optimisticDesired = false
            uncollectAfterRefresh = true
            reconcileRevision++
        })
        else when (val truth = collection) {
            LiteAlbumCollectionRelation.NotCollected -> ({
                if (optimisticDesired == null) {
                    beginCollectionIntent(true)
                    onCollectAlbum(source)
                }
            })
            is LiteAlbumCollectionRelation.Collected -> ({
                if (optimisticDesired == null) {
                    beginCollectionIntent(false)
                    onUncollectAlbum(
                        RemoteCatalogRef(
                            RemoteCatalogProvider.Kugou,
                            RemoteCatalogEntityKind.Album,
                            source.nativeAlbumId.toString(),
                        ),
                        truth.membershipListId,
                    )
                }
            })
            LiteAlbumCollectionRelation.Unknown -> ({
                // Project immediately; the repository's pre-read prevents duplicate POSTs.
                if (optimisticDesired == null) {
                    beginCollectionIntent(true)
                    onCollectAlbum(source)
                }
            })
        }
    } else null

    when (val state = stateOwner.state) {
        LiteAlbumState.Idle,
        is LiteAlbumState.Loading -> LiteAlbumStatus("正在加载专辑…", onBack, modifier)

        is LiteAlbumState.Content -> LiteAlbumReadOnlyPresentation(
            detail = state.detail,
            members = state.members,
            songListAvailable = true,
            onBack = onBack,
            modifier = modifier,
            playerState = playerState,
            onPlayQueueEntries = onPlayQueueEntries,
            onPlayPause = onPlayPause,
            onDownloadsAdmitted = onDownloadsAdmitted,
            downloadCapabilities = downloadCapabilities,
            onDownloadsAdmittedAtQuality = onDownloadsAdmittedAtQuality,
            resolveProviderNativeDownloadState = resolveProviderNativeDownloadState,
            onQueueNextEntry = onQueueNextEntry,
            onShareEntry = onShareEntry,
            onShowInformation = onShowInformation,
            activeDownloads = activeDownloads,
            completedDownloads = completedDownloads,
            onActiveDownloadAction = onActiveDownloadAction,
            collectionLabel = collectionLabel,
            collectionSelected = collectionVisuals.selected,
            collectionAction = collectionAction,
        )

        is LiteAlbumState.DetailOnly -> LiteAlbumReadOnlyPresentation(
            detail = state.detail,
            members = emptyList(),
            songListAvailable = false,
            onBack = onBack,
            modifier = modifier,
            playerState = playerState,
            onPlayQueueEntries = onPlayQueueEntries,
            onPlayPause = onPlayPause,
            onDownloadsAdmitted = onDownloadsAdmitted,
            downloadCapabilities = downloadCapabilities,
            onDownloadsAdmittedAtQuality = onDownloadsAdmittedAtQuality,
            resolveProviderNativeDownloadState = resolveProviderNativeDownloadState,
            onQueueNextEntry = onQueueNextEntry,
            onShareEntry = onShareEntry,
            onShowInformation = onShowInformation,
            activeDownloads = activeDownloads,
            completedDownloads = completedDownloads,
            onActiveDownloadAction = onActiveDownloadAction,
            collectionLabel = collectionLabel,
            collectionSelected = collectionVisuals.selected,
            collectionAction = collectionAction,
        )

        is LiteAlbumState.Unavailable -> LiteAlbumStatus(
            message = "当前 Lite 专辑资料暂不可用。",
            onBack = onBack,
            modifier = modifier,
            actionLabel = "重试",
            onAction = { stateOwner.retry(albumId) },
        )

        is LiteAlbumState.Error -> LiteAlbumStatus(
            message = "Lite 专辑资料加载失败。",
            onBack = onBack,
            modifier = modifier,
            actionLabel = "重试",
            onAction = { stateOwner.retry(albumId) },
        )
    }
}

internal fun ActiveManagedDownload.matchesCandidateBase(candidateHash: String): Boolean =
    canonicalBaseContentKey?.equals(candidateHash.trim(), ignoreCase = true) == true

internal fun DownloadedKugouTrack.matchesCandidateBase(candidateHash: String): Boolean =
    canonicalBaseContentKey?.equals(candidateHash.trim(), ignoreCase = true) == true

@Composable
private fun LiteAlbumReadOnlyPresentation(
    detail: LiteAlbumDetail,
    members: List<LiteAlbumSongMember>,
    songListAvailable: Boolean,
    onBack: () -> Unit,
    modifier: Modifier,
    playerState: PlayerUiState,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onDownloadsAdmitted: suspend (Collection<LiteAlbumDownloadCandidate>) -> LiteAlbumDownloadBatchResult,
    downloadCapabilities: DownloadQualityCapabilityRepository,
    onDownloadsAdmittedAtQuality:
        (suspend (Collection<LiteAlbumDownloadCandidate>, AudioQuality) -> LiteAlbumDownloadBatchResult)?,
    resolveProviderNativeDownloadState: (LiteAlbumDownloadCandidate) -> SongDownloadState,
    onQueueNextEntry: (PlaybackQueueEntry) -> Unit,
    onShareEntry: (PlaybackQueueEntry) -> Unit,
    onShowInformation: (SongInformation) -> Unit,
    activeDownloads: List<ActiveManagedDownload>,
    completedDownloads: List<DownloadedKugouTrack>,
    onActiveDownloadAction: (String, ManagedDownloadActiveAction) -> Boolean,
    collectionLabel: String,
    collectionSelected: Boolean,
    collectionAction: (() -> Unit)?,
) {
    val queue = remember(detail, members) { liteAlbumPlaybackQueue(detail, members) }
    val playAt: (Int) -> Unit = { index ->
        if (index in queue.indices) {
            if (playerState.currentOccurrence?.sourceContext == queue[index].sourceContext) onPlayPause()
            else onPlayQueueEntries(queue, index)
        }
    }
    var notice by remember(detail.albumId) { mutableStateOf<String?>(null) }
    val downloadCandidates = remember(detail, members) { members.mapNotNull { liteAlbumDownloadCandidate(detail, it) } }
    val activeBySource = activeDownloads.groupBy(ActiveManagedDownload::songId)
    val completedBySource = completedDownloads.groupBy { it.song.id }
    // A completed quality is not completion of the whole Song. The picker will disable exact
    // completed/active tiers while leaving other legally selectable qualities available.
    val availableDownloadCandidates = downloadCandidates
    val activeCount = downloadCandidates.count { candidate ->
        activeBySource[candidate.identity.stableKey].orEmpty().any {
            it.matchesCandidateBase(candidate.candidateHash)
        }
    }
    val completedCount = downloadCandidates.count { candidate ->
        completedBySource[candidate.identity.stableKey].orEmpty().any {
            it.isPlayable && it.matchesCandidateBase(candidate.candidateHash)
        }
    }
    val persistentNotice = buildList {
        if (activeCount > 0) add("正在下载 $activeCount 首")
        if (completedCount > 0) add("已下载 $completedCount 首")
    }.joinToString("；").takeIf(String::isNotBlank)
    var downloadSelection by remember(detail.albumId) { mutableStateOf<List<LiteAlbumDownloadCandidate>?>(null) }
    val scope = rememberCoroutineScope()
    downloadSelection?.let { selected ->
        LiteAlbumDownloadConfirmation(
            candidates = selected,
            repository = downloadCapabilities,
            durableStateByNativeKey = downloadCandidates.associate { candidate ->
                val key = candidate.identity.stableKey
                val completed = completedBySource[key].orEmpty()
                    .filter { it.matchesCandidateBase(candidate.candidateHash) }
                val active = activeBySource[key].orEmpty()
                    .filter { it.matchesCandidateBase(candidate.candidateHash) }
                key to com.wenking.samoyedmusic.feature.download.DownloadQualityDurableState(
                    completedResolvedQualities = completed.filter(DownloadedKugouTrack::isPlayable)
                        .mapTo(linkedSetOf(), DownloadedKugouTrack::quality),
                    completedRequestedQualities = completed
                        .mapTo(linkedSetOf(), DownloadedKugouTrack::quality),
                    activeRequestedQualities = active
                        .mapTo(linkedSetOf(), ActiveManagedDownload::requestedQuality),
                )
            },
            onConfirm = { confirmed, quality ->
            downloadSelection = null
            scope.launch {
                val result = when {
                    onDownloadsAdmittedAtQuality != null ->
                        onDownloadsAdmittedAtQuality(confirmed, quality)
                    quality == AudioQuality.Standard -> onDownloadsAdmitted(confirmed)
                    else -> {
                        notice = "当前入口无法确认该 Lite 音质下载"
                        return@launch
                    }
                }
                notice = "已加入下载 ${result.managed.newlyAdmittedCount} 首；已有 ${result.managed.alreadyDownloadedCount + result.managed.alreadyManagedCount} 首" +
                    "；需 VIP ${result.vipRequiredCount} 首；需登录 ${result.authRequiredCount} 首" +
                    "；不可用 ${result.unavailableCount} 首；失败 ${result.managed.admissionFailedCount} 首" +
                    "；未就绪 ${result.managed.notReadyCount} 首"
            }
            },
            onDismiss = { downloadSelection = null },
        )
    }
    var activeProviderNativeAction by remember(detail.albumId) {
        mutableStateOf<PendingLiteAlbumProviderNativeAction?>(null)
    }
    var pendingActionConfirmation by remember(detail.albumId) {
        mutableStateOf<PendingLiteAlbumActionConfirmation?>(null)
    }
    activeProviderNativeAction?.let { pending ->
        ProviderNativeSongOverflowSurface(
            request = pending.request,
            handlers = ProviderNativeSongActionHandlers(
                onPlayNext = onQueueNextEntry,
                onDownload = {
                    pending.candidate?.let { candidate -> downloadSelection = listOf(candidate) }
                },
                onShare = onShareEntry,
                onShowInformation = onShowInformation,
                onConfirmationRequired = { action, onConfirmed ->
                    pendingActionConfirmation = PendingLiteAlbumActionConfirmation(
                        action = action,
                        songTitle = pending.request.title,
                        onConfirmed = onConfirmed,
                    )
                },
            ),
            onDismiss = { activeProviderNativeAction = null },
        )
    }
    pendingActionConfirmation?.let { pending ->
        SongActionConfirmationSurface(
            action = pending.action,
            songTitle = pending.songTitle,
            onConfirm = {
                pendingActionConfirmation = null
                pending.onConfirmed()
            },
            onDismiss = { pendingActionConfirmation = null },
        )
    }
    val context = LocalContext.current
    val title = detail.name?.takeIf(String::isNotBlank) ?: "专辑"
    val artist = buildList {
        detail.authorName?.takeIf(String::isNotBlank)?.let(::add)
        detail.authors.orEmpty().mapNotNull { it.name?.takeIf(String::isNotBlank) }.forEach(::add)
    }.distinct().joinToString(" / ")
    val metadata = buildList {
        detail.publishDate?.takeIf(String::isNotBlank)?.let(::add)
        if (songListAvailable) add("${members.size}首歌")
        detail.language?.takeIf(String::isNotBlank)?.let(::add)
        detail.type?.takeIf(String::isNotBlank)?.let(::add)
    }.joinToString("  |  ")
    val artworkUrl = liteAlbumArtworkUrl(detail)

    SharedAlbumPresentation(
        modifier = modifier,
        identity = "lite-album-" + detail.albumId.value,
        title = title,
        artist = artist,
        metadata = metadata,
        artworkUrl = artworkUrl,
        onBack = onBack,
        headerActions = liteAlbumHeaderActions(
            onCollectionAction = collectionAction,
            collectionLabel = collectionLabel,
            collectionSelected = collectionSelected,
            onShare = {
                context.launchSystemShare(textSharePayload(title, artist, "分享专辑"))
            },
            onDownload = if (availableDownloadCandidates.isNotEmpty()) ({
                downloadSelection = availableDownloadCandidates
            }) else null),
        headerNotice = notice ?: persistentNotice,
        songCount = members.size,
        songListAvailable = songListAvailable,
        songListUnavailableNotice = "专辑资料已验证；歌曲列表当前不可用。",
        playAllEnabled = queue.isNotEmpty(),
        onPlayAll = { playAt(0) },
        rows = {
                    itemsIndexed(
                        items = members,
                        key = { _, member -> "${member.nativeAudioId}:${member.nativeAlbumAudioId}" },
                    ) { index, member ->
                        val candidate = liteAlbumDownloadCandidate(detail, member)
                        val nativeKey = candidate?.identity?.stableKey
                        val active = nativeKey?.let(activeBySource::get)?.firstOrNull()
                        val completed = nativeKey?.let(completedBySource::get)
                            ?.filter(DownloadedKugouTrack::isPlayable)
                            ?.maxByOrNull { AudioQuality.providerRequestable.indexOf(it.quality) }
                        val localEntry = completed?.takeIf(DownloadedKugouTrack::isPlayable)?.asPlaybackQueueEntry()
                        val rowSourceContext = localEntry?.sourceContext ?: queue.getOrNull(index)?.sourceContext
                        val providerEntry = queue.getOrNull(index)
                        val resolvedDownloadState = candidate?.let {
                            resolveProviderNativeDownloadState(it)
                        }
                        val providerDownloadState = when {
                            resolvedDownloadState != null && resolvedDownloadState !is SongDownloadState.Unsupported ->
                                resolvedDownloadState
                            candidate != null && active == null && completed == null -> SongDownloadState.Available
                            else -> SongDownloadState.Unsupported
                        }
                        com.wenking.samoyedmusic.feature.library.components.LibrarySongRow(
                            presentation = com.wenking.samoyedmusic.feature.library.components.responsiveLibrarySongRowPresentation(),
                            rowNumber = index + 1,
                            indexWidth = songIndexColumnWidthForTotal(members.size),
                            title = member.title,
                            isCurrentSong = playerState.currentOccurrence?.sourceContext == rowSourceContext,
                            isPlaying = playerState.isPlaying && playerState.currentOccurrence?.sourceContext == rowSourceContext,
                            compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                                artist = member.artist,
                                durationLabel = metadataDurationLabel(member.durationMs),
                            ),
                            onRowPlayback = {
                                if (localEntry != null) onPlayQueueEntries(listOf(localEntry), 0)
                                else playAt(index)
                            },
                            onOverflow = providerEntry?.let { entry ->
                                { anchor ->
                                    val fields = buildList {
                                        add(SongInformationField(SongInformationFieldId.Title, "歌曲", member.title))
                                        member.artist?.takeIf(String::isNotBlank)?.let {
                                            add(SongInformationField(SongInformationFieldId.Artist, "歌手", it))
                                        }
                                        detail.name?.takeIf(String::isNotBlank)?.let {
                                            add(SongInformationField(SongInformationFieldId.Album, "专辑", it))
                                        }
                                        member.durationMs?.let {
                                            add(SongInformationField(SongInformationFieldId.Duration, "时长", formatSongDuration(it)))
                                        }
                                    }
                                    activeProviderNativeAction = PendingLiteAlbumProviderNativeAction(
                                        request = ProviderNativeSongActionRequest(
                                            title = member.title,
                                            context = SongActionContext.RemoteAlbum,
                                            capabilities = SongActionCapabilities(
                                                canPlayNext = true,
                                                canDownload = candidate != null,
                                                downloadState = providerDownloadState,
                                                canShare = true,
                                                canShowInformation = true,
                                            ),
                                            information = SongInformation(SongMediaOrigin.Remote, fields),
                                            playbackEntry = entry,
                                            anchor = anchor,
                                        ),
                                        candidate = candidate,
                                    )
                                }
                            },
                            playbackEnabled = localEntry != null || index in queue.indices,
                            dimTitleWhenPlaybackUnavailable = false,
                            artwork = {
                                val isPhone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <
                                    com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy.PhoneBreakpointDp
                                EntityArtwork(
                                    identity = "lite-audio-${member.nativeAudioId}",
                                    label = member.title,
                                    size = if (isPhone) 48.dp else LibraryDensity.songArtworkSize,
                                    artworkUrl = artworkUrl,
                                    cornerRadius = KcpRadii.sm,
                                )
                            },
                            metadata = {
                                LibraryMetadataCell(
                                    member.artist.orEmpty(),
                                    Modifier.weight(com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics.artistWeight),
                                )
                                LibraryQualityVipCell(
                                    quality = AudioQuality.Unknown,
                                    vipLabel = null,
                                    modifier = Modifier.weight(
                                        com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics.qualityWeight,
                                    ),
                                    showStandard = false,
                                )
                                LibraryMetadataCell(
                                    metadataDurationLabel(member.durationMs),
                                    Modifier.weight(com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics.durationWeight),
                                )
                            },
                        )
                    }
        },
    )
}

@Composable
private fun LiteAlbumDownloadStatusCell(
    active: ActiveManagedDownload?,
    completed: DownloadedKugouTrack?,
    onAction: (String, ManagedDownloadActiveAction) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val status = when {
        completed?.isPlayable == true -> "已下载"
        completed != null -> "待验证"
        active?.phase == ManagedDownloadActivePhase.Starting -> "已排队"
        active?.phase == ManagedDownloadActivePhase.Transferring ->
            active.progressFraction?.let { "下载中 ${(it * 100).toInt()}%" } ?: "下载中"
        active?.phase == ManagedDownloadActivePhase.Paused ->
            active.progressFraction?.let { "已暂停 ${(it * 100).toInt()}%" } ?: "已暂停"
        active?.phase == ManagedDownloadActivePhase.Resuming -> "正在继续"
        active?.phase == ManagedDownloadActivePhase.Publishing -> "正在保存"
        active?.phase == ManagedDownloadActivePhase.FailedTransfer -> "下载失败"
        active?.phase == ManagedDownloadActivePhase.FailedPublication -> "保存失败"
        else -> null
    }
    val action = when (active?.phase) {
        ManagedDownloadActivePhase.Transferring -> ManagedDownloadActiveAction.Pause
        ManagedDownloadActivePhase.Paused -> ManagedDownloadActiveAction.Resume
        ManagedDownloadActivePhase.FailedTransfer,
        ManagedDownloadActivePhase.FailedPublication -> ManagedDownloadActiveAction.Retry
        else -> null
    }
    val actionLabel = when (action) {
        ManagedDownloadActiveAction.Pause -> "暂停"
        ManagedDownloadActiveAction.Resume -> "继续"
        ManagedDownloadActiveAction.Retry -> "重试"
        ManagedDownloadActiveAction.Cancel -> "取消"
        null -> null
    }
    if (status == null) {
        Spacer(modifier)
        return
    }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            status,
            style = MaterialTheme.typography.labelMedium,
            color = KcpTheme.colors.textSecondary,
        )
        if (active != null && action != null && actionLabel != null) {
            TextButton(onClick = { onAction(active.managedDownloadId, action) }) {
                Text(actionLabel)
            }
        }
        if (active != null) {
            TextButton(onClick = { onAction(active.managedDownloadId, ManagedDownloadActiveAction.Cancel) }) {
                Text("取消")
            }
        }
    }
}

internal fun liteAlbumHeaderActions(
    onDownload: (() -> Unit)? = null,
    onCollectionAction: (() -> Unit)? = null,
    collectionLabel: String = "收藏",
    collectionSelected: Boolean = false,
    onShare: () -> Unit,
): List<SharedAlbumAction> =
    listOf(
        SharedAlbumAction("下载", LibraryIconGraphic.Download, onClick = onDownload),
        SharedAlbumAction("分享", LibraryIconGraphic.Share, onClick = onShare),
        SharedAlbumAction(collectionLabel, LibraryIconGraphic.EmptyCollection,
            onClick = onCollectionAction, emphasized = collectionSelected),
    )

@Composable
private fun LiteAlbumStatus(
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
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(message, color = KcpTheme.colors.textSecondary)
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) { Text(actionLabel) }
            }
            TextButton(onClick = onBack) { Text("返回") }
        }
    }
}
