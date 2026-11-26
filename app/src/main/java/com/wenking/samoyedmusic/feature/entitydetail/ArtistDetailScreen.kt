package com.wenking.samoyedmusic.feature.entitydetail
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState


import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.*
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.feature.metadata.MetadataQualityEvidence
import com.wenking.samoyedmusic.feature.metadata.songMetadataPresentation
import com.wenking.samoyedmusic.feature.metadata.rememberProviderSongTruthForSongs
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouSearchVideoRepository
import com.wenking.samoyedmusic.feature.video.videoCatalogGridColumns
import com.wenking.samoyedmusic.feature.video.defaultVideoRelationRepository
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import kotlinx.coroutines.launch

enum class ArtistDetailTab(val label: String) { Songs("歌曲"), Albums("专辑"), Videos("视频"), Details("详情") }

internal const val ArtistIntroductionCollapsedMaxLines = 3

data class ArtistIntroductionState(
    val isExpanded: Boolean = false,
) {
    val actionLabel: String
        get() = if (isExpanded) "收起" else "展开"

    fun toggle(hasIntroduction: Boolean): ArtistIntroductionState =
        if (hasIntroduction) copy(isExpanded = !isExpanded) else this
}

@Composable
fun ArtistDetailScreen(
    detail: ArtistDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAlbumClick: (String) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)? = null,
    onCatalogVideoClick: ((SearchVideoResult) -> Unit)? = null,
    isFavorite: Boolean,
    onFavoriteToggle: (() -> Unit)?,
    favoriteStatusLabel: String? = null,
    modifier: Modifier = Modifier,
    songTotal: Int = detail.songs.size,
    songsHasMore: Boolean = false,
    songsLoadingMore: Boolean = false,
    songLoadMoreError: RemoteDataError? = null,
    albumTotal: Int = detail.albums.size,
    albumsHasMore: Boolean = false,
    albumsLoadingMore: Boolean = false,
    albumLoadMoreError: RemoteDataError? = null,
    playAllStatus: ArtistPlayAllStatus = ArtistPlayAllStatus.Idle,
    useNeutralDetailsArtworkFallback: Boolean = false,
    onPlayAllRequest: (() -> Unit)? = null,
    onLoadMoreSongs: (() -> Unit)? = null,
    onLoadMoreAlbums: (() -> Unit)? = null,
) {
    val pagerState = rememberPagerState(pageCount = { ArtistDetailTab.entries.size })
    val tab = ArtistDetailTab.entries[pagerState.settledPage]
    val pagerScope = rememberCoroutineScope()
    val tabListStates = ArtistDetailTab.entries.associateWith { tabEntry ->
        rememberSaveable(detail.id, tabEntry.name, saver = LazyListState.Saver) {
            LazyListState()
        }
    }
    var introductionExpanded by rememberSaveable(detail.id) { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val providerTruthState = rememberProviderSongTruthForSongs(detail.songs)
    // Search-first, source-verified singer matches; no playback-source probe blocks first paint.
    val artistVideoSearchRepository = remember { defaultKugouSearchVideoRepository() }
    val mvRelationRepository = remember { defaultVideoRelationRepository() }
    val isRealArtistVideo = detail.videosDeferred && onCatalogVideoClick != null
    val loadedSongIds = remember(detail.songs) { detail.songs.map(Song::id) }
    var catalogVideoRows by remember(detail.id) { mutableStateOf<List<SearchVideoResult>>(emptyList()) }
    var catalogRequestedPage by remember(detail.id) { mutableIntStateOf(1) }
    var catalogCompletedPage by remember(detail.id) { mutableIntStateOf(0) }
    var catalogHasMore by remember(detail.id) { mutableStateOf(true) }
    var catalogLoading by remember(detail.id) { mutableStateOf(false) }
    var catalogError by remember(detail.id) { mutableStateOf<RemoteDataError?>(null) }
    var catalogRetry by remember(detail.id) { mutableIntStateOf(0) }
    var fallbackProcessedIds by remember(detail.id) { mutableStateOf<Set<String>>(emptySet()) }
    var fallbackLoading by remember(detail.id) { mutableStateOf(false) }
    var fallbackError by remember(detail.id) { mutableStateOf<RemoteDataError?>(null) }
    var fallbackRetry by remember(detail.id) { mutableIntStateOf(0) }

    LaunchedEffect(detail.id, tab, catalogRequestedPage, catalogRetry) {
        if (!isRealArtistVideo || tab != ArtistDetailTab.Videos ||
            catalogCompletedPage >= catalogRequestedPage || !catalogHasMore
        ) return@LaunchedEffect
        val page = catalogRequestedPage
        catalogLoading = true
        catalogError = null
        when (val fetched = loadArtistVideoSearchPage(
            artistCanonicalId = detail.id,
            artistName = detail.name,
            page = page,
            repository = artistVideoSearchRepository,
        )) {
            is RemoteDataResult.Failure -> {
                catalogError = fetched.error
                catalogLoading = false
            }
            is RemoteDataResult.Success -> {
                // Publish real videos immediately, BEFORE possibly slow artwork/relation enrichment.
                catalogVideoRows = mergeArtistVideoSearchRows(catalogVideoRows, fetched.value.items)
                catalogCompletedPage = page
                catalogHasMore = fetched.value.hasMorePages
                catalogLoading = false
                if (fetched.value.items.isNotEmpty()) {
                    val enriched = enrichArtistVideoSearchArtwork(fetched.value.items, mvRelationRepository)
                    catalogVideoRows = mergeArtistVideoSearchRows(catalogVideoRows, enriched)
                }
            }
        }
    }
    // A bounded Song→MV fallback enriches the Artist page without serially blocking Search paint.
    LaunchedEffect(detail.id, tab, catalogCompletedPage, catalogError, loadedSongIds, fallbackRetry) {
        if (!isRealArtistVideo || tab != ArtistDetailTab.Videos ||
            (catalogCompletedPage == 0 && catalogError == null) ||
            catalogVideoRows.isNotEmpty()
        ) return@LaunchedEffect
        val nextSongs = detail.songs.filter { it.id !in fallbackProcessedIds }.take(40)
        if (nextSongs.isEmpty()) return@LaunchedEffect
        fallbackLoading = true
        fallbackError = null
        when (val fallback = loadArtistSongLinkedMvs(nextSongs, mvRelationRepository)) {
            is RemoteDataResult.Failure -> fallbackError = fallback.error
            is RemoteDataResult.Success -> {
                fallbackProcessedIds = fallbackProcessedIds + nextSongs.map(Song::id)
                catalogVideoRows = mergeArtistVideoSearchRows(
                    catalogVideoRows,
                    fallback.value.map { item ->
                        SearchVideoResult(
                            video = item.video,
                            relatedSongRef = item.songRef,
                            relationArtworkUrl = item.artworkUrl,
                        )
                    },
                )
            }
        }
        fallbackLoading = false
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val phoneChromeInset = if (isPhone) 4.dp else 0.dp
        val fontScale = LocalConfiguration.current.fontScale
        KcpPage(
            modifier = Modifier.fillMaxSize(),
            contentLane = KcpContentLane.Library,
            compactHorizontalPadding = if (isPhone) 12.dp else null,
        ) {
            DetailAtmosphere(Modifier.matchParentSize())
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val videoColumns = if (isPhone && fontScale >= 1.45f) {
                    1
                } else {
                    videoCatalogGridColumns((maxWidth - phoneChromeInset * 2).coerceAtLeast(0.dp))
                }
                // Shared chrome belongs to the vertical screen, never to an individual pager page.
                // Collapse only the hero on vertical deltas; horizontal deltas remain with the pager.
                var collapsedFraction by rememberSaveable(detail.id) { mutableFloatStateOf(0f) }
                var heroHeightPx by remember(detail.id) { mutableIntStateOf(0) }
                fun consumeHeroDelta(deltaY: Float): Float {
                    if (heroHeightPx <= 0) return 0f
                    val previous = collapsedFraction * heroHeightPx
                    val next = (previous - deltaY).coerceIn(0f, heroHeightPx.toFloat())
                    collapsedFraction = next / heroHeightPx
                    return previous - next
                }
                val heroDrag = rememberScrollableState { consumeHeroDelta(it) }
                val heroScroll = remember(detail.id) {
                    object : NestedScrollConnection {
                        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                            if (available.y < 0f) Offset(0f, consumeHeroDelta(available.y)) else Offset.Zero

                        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                            if (available.y > 0f) Offset(0f, consumeHeroDelta(available.y)) else Offset.Zero
                    }
                }
                Column(
                    Modifier.fillMaxSize().padding(
                        top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else KcpSpacing.xs,
                    ),
                ) {
                    // Keep only navigation chrome available on Phone. The artist card itself scrolls away.
                    if (isPhone) {
                        ArtistPhoneTopActionBar(
                            onBack = onBack,
                            onMoreClick = { notice = "暂无更多可用操作" },
                            modifier = Modifier.padding(horizontal = phoneChromeInset),
                        )
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .scrollable(heroDrag, Orientation.Vertical)
                            .clipToBounds()
                            .layout { measurable, constraints ->
                                val full = measurable.measure(
                                    constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity),
                                )
                                val visible = (full.height * (1f - collapsedFraction)).roundToInt()
                                    .coerceIn(0, constraints.maxHeight)
                                layout(full.width, visible) {
                                    full.placeRelative(0, visible - full.height)
                                }
                            }
                            .onSizeChanged { heroHeightPx = it.height }
                            .testTag("artist-shared-hero"),
                    ) {
                        ArtistHeroIdentityHeader(
                            detail = detail,
                            isFavorite = isFavorite,
                            onFavoriteToggle = onFavoriteToggle,
                            favoriteStatusLabel = favoriteStatusLabel,
                            onBack = onBack,
                            onMoreClick = { notice = "暂无更多可用操作" },
                            modifier = Modifier.padding(horizontal = phoneChromeInset),
                            showPhoneTopBar = false,
                        )
                        if (notice != null) {
                            Box(Modifier.padding(horizontal = phoneChromeInset)) { DetailNotice(notice) }
                        }
                    }
                    ArtistDetailTabsBar(
                        selectedTab = ArtistDetailTab.entries[pagerState.currentPage],
                        onTabSelected = { target ->
                            pagerScope.launch { pagerState.animateScrollToPage(target.ordinal) }
                        },
                        modifier = Modifier.padding(horizontal = phoneChromeInset).testTag("artist-shared-tabs"),
                    )
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f).fillMaxWidth().nestedScroll(heroScroll).testTag("artist-content-pager"),
                        key = { ArtistDetailTab.entries[it].name },
                    ) { page ->
                        val pageTab = ArtistDetailTab.entries[page]
                        val listState = tabListStates.getValue(pageTab)
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                bottom = miniPlayerScrollClearance(if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 96.dp),
                            ),
                        ) {
                        if (pageTab == ArtistDetailTab.Songs) {
                            item("artist-songs-toolbar") {
                                Column(Modifier.fillMaxWidth()) {
                                    val playAllPreparing = playAllStatus is ArtistPlayAllStatus.Preparing
                                    val playAllFailed = playAllStatus is ArtistPlayAllStatus.Error
                                    LibraryListToolbar(
                                        songCount = songTotal,
                                        onPlayAll = {
                                            if (onPlayAllRequest != null) onPlayAllRequest()
                                            else if (detail.songs.isNotEmpty()) onPlayQueue(detail.songs, 0)
                                        },
                                        actions = emptyList(),
                                        modifier = Modifier.padding(horizontal = phoneChromeInset),
                                        playAllContentDescription = if (playAllPreparing) "正在准备完整歌曲列表" else "播放全部歌曲",
                                        playAllEnabled = songTotal > 0 && !playAllPreparing && !songsLoadingMore,
                                        playAllLabel = when {
                                            playAllPreparing -> "准备中"
                                            playAllFailed -> "重试播放全部"
                                            else -> "播放全部"
                                        },
                                        raisedMaterial = isPhone,
                                    )
                                    when (playAllStatus) {
                                        ArtistPlayAllStatus.Idle -> Unit
                                        ArtistPlayAllStatus.Preparing -> Text(
                                            "正在准备完整歌曲列表，完成后开始播放。",
                                            color = KcpTheme.colors.textSecondary,
                                            style = MaterialTheme.typography.labelLarge,
                                            modifier = Modifier.padding(horizontal = phoneChromeInset),
                                        )
                                        is ArtistPlayAllStatus.Error -> Text(
                                            "完整歌曲列表加载失败，未开始播放。",
                                            color = KcpTheme.colors.textSecondary,
                                            style = MaterialTheme.typography.labelLarge,
                                            modifier = Modifier.padding(horizontal = phoneChromeInset),
                                        )
                                    }
                                    if (!isPhone) DetailSongTableHeader()
                                }
                            }
                        }
                        when (pageTab) {
                            ArtistDetailTab.Songs -> {
                                // Base songs stay visible during optional row enrichment.
                                itemsIndexed(detail.songs, key = { index, song -> "${song.id}#$index" }) { index, song ->
                                    val current = playerState.currentSong?.id == song.id
                                    val providerTruth = providerTruthState.rows[song.id]
                                    val truthfulSong = song.copy(
                                        quality = providerTruth?.highestKnownQuality ?: song.quality,
                                        playbackAccess = providerTruth?.playbackAccess ?: song.playbackAccess,
                                    )
                                    val presentation = songMetadataPresentation(
                                        truthfulSong,
                                        MetadataQualityEvidence.CatalogWithoutDefaultStandard,
                                    )
                                    LibrarySongRow(
                                        index + 1, presentation.title, current, current && playerState.isPlaying,
                                        { dispatchCollectionSongRowPlayback(detail.songs, index, playerState, onPlayQueue, onPlayPause) },
                                        { anchor ->
                                            onSongActionRequest(
                                                remoteSongActionRequest(
                                                    song = song,
                                                    context = SongActionContext.RemoteCatalog,
                                                    anchor = anchor,
                                                ),
                                            )
                                        },
                                        {
                                            EntityArtwork(
                                                song.id,
                                                presentation.title,
                                                if (isPhone) 48.dp else LibraryDensity.songArtworkSize,
                                                cornerRadius = KcpRadii.sm,
                                                artworkUrl = presentation.artworkUrl,
                                            )
                                        },
                                        presentation = com.wenking.samoyedmusic.feature.library.components.responsiveLibrarySongRowPresentation(),
                                        onMv = providerTruth?.mvTarget
                                            ?.takeIf { it.video != null && onRemoteVideoClick != null }
                                            ?.let { target -> { onRemoteVideoClick?.invoke(target) } },
                                        compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                                            artist = presentation.artist,
                                            highestKnownQuality = presentation.highestKnownQuality,
                                            vipLabel = presentation.vipLabel,
                                            durationLabel = presentation.durationLabel,
                                        ),
                                        metadata = {
                                            LibraryMetadataCell(presentation.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                                            LibraryQualityVipCell(
                                                quality = presentation.highestKnownQuality,
                                                vipLabel = presentation.vipLabel,
                                                modifier = Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                                showStandard = false,
                                            )
                                            LibraryMetadataCell(
                                                presentation.durationLabel,
                                                Modifier.weight(CanonicalSongColumnMetrics.durationWeight),
                                            )
                                        },
                                    )
                                }
                                if (songsHasMore || songLoadMoreError != null) {
                                    item("artist-songs-pagination") {
                                        ArtistPaginationFooter(
                                            loading = songsLoadingMore,
                                            error = songLoadMoreError,
                                            onLoadMore = onLoadMoreSongs,
                                            noun = "歌曲",
                                        )
                                    }
                                }
                            }
                            ArtistDetailTab.Albums -> {
                                item("artist-albums-grid") {
                                    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = phoneChromeInset)) {
                                        val columns = when {
                                            maxWidth >= 1100.dp -> 5
                                            maxWidth >= 760.dp -> 4
                                            maxWidth >= 600.dp -> 3
                                            else -> 2
                                        }
                                        ArtistAlbumsResponsiveGrid(
                                            albums = detail.albums,
                                            onAlbumClick = onAlbumClick,
                                            columns = columns,
                                        )
                                    }
                                }
                                if (albumsHasMore || albumLoadMoreError != null) {
                                    item("artist-albums-pagination") {
                                        ArtistPaginationFooter(
                                            loading = albumsLoadingMore,
                                            error = albumLoadMoreError,
                                            onLoadMore = onLoadMoreAlbums,
                                            noun = "专辑",
                                        )
                                    }
                                }
                            }
                            ArtistDetailTab.Videos -> {
                                if (isRealArtistVideo) {
                                    item("artist-videos-provenance") {
                                        Column(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = phoneChromeInset, vertical = KcpSpacing.md),
                                        ) {
                                            Text(
                                                text = "关联视频 · " + catalogVideoRows.size + " 个已确认结果",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = KcpTheme.colors.textPrimary,
                                            )
                                            Text(
                                                text = "优先匹配真实视频搜索中的歌手身份；缺少结果时补充已加载歌曲的 MV 关联。不是完整官方歌手视频目录。",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = KcpTheme.colors.textSecondary,
                                            )
                                            if (catalogLoading && catalogVideoRows.isEmpty()) {
                                                Text(
                                                    "正在加载真实视频搜索结果…",
                                                    color = KcpTheme.colors.textSecondary,
                                                    modifier = Modifier.padding(vertical = KcpSpacing.md),
                                                )
                                            }
                                            if (catalogError != null) {
                                                Text("视频搜索暂时失败，可重试或使用歌曲关联结果。", color = KcpTheme.colors.textSecondary)
                                                TextButton(onClick = { catalogRetry++ }) { Text("重试视频搜索") }
                                            }
                                            if (fallbackLoading && catalogVideoRows.isEmpty()) {
                                                Text("正在补充已加载歌曲的 MV 关联…", color = KcpTheme.colors.textSecondary)
                                            }
                                            if (fallbackError != null) {
                                                Text("歌曲关联查询失败。", color = KcpTheme.colors.textSecondary)
                                                TextButton(onClick = { fallbackRetry++ }) { Text("重试关联查询") }
                                            }
                                            if (!catalogLoading && !fallbackLoading && catalogVideoRows.isEmpty() &&
                                                catalogCompletedPage > 0 && catalogError == null
                                            ) {
                                                Text("当前已检索页面暂无确认匹配的歌手 MV，可继续搜索。", color = KcpTheme.colors.textSecondary)
                                            }
                                        }
                                    }
                                    itemsIndexed(
                                        catalogVideoRows.chunked(videoColumns),
                                        key = { _, row -> "artist-video-row-" + row.first().video.id },
                                    ) { _, row ->
                                        ArtistUnifiedVideoGridRow(
                                            items = row,
                                            columns = videoColumns,
                                            onVideoClick = { result -> onCatalogVideoClick?.invoke(result) },
                                            modifier = Modifier.padding(horizontal = phoneChromeInset),
                                        )
                                    }
                                    item("artist-videos-pagination") {
                                        Column(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = phoneChromeInset),
                                            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
                                        ) {
                                            if (catalogHasMore && catalogCompletedPage > 0) {
                                                TextButton(
                                                    enabled = !catalogLoading,
                                                    onClick = { catalogRequestedPage = catalogCompletedPage + 1 },
                                                ) {
                                                    Text(if (catalogLoading) "加载搜索结果中…" else "加载更多歌手相关视频")
                                                }
                                            }
                                            if (catalogLoading && catalogVideoRows.isNotEmpty()) {
                                                Text("正在加载更多视频…", color = KcpTheme.colors.textSecondary)
                                            }
                                            if (catalogVideoRows.isEmpty() && !fallbackLoading &&
                                                detail.songs.any { it.id !in fallbackProcessedIds }
                                            ) {
                                                TextButton(onClick = { fallbackRetry++ }) { Text("继续查找歌曲关联 MV") }
                                            }
                                            if (songsHasMore && onLoadMoreSongs != null) {
                                                TextButton(
                                                    enabled = !songsLoadingMore,
                                                    onClick = onLoadMoreSongs,
                                                ) {
                                                    Text(if (songsLoadingMore) "正在加载更多歌曲…" else "加载更多歌曲供关联查询")
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    item("artist-videos-grid") {
                                        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = phoneChromeInset)) {
                                            val columns = if (isPhone && fontScale >= 1.45f) {
                                                1
                                            } else {
                                                videoCatalogGridColumns(maxWidth)
                                            }
                                            ArtistVideosResponsiveGrid(
                                                videos = detail.videos,
                                                isDeferred = detail.videosDeferred,
                                                onVideoClick = onVideoClick,
                                                columns = columns,
                                            )
                                        }
                                    }
                                }
                            }
                            ArtistDetailTab.Details -> item("artist-introduction") {
                                ArtistDetailsTabContent(
                                    detail = detail,
                                    state = ArtistIntroductionState(introductionExpanded),
                                    neutralArtworkFallback = useNeutralDetailsArtworkFallback,
                                    isPhone = isPhone,
                                    onToggle = {
                                        introductionExpanded = ArtistIntroductionState(introductionExpanded)
                                            .toggle(!detail.introduction.isNullOrBlank())
                                            .isExpanded
                                    },
                                )
                            }
                        }
                    }
                    }
                }
                AnimatedVisibility(
                    visible = !isPhone && collapsedFraction >= 0.999f,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(150)),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = phoneChromeInset,
                            top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset + 6.dp else KcpSpacing.sm,
                        ),
                ) {
                    LibraryCircleAction(
                        graphic = LibraryIconGraphic.Back,
                        contentDescription = "返回",
                        onClick = onBack,
                        raisedMaterial = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistDetailsTabContent(
    detail: ArtistDetail,
    state: ArtistIntroductionState,
    neutralArtworkFallback: Boolean,
    isPhone: Boolean,
    onToggle: () -> Unit,
) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (isPhone) 4.dp else 0.dp,
                vertical = if (isPhone) KcpSpacing.md else KcpSpacing.xl,
            ),
    ) {
        val twoColumn = maxWidth >= 720.dp
        val stackedArtworkSize = minOf((maxWidth - 24.dp).coerceAtLeast(160.dp), 360.dp)
        val artwork: @Composable (Dp) -> Unit = { size ->
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0x66FFFFFF),
                border = BorderStroke(1.5.dp, Color(0xA6D9EDFF)),
                shadowElevation = 0.dp,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(
                        elevation = 2.dp,
                        shape = RoundedCornerShape(24.dp),
                        spotColor = Color(0x0F0AA3ED),
                        ambientColor = Color(0x080F1A2E),
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    EntityArtwork(
                        identity = detail.artworkIdentity ?: detail.id,
                        label = detail.name,
                        size = size,
                        artworkUrl = detail.artworkUrl,
                        neutralFallback = neutralArtworkFallback,
                    )
                }
            }
        }
        val introduction: @Composable (Modifier) -> Unit = { contentModifier ->
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0x80FFFFFF),
                border = BorderStroke(1.5.dp, Color(0xA6D9EDFF)),
                shadowElevation = 0.dp,
                tonalElevation = 0.dp,
                modifier = contentModifier
                    .shadow(
                        elevation = 2.dp,
                        shape = RoundedCornerShape(24.dp),
                        spotColor = Color(0x0F0AA3ED),
                        ambientColor = Color(0x080F1A2E),
                    ),
            ) {
                ArtistIntroductionContent(
                    introduction = detail.introduction,
                    disclosure = detail.introductionDisclosure,
                    state = state,
                    onToggle = onToggle,
                    modifier = Modifier.padding(if (twoColumn) 24.dp else 16.dp),
                )
            }
        }

        if (twoColumn) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xl),
                verticalAlignment = Alignment.Top,
            ) {
                BoxWithConstraints(Modifier.weight(0.38f)) {
                    artwork((maxWidth - 24.dp).coerceAtLeast(120.dp))
                }
                introduction(Modifier.weight(0.62f))
            }
        } else {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
            ) {
                artwork(stackedArtworkSize)
                introduction(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ArtistPaginationFooter(
    loading: Boolean,
    error: RemoteDataError?,
    onLoadMore: (() -> Unit)?,
    noun: String,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = KcpSpacing.md),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (error != null) {
            Text("更多${noun}加载失败。", color = KcpTheme.colors.textSecondary)
            Spacer(Modifier.width(KcpSpacing.sm))
        }
        TextButton(onClick = { onLoadMore?.invoke() }, enabled = !loading && onLoadMore != null) {
            Text(if (loading) "加载中…" else if (error != null) "重试" else "加载更多${noun}")
        }
    }
}

@Composable
private fun ArtistIntroductionContent(
    introduction: String?,
    disclosure: String?,
    state: ArtistIntroductionState,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val availableIntroduction = introduction?.takeIf(String::isNotBlank)
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "歌手介绍",
                style = MaterialTheme.typography.titleLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            disclosure?.takeIf(String::isNotBlank)?.let { label ->
                Spacer(Modifier.width(KcpSpacing.sm))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = KcpTheme.colors.textSecondary.copy(alpha = .68f),
                )
            }
        }
        Text(
            text = availableIntroduction ?: "暂无歌手介绍",
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
            maxLines = if (state.isExpanded) Int.MAX_VALUE else ArtistIntroductionCollapsedMaxLines,
            overflow = if (state.isExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
        if (availableIntroduction != null) {
            TextButton(onClick = onToggle) {
                Text(state.actionLabel)
            }
        }
    }
}
