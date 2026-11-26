package com.wenking.samoyedmusic.feature.localmusic
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState


import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.feature.favorite.PadSongListToolbar
import com.wenking.samoyedmusic.feature.favorite.PadSongTableHeader
import com.wenking.samoyedmusic.feature.favorite.ArtistGridCard
import com.wenking.samoyedmusic.feature.favorite.AlbumGridCard
import com.wenking.samoyedmusic.feature.favorite.MvGridCard
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.download.ActiveManagedDownload
import com.wenking.samoyedmusic.feature.download.ManagedDownloadActiveAction
import com.wenking.samoyedmusic.feature.download.ManagedDownloadActivePhase
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.library.DownloadedVideoLibraryItem
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadActiveItem
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetAvailability
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

internal data class DownloadSongsPresentation(
    val activeDownloads: List<ActiveManagedDownload>,
    val completedTracks: List<DownloadedKugouTrack>,
)

internal fun downloadSongsPresentation(
    activeDownloads: List<ActiveManagedDownload>,
    completedTracks: List<DownloadedKugouTrack>,
): DownloadSongsPresentation {
    val completedManagedIds = completedTracks.mapNotNullTo(hashSetOf(), DownloadedKugouTrack::managedDownloadId)
    return DownloadSongsPresentation(
        activeDownloads = activeDownloads.filterNot { it.managedDownloadId in completedManagedIds },
        completedTracks = completedTracks,
    )
}

internal data class ManagedDownloadActiveRowPresentation(
    val statusLabel: String,
    val progressFraction: Double?,
    val progressLabel: String?,
    val showIndeterminateProgress: Boolean,
    val action: ManagedDownloadActiveAction?,
    val canCancel: Boolean = true,
)

/** Show only our known Resume reasons; never expose raw Provider errors or internal codes. */
private fun resumeAuthorizationFailureLabel(detail: String?): String? = when (detail) {
    "ResumeAuthorization:AccountUnavailable" -> "登录状态失效，未继续下载"
    "ResumeAuthorization:UnprovenTaskAccount" -> "无法确认原任务账号，文件已保留"
    "ResumeAuthorization:AccountMismatch" -> "请使用原下载账号继续"
    "ResumeAuthorization:SessionChanged" -> "账号状态已变化，请重新验证"
    "ResumeAuthorization:AccessDenied" -> "当前账号无该音质下载权限"
    "ResumeAuthorization:AuthorizationUnresolved" -> "下载权限尚未验证"
    "ResumeAuthorization:SourceUnavailable" -> "精确音源暂不可用"
    "ResumeAuthorization:RenditionChanged" -> "音源信息已变化，文件已保留"
    "ResumeAuthorization:PartialMismatch" -> "已有文件不兼容，已保留"
    "ResumeAuthorization:ExplicitResumeRequired" -> "请重试以重新验证下载权限"
    else -> null
}

internal fun managedDownloadActiveRowPresentation(
    download: ActiveManagedDownload,
): ManagedDownloadActiveRowPresentation {
    val fraction = download.progressFraction?.coerceIn(0.0, 1.0)
    val action = when (download.phase) {
        ManagedDownloadActivePhase.Transferring -> ManagedDownloadActiveAction.Pause
        ManagedDownloadActivePhase.Paused -> ManagedDownloadActiveAction.Resume
        ManagedDownloadActivePhase.FailedTransfer,
        ManagedDownloadActivePhase.FailedPublication,
        -> ManagedDownloadActiveAction.Retry
        ManagedDownloadActivePhase.Starting,
        ManagedDownloadActivePhase.Resuming,
        ManagedDownloadActivePhase.Publishing,
        -> null
    }
    val status = when (download.phase) {
        ManagedDownloadActivePhase.Starting -> "准备下载"
        ManagedDownloadActivePhase.Transferring -> "下载中"
        ManagedDownloadActivePhase.Paused -> "已暂停"
        ManagedDownloadActivePhase.Resuming -> "正在继续"
        ManagedDownloadActivePhase.Publishing -> "正在处理"
        ManagedDownloadActivePhase.FailedTransfer -> resumeAuthorizationFailureLabel(download.failureDetail) ?: "下载失败"
        ManagedDownloadActivePhase.FailedPublication -> "处理失败"
    }
    val mayIndeterminate = download.phase in setOf(
        ManagedDownloadActivePhase.Starting,
        ManagedDownloadActivePhase.Transferring,
        ManagedDownloadActivePhase.Resuming,
        ManagedDownloadActivePhase.Publishing,
    )
    return ManagedDownloadActiveRowPresentation(
        statusLabel = status,
        progressFraction = fraction,
        progressLabel = fraction?.let { "${(it * 100.0).roundToInt()}%" },
        showIndeterminateProgress = fraction == null && mayIndeterminate,
        action = action,
    )
}

internal data class DownloadedVideoRowPresentation(
    val title: String,
    val metadataLabel: String,
    val availabilityLabel: String?,
    val isPlayable: Boolean,
)

internal fun downloadedVideoRowPresentation(
    item: DownloadedVideoLibraryItem,
): DownloadedVideoRowPresentation {
    val currentMetadata = when (val availability = item.assetAvailability) {
        is VideoDownloadAssetAvailability.Available -> availability.metadata
        is VideoDownloadAssetAvailability.Unreadable -> availability.metadata
        else -> null
    }
    val rendition = item.rendition
    val metadataLabel = buildList {
        add("O1 ${item.operationId.value}")
        val width = rendition.width?.takeIf { it > 0 }
        val height = rendition.height?.takeIf { it > 0 }
        if (width != null && height != null) add("${width}×${height}")
        rendition.codecFamily?.takeIf(String::isNotBlank)?.let(::add)
        rendition.containerFamily?.takeIf(String::isNotBlank)?.let(::add)
        val bytes = currentMetadata?.byteSize?.takeIf { it > 0L } ?: item.publishedAsset.byteSize
        add(formatDownloadedVideoBytes(bytes))
        add("完成 ${formatDownloadedVideoCompletionTime(item.completedAtEpochMillis)}")
    }.joinToString(" · ")
    val availabilityLabel = when (item.assetAvailability) {
        is VideoDownloadAssetAvailability.Available -> null
        VideoDownloadAssetAvailability.Missing -> "本地下载文件已不存在"
        is VideoDownloadAssetAvailability.Unreadable -> "本地下载文件无法读取"
        is VideoDownloadAssetAvailability.Inconsistent -> "本地下载文件状态不一致"
        is VideoDownloadAssetAvailability.InspectionError -> "无法检查本地下载文件"
    }
    return DownloadedVideoRowPresentation(
        title = item.title,
        metadataLabel = metadataLabel,
        availabilityLabel = availabilityLabel,
        isPlayable = item.assetAvailability is VideoDownloadAssetAvailability.Available,
    )
}

private fun formatDownloadedVideoBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatDownloadedVideoCompletionTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault()))

@Composable
fun LocalDownloadScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    externalLibrary: Stage1ExternalLocalLibraryState,
    downloadLibrary: ProductionDownloadLibrary,
    downloadedVideoLibraryState: VideoDownloadLibraryState = VideoDownloadLibraryState.Loading,
    mediaPermissionGranted: Boolean,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit = { entries, index ->
        onPlayQueue(entries.map { requireNotNull(it.song) }, index)
    },
    onQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit = { entries ->
        onQueueNext(entries.map { requireNotNull(it.song) })
    },
    modifier: Modifier = Modifier,
    onLocalArtistSongs: ((LocalArtistCollection) -> Unit)? = null,
    onLocalAlbumSongs: ((LocalAlbumCollection) -> Unit)? = null,
    onVideoClick: (String) -> Unit = {},
    onDownloadedVideoClick: (VideoDownloadOperationId) -> Unit = {},
    onDownloadedVideosVisible: () -> Unit = {},
    onDownloadedVideosHidden: () -> Unit = {},
    onVideoDownloadPause: (VideoDownloadOperationId) -> Unit = {},
    onVideoDownloadResume: (VideoDownloadOperationId) -> Unit = {},
    onVideoDownloadCancel: (VideoDownloadOperationId) -> Unit = {},
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
    localImportStateOwner: LocalImportUiStateOwner? = null,
    onRequestLocalAudioPermission: (((granted: Boolean, permanentlyDenied: Boolean) -> Unit) -> Unit) = {},
    onOpenLocalAudioSettings: () -> Unit = {},
    onLocalScanRequested: (FolderPolicy) -> Unit = {},
    onConfirmLocalImports: (Set<MediaStoreAssetKey>) -> Unit = {},
) {
    var selectedSection by rememberSaveable { mutableStateOf(LocalDownloadSection.Local) }
    val localPager = rememberPagerState(pageCount = { localMediaCategories(LocalDownloadSection.Local).size })
    val downloadedPager = rememberPagerState(pageCount = { localMediaCategories(LocalDownloadSection.Downloaded).size })
    val pagerState = if (selectedSection == LocalDownloadSection.Local) localPager else downloadedPager
    var searchState by remember { mutableStateOf(CollectionSearchState()) }
    val sortPreferences = rememberCollectionSortPreferenceStore()
    fun sortScope(section: LocalDownloadSection): String =
        if (section == LocalDownloadSection.Local) "device:local:songs" else "device:download:songs"
    var sortState by remember {
        mutableStateOf(CollectionSortState.create(
            localTrackSortOptions(selectedSection),
            sortPreferences.read(sortScope(selectedSection), localTrackSortOptions(selectedSection)),
        ))
    }
    var selectionState by remember { mutableStateOf(CollectionSelectionState<String>()) }
    var sortExpanded by remember { mutableStateOf(false) }
    var pageMoreExpanded by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<LocalConfirmationRequest?>(null) }
    var operationNotice by remember { mutableStateOf<String?>(null) }
    val operationScope = rememberCoroutineScope()
    val localImportOwner = remember(localImportStateOwner) {
        localImportStateOwner ?: LocalImportUiStateOwner()
    }

    val availableCategories = localMediaCategories(selectedSection)
    val activeCategory = availableCategories[pagerState.settledPage]

    LaunchedEffect(selectedSection, pagerState.settledPage) {
        searchState = searchState.cancel()
        selectionState = selectionState.exit()
        sortExpanded = false
    }

    LaunchedEffect(activeCategory) {
        if (activeCategory == LocalMediaCategory.Videos) {
            onDownloadedVideosVisible()
        } else {
            onDownloadedVideosHidden()
        }
    }

    val downloadSongs = downloadSongsPresentation(
        activeDownloads = downloadLibrary.activeDownloads,
        completedTracks = downloadLibrary.downloadedTracks,
    )
    val localTracks: List<LocalDownloadTrack> = derivedLocalTracks(
        externalTracks = externalLibrary.externalTracks,
        managedDownloads = downloadSongs.completedTracks,
    )
    val sourceTracks: List<LocalDownloadTrack> = when (selectedSection) {
        LocalDownloadSection.Local -> localTracks
        LocalDownloadSection.Downloaded -> downloadSongs.completedTracks
    }
    val activeDownloads = if (selectedSection == LocalDownloadSection.Downloaded) {
        downloadSongs.activeDownloads
    } else {
        emptyList()
    }
    val sortOptions = localTrackSortOptions(selectedSection)
    val collection = localTrackCollectionResult(sourceTracks, searchState, sortState, sortOptions)
    val visibleTracks = collection.tracks
    val selectedTracks = visibleTracks.filter { it.id in selectionState.selectedIds }
    val localPlan = localSelectionPlan(selectedTracks)
    val selectionPolicy = when (selectedSection) {
        LocalDownloadSection.Local -> localUnionSelectionPolicy(localPlan)
        LocalDownloadSection.Downloaded -> CollectionSelectionPolicies.download
    }

    LibraryCollectionSearchActivity(
        isActive = activeCategory == LocalMediaCategory.Songs && searchState.isActive,
        onActiveChange = onCollectionSearchActiveChange,
    )

    fun resetSongModes() {
        searchState = CollectionSearchState()
        selectionState = CollectionSelectionState()
        sortExpanded = false
    }

    fun startScan() {
        localImportOwner.open()
    }

    fun requestLocalAudioPermission() {
        onRequestLocalAudioPermission { granted, permanentlyDenied ->
            if (granted) {
                localImportOwner.onPermissionGranted()
            } else {
                localImportOwner.onPermissionDenied(permanentlyDenied)
            }
        }
    }

    LaunchedEffect(visibleTracks.map { it.id }) {
        selectionState = selectionState.reconcile(visibleTracks.map { it.id })
    }
    LibraryCollectionBackHandler(
        searchActive = searchState.isActive,
        selectionActive = selectionState.isActive,
        onCancelSearch = { searchState = searchState.cancel() },
        onExitSelection = { selectionState = selectionState.exit() },
    )

    BoxWithConstraints(modifier.fillMaxSize()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val presentation = collectionAdaptiveSurfacePresentation(maxWidth.value.toInt())
        val sortPresentation = collectionPickerPresentation(maxWidth.value.toInt())
        val songColumnPolicy = canonicalResponsiveSongColumnPolicy(maxWidth.value)
        LocalBackground(Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Library, compactHorizontalPadding = if (isPhone) 0.dp else null) {
            val permissionRecovery = if (selectedSection == LocalDownloadSection.Local) {
                localPermissionRecoveryPresentation(
                    tracks = externalLibrary.externalTracks,
                    mediaPermissionGranted = mediaPermissionGranted,
                    importState = localImportOwner.state,
                )
            } else {
                null
            }
            val header: @Composable () -> Unit = {
                LocalHeader(
                    selectedSection = selectedSection,
                    onSectionSelected = { section ->
                        selectedSection = section
                        resetSongModes()
                        sortState = CollectionSortState.create(
                            localTrackSortOptions(section),
                            sortPreferences.read(sortScope(section), localTrackSortOptions(section)),
                        )
                    },
                    onBack = onBack,
                    onMore = if (selectedSection == LocalDownloadSection.Local) {
                        { pageMoreExpanded = true }
                    } else null,
                    isPhone = isPhone,
                )
                Spacer(Modifier.height(if (isPhone) 2.dp else KcpSpacing.sm))
                permissionRecovery?.let { presentation ->
                    LocalPermissionRecoveryBanner(
                        presentation = presentation,
                        onAction = {
                            when (presentation.action) {
                                LocalPermissionRecoveryAction.RequestRuntimePermission -> requestLocalAudioPermission()
                                LocalPermissionRecoveryAction.OpenSettings -> onOpenLocalAudioSettings()
                            }
                        },
                        modifier = if (isPhone) Modifier.padding(horizontal = CompactPageVisualPolicy.PhoneHorizontalPadding) else Modifier,
                    )
                    Spacer(Modifier.height(if (isPhone) 4.dp else KcpSpacing.sm))
                }
            }
            val categoryTabs: @Composable () -> Unit = {
                PadLibraryCategoryTabs(
                    items = availableCategories,
                    selected = availableCategories[pagerState.currentPage],
                    label = LocalMediaCategory::label,
                    onSelected = { category ->
                        operationScope.launch { pagerState.animateScrollToPage(availableCategories.indexOf(category)) }
                        resetSongModes()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    centered = true,
                )
                if (!isPhone) Spacer(Modifier.height(KcpSpacing.xs))
            }
            val footer: (@Composable () -> Unit)? = null
            Column(Modifier.fillMaxSize()) {
                header()
                categoryTabs()
                // Local has 3 pages; Downloaded has 2. Do not reuse the
                // previous section's LazyLayoutPager key/index map.
                key(selectedSection) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    key = { availableCategories[it].name },
                ) { page ->
            val pageModifier = Modifier.fillMaxSize().then(if (isPhone) Modifier else Modifier.padding(vertical = KcpSpacing.xs))
            when (availableCategories[page]) {
                LocalMediaCategory.Songs -> LocalSongsContent(
                        tracks = visibleTracks,
                        activeDownloads = activeDownloads,
                        collection = collection,
                        playerState = playerState,
                        searchState = searchState,
                        selectionState = selectionState,
                        selectionPolicy = selectionPolicy,
                        sortOptions = sortOptions,
                        sortPresentation = sortPresentation,
                        sortState = sortState,
                        sortExpanded = sortExpanded,
                        onPlayQueue = onPlayQueue,
                        onPlayQueueEntries = onPlayQueueEntries,
                        onPlayPause = onPlayPause,
                        onSearchStateChange = {
                            searchState = it
                            if (it.isActive) sortExpanded = false
                        },
                        onSortExpandedChange = { sortExpanded = it },
                        onSortOptionSelected = { option ->
                            sortState = sortState.select(option.id, sortOptions)
                            sortPreferences.write(sortScope(selectedSection), sortState.selectedOptionId, sortOptions)
                            sortExpanded = false
                        },
                        onSelectionStateChange = { selectionState = it },
                        onRowMore = { track, anchor ->
                            requestLocalTrackSongActions(
                                track = track,
                                context = if (selectedSection == LocalDownloadSection.Local) {
                                    SongActionContext.LocalLibrary
                                } else {
                                    SongActionContext.DownloadCollection
                                },
                                anchor = anchor,
                                onRemoveLocalConfirmed = null,
                                onSongActionRequest = onSongActionRequest,
                            )
                        },
                        onSelectionAction = { action ->
                            val selected = selectedTracks
                            val plan = localSelectionPlan(selected)
                            when (action) {
                                CollectionSelectionActionId.Play -> plan.playbackEntries.takeIf { it.isNotEmpty() }
                                    ?.let { onPlayQueueEntries(it, 0) }
                                CollectionSelectionActionId.PlayNext -> plan.playbackEntries.takeIf { it.isNotEmpty() }
                                    ?.let(onQueueNextEntries)
                                CollectionSelectionActionId.AddTo -> {
                                    PlaylistAddRequest.of(plan.playlistSongs.takeIf { plan.allPlaylistEligible }.orEmpty())
                                        ?.let(onAddToPlaylist)
                                    selectionState = selectionState.exit()
                                }
                                CollectionSelectionActionId.RemoveLocal -> confirmation = localConfirmationRequest(LocalConfirmationKind.RemoveLocal, selected)
                                CollectionSelectionActionId.DeleteDownload -> confirmation = localConfirmationRequest(LocalConfirmationKind.DeleteDownload, selected)
                                else -> Unit
                            }
                        },
                    onVideoClick = onVideoClick,
                    onActiveDownloadAction = downloadLibrary::performActiveDownloadAction,
                    header = {},
                    categoryTabs = {},
                    footer = footer,
                    columnPolicy = songColumnPolicy,
                    modifier = pageModifier,
                )
                LocalMediaCategory.Artists -> LocalArtistsBrowse(
                    artists = groupLocalArtists(localTracks),
                    onArtistSelected = onLocalArtistSongs,
                    header = {},
                    categoryTabs = {},
                    footer = footer,
                    modifier = pageModifier,
                )
                LocalMediaCategory.Albums -> LocalAlbumsBrowse(
                    albums = groupLocalAlbums(localTracks),
                    onAlbumSelected = onLocalAlbumSongs,
                    header = {},
                    categoryTabs = {},
                    footer = footer,
                    modifier = pageModifier,
                )
                LocalMediaCategory.Videos -> DownloadedVideosContent(
                    state = downloadedVideoLibraryState,
                    onVideoClick = onDownloadedVideoClick,
                    onPause = onVideoDownloadPause,
                    onResume = onVideoDownloadResume,
                    onCancel = onVideoDownloadCancel,
                    header = {},
                    categoryTabs = {},
                    modifier = pageModifier,
                )
            }
                }
                }
            }
        }
        LocalPageMoreSurface(
            expanded = pageMoreExpanded,
            presentation = presentation,
            onDismiss = { pageMoreExpanded = false },
            onAction = { action ->
                pageMoreExpanded = false
                when (action.id) {
                    LocalPageActionId.ScanSongs -> startScan()
                }
            },
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = 24.dp),
        )
        confirmation?.let { request ->
            LocalConfirmationSurface(
                request = request,
                presentation = presentation,
                onDismiss = { confirmation = null },
                onConfirm = {
                    when (request.kind) {
                        LocalConfirmationKind.RemoveLocal -> {
                            operationNotice = "当前版本暂不支持移除已导入的本地歌曲"
                        }
                        LocalConfirmationKind.DeleteDownload -> {
                            operationNotice = "正在删除 ${request.trackIds.size} 首…"
                            operationScope.launch {
                                operationNotice = managedDownloadDeleteNotice(
                                    downloadLibrary.deleteTracks(request.trackIds),
                                )
                            }
                        }
                    }
                    selectionState = selectionState.exit()
                    confirmation = null
                },
            )
        }
        operationNotice?.let { notice ->
            LocalNoticeSurface(notice = notice, onDismiss = { operationNotice = null })
        }
        LocalImportSurface(
            owner = localImportOwner,
            onRequestPermission = ::requestLocalAudioPermission,
            onOpenSettings = onOpenLocalAudioSettings,
            onScanRequested = onLocalScanRequested,
            onConfirmImport = onConfirmLocalImports,
        )
    }
}

@Composable
private fun LocalSongsContent(
    tracks: List<LocalDownloadTrack>,
    activeDownloads: List<ActiveManagedDownload>,
    collection: LocalTrackCollectionResult,
    playerState: PlayerUiState,
    searchState: CollectionSearchState,
    selectionState: CollectionSelectionState<String>,
    selectionPolicy: CollectionSelectionActionPolicy,
    sortOptions: List<CollectionSortOption<LocalDownloadTrack>>,
    sortPresentation: CollectionPickerPresentation,
    sortState: CollectionSortState,
    sortExpanded: Boolean,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSearchStateChange: (CollectionSearchState) -> Unit,
    onSortExpandedChange: (Boolean) -> Unit,
    onSortOptionSelected: (CollectionSortOption<LocalDownloadTrack>) -> Unit,
    onSelectionStateChange: (CollectionSelectionState<String>) -> Unit,
    onRowMore: (LocalDownloadTrack, SongOverflowAnchor?) -> Unit,
    onSelectionAction: (CollectionSelectionActionId) -> Unit,
    onVideoClick: (String) -> Unit,
    onActiveDownloadAction: (String, ManagedDownloadActiveAction) -> Boolean,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    footer: (@Composable () -> Unit)?,
    columnPolicy: CanonicalSongColumnPolicy,
    modifier: Modifier = Modifier,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val trackIds = remember(tracks) { tracks.map(LocalDownloadTrack::id) }
    val playbackEntries = remember(tracks) {
        tracks.filter(LocalDownloadTrack::isPlaybackEligible).map(LocalDownloadTrack::asPlaybackQueueEntry)
    }
    Column(modifier.fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(
                start = if (isPhone) 12.dp else 0.dp,
                end = if (isPhone) 12.dp else 0.dp,
                top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else 0.dp,
                bottom = if (selectionState.isActive) KcpSpacing.sm else miniPlayerScrollClearance(
                    if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp,
                ),
            ),
        ) {
            item("local-header") { header() }
            stickyHeader("local-song-controls") {
                Column(Modifier.fillMaxWidth()) {
                    categoryTabs()
                    when {
                        searchState.isActive -> LibraryScopedSearchBar(
                state = searchState,
                onQueryChange = { onSearchStateChange(searchState.updateQuery(it)) },
                onCancel = { onSearchStateChange(searchState.cancel()) },
                modifier = Modifier.padding(
                    horizontal = if (isPhone) 4.dp else 0.dp,
                    vertical = if (isPhone) 4.dp else 0.dp,
                ),
            )

                        selectionState.isActive -> LibrarySelectionHeader(
                selectedCount = selectionState.selectedCount,
                allSelected = selectionState.isAllSelected(trackIds),
                onToggleAll = {
                    onSelectionStateChange(
                        if (selectionState.isAllSelected(trackIds)) selectionState.deselectAll()
                        else selectionState.selectAll(trackIds),
                    )
                },
                onDone = { onSelectionStateChange(selectionState.exit()) },
                modifier = Modifier.padding(
                    horizontal = if (isPhone) 4.dp else 0.dp,
                    vertical = if (isPhone) 4.dp else 0.dp,
                ),
            )

                        else -> PadSongListToolbar(
                songCount = tracks.size,
                onPlayAll = { if (playbackEntries.isNotEmpty()) onPlayQueueEntries(playbackEntries, 0) },
                onSearchClick = { onSearchStateChange(searchState.activate()) },
                onSortClick = { onSortExpandedChange(!sortExpanded) },
                onManageClick = { onSelectionStateChange(selectionState.enter()) },
                sortExpanded = sortExpanded,
                modifier = Modifier.padding(horizontal = if (isPhone) 4.dp else 0.dp),
                sortPickerContent = {
                    LibrarySortPicker(
                        expanded = sortExpanded,
                        presentation = sortPresentation,
                        state = sortState,
                        options = sortOptions,
                        onOptionSelected = onSortOptionSelected,
                        onDismissRequest = { onSortExpandedChange(false) },
                    )
                },
                        )
                    }
                    if (!isPhone) PadSongTableHeader()
                }
            }
            if (activeDownloads.isNotEmpty()) {
                item("managed-download-active-heading") {
                    Text(
                        text = "下载中 ${activeDownloads.size} 首",
                        modifier = Modifier.fillMaxWidth().padding(horizontal = KcpSpacing.sm, vertical = KcpSpacing.xs),
                        style = MaterialTheme.typography.titleSmall,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(activeDownloads, key = { download -> "active:${download.managedDownloadId}" }) { download ->
                    ManagedDownloadActiveRow(
                        download = download,
                        onAction = { action -> onActiveDownloadAction(download.managedDownloadId, action) },
                    )
                }
            }
            if (collection.isExplicitNoResult) {
                item("local-no-results") {
                    LibrarySearchNoResults(searchState.query, Modifier.fillMaxWidth())
                }
            } else {
                localTrackRows(
                tracks = tracks,
                collection = collection,
                playerState = playerState,
                columnPolicy = columnPolicy,
                selectionState = selectionState,
                onPlayTrack = { track ->
                    val request = localPlaybackRequest(tracks, track.id) ?: return@localTrackRows
                    if (isCurrentLocalTrackOccurrence(playerState, track)) {
                        onPlayPause()
                    } else {
                        onPlayQueueEntries(request.entries, request.startIndex)
                    }
                },
                onToggleSelection = { onSelectionStateChange(selectionState.toggle(it.id)) },
                onTrackOverflow = onRowMore,
                onVideoClick = onVideoClick,
                )
            }
            footer?.let { footerContent -> item("local-footer") { footerContent() } }
        }
        if (selectionState.isActive) {
            LibrarySelectionActionBar(
                policy = selectionPolicy,
                selectedCount = selectionState.selectedCount,
                onAction = onSelectionAction,
            )
        }
    }
}

private fun isCurrentLocalTrackOccurrence(playerState: PlayerUiState, track: LocalDownloadTrack): Boolean {
    val current = playerState.currentOccurrence ?: return false
    val selected = track.asPlaybackQueueEntry()
    return current.song?.id == selected.song?.id && current.source == selected.source &&
        current.sourceContext == selected.sourceContext
}

private fun LazyListScope.localTrackRows(
    tracks: List<LocalDownloadTrack>,
    collection: LocalTrackCollectionResult,
    playerState: PlayerUiState,
    columnPolicy: CanonicalSongColumnPolicy,
    selectionState: CollectionSelectionState<String>,
    onPlayTrack: (LocalDownloadTrack) -> Unit,
    onToggleSelection: (LocalDownloadTrack) -> Unit,
    onTrackOverflow: (LocalDownloadTrack, SongOverflowAnchor?) -> Unit,
    onVideoClick: (String) -> Unit,
) {
    itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                    val song = track.asPlaybackSong()
                    val current = isCurrentLocalTrackOccurrence(playerState, track)
                    LibrarySongRow(
                        presentation = com.wenking.samoyedmusic.feature.library.components.responsiveLibrarySongRowPresentation(),
                        rowNumber = index + 1,
                        title = track.title,
                        titleMatchRanges = collection.titleMatches[track.id].orEmpty(),
                        isCurrentSong = current,
                        isPlaying = current && playerState.isPlaying,
                        compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                            artist = if (track is LocalExternalTrack && !track.isPlayable) {
                                "${track.artist} · ${track.availabilityLabel ?: "不可播放"}"
                            } else track.artist,
                            highestKnownQuality = track.quality,
                            durationLabel = formatLibraryDuration(track.durationMs),
                        ),
                        onRowPlayback = { onPlayTrack(track) },
                        onOverflow = { anchor -> onTrackOverflow(track, anchor) },
                        artwork = {
                            LocalArtwork(
                                track = track,
                                size = if (LocalConfiguration.current.screenWidthDp.dp < 600.dp) 48.dp else LibraryDensity.songArtworkSize,
                            )
                        },
                        titleTrailing = {
                            if (columnPolicy.showQualityInTitle) LibraryQualityBadge(track.quality)
                            if (track is LocalExternalTrack && !track.isPlayable) {
                                Text(
                                    text = track.availabilityLabel ?: "不可播放",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = KcpTheme.colors.textSecondary,
                                )
                            }
                        },
                        // A local file has no verified online MV identity by default.
                        onMv = null,
                        selection = if (selectionState.isActive) LibrarySongRowSelection(
                            selected = track.id in selectionState.selectedIds,
                            onToggle = { onToggleSelection(track) },
                        ) else null,
                        metadata = {
                            if (columnPolicy.showArtistColumn) LibraryHighlightedMatchText(
                                track.artist,
                                collection.artistMatches[track.id].orEmpty(),
                                Modifier.weight(CanonicalSongColumnMetrics.artistWeight).padding(horizontal = KcpSpacing.xs),
                                color = KcpTheme.colors.textSecondary,
                            )
                            if (columnPolicy.showQualityColumn) {
                                LibraryQualityCell(track.quality, Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
                            }
                            LibraryMetadataCell(
                                formatLibraryDuration(track.durationMs),
                                Modifier.weight(CanonicalSongColumnMetrics.durationWeight),
                            )
                        },
                        playbackEnabled = track.isPlaybackEligible(),
                    )
    }
}

@Composable
internal fun ManagedDownloadActiveRow(
    download: ActiveManagedDownload,
    onAction: (ManagedDownloadActiveAction) -> Unit,
) {
    val presentation = managedDownloadActiveRowPresentation(download)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KcpSpacing.xs, vertical = KcpSpacing.xxs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = KcpSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(KcpTheme.colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = download.title.take(1),
                    color = KcpTheme.colors.accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = download.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
                ) {
                    Text(
                        text = download.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = KcpTheme.colors.textSecondary,
                        maxLines = 1,
                    )
                    Text(
                        text = presentation.statusLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = KcpTheme.colors.textSecondary,
                    )
                    presentation.progressLabel?.let { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = KcpTheme.colors.accent,
                        )
                    }
                }
            }
            presentation.action?.let { action ->
                TextButton(onClick = { onAction(action) }) {
                    Text(
                        when (action) {
                            ManagedDownloadActiveAction.Pause -> "暂停"
                            ManagedDownloadActiveAction.Resume -> "继续"
                            ManagedDownloadActiveAction.Retry -> "重试"
                            ManagedDownloadActiveAction.Cancel -> "取消"
                        },
                    )
                }
            }
            if (presentation.canCancel) {
                TextButton(onClick = { onAction(ManagedDownloadActiveAction.Cancel) }) {
                    Text("取消")
                }
            }
        }
        when {
            presentation.progressFraction != null -> LinearProgressIndicator(
                progress = { presentation.progressFraction.toFloat() },
                modifier = Modifier.fillMaxWidth().padding(start = 60.dp, end = KcpSpacing.sm).height(3.dp),
                color = KcpTheme.colors.accent,
                trackColor = KcpTheme.colors.divider,
            )
            presentation.showIndeterminateProgress -> LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(start = 60.dp, end = KcpSpacing.sm).height(3.dp),
                color = KcpTheme.colors.accent,
                trackColor = KcpTheme.colors.divider,
            )
        }
    }
}

@Composable
private fun DownloadedVideosContent(
    state: VideoDownloadLibraryState,
    onVideoClick: (VideoDownloadOperationId) -> Unit,
    onPause: (VideoDownloadOperationId) -> Unit,
    onResume: (VideoDownloadOperationId) -> Unit,
    onCancel: (VideoDownloadOperationId) -> Unit,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else 0.dp,
            bottom = miniPlayerScrollClearance(if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp),
        ),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
    ) {
        item("local-header") { header() }
        stickyHeader("download-video-categories") {
            Box(Modifier.fillMaxWidth()) { categoryTabs() }
        }
        when (state) {
            VideoDownloadLibraryState.Loading -> item("download-video-loading") {
                DownloadedVideoLibraryMessage("正在读取已下载视频…", isPhone = isPhone)
            }
            VideoDownloadLibraryState.Empty -> item("download-video-empty") {
                DownloadedVideoLibraryMessage("暂无已下载视频", isPhone = isPhone)
            }
            is VideoDownloadLibraryState.RepositoryError -> item("download-video-error") {
                DownloadedVideoLibraryMessage("已下载视频列表读取失败", isPhone = isPhone)
            }
            is VideoDownloadLibraryState.Content -> {
                if (state.activeRows.isNotEmpty()) {
                    item("download-video-active-heading") {
                        DownloadedVideoLibraryMessage("正在下载", isPhone = isPhone)
                    }
                    items(state.activeRows, key = { "active:${it.operationId.value}" }) { item ->
                        ActiveVideoDownloadRow(item, onPause, onResume, onCancel, isPhone = isPhone)
                    }
                }
                if (state.rows.isNotEmpty()) {
                    item("download-video-completed-heading") {
                        DownloadedVideoLibraryMessage("已下载", isPhone = isPhone)
                    }
                    item("download-video-count") {
                        LibraryBrowseCount(
                            "${state.rows.size}个视频",
                            modifier = Modifier.padding(horizontal = if (isPhone) 4.dp else 0.dp),
                        )
                    }
                }
                if (isPhone) {
                    items(state.rows.chunked(2), key = { "videos:${it.first().operationId.value}" }) { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = CompactPageVisualPolicy.PhoneHorizontalPadding),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            row.forEach { video ->
                                val presentation = remember(video) { downloadedVideoRowPresentation(video) }
                                MvGridCard(
                                    title = presentation.title,
                                    subtitle = presentation.metadataLabel,
                                    durationText = null,
                                    artworkUrl = null,
                                    onClick = if (presentation.isPlayable) { { onVideoClick(video.operationId) } } else null,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                } else {
                    items(state.rows.chunked(4), key = { "videos:${it.first().operationId.value}" }) { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            row.forEach { video ->
                                val presentation = remember(video) { downloadedVideoRowPresentation(video) }
                                MvGridCard(
                                    title = presentation.title,
                                    subtitle = presentation.metadataLabel,
                                    durationText = null,
                                    artworkUrl = null,
                                    onClick = if (presentation.isPlayable) { { onVideoClick(video.operationId) } } else null,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(KcpSpacing.sm)) }
    }
}

@Composable
private fun ActiveVideoDownloadRow(
    item: VideoDownloadActiveItem,
    onPause: (VideoDownloadOperationId) -> Unit,
    onResume: (VideoDownloadOperationId) -> Unit,
    onCancel: (VideoDownloadOperationId) -> Unit,
    isPhone: Boolean = false,
) {
    val phaseLabel = when (item.phase) {
        VideoDownloadAttemptPhase.Ready -> "等待下载"
        VideoDownloadAttemptPhase.Resolving -> "正在准备下载"
        VideoDownloadAttemptPhase.TransferInProgress -> "下载中"
        VideoDownloadAttemptPhase.Paused -> "已暂停"
        VideoDownloadAttemptPhase.TransferBytesComplete,
        VideoDownloadAttemptPhase.PublishingIntent,
        VideoDownloadAttemptPhase.MediaStorePending,
        VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit -> "正在完成下载"
        VideoDownloadAttemptPhase.FailedSource -> "视频来源失败"
        VideoDownloadAttemptPhase.FailedTransfer -> "下载失败"
        VideoDownloadAttemptPhase.FailedPublish -> "保存视频失败"
        VideoDownloadAttemptPhase.CleanupRequired -> "下载需要清理"
    }
    val bytesLabel = item.bytesStored?.let { stored ->
        val total = item.totalBytes
        if (total == null) formatDownloadedVideoBytes(stored)
        else "${formatDownloadedVideoBytes(stored)} / ${formatDownloadedVideoBytes(total)}"
    }
    Column(
        Modifier.fillMaxWidth().padding(
            horizontal = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else KcpSpacing.sm,
            vertical = KcpSpacing.xs,
        ),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
    ) {
        Text(item.title, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textPrimary)
        Text(
            buildList {
                add("O1 ${item.operationId.value}")
                val width = item.rendition.width?.takeIf { it > 0 }
                val height = item.rendition.height?.takeIf { it > 0 }
                if (width != null && height != null) add("${width}×${height}")
                item.rendition.codecFamily?.let(::add)
            }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = KcpTheme.colors.textSecondary,
        )
        Text(phaseLabel, style = MaterialTheme.typography.labelMedium, color = KcpTheme.colors.textSecondary)
        bytesLabel?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = KcpTheme.colors.textSecondary) }
        item.failureDetail?.takeIf(String::isNotBlank)?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
        }
        item.commandNotice?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = KcpTheme.colors.textSecondary)
        }
        val fraction = item.fraction
        when {
            fraction != null -> LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(3.dp),
            )
            item.phase in setOf(VideoDownloadAttemptPhase.Resolving, VideoDownloadAttemptPhase.TransferInProgress) ->
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
            when (item.phase) {
                VideoDownloadAttemptPhase.Ready,
                VideoDownloadAttemptPhase.Resolving,
                VideoDownloadAttemptPhase.TransferInProgress ->
                    TextButton(onClick = { onPause(item.operationId) }) { Text("暂停") }
                VideoDownloadAttemptPhase.Paused ->
                    TextButton(
                        onClick = { onResume(item.operationId) },
                        enabled = item.commandNotice != "已安排恢复",
                    ) { Text("继续") }
                VideoDownloadAttemptPhase.FailedSource,
                VideoDownloadAttemptPhase.FailedTransfer -> if (item.rendition.backend == com.wenking.samoyedmusic.core.remote.KugouBackend.LITE) {
                    TextButton(
                        onClick = { onResume(item.operationId) },
                        enabled = item.commandNotice != "已安排恢复",
                    ) { Text("重试") }
                }
                else -> Unit
            }
            TextButton(onClick = { onCancel(item.operationId) }) { Text("取消") }
        }
    }
}

@Composable
private fun DownloadedVideoLibraryMessage(
    text: String,
    isPhone: Boolean = false,
) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().padding(
            horizontal = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else KcpSpacing.sm,
            vertical = KcpSpacing.md,
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = KcpTheme.colors.textSecondary,
    )
}

@Composable
private fun DownloadedVideoRow(
    item: DownloadedVideoLibraryItem,
    onVideoClick: (VideoDownloadOperationId) -> Unit,
) {
    val presentation = remember(item) { downloadedVideoRowPresentation(item) }
    val interaction = Modifier.then(
        if (presentation.isPlayable) {
            Modifier.clickable(role = Role.Button) { onVideoClick(item.operationId) }
        } else {
            Modifier
        },
    )
    Row(
        modifier = interaction
            .fillMaxWidth()
            .padding(horizontal = KcpSpacing.sm, vertical = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        Box(
            modifier = Modifier
                .width(96.dp)
                .height(56.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(KcpTheme.colors.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "视频",
                style = MaterialTheme.typography.labelLarge,
                color = KcpTheme.colors.textSecondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = presentation.title,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Text(
                text = presentation.metadataLabel,
                style = MaterialTheme.typography.bodySmall,
                color = KcpTheme.colors.textSecondary,
                maxLines = 2,
            )
            presentation.availabilityLabel?.let { unavailable ->
                Text(
                    text = unavailable,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (presentation.isPlayable) {
            Text("›", style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textSecondary)
        } else {
            Text("不可用", style = MaterialTheme.typography.labelMedium, color = KcpTheme.colors.textSecondary)
        }
    }
}

@Composable
private fun LocalArtistsBrowse(
    artists: List<LocalArtistCollection>,
    onArtistSelected: ((LocalArtistCollection) -> Unit)?,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    footer: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) = LocalBrowseGrid(artists.size, header, categoryTabs, footer, modifier, phoneColumns = 3) { index, cardModifier ->
    val artist = artists[index]
    ArtistGridCard(
        name = artist.artist,
        subtitle = "${artist.songCount} 首歌曲",
        artworkUrl = artist.artworkUrl,
        onClick = { onArtistSelected?.invoke(artist) },
        modifier = cardModifier,
    )
}

@Composable
private fun LocalAlbumsBrowse(
    albums: List<LocalAlbumCollection>,
    onAlbumSelected: ((LocalAlbumCollection) -> Unit)?,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    footer: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) = LocalBrowseGrid(albums.size, header, categoryTabs, footer, modifier, phoneColumns = 2) { index, cardModifier ->
    val album = albums[index]
    AlbumGridCard(
        title = album.album,
        subtitle = "${album.artist} · ${album.songCount} 首歌曲",
        artworkUrl = album.artworkUrl,
        onClick = onAlbumSelected?.let { callback -> { callback(album) } },
        modifier = cardModifier,
        useSettingsGroupSurface = true,
    )
}

@Composable
private fun LocalBrowseGrid(
    itemCount: Int,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    footer: (@Composable () -> Unit)?,
    modifier: Modifier,
    phoneColumns: Int = 2,
    item: @Composable (Int, Modifier) -> Unit,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val columns = if (isPhone) phoneColumns else 5
    val rowHorizontalPadding = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else 24.dp
    val gridSpacing = if (isPhone) 12.dp else 16.dp
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else 0.dp,
            bottom = miniPlayerScrollClearance(if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp),
        ),
        verticalArrangement = Arrangement.spacedBy(gridSpacing),
    ) {
        item("local-header") { header() }
        stickyHeader("local-categories") {
            Box(Modifier.fillMaxWidth()) { categoryTabs() }
        }
        items((0 until itemCount).chunked(columns)) { indices ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = rowHorizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
            ) {
                indices.forEach { index -> item(index, Modifier.weight(1f)) }
                repeat(columns - indices.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        footer?.let { footerContent ->
            item("local-footer") {
                Box(Modifier.fillMaxWidth().padding(horizontal = if (isPhone) 12.dp else 0.dp)) {
                    footerContent()
                }
            }
        }
    }
}

@Composable
private fun LocalBrowseRow(
    title: String,
    subtitle: String,
    artworkStyle: LocalArtworkStyle,
    onClick: (() -> Unit)?,
) {
    val interaction = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        Modifier.fillMaxWidth().height(64.dp).then(interaction).padding(horizontal = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        LocalGroupArtwork(artworkStyle)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = KcpTheme.colors.textSecondary)
        }
        if (onClick != null) Text("›", style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textSecondary)
    }
}
