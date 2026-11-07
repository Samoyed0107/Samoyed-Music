package com.wenking.samoyedmusic.feature.listeningrank

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod as ProviderListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.session.AccountCapabilityGate
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.entitydetail.LiteAlbumDownloadConfirmation
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.download.providerNativeDownloadCandidate
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.library.components.CanonicalCollectionSongTableHeader
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryMetadataCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityVipCell
import com.wenking.samoyedmusic.feature.library.components.LibrarySegmentedControl
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.feature.library.components.formatLibraryDuration
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.metadata.providerNativeSongRowLookup
import com.wenking.samoyedmusic.feature.metadata.rememberProviderSongRowTruth
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongAction
import com.wenking.samoyedmusic.feature.songaction.SongActionCapabilities
import com.wenking.samoyedmusic.feature.songaction.SongActionConfirmationSurface
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.SongInformation
import com.wenking.samoyedmusic.feature.songaction.ProviderNativeSongActionHandlers
import com.wenking.samoyedmusic.feature.songaction.ProviderNativeSongActionRequest
import com.wenking.samoyedmusic.feature.songaction.ProviderNativeSongOverflowSurface
import com.wenking.samoyedmusic.feature.songaction.playbackPresentationInformation
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.playback.PlaybackQueueDiagnosticSource
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import com.wenking.samoyedmusic.playback.PlayerUiState
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.launch

private data class PendingListeningRankNativeAction(
    val request: ProviderNativeSongActionRequest,
    val candidate: LiteAlbumDownloadCandidate?,
)

private data class PendingListeningRankConfirmation(
    val action: SongAction,
    val title: String,
    val onConfirmed: () -> Unit,
)

@Composable
fun ListeningRankScreen(
    sessionState: AccountSessionState,
    state: ListeningRankState,
    onLoadPeriod: (ProviderListeningRankPeriod) -> Unit,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onLoginRequested: (LoginRequest) -> Unit,
    onPlayQueue: (List<PlaybackQueueEntry>, Int, PlaybackQueueDiagnosticSource) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadLibrary: ProductionDownloadLibrary,
    onQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit,
    onProviderNativeShare: (PlaybackQueueEntry) -> Unit,
    onProviderNativeSongInformation: (SongInformation) -> Unit,
    onVideoClick: (String) -> Unit = {},
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var selectedPeriod by rememberSaveable { mutableStateOf(ListeningRankPeriod.Recent7Days) }
    LaunchedEffect(sessionState, state is ListeningRankState.Idle) {
        if (sessionState == AccountSessionState.LoggedIn && state is ListeningRankState.Idle) {
            onLoadPeriod(selectedPeriod.toProviderPeriod())
        }
    }
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = KcpSpacing.md),
        ) {
            ListeningRankHeader(onBack = onBack)
            Spacer(modifier = Modifier.height(KcpSpacing.lg))

            when (val access = resolveListeningRankAccess(sessionState)) {
                ListeningRankAccess.Available -> ListeningRankContent(
                    state = state,
                    selectedPeriod = selectedPeriod,
                    onPeriodSelected = { period ->
                        selectedPeriod = period
                        onLoadPeriod(period.toProviderPeriod())
                    },
                    playerState = playerState,
                    onPlayQueue = onPlayQueue,
                    onPlayPause = onPlayPause,
                    onSongActionRequest = onSongActionRequest,
                    downloadLibrary = downloadLibrary,
                    onQueueNextEntries = onQueueNextEntries,
                    onProviderNativeShare = onProviderNativeShare,
                    onProviderNativeSongInformation = onProviderNativeSongInformation,
                    onVideoClick = onVideoClick,
                    onRemoteVideoClick = onRemoteVideoClick,
                    modifier = Modifier.weight(1f),
                )

                is ListeningRankAccess.LoginRequired -> Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    AccountCapabilityGate(
                        title = "登录后查看我的听歌排行",
                        message = "听歌排行是账号关联的音乐统计，不是本设备最近播放。",
                        onLogin = { onLoginRequested(access.request) },
                        modifier = Modifier.widthIn(max = 620.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ListeningRankHeader(
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        LibraryCircleAction(
            graphic = LibraryIconGraphic.Back,
            contentDescription = "返回我的",
            onClick = onBack,
        )
        Text(
            text = "我的听歌排行",
            style = MaterialTheme.typography.headlineSmall,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ListeningRankContent(
    state: ListeningRankState,
    selectedPeriod: ListeningRankPeriod,
    onPeriodSelected: (ListeningRankPeriod) -> Unit,
    playerState: PlayerUiState,
    onPlayQueue: (List<PlaybackQueueEntry>, Int, PlaybackQueueDiagnosticSource) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadLibrary: ProductionDownloadLibrary,
    onQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit,
    onProviderNativeShare: (PlaybackQueueEntry) -> Unit,
    onProviderNativeSongInformation: (SongInformation) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val providerPeriod = selectedPeriod.toProviderPeriod()
    val entries = state.entriesFor(providerPeriod)
    val providerTruthLookups = remember(entries) {
        entries.mapNotNull { entry ->
            providerNativeSongRowLookup(
                rowKey = entry.providerListeningRankStableKey(),
                baseHash = entry.hash,
                relationSongId = entry.providerAlbumAudioId ?: entry.canonicalMixSongId,
                fallbackQuality = entry.quality,
                fallbackPlaybackAccess = entry.canonicalSong?.playbackAccess ?: PlaybackAccess.Unresolved,
            )
        }
    }
    val providerTruthState = rememberProviderSongRowTruth(providerTruthLookups)
    val queue = providerListeningRankQueue(entries)
    val accountPlayTotal = state.accountPlayTotalFor(providerPeriod)
    val dataDate = state.dataDateFor(providerPeriod)
    var pendingNativeAction by remember { mutableStateOf<PendingListeningRankNativeAction?>(null) }
    var pendingConfirmation by remember { mutableStateOf<PendingListeningRankConfirmation?>(null) }
    var downloadSelection by remember { mutableStateOf<List<LiteAlbumDownloadCandidate>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    pendingNativeAction?.let { pending ->
        ProviderNativeSongOverflowSurface(
            request = pending.request,
            handlers = ProviderNativeSongActionHandlers(
                onPlayNext = { onQueueNextEntries(listOf(it)) },
                onDownload = { pending.candidate?.let { candidate -> downloadSelection = listOf(candidate) } },
                onShare = onProviderNativeShare,
                onShowInformation = onProviderNativeSongInformation,
                onConfirmationRequired = { action, confirmed ->
                    pendingConfirmation = PendingListeningRankConfirmation(action, pending.request.title, confirmed)
                },
            ),
            onDismiss = { pendingNativeAction = null },
        )
    }
    pendingConfirmation?.let { pending ->
        SongActionConfirmationSurface(
            action = pending.action,
            songTitle = pending.title,
            onConfirm = { pendingConfirmation = null; pending.onConfirmed() },
            onDismiss = { pendingConfirmation = null },
        )
    }
    downloadSelection?.let { candidates ->
        LiteAlbumDownloadConfirmation(
            candidates = candidates,
            repository = downloadLibrary.liteDownloadCapabilities,
            onConfirm = { confirmed, quality ->
                downloadSelection = null
                scope.launch {
                    val result = downloadLibrary.admitLiteAlbumDownloads(confirmed, quality)
                    notice = "已加入下载 ${result.managed.newlyAdmittedCount} 首；已有 " +
                        "${result.managed.alreadyDownloadedCount + result.managed.alreadyManagedCount} 首；" +
                        "需 VIP ${result.vipRequiredCount} 首；不可用 ${result.unavailableCount} 首"
                }
            },
            onDismiss = { downloadSelection = null },
        )
    }
    notice?.let { LocalNoticeSurface(it, onDismiss = { notice = null }) }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = KcpSpacing.xs),
    ) {
        item("listening-rank-summary") {
            LibrarySegmentedControl(
                items = ListeningRankPeriod.entries,
                selectedItem = selectedPeriod,
                label = ListeningRankPeriod::label,
                onItemSelected = onPeriodSelected,
                modifier = Modifier.width(320.dp),
            )
            Spacer(modifier = Modifier.height(KcpSpacing.md))
            ListeningRankSummaryCard(selectedPeriod, entries.size, accountPlayTotal, dataDate)
            Spacer(modifier = Modifier.height(KcpSpacing.md))
        }
        when (state) {
            is ListeningRankState.Loading -> if (state.period == providerPeriod) {
                item("listening-rank-loading") {
                    Text("正在加载听歌排行…", color = KcpTheme.colors.textSecondary)
                }
            }
            is ListeningRankState.Error -> if (state.period == providerPeriod) {
                item("listening-rank-error") {
                    Text("听歌排行暂时无法加载，请稍后重试。", color = KcpTheme.colors.textSecondary)
                }
            }
            is ListeningRankState.Empty -> if (state.period == providerPeriod) {
                item("listening-rank-empty") {
                    Text("暂无听歌排行记录", color = KcpTheme.colors.textSecondary)
                }
            }
            ListeningRankState.LoginRequired,
            ListeningRankState.Idle,
            is ListeningRankState.Content,
            -> Unit
        }
        if (entries.isNotEmpty() && providerTruthState.loading) {
            item("listening-rank-provider-metadata-loading") {
                Text(
                    "正在加载歌曲详情…",
                    modifier = Modifier.fillMaxWidth().padding(KcpSpacing.md),
                    color = KcpTheme.colors.textSecondary,
                )
            }
        } else if (entries.isNotEmpty()) {
        stickyHeader("listening-rank-columns") {
            Box(Modifier.fillMaxWidth().background(KcpTheme.colors.background)) {
                com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader()
            }
        }
        itemsIndexed(entries, key = { _, entry -> entry.providerListeningRankStableKey() }) { index, entry ->
                        val current = entry.isCurrentListeningRankEntry(playerState)
                        val canonicalSong = entry.canonicalSong
                        val playbackEntry = queue[index]
                        val providerTruth = providerTruthState.rows[entry.providerListeningRankStableKey()]
                        LibrarySongRow(
                            rowNumber = entry.ordinal,
                            title = metadataTitleLabel(entry.title),
                            isCurrentSong = current,
                            isPlaying = current && playerState.isPlaying,
                            compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                                artist = metadataArtistLabel(entry.artist),
                                highestKnownQuality = providerTruth?.highestKnownQuality ?: entry.quality,
                                vipLabel = if (providerTruth?.playbackAccess == PlaybackAccess.VipRequired) "VIP" else null,
                                durationLabel = formatLibraryDuration(entry.durationMs),
                            ),
                            onRowPlayback = {
                                dispatchListeningRankRowPlayback(
                                    entry = entry,
                                    queue = queue,
                                    index = index,
                                    playerState = playerState,
                                    onPlayQueue = onPlayQueue,
                                    onPlayPause = onPlayPause,
                                )
                            },
                            onOverflow = if (canonicalSong != null) {
                                { anchor -> onSongActionRequest(listeningRankSongActionRequest(canonicalSong, anchor, playbackEntry)) }
                            } else {
                                { anchor ->
                                    val candidate = providerNativeDownloadCandidate(playbackEntry)
                                    val downloadState = candidate?.let {
                                        downloadLibrary.resolveProviderNativeDownloadState(it)
                                    } ?: SongDownloadState.Unsupported
                                    pendingNativeAction = PendingListeningRankNativeAction(
                                        request = ProviderNativeSongActionRequest(
                                            title = entry.title,
                                            context = SongActionContext.RemoteCatalog,
                                            capabilities = SongActionCapabilities(
                                                canPlayNext = true,
                                                canDownload = candidate != null,
                                                downloadState = downloadState,
                                                canShare = true,
                                                canShowInformation = true,
                                            ),
                                            information = playbackPresentationInformation(playbackEntry.presentation),
                                            playbackEntry = playbackEntry,
                                            anchor = anchor,
                                        ),
                                        candidate = candidate,
                                    )
                                }
                            },
                            artwork = { ListeningRankArtwork(entry.providerListeningRankStableKey(), entry.artworkUrl) },
                            onMv = providerTruth?.mvTarget
                                ?.takeIf { it.video != null && onRemoteVideoClick != null }
                                ?.let { target -> { onRemoteVideoClick?.invoke(target) } },
                            metadata = {
                                LibraryMetadataCell(metadataArtistLabel(entry.artist), Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                                LibraryQualityVipCell(
                                    quality = providerTruth?.highestKnownQuality ?: entry.quality,
                                    vipLabel = when (providerTruth?.playbackAccess) {
                                        PlaybackAccess.VipRequired -> "VIP"
                                        else -> null
                                    },
                                    modifier = Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                    showStandard = false,
                                )
                                LibraryMetadataCell(formatLibraryDuration(entry.durationMs), Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
                            },
                        )
        }
        }
    }
}

internal fun com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry.isCurrentListeningRankEntry(
    playerState: PlayerUiState,
): Boolean {
    val expectedIdentity = providerListeningRankStableKey()
    val current = playerState.currentOccurrence ?: return false
    current.rankIdentityKey?.let { return it == expectedIdentity }
    val context = current.sourceContext as? PlaybackSourceContext.KugouProviderNativeResolution ?: return false
    return context.rankIdentityKey == expectedIdentity
}

internal fun dispatchListeningRankRowPlayback(
    entry: com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry,
    queue: List<PlaybackQueueEntry>,
    index: Int,
    playerState: PlayerUiState,
    onPlayQueue: (List<PlaybackQueueEntry>, Int, PlaybackQueueDiagnosticSource) -> Unit,
    onPlayPause: () -> Unit,
) {
    if (entry.isCurrentListeningRankEntry(playerState)) onPlayPause()
    else onPlayQueue(queue, index, PlaybackQueueDiagnosticSource.RANK)
}

internal fun listeningRankSongActionRequest(
    song: Song,
    anchor: com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor? = null,
    playbackEntry: PlaybackQueueEntry? = null,
): SongActionRequest = remoteSongActionRequest(
    song = song,
    context = SongActionContext.RemoteCatalog,
    anchor = anchor,
).copy(playbackEntry = playbackEntry)

@Composable
private fun ListeningRankSummaryCard(
    period: ListeningRankPeriod,
    entryCount: Int,
    accountPlayTotal: Long?,
    dataDate: String?,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.xl),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = KcpSpacing.xl, vertical = KcpSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xl),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = period.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "账号关联的听歌统计",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
            Text(
                text = "${entryCount}首不同歌曲",
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
            )
            Text(
                text = when {
                    accountPlayTotal != null -> "累计 ${accountPlayTotal} 次播放"
                    !dataDate.isNullOrBlank() -> "数据日期 · $dataDate"
                    entryCount > 0 -> "账号排行数据"
                    else -> "暂无统计"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}

internal fun listeningRankArtworkModel(artworkUrl: String?, loadFailed: Boolean = false): String? {
    if (loadFailed) return null
    val candidate = artworkUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return candidate.takeIf { it.toHttpUrlOrNull() != null }
}

@Composable
private fun ListeningRankArtwork(identity: String, artworkUrl: String?) {
    var artworkLoadFailed by remember(artworkUrl) { mutableStateOf(false) }
    val artworkModel = listeningRankArtworkModel(artworkUrl, artworkLoadFailed)
    if (artworkModel != null) {
        AsyncImage(
            model = artworkModel,
            contentDescription = null,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(KcpRadii.sm)),
            contentScale = ContentScale.Crop,
            onError = { artworkLoadFailed = true },
        )
    } else {
        ListeningRankFallbackArtwork(identity)
    }
}

@Composable
private fun ListeningRankFallbackArtwork(identity: String) {
    val seed = identity.hashCode() and Int.MAX_VALUE
    val palettes = listOf(
        listOf(Color(0xFF7E9FC1), Color(0xFFD6E8EF)),
        listOf(Color(0xFFB88982), Color(0xFFF2D7C8)),
        listOf(Color(0xFF879F8B), Color(0xFFE1E3C4)),
        listOf(Color(0xFF8F86AE), Color(0xFFE6DDF0)),
    )
    Box(
        modifier = Modifier
            .size(40.dp)
            .background(Brush.linearGradient(palettes[seed % palettes.size]), RoundedCornerShape(KcpRadii.sm)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = .58f),
                radius = size.minDimension * .18f,
                center = Offset(size.width * .68f, size.height * .34f),
            )
            drawCircle(
                color = Color.White.copy(alpha = .34f),
                radius = size.minDimension * .28f,
                center = Offset(size.width * .30f, size.height * .78f),
            )
        }
    }
}
