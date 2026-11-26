package com.wenking.samoyedmusic.feature.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankRef
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankSong
import com.wenking.samoyedmusic.data.remote.kugou.toPlaybackQueueEntryOrNull
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.download.providerNativeDownloadCandidate
import com.wenking.samoyedmusic.feature.entitydetail.LiteAlbumDownloadConfirmation
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionDefinition
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionPolicy
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionState
import com.wenking.samoyedmusic.feature.library.components.CanonicalCollectionSongTableHeader
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryListToolbar
import com.wenking.samoyedmusic.feature.library.components.LibraryMetadataCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityVipCell
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionActionBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowSelection
import com.wenking.samoyedmusic.feature.library.components.LibraryToolbarAction
import com.wenking.samoyedmusic.feature.library.components.formatLibraryDuration
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.providerNativeSongRowLookup
import com.wenking.samoyedmusic.feature.metadata.rememberProviderSongRowTruth
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.feature.songaction.ProviderNativeSongActionHandlers
import com.wenking.samoyedmusic.feature.songaction.ProviderNativeSongActionRequest
import com.wenking.samoyedmusic.feature.songaction.ProviderNativeSongOverflowSurface
import com.wenking.samoyedmusic.feature.songaction.SongAction
import com.wenking.samoyedmusic.feature.songaction.SongActionCapabilities
import com.wenking.samoyedmusic.feature.songaction.SongActionConfirmationSurface
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.SongInformation
import com.wenking.samoyedmusic.feature.songaction.SongInformationField
import com.wenking.samoyedmusic.feature.songaction.SongInformationFieldId
import com.wenking.samoyedmusic.feature.songaction.SongMediaOrigin
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.launch

private data class PendingPublicRankAction(
    val request: ProviderNativeSongActionRequest,
    val candidate: LiteAlbumDownloadCandidate?,
)

private data class PendingPublicRankConfirmation(
    val action: SongAction,
    val title: String,
    val onConfirmed: () -> Unit,
)

private val PublicRankSelectionPolicy = CollectionSelectionActionPolicy(
    id = "lite_public_rank",
    actions = listOf(
        CollectionSelectionActionDefinition(CollectionSelectionActionId.PlayNext, "下一首播放"),
        CollectionSelectionActionDefinition(CollectionSelectionActionId.Download, "下载"),
    ),
)

@Composable
internal fun LitePublicRankingScreen(
    playerState: PlayerUiState,
    downloadLibrary: ProductionDownloadLibrary,
    onBack: () -> Unit,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit,
    onPlayPause: () -> Unit,
    onShareEntry: (PlaybackQueueEntry) -> Unit,
    onShowInformation: (SongInformation) -> Unit,
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val owner: LitePublicRankStateOwner = viewModel()
    LaunchedEffect(owner) { owner.ensureLoaded() }
    val state = owner.state
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = KcpSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                LibraryCircleAction(
                    graphic = LibraryIconGraphic.Back,
                    contentDescription = "返回发现",
                    onClick = onBack,
                )
                Text(
                    "排行榜",
                    style = MaterialTheme.typography.headlineSmall,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            when (state) {
                LitePublicRankState.Idle,
                LitePublicRankState.Loading,
                -> PublicRankStatus("正在加载排行榜…", Modifier.weight(1f))
                LitePublicRankState.Empty -> PublicRankStatus("暂无公开榜单", Modifier.weight(1f))
                is LitePublicRankState.Error -> PublicRankStatus(
                    "排行榜暂时无法加载，点击重试",
                    Modifier.weight(1f).clickable(onClick = owner::retry),
                )
                is LitePublicRankState.Content -> PublicRankContent(
                    state = state,
                    playerState = playerState,
                    downloadLibrary = downloadLibrary,
                    onRankSelected = owner::selectRank,
                    onLoadNextPage = owner::loadNextPage,
                    onPlayQueueEntries = onPlayQueueEntries,
                    onQueueNextEntries = onQueueNextEntries,
                    onPlayPause = onPlayPause,
                    onShareEntry = onShareEntry,
                    onShowInformation = onShowInformation,
                    onRemoteVideoClick = onRemoteVideoClick,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PublicRankContent(
    state: LitePublicRankState.Content,
    playerState: PlayerUiState,
    downloadLibrary: ProductionDownloadLibrary,
    onRankSelected: (KugouLitePublicRankRef) -> Unit,
    onLoadNextPage: () -> Unit,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit,
    onPlayPause: () -> Unit,
    onShareEntry: (PlaybackQueueEntry) -> Unit,
    onShowInformation: (SongInformation) -> Unit,
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)?,
    modifier: Modifier,
) {
    val snapshot = state.snapshot
    val providerTruthLookups = remember(snapshot) {
        snapshot.songs.mapIndexedNotNull { index, song ->
            providerNativeSongRowLookup(
                rowKey = publicRankTruthKey(snapshot, index, song),
                baseHash = song.providerHash,
                relationSongId = song.providerAlbumAudioId,
                fallbackQuality = AudioQuality.Unknown,
                fallbackPlaybackAccess = PlaybackAccess.Unresolved,
            )
        }
    }
    val providerTruthState = rememberProviderSongRowTruth(providerTruthLookups)
    val rowEntries = remember(snapshot) {
        snapshot.songs.mapIndexed { index, song ->
            song.toPlaybackQueueEntryOrNull(
                rankId = snapshot.selectedRank.rankId,
                rankCid = snapshot.selectedRank.rankCid,
                ordinal = index + 1,
            )
        }
    }
    val playableQueue = rowEntries.filterNotNull()
    var selection by remember(snapshot.selectedRank.rankId, snapshot.selectedRank.rankCid) {
        mutableStateOf(CollectionSelectionState<String>())
    }
    var pendingAction by remember { mutableStateOf<PendingPublicRankAction?>(null) }
    var pendingConfirmation by remember { mutableStateOf<PendingPublicRankConfirmation?>(null) }
    var downloadSelection by remember { mutableStateOf<List<LiteAlbumDownloadCandidate>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    pendingAction?.let { pending ->
        ProviderNativeSongOverflowSurface(
            request = pending.request,
            handlers = ProviderNativeSongActionHandlers(
                onPlayNext = { onQueueNextEntries(listOf(it)) },
                onDownload = { pending.candidate?.let { candidate -> downloadSelection = listOf(candidate) } },
                onShare = onShareEntry,
                onShowInformation = onShowInformation,
                onConfirmationRequired = { action, confirmed ->
                    pendingConfirmation = PendingPublicRankConfirmation(action, pending.request.title, confirmed)
                },
            ),
            onDismiss = { pendingAction = null },
        )
    }
    pendingConfirmation?.let { pending ->
        SongActionConfirmationSurface(
            action = pending.action,
            songTitle = pending.title,
            onConfirm = {
                pendingConfirmation = null
                pending.onConfirmed()
            },
            onDismiss = { pendingConfirmation = null },
        )
    }
    downloadSelection?.let { candidates ->
        LiteAlbumDownloadConfirmation(
            candidates = candidates,
            repository = downloadLibrary.liteDownloadCapabilities,
            onConfirm = { confirmed, quality ->
                downloadSelection = null
                selection = selection.exit()
                scope.launch {
                    val result = downloadLibrary.admitLiteAlbumDownloads(confirmed, quality)
                    notice = "已加入下载 " + result.managed.newlyAdmittedCount + " 首；已有 " +
                        (result.managed.alreadyDownloadedCount + result.managed.alreadyManagedCount) +
                        " 首；需 VIP " + result.vipRequiredCount + " 首；不可用 " + result.unavailableCount + " 首"
                }
            },
            onDismiss = { downloadSelection = null },
        )
    }
    notice?.let { message -> LocalNoticeSurface(message, onDismiss = { notice = null }) }

    Column(modifier.fillMaxSize()) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(bottom = KcpSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            contentPadding = PaddingValues(horizontal = KcpSpacing.xxs),
        ) {
            items(snapshot.ranks, key = { rank -> rank.rankId + ":" + rank.rankCid.orEmpty() }) { rank ->
                val selected = rank == snapshot.selectedRank
                Text(
                    text = rank.name,
                    modifier = Modifier
                        .clip(RoundedCornerShape(KcpRadii.md))
                        .background(
                            if (selected) KcpTheme.colors.accent.copy(alpha = .14f) else KcpTheme.colors.surface,
                        )
                        .clickable { onRankSelected(rank) }
                        .padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.sm),
                    color = if (selected) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
        snapshot.info?.let { info ->
            Column(Modifier.fillMaxWidth().padding(bottom = KcpSpacing.md)) {
                Text(
                    info.name ?: snapshot.selectedRank.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                )
                info.updateText?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = KcpTheme.colors.textSecondary)
                }
                info.description?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = KcpTheme.colors.textSecondary)
                }
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                bottom = if (selection.isActive) KcpSpacing.xs else miniPlayerScrollClearance(KcpSpacing.xs),
            ),
        ) {
            stickyHeader("rank-toolbar") {
                Column(Modifier.background(KcpTheme.colors.background)) {
                    if (selection.isActive) {
                        val keys = rowEntries.filterNotNull().mapNotNull(PlaybackQueueEntry::rankIdentityKey)
                        LibrarySelectionHeader(
                            selectedCount = selection.selectedCount,
                            allSelected = selection.isAllSelected(keys),
                            onToggleAll = {
                                selection = if (selection.isAllSelected(keys)) selection.deselectAll()
                                else selection.selectAll(keys)
                            },
                            onDone = { selection = selection.exit() },
                        )
                    } else {
                        LibraryListToolbar(
                            songCount = snapshot.total ?: snapshot.songs.size,
                            onPlayAll = { if (playableQueue.isNotEmpty()) onPlayQueueEntries(playableQueue, 0) },
                            actions = listOf(
                                LibraryToolbarAction(
                                    label = "多选",
                                    graphic = LibraryIconGraphic.Manage,
                                    onClick = { selection = selection.enter() },
                                ),
                            ),
                            playAllContentDescription = "播放全部" + snapshot.selectedRank.name + "歌曲",
                        )
                    }
                    if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600) com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader()
                }
            }
            // Public rank rows are independent of optional metadata loading.
            itemsIndexed(snapshot.songs, key = { index, song ->
                rowEntries[index]?.rankIdentityKey ?: "rank-unqualified:" + index + ":" + song.providerAlbumAudioId.orEmpty()
            }) { index, song ->
                val entry = rowEntries[index]
                val key = entry?.rankIdentityKey
                val isCurrent = entry != null && playerState.currentOccurrence?.rankIdentityKey == entry.rankIdentityKey
                val providerTruth = providerTruthState.rows[publicRankTruthKey(snapshot, index, song)]
                LibrarySongRow(
                    presentation = com.wenking.samoyedmusic.feature.library.components.responsiveLibrarySongRowPresentation(),
                    rowNumber = index + 1,
                    title = song.title,
                    isCurrentSong = isCurrent,
                    isPlaying = isCurrent && playerState.isPlaying,
                    compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                        artist = song.artist,
                        highestKnownQuality = providerTruth?.highestKnownQuality ?: AudioQuality.Unknown,
                        vipLabel = if (providerTruth?.playbackAccess == PlaybackAccess.VipRequired) "VIP" else null,
                        durationLabel = formatLibraryDuration(song.durationMs),
                    ),
                    onRowPlayback = {
                        entry?.let { selected ->
                            val queueIndex = playableQueue.indexOfFirst { it.rankIdentityKey == selected.rankIdentityKey }
                            if (isCurrent) onPlayPause()
                            else if (queueIndex >= 0) onPlayQueueEntries(playableQueue, queueIndex)
                        }
                    },
                    onOverflow = entry?.let { selected ->
                        { anchor ->
                            val candidate = providerNativeDownloadCandidate(selected)
                            val downloadState = candidate?.let {
                                downloadLibrary.resolveProviderNativeDownloadState(it)
                            } ?: SongDownloadState.Unsupported
                            pendingAction = PendingPublicRankAction(
                                ProviderNativeSongActionRequest(
                                    title = song.title,
                                    context = SongActionContext.RemoteCatalog,
                                    capabilities = SongActionCapabilities(
                                        canPlayNext = true,
                                        canDownload = candidate != null,
                                        downloadState = downloadState,
                                        canShare = true,
                                        canShowInformation = true,
                                    ),
                                    information = publicRankSongInformation(song),
                                    playbackEntry = selected,
                                    anchor = anchor,
                                ),
                                candidate,
                            )
                        }
                    },
                    playbackEnabled = entry != null,
                    dimTitleWhenPlaybackUnavailable = false,
                    selection = if (selection.isActive && key != null) {
                        LibrarySongRowSelection(key in selection.selectedIds) { selection = selection.toggle(key) }
                    } else null,
                    artwork = { PublicRankArtwork(song) },
                    onMv = providerTruth?.mvTarget
                        ?.takeIf { it.video != null && onRemoteVideoClick != null }
                        ?.let { target -> { onRemoteVideoClick?.invoke(target) } },
                    metadata = {
                        LibraryMetadataCell(song.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                        LibraryQualityVipCell(
                            quality = providerTruth?.highestKnownQuality ?: AudioQuality.Unknown,
                            vipLabel = when (providerTruth?.playbackAccess) {
                                PlaybackAccess.VipRequired -> "VIP"
                                else -> null
                            },
                            modifier = Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                            showStandard = false,
                        )
                        LibraryMetadataCell(
                            formatLibraryDuration(song.durationMs),
                            Modifier.weight(CanonicalSongColumnMetrics.durationWeight),
                        )
                    },
                )
            }
            if (!snapshot.endReached) {
                item("rank-load-more") {
                    Text(
                        if (state.loadingNextPage) "正在加载更多…" else "加载更多",
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !state.loadingNextPage, onClick = onLoadNextPage)
                            .padding(KcpSpacing.md),
                        color = KcpTheme.colors.accent,
                    )
                }
            }
        }
        if (selection.isActive) {
            val selectedEntries = rowEntries.filterNotNull().filter { it.rankIdentityKey in selection.selectedIds }
            LibrarySelectionActionBar(
                policy = PublicRankSelectionPolicy,
                selectedCount = selectedEntries.size,
                onAction = { action ->
                    when (action) {
                        CollectionSelectionActionId.PlayNext -> {
                            onQueueNextEntries(selectedEntries)
                            selection = selection.exit()
                        }
                        CollectionSelectionActionId.Download -> {
                            val candidates = selectedEntries.mapNotNull(::providerNativeDownloadCandidate)
                            if (candidates.isNotEmpty()) downloadSelection = candidates
                        }
                        else -> Unit
                    }
                },
            )
        }
    }
}

@Composable
private fun PublicRankArtwork(song: KugouLitePublicRankSong) {
    var artworkLoadFailed by remember(song.artworkUrl) { mutableStateOf(false) }
    val artworkModel = metadataArtworkModel(song.artworkUrl).takeUnless { artworkLoadFailed }
    if (artworkModel != null) {
        AsyncImage(
            model = artworkModel,
            contentDescription = null,
            modifier = Modifier
                .size(LibraryDensity.songArtworkSize)
                .clip(RoundedCornerShape(KcpRadii.sm)),
            contentScale = ContentScale.Crop,
            onError = { artworkLoadFailed = true },
        )
    } else {
        Box(
            Modifier
                .size(LibraryDensity.songArtworkSize)
                .clip(RoundedCornerShape(KcpRadii.sm))
                .background(KcpTheme.colors.surface),
        )
    }
}

private fun publicRankTruthKey(
    snapshot: LitePublicRankSnapshot,
    index: Int,
    song: KugouLitePublicRankSong,
): String = buildString {
    append(snapshot.selectedRank.rankId)
    append(':')
    append(snapshot.selectedRank.rankCid.orEmpty())
    append(':')
    append(index)
    append(':')
    append(song.providerAlbumAudioId.orEmpty())
}

private fun publicRankSongInformation(song: KugouLitePublicRankSong): SongInformation = SongInformation(
    origin = SongMediaOrigin.Remote,
    fields = buildList {
        add(SongInformationField(SongInformationFieldId.Title, "歌曲", song.title))
        song.artist.takeIf(String::isNotBlank)?.let {
            add(SongInformationField(SongInformationFieldId.Artist, "歌手", it))
        }
        song.album?.takeIf(String::isNotBlank)?.let {
            add(SongInformationField(SongInformationFieldId.Album, "专辑", it))
        }
        song.durationMs?.let {
            add(SongInformationField(SongInformationFieldId.Duration, "时长", formatLibraryDuration(it)))
        }
    },
)

@Composable
private fun PublicRankStatus(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(bottom = LocalMiniPlayerClearance.current), contentAlignment = Alignment.Center) {
        Text(text, color = KcpTheme.colors.textSecondary, style = MaterialTheme.typography.bodyLarge)
    }
}
