package com.wenking.samoyedmusic.feature.listeningrank
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import com.wenking.samoyedmusic.core.design.MeasuredSelection
import com.wenking.samoyedmusic.core.design.selectionLabelColor
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState


import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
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
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowPresentation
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
    val pagerState = rememberPagerState(pageCount = { ListeningRankPeriod.entries.size })
    val selectedPeriod = ListeningRankPeriod.entries[pagerState.settledPage]
    val pagerScope = rememberCoroutineScope()
    val onSelectPeriod: (ListeningRankPeriod) -> Unit = { period ->
        pagerScope.launch { pagerState.animateScrollToPage(period.ordinal) }
    }
    LaunchedEffect(sessionState, selectedPeriod) {
        if (sessionState == AccountSessionState.LoggedIn) {
            onLoadPeriod(selectedPeriod.toProviderPeriod())
        }
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        KcpPage(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8FCFF)),
            contentLane = KcpContentLane.Library,
            compactHorizontalPadding = if (isPhone) 0.dp else null,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = if (isPhone) 0.dp else KcpSpacing.sm),
            ) {
                ListeningRankHeader(
                    selectedPeriod = ListeningRankPeriod.entries[pagerState.currentPage],
                    onPeriodSelected = onSelectPeriod,
                    onBack = onBack,
                    isPhone = isPhone,
                )
                Spacer(modifier = Modifier.height(if (isPhone) 2.dp else KcpSpacing.sm))

                when (val access = resolveListeningRankAccess(sessionState)) {
                    ListeningRankAccess.Available -> HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        key = { ListeningRankPeriod.entries[it].name },
                    ) { page ->
                        ListeningRankContent(
                            state = state,
                            selectedPeriod = ListeningRankPeriod.entries[page],
                            onPeriodSelected = onSelectPeriod,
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
                            isPhone = isPhone,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    is ListeningRankAccess.LoginRequired -> Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else 0.dp),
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
}

@Composable
private fun ListeningRankHeader(
    selectedPeriod: ListeningRankPeriod,
    onPeriodSelected: (ListeningRankPeriod) -> Unit,
    onBack: () -> Unit,
    isPhone: Boolean = false,
) {
    if (isPhone) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(start = 10.dp, end = CompactPageVisualPolicy.PhoneHorizontalPadding, top = 4.dp, bottom = 2.dp),
            ) {
                LibraryCircleAction(
                    graphic = LibraryIconGraphic.Back,
                    contentDescription = "返回我的",
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
                Text(
                    text = "我的听歌排行",
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 48.dp),
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CompactPageVisualPolicy.PhoneHorizontalPadding, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                ListeningRankSegmentedPill(
                    selectedPeriod = selectedPeriod,
                    onPeriodSelected = onPeriodSelected,
                    isPhone = true,
                )
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = KcpSpacing.md),
        ) {
            Row(
                modifier = Modifier.align(Alignment.CenterStart),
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
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }

            Box(
                modifier = Modifier.align(Alignment.Center),
            ) {
                ListeningRankSegmentedPill(
                    selectedPeriod = selectedPeriod,
                    onPeriodSelected = onPeriodSelected,
                    isPhone = false,
                )
            }
        }
    }
}

@Composable
private fun ListeningRankSegmentedPill(
    selectedPeriod: ListeningRankPeriod,
    onPeriodSelected: (ListeningRankPeriod) -> Unit,
    isPhone: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val configuration = LocalConfiguration.current
    val compactPhone = isPhone && (configuration.screenWidthDp < 380 || configuration.fontScale > 1.2f)
    val itemHorizontalPadding = when {
        compactPhone -> 14.dp
        isPhone -> 18.dp
        else -> 20.dp
    }
    MeasuredSelection(
        selectedPeriod,
        modifier
            .clip(CircleShape)
            .background(Color(0xCCF8FCFF))
            .border(1.dp, Color(0x3300A8FF), CircleShape)
            .padding(3.dp),
        indicatorColor = Color(0xF5FFFFFF),
        indicatorShape = CircleShape,
        indicatorHeight = null,
        indicatorBorder = androidx.compose.foundation.BorderStroke(1.dp, Color(0x4200A8FF)),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            ListeningRankPeriod.entries.forEach { period ->
                val selected = period == selectedPeriod
                Box(
                    Modifier
                        .selectionTarget(period)
                        .clip(CircleShape)
                        .selectable(selected, role = Role.Tab) { onPeriodSelected(period) }
                        .padding(horizontal = itemHorizontalPadding, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        period.label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 13.sp,
                            fontWeight = if (isPhone && selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        color = selectionLabelColor(selected, Color(0xFF00A8FF), Color(0xFF64748B)),
                    )
                }
            }
        }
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
    isPhone: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val showPadSongTableHeader = !isPhone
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
        contentPadding = PaddingValues(
            start = if (isPhone) 12.dp else 16.dp,
            end = if (isPhone) 12.dp else 16.dp,
            top = if (isPhone) 2.dp else 0.dp,
            bottom = CompactPageVisualPolicy.PhoneBottomContentInset,
        ),
    ) {
        item("listening-rank-summary") {
            ListeningRankSummaryBar(
                entryCount = entries.size,
                accountPlayTotal = accountPlayTotal,
                dataDate = dataDate,
                isPhone = isPhone,
            )
        }
        when (state) {
            is ListeningRankState.Loading -> if (state.period == providerPeriod) {
                item("listening-rank-loading") {
                    Text(
                        "正在加载听歌排行…",
                        modifier = Modifier.padding(horizontal = if (isPhone) 4.dp else KcpSpacing.md, vertical = KcpSpacing.sm),
                        color = KcpTheme.colors.textSecondary,
                    )
                }
            }
            is ListeningRankState.Error -> if (state.period == providerPeriod) {
                item("listening-rank-error") {
                    Text(
                        "听歌排行暂时无法加载，请稍后重试。",
                        modifier = Modifier.padding(horizontal = if (isPhone) 4.dp else KcpSpacing.md, vertical = KcpSpacing.sm),
                        color = KcpTheme.colors.textSecondary,
                    )
                }
            }
            is ListeningRankState.Empty -> if (state.period == providerPeriod) {
                item("listening-rank-empty") {
                    Text(
                        "暂无听歌排行记录",
                        modifier = Modifier.padding(horizontal = if (isPhone) 4.dp else KcpSpacing.md, vertical = KcpSpacing.sm),
                        color = KcpTheme.colors.textSecondary,
                    )
                }
            }
            ListeningRankState.LoginRequired,
            ListeningRankState.Idle,
            is ListeningRankState.Content,
            -> Unit
        }
        if (entries.isNotEmpty()) {
        // Display verified ranking rows before optional metadata.
        if (showPadSongTableHeader) {
            stickyHeader("listening-rank-columns") {
                Box(Modifier.fillMaxWidth().background(Color(0xFFF8FCFF))) {
                    com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader()
                }
            }
        }
        itemsIndexed(entries, key = { _, entry -> entry.providerListeningRankStableKey() }) { index, entry ->
                        val current = entry.isCurrentListeningRankEntry(playerState)
                        val canonicalSong = entry.canonicalSong
                        val playbackEntry = queue[index]
                        val providerTruth = providerTruthState.rows[entry.providerListeningRankStableKey()]
                        LibrarySongRow(
                            presentation = if (isPhone) {
                                LibrarySongRowPresentation.PhoneCompact
                            } else {
                                LibrarySongRowPresentation.PadTable
                            },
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
                            artwork = {
                                ListeningRankArtwork(
                                    identity = entry.providerListeningRankStableKey(),
                                    artworkUrl = entry.artworkUrl,
                                    size = if (isPhone) 48.dp else 40.dp,
                                )
                            },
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
private fun ListeningRankSummaryBar(
    entryCount: Int,
    accountPlayTotal: Long?,
    dataDate: String?,
    isPhone: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (isPhone) 4.dp else KcpSpacing.md,
                vertical = if (isPhone) 6.dp else KcpSpacing.sm,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val summaryText = buildString {
            append("${entryCount} 首不同歌曲")
            when {
                accountPlayTotal != null -> append(" · 累计 ${accountPlayTotal} 次播放")
                !dataDate.isNullOrBlank() -> append(" · 数据日期 $dataDate")
                entryCount > 0 -> append(" · 账号排行数据")
                else -> append(" · 暂无统计")
            }
        }
        Text(
            text = summaryText,
            style = if (isPhone) {
                MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = KcpTheme.colors.textSecondary,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ListeningRankSummaryCard(
    period: ListeningRankPeriod,
    entryCount: Int,
    accountPlayTotal: Long?,
    dataDate: String?,
) {
    ListeningRankSummaryBar(
        entryCount = entryCount,
        accountPlayTotal = accountPlayTotal,
        dataDate = dataDate,
    )
}

internal fun listeningRankArtworkModel(artworkUrl: String?, loadFailed: Boolean = false): String? {
    if (loadFailed) return null
    val candidate = artworkUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return candidate.takeIf { it.toHttpUrlOrNull() != null }
}

@Composable
private fun ListeningRankArtwork(
    identity: String,
    artworkUrl: String?,
    size: Dp = 40.dp,
) {
    var artworkLoadFailed by remember(artworkUrl) { mutableStateOf(false) }
    val artworkModel = listeningRankArtworkModel(artworkUrl, artworkLoadFailed)
    if (artworkModel != null) {
        AsyncImage(
            model = artworkModel,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(KcpRadii.sm)),
            contentScale = ContentScale.Crop,
            onError = { artworkLoadFailed = true },
        )
    } else {
        ListeningRankFallbackArtwork(identity, size = size)
    }
}

@Composable
private fun ListeningRankFallbackArtwork(
    identity: String,
    size: Dp = 40.dp,
) {
    val seed = identity.hashCode() and Int.MAX_VALUE
    val palettes = listOf(
        listOf(Color(0xFF7E9FC1), Color(0xFFD6E8EF)),
        listOf(Color(0xFFB88982), Color(0xFFF2D7C8)),
        listOf(Color(0xFF879F8B), Color(0xFFE1E3C4)),
        listOf(Color(0xFF8F86AE), Color(0xFFE6DDF0)),
    )
    Box(
        modifier = Modifier
            .size(size)
            .background(Brush.linearGradient(palettes[seed % palettes.size]), RoundedCornerShape(KcpRadii.sm)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = .58f),
                radius = this.size.minDimension * .18f,
                center = Offset(this.size.width * .68f, this.size.height * .34f),
            )
            drawCircle(
                color = Color.White.copy(alpha = .34f),
                radius = this.size.minDimension * .28f,
                center = Offset(this.size.width * .30f, this.size.height * .78f),
            )
        }
    }
}
