package com.wenking.samoyedmusic.feature.search
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.tabContentMotion
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState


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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.ComposePolishRole
import com.wenking.samoyedmusic.core.design.ComposePolishSurface
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import kotlinx.coroutines.launch

@Composable
internal fun SearchScreen(
    onBack: () -> Unit,
    onCancel: () -> Unit,
    searchHistoryStateOwner: SearchHistoryStateOwner,
    playerState: PlayerUiState,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onArtistClick: (ArtistRef) -> Unit,
    onAlbumClick: (SearchAlbumResult) -> Unit,
    onPlaylistClick: (SearchPlaylistResult) -> Unit,
    canSaveLiteGidOnlyPlaylist: ((com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveCandidate) -> Boolean)? = null,
    liteGidOnlyPlaylistSaveState: ((com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveCandidate) -> com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveUiState)? = null,
    onSaveLiteGidOnlyPlaylist: ((com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveCandidate) -> Unit)? = null,
    onVerifyLiteGidOnlyPlaylist: (() -> Unit)? = null,
    onLiteGidOnlyPlaylistMembershipObserved: ((com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveCandidate) -> Unit)? = null,
    backendPreferenceState: KugouBackendPreferenceState = KugouBackendPreferenceState(),
    modifier: Modifier = Modifier,
    onCanonicalVideoClick: ((SearchVideoResult) -> Unit)? = null,
    onLiteCanonicalVideoClick: ((SearchVideoResult) -> Unit)? = null,
) {
    val state = rememberSearchUiState()
    val songStateOwner: SearchSongStateOwner = viewModel()
    val albumStateOwner: SearchAlbumStateOwner = viewModel()
    val playlistStateOwner: SearchPlaylistStateOwner = viewModel()
    val videoStateOwner: SearchVideoStateOwner = viewModel()
    videoStateOwner.artworkRepository = com.wenking.samoyedmusic.feature.video.remote.standardVideoArtworkRepository
    val artistStateOwner: SearchArtistStateOwner = viewModel()
    val suggestionStateOwner: SearchSuggestionStateOwner = viewModel(
        factory = SearchSuggestionStateOwner.factory(LocalContext.current.applicationContext),
    )
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val isShowingResults = state.contentState == SearchContentState.Results
    val submittedOperation = state.submittedOperation?.takeIf {
        it.requestedBackend == backendPreferenceState.backend &&
            it.preferenceRevision == backendPreferenceState.preferenceRevision
    }
    val artistGridState = rememberSaveable(submittedOperation, saver = LazyGridState.Saver) { LazyGridState() }
    val enabledCategoriesForOperation = enabledSearchResultCategoriesFor(submittedOperation)
    val effectiveResultCategory = effectiveSearchResultCategoryFor(
        operation = submittedOperation,
        selectedCategory = state.selectedResultCategory,
    )
    val pagerState = rememberPagerState(
        initialPage = visibleSearchResultCategories.indexOf(effectiveResultCategory).coerceAtLeast(0),
        pageCount = { visibleSearchResultCategories.size },
    )
    val pagerScope = rememberCoroutineScope()
    val selectCategory: (SearchResultCategory) -> Unit = { category ->
        if (state.selectResultCategory(category, enabledCategoriesForOperation)) {
            pagerScope.launch { pagerState.animateScrollToPage(visibleSearchResultCategories.indexOf(category)) }
        }
    }
    LaunchedEffect(submittedOperation, isShowingResults) {
        val expectedPage = visibleSearchResultCategories.indexOf(state.selectedResultCategory).coerceAtLeast(0)
        if (pagerState.currentPage != expectedPage) pagerState.scrollToPage(expectedPage)
    }
    LaunchedEffect(isShowingResults, pagerState.settledPage) {
        if (isShowingResults) {
            state.selectResultCategory(visibleSearchResultCategories[pagerState.settledPage], enabledCategoriesForOperation)
        }
    }
    val resultContentMotion = if (isShowingResults) Modifier
        else Modifier.tabContentMotion(visibleSearchResultCategories.indexOf(effectiveResultCategory))
    LaunchedEffect(backendPreferenceState.backend, backendPreferenceState.preferenceRevision) {
        state.rebindBackend(backendPreferenceState)
        videoStateOwner.updateLiteVideo1Authority(backendPreferenceState)
    }
    LaunchedEffect(submittedOperation) {
        submittedOperation?.let(songStateOwner::ensureSubmittedOperation)
    }
    DisposableEffect(videoStateOwner, submittedOperation, isShowingResults, effectiveResultCategory) {
        videoStateOwner.setArtworkActive(isShowingResults && submittedOperation != null &&
            effectiveResultCategory == SearchResultCategory.Videos)
        onDispose { videoStateOwner.setArtworkActive(false) }
    }
    LaunchedEffect(submittedOperation, effectiveResultCategory) {
        // Keep inactive categories' completed results for the same request identity.
        albumStateOwner.acceptSubmittedOperation(submittedOperation)
        playlistStateOwner.acceptSubmittedOperation(submittedOperation)
        videoStateOwner.acceptSubmittedOperation(submittedOperation)
        artistStateOwner.acceptSubmittedOperation(submittedOperation)
        submittedOperation?.let { operation ->
            when (effectiveResultCategory) {
                SearchResultCategory.Albums -> albumStateOwner.ensureSubmittedOperation(operation)
                SearchResultCategory.Playlists -> playlistStateOwner.ensureSubmittedOperation(operation)
                SearchResultCategory.Videos -> videoStateOwner.ensureSubmittedOperation(operation)
                SearchResultCategory.Artists -> artistStateOwner.ensureSubmittedOperation(operation)
                SearchResultCategory.Songs -> Unit
            }
        }
    }
    LaunchedEffect(state.query, state.submittedQuery, backendPreferenceState.backend) {
        suggestionStateOwner.updateInput(
            state.query,
            state.submittedQuery,
            backendPreferenceState.backend,
        )
    }
    val submitSelectedText: (String) -> Unit = { selectedText ->
        if (submitSearchQuery(state, searchHistoryStateOwner, selectedText, backendPreferenceState, songStateOwner)) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }
    val updateQuery: (String) -> Unit = { value ->
        val previousOperation = state.submittedOperation
        val changed = value != state.query
        state.updateQuery(value)
        if (changed) artistStateOwner.acceptSubmittedOperation(null)
        if (changed && previousOperation != null) {
            songStateOwner.invalidateSubmittedOperation(previousOperation)
        }
    }
    val clearQuery: () -> Unit = {
        val previousOperation = state.submittedOperation
        val changed = state.query.isNotEmpty()
        state.clearQuery()
        artistStateOwner.acceptSubmittedOperation(null)
        if (changed && previousOperation != null) {
            songStateOwner.invalidateSubmittedOperation(previousOperation)
        }
    }

    SearchScaffold(
        query = state.query,
        onQueryChange = updateQuery,
        onClearQuery = clearQuery,
        onBack = onBack,
        onCancel = onCancel,
        onSubmit = submitSelectedText,
        // A single stable header stays outside the five horizontally moving result pages.
        headerInContent = false,
        resultTabs = if (isShowingResults) {
            {
                SearchResultTabs(
                    selectedCategory = visibleSearchResultCategories[pagerState.currentPage],
                    enabledCategories = enabledCategoriesForOperation,
                    onCategorySelected = selectCategory,
                )
            }
        } else {
            null
        },
        modifier = modifier,
    ) {
        when (state.contentState) {
            SearchContentState.Initial -> SearchInitialContent(
                recentSearches = searchHistoryStateOwner.recentSearches,
                onClearHistory = searchHistoryStateOwner::clear,
                onRecentSearchClick = submitSelectedText,
                modifier = Modifier.weight(1f).then(resultContentMotion),
            )

            SearchContentState.Suggestions -> {
                val remoteState = suggestionStateOwner.state.takeIf { suggestionState ->
                    suggestionStateOwner.activeBackend == backendPreferenceState.backend &&
                    suggestionState.query == state.query.trim()
                }
                SearchSuggestionsContent(
                    query = state.query.trim(),
                    suggestions = (remoteState as? SearchSuggestionRemoteState.Content)
                        ?.suggestions
                        .orEmpty(),
                    showEmptyState = remoteState is SearchSuggestionRemoteState.Empty,
                    failure = (remoteState as? SearchSuggestionRemoteState.Failure)?.error,
                    identityNotReady = remoteState is SearchSuggestionRemoteState.IdentityNotReady,
                    onRetry = suggestionStateOwner::retryCurrentQuery,
                    onSuggestionClick = { suggestion -> submitSelectedText(suggestion.text) },
                    modifier = Modifier.weight(1f).then(resultContentMotion),
                )

            }

            SearchContentState.Results -> HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                key = { visibleSearchResultCategories[it].name },
            ) { page ->
                Column(Modifier.fillMaxSize()) {
            when (visibleSearchResultCategories[page]) {
                SearchResultCategory.Artists -> {
                    val remoteState = artistStateOwner.state
                    val operation = submittedOperation
                    val matches = operation != null &&
                        remoteState.requestIdentity?.matches(operation, SearchResultCategory.Artists) == true
                    when {
                        !matches -> SearchRemoteSongStatus("正在搜索…", modifier = Modifier.weight(1f))
                        remoteState is SearchArtistRemoteState.Content -> SearchResultsArtists(
                            content = remoteState,
                            gridState = artistGridState,
                            onArtistClick = onArtistClick,
                            onLoadMore = { operation?.let(artistStateOwner::loadMoreSubmittedOperation) },
                            modifier = Modifier.weight(1f),
                        )
                        remoteState is SearchArtistRemoteState.Empty -> SearchRemoteSongStatus(
                            "暂无相关歌手", modifier = Modifier.weight(1f),
                        )
                        remoteState is SearchArtistRemoteState.Error -> SearchRemoteSongStatus(
                            "歌手搜索失败，请稍后重试",
                            onRetry = { operation?.let(artistStateOwner::retrySubmittedOperation) },
                            modifier = Modifier.weight(1f),
                        )
                        remoteState is SearchArtistRemoteState.Unavailable -> SearchRemoteSongStatus(
                            "当前默认音乐服务暂不支持歌手搜索", modifier = Modifier.weight(1f),
                        )
                        else -> SearchRemoteSongStatus("正在搜索…", modifier = Modifier.weight(1f))
                    }
                }
                SearchResultCategory.Songs -> {
                    val remoteState = songStateOwner.state
                    val activeOperation = submittedOperation
                    val matchesActiveRequest = activeOperation != null &&
                        remoteState.requestIdentity?.matches(activeOperation) == true
                    if (!matchesActiveRequest) {
                        SearchRemoteSongStatus(
                            message = "正在搜索…",
                            modifier = Modifier.weight(1f).then(resultContentMotion),
                        )
                    } else {
                        when (remoteState) {
                            SearchSongRemoteState.Idle -> SearchRemoteSongStatus(
                                message = "正在搜索…",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )

                            is SearchSongRemoteState.Loading -> SearchRemoteSongStatus(
                                message = "正在搜索…",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )

                            is SearchSongRemoteState.Empty -> SearchResultsSongs(
                                submittedQuery = state.submittedQuery.orEmpty(),
                                results = SearchSongResults.Empty,
                                playerState = playerState,
                                onPlayAll = {},
                                onPlayResult = {},
                                onSongActionRequest = onSongActionRequest,
                                onArtistClick = onArtistClick,
                                scrollHeader = null,
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )

                            is SearchSongRemoteState.Error -> SearchRemoteSongStatus(
                                message = "搜索失败，请稍后重试",
                                onRetry = {
                                    activeOperation?.let(songStateOwner::retrySubmittedOperation)
                                },
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )

                            is SearchSongRemoteState.Unavailable -> SearchRemoteSongStatus(
                                message = "当前默认音乐服务暂不支持歌曲搜索",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )

                            is SearchSongRemoteState.Content -> {
                                val routed = remoteState.routedResults
                                val binding = routed?.routeBinding
                                val providerActionsEnabled = binding?.let(::searchProviderActionsEnabled) == true
                                val songActionsEnabled = binding?.let(::searchSongActionsEnabled) == true
                                val audioPlaybackEnabled = binding?.let(::searchAudioPlaybackActionsEnabled) == true
                                SearchResultsSongs(
                                    submittedQuery = state.submittedQuery.orEmpty(),
                                    results = remoteState.results,
                                    routedResults = routed,
                                    providerActionsEnabled = providerActionsEnabled,
                                    songActionsEnabled = songActionsEnabled,
                                    audioPlaybackEnabled = audioPlaybackEnabled,
                                    playerState = playerState,
                                    onPlayAll = {
                                        binding?.let { routeBinding ->
                                            dispatchSearchProviderAction(
                                                routeBinding,
                                                SearchProviderAction.PLAY_ALL,
                                            ) {
                                                routed?.toPlaybackQueueEntries()
                                                    ?.takeIf(List<PlaybackQueueEntry>::isNotEmpty)
                                                    ?.let { entries -> onPlayQueueEntries(entries, 0) }
                                            }
                                        }
                                    },
                                    onPlayResult = { index ->
                                        binding?.let { routeBinding ->
                                            dispatchSearchProviderAction(
                                                routeBinding,
                                                SearchProviderAction.ROW_PLAYBACK,
                                            ) {
                                                val entries = routed?.toPlaybackQueueEntries().orEmpty()
                                                val selected = entries.getOrNull(index)
                                                val currentOccurrence = playerState.currentOccurrence
                                                if (selectsCurrentQualifiedPlayback(currentOccurrence, selected)) {
                                                    onPlayPause()
                                                } else if (selected != null) {
                                                    if (routeBinding.actualBackend == KugouBackend.LITE) {
                                                        LiteCdCampaignDiagnostics.playbackSelection("SEARCH", selected)
                                                    }
                                                    onPlayQueueEntries(entries, index)
                                                }
                                            }
                                        }
                                    },
                                    onSongActionRequest = { request ->
                                        binding?.let { routeBinding ->
                                            dispatchSearchProviderAction(
                                                routeBinding,
                                                SearchProviderAction.SONG_ACTION,
                                            ) {
                                                val playbackEntry = routed?.toPlaybackQueueEntries()
                                                    ?.firstOrNull { entry -> entry.song?.id == request.song.id }
                                                val qualified = playbackEntry?.let {
                                                    request.copy(playbackEntry = it)
                                                } ?: request
                                                // Build type is not a Provider capability. The qualified
                                                // action owner still validates backend, account/session,
                                                // exact song/playlist identity and pending write state.
                                                onSongActionRequest(qualified)
                                            }
                                        }
                                    },
                                    onMvResult = if (binding?.actualBackend == KugouBackend.LITE) {
                                        { result ->
                                            videoStateOwner.prepareLiteVideo1ForegroundNavigationFromCanonicalRelation(
                                                result = result,
                                                onPrepared = { prepared ->
                                                    onLiteCanonicalVideoClick?.invoke(prepared)
                                                },
                                            )
                                            Unit
                                        }
                                    } else {
                                        onCanonicalVideoClick
                                    },
                                    onArtistClick = { artist ->
                                        binding?.let { routeBinding ->
                                            dispatchSearchProviderAction(
                                                routeBinding,
                                                SearchProviderAction.ARTIST_DETAIL,
                                            ) {
                                                onArtistClick(artist)
                                            }
                                        }
                                    },
                                    pagination = remoteState.pagination,
                                    scrollHeader = null,
                                    onLoadMore = {
                                        songStateOwner.loadMoreSubmittedOperation(activeOperation)
                                    },
                                    modifier = Modifier.weight(1f).then(resultContentMotion),
                                )
                            }
                        }
                    }
                }

                SearchResultCategory.Albums -> {
                    val activeOperation = submittedOperation
                    val remoteState = albumStateOwner.state
                    val matchesActiveRequest = activeOperation != null &&
                        remoteState.requestIdentity?.matches(activeOperation, SearchResultCategory.Albums) == true
                    if (!matchesActiveRequest) {
                        SearchRemoteAlbumStatus(
                            message = "正在搜索专辑…",
                            modifier = Modifier.weight(1f).then(resultContentMotion),
                        )
                    } else {
                        when (remoteState) {
                            SearchAlbumRemoteState.Idle -> SearchRemoteAlbumStatus(
                                message = "正在搜索专辑…",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchAlbumRemoteState.Loading -> SearchRemoteAlbumStatus(
                                message = "正在搜索专辑…",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchAlbumRemoteState.Empty -> SearchResultsAlbums(
                                submittedQuery = activeOperation.query,
                                results = SearchAlbumResults.Empty,
                                onAlbumClick = null,
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchAlbumRemoteState.Error -> SearchRemoteAlbumStatus(
                                message = "专辑搜索失败，请稍后重试",
                                onRetry = { albumStateOwner.retrySubmittedOperation(activeOperation) },
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchAlbumRemoteState.Unavailable -> SearchRemoteAlbumStatus(
                                message = "当前默认音乐服务暂不支持专辑搜索",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchAlbumRemoteState.Content -> {
                                val routed = remoteState.routedResults
                                SearchResultsAlbums(
                                    submittedQuery = activeOperation.query,
                                    results = remoteState.results,
                                    scrollHeader = null,
                                    onAlbumClick = routed?.let { routedResults ->
                                        { album ->
                                            val row = routedResults.albums.singleOrNull {
                                                it.result.id == album.id
                                            }
                                            row?.albumDetailRouteIdOrNull()?.let { routeId ->
                                                onAlbumClick(album.copy(id = routeId))
                                            }
                                        }
                                    },
                                    qualifiedRowKeys = routed?.albums
                                        ?.associate { row -> row.result.id to row.qualifiedRowKey }
                                        .orEmpty(),
                                    pagination = remoteState.pagination,
                                    onLoadMore = {
                                        albumStateOwner.loadMoreSubmittedOperation(activeOperation)
                                    },
                                    modifier = Modifier.weight(1f).then(resultContentMotion),
                                )
                            }
                        }
                    }
                }

                SearchResultCategory.Playlists -> {
                    val activeOperation = submittedOperation
                    val remoteState = playlistStateOwner.state
                    val matchesActiveRequest = activeOperation != null &&
                        remoteState.requestIdentity?.matches(activeOperation, SearchResultCategory.Playlists) == true
                    if (!matchesActiveRequest) {
                        SearchRemotePlaylistStatus(
                            message = "正在搜索歌单…",
                            modifier = Modifier.weight(1f).then(resultContentMotion),
                        )
                    } else {
                        when (remoteState) {
                            SearchPlaylistRemoteState.Idle -> SearchRemotePlaylistStatus(
                                message = "正在搜索歌单…",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchPlaylistRemoteState.Loading -> SearchRemotePlaylistStatus(
                                message = "正在搜索歌单…",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchPlaylistRemoteState.Empty -> SearchResultsPlaylists(
                                submittedQuery = activeOperation.query,
                                results = emptyList(),
                                onPlaylistClick = null,
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchPlaylistRemoteState.Error -> SearchRemotePlaylistStatus(
                                message = "歌单搜索失败，请稍后重试",
                                onRetry = { playlistStateOwner.retrySubmittedOperation(activeOperation) },
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchPlaylistRemoteState.Unavailable -> SearchRemotePlaylistStatus(
                                message = "当前默认音乐服务暂不支持公开歌单搜索",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchPlaylistRemoteState.Content -> {
                                val routed = remoteState.routedResults
                                val standardActions = routed?.routeBinding?.actualBackend == KugouBackend.STANDARD
                                val liteDetail = routed?.routeBinding?.actualBackend == KugouBackend.LITE
                                val gidOnlySaveCandidates = if (
                                    liteDetail && routed != null &&
                                    (liteGidOnlyPlaylistSaveState != null || onSaveLiteGidOnlyPlaylist != null)
                                ) {
                                    routed.playlists.mapNotNull { row ->
                                        val candidate =
                                            com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveCandidate
                                                .fromQualifiedSearchRow(
                                                    row.result,
                                                    row.qualifiedRowKey,
                                                    activeOperation.query,
                                                )
                                        if (candidate != null &&
                                            row.remoteBinding.nativeIdentity.value ==
                                                candidate.canonicalPlaylist.nativeId
                                        ) row.result.playlist.id to candidate else null
                                    }.toMap()
                                } else emptyMap()
                                val gidOnlySaveStates = gidOnlySaveCandidates.mapValues { (_, candidate) ->
                                    liteGidOnlyPlaylistSaveState?.invoke(candidate)
                                        ?: if (canSaveLiteGidOnlyPlaylist?.invoke(candidate) == true) {
                                            com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveUiState.NotSaved
                                        } else {
                                            com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveUiState.Unavailable
                                        }
                                }
                                androidx.compose.runtime.SideEffect {
                                    gidOnlySaveCandidates.values.forEach { candidate ->
                                        onLiteGidOnlyPlaylistMembershipObserved?.invoke(candidate)
                                    }
                                }
                                SearchResultsPlaylists(
                                    submittedQuery = activeOperation.query,
                                    results = remoteState.results.playlists,
                                    scrollHeader = null,
                                    onPlaylistClick = when {
                                        standardActions -> onPlaylistClick
                                        liteDetail -> { result ->
                                            val row = routed.playlists.singleOrNull { it.result == result }
                                            val target = com.wenking.samoyedmusic.data.remote.kugou.LitePlaylistDetailTarget
                                                .fromSearchId(result.playlist.id)
                                            if (target != null && row?.remoteBinding?.nativeIdentity?.value == target.specialId.toString()) {
                                                com.wenking.samoyedmusic.feature.playlist.LitePlaylistSearchSnapshot
                                                    .fromQualifiedClick(result, row.qualifiedRowKey, activeOperation.query)
                                                    ?.let { selected ->
                                                        onPlaylistClick(result.copy(qualifiedLiteSelection = selected))
                                                    }
                                            }
                                        }
                                        else -> null
                                    },
                                    gidOnlySaveStates = gidOnlySaveStates,
                                    onGidOnlyVerify = onVerifyLiteGidOnlyPlaylist,
                                    onGidOnlySave = if (onSaveLiteGidOnlyPlaylist != null) { result ->
                                        val candidate = gidOnlySaveCandidates[result.playlist.id]
                                        val saveState = gidOnlySaveStates[result.playlist.id]
                                        if (candidate != null &&
                                            saveState in setOf(
                                                com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveUiState.NotSaved,
                                                com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveUiState.Failed,
                                            ) &&
                                            canSaveLiteGidOnlyPlaylist?.invoke(candidate) == true
                                        ) {
                                            onSaveLiteGidOnlyPlaylist(candidate)
                                        }
                                    } else null,
                                    qualifiedRowKeys = routed?.playlists
                                        ?.associate { row -> row.result.playlist.id to row.qualifiedRowKey }
                                        .orEmpty(),
                                    pagination = remoteState.pagination,
                                    onLoadMore = {
                                        playlistStateOwner.loadMoreSubmittedOperation(activeOperation)
                                    },
                                    modifier = Modifier.weight(1f).then(resultContentMotion),
                                )
                            }
                        }
                    }
                }

                SearchResultCategory.Videos -> {
                    val activeOperation = submittedOperation
                    val remoteState = videoStateOwner.state
                    val matchesActiveRequest = activeOperation != null &&
                        remoteState.requestIdentity?.matches(activeOperation, SearchResultCategory.Videos) == true
                    if (!matchesActiveRequest) {
                        SearchRemoteVideoStatus(
                            message = "正在搜索视频…",
                            modifier = Modifier.weight(1f).then(resultContentMotion),
                        )
                    } else {
                        when (remoteState) {
                            SearchVideoRemoteState.Idle -> SearchRemoteVideoStatus(
                                message = "正在搜索视频…",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchVideoRemoteState.Loading -> SearchRemoteVideoStatus(
                                message = "正在搜索视频…",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchVideoRemoteState.Empty -> SearchResultsVideos(
                                submittedQuery = activeOperation.query,
                                results = SearchVideoResults.Empty,
                                onCanonicalVideoClick = null,
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchVideoRemoteState.Error -> SearchRemoteVideoStatus(
                                message = "视频搜索失败，请稍后重试",
                                onRetry = { videoStateOwner.retrySubmittedOperation(activeOperation) },
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchVideoRemoteState.Unavailable -> SearchRemoteVideoStatus(
                                message = "当前默认音乐服务暂不支持视频搜索",
                                modifier = Modifier.weight(1f).then(resultContentMotion),
                            )
                            is SearchVideoRemoteState.Content -> {
                                val routed = remoteState.routedResults
                                val routedClick = routed?.let { routedResults ->
                                    { result: SearchVideoResult ->
                                        val row = routedResults.videos.singleOrNull {
                                            it.result.video.id == result.video.id
                                        }
                                        when (row?.searchVideo1ActionMode()) {
                                            SearchVideo1ActionMode.STANDARD_SHARED_VIDEO ->
                                                onCanonicalVideoClick?.invoke(result)
                                            SearchVideo1ActionMode.LITE_REAL_VIDEO_CANDIDATE ->
                                                if (videoStateOwner.prepareLiteVideo1ForegroundNavigation(result)) {
                                                    onLiteCanonicalVideoClick?.invoke(result)
                                                }
                                            SearchVideo1ActionMode.INVALID, null -> Unit
                                        }
                                        Unit
                                    }
                                }
                                SearchResultsVideos(
                                    submittedQuery = activeOperation.query,
                                    results = remoteState.results,
                                    scrollHeader = null,
                                    onCanonicalVideoClick = routedClick,
                                    qualifiedRowKeys = routed?.videos
                                        ?.associate { row -> row.result.video.id to row.qualifiedRowKey }
                                        .orEmpty(),
                                    pagination = remoteState.pagination,
                                    onLoadMore = {
                                        videoStateOwner.loadMoreSubmittedOperation(activeOperation)
                                    },
                                    onVisibleVideoIdsChanged = videoStateOwner::loadVisibleArtwork,
                                    modifier = Modifier.weight(1f).then(resultContentMotion),
                                )
                            }
                        }
                    }
                }
            }
                }
            }
        }
    }
}

@Composable
private fun SearchRemoteSongStatus(
    message: String,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth().padding(bottom = LocalMiniPlayerClearance.current),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textSecondary,
            )
            onRetry?.let { retry ->
                TextButton(onClick = retry) { Text("重试") }
            }
        }
    }
}

@Composable
private fun SearchRemoteAlbumStatus(
    message: String,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth().padding(bottom = LocalMiniPlayerClearance.current),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textSecondary,
            )
            onRetry?.let { retry ->
                TextButton(onClick = retry) {
                    Text("重试")
                }
            }
        }
    }
}

@Composable
private fun SearchRemotePlaylistStatus(
    message: String,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth().padding(bottom = LocalMiniPlayerClearance.current),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textSecondary,
            )
            onRetry?.let { retry ->
                TextButton(onClick = retry) {
                    Text("重试")
                }
            }
        }
    }
}

@Composable
internal fun SearchInitialContent(
    recentSearches: List<RecentSearch>,
    onClearHistory: () -> Unit,
    onRecentSearchClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)

        ComposePolishSurface(
            role = ComposePolishRole.SearchHistory,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (isPhone) 16.dp else 0.dp,
                    end = if (isPhone) 16.dp else 0.dp,
                    top = if (isPhone) 10.dp else 12.dp,
                ),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (isPhone) 44.dp else 52.dp)
                    .padding(
                        horizontal = if (isPhone) 16.dp else 24.dp,
                        vertical = if (isPhone) 4.dp else 8.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "最近搜索",
                    style = TextStyle(
                        fontFamily = FontFamily.Default,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (isPhone) 16.sp else 18.sp,
                        color = Color(0xFF0F172A),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(end = 8.dp),
                )
                if (recentSearches.isNotEmpty()) {
                    TextButton(
                        onClick = onClearHistory,
                        modifier = Modifier
                            // The Pad uses font_scale=1.6; a fixed 36.dp button clips its label.
                            // Keep the original typography and allow the button to measure its text.
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = "清空最近搜索" },
                    ) {
                        Text(
                            text = "清空",
                            style = TextStyle(
                                fontFamily = FontFamily.Default,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                                color = Color(0xFF64748B),
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (recentSearches.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂无最近搜索",
                        style = TextStyle(
                            fontFamily = FontFamily.Default,
                            fontWeight = FontWeight.Normal,
                            fontSize = 16.sp,
                            color = Color(0xFF94A3B8),
                        ),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        bottom = miniPlayerScrollClearance(if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else KcpSpacing.sm),
                    ),
                ) {
                    items(
                        items = recentSearches,
                        key = RecentSearch::id,
                    ) { recentSearch ->
                        RecentSearchRow(
                            recentSearch = recentSearch,
                            onClick = { onRecentSearchClick(recentSearch.text) },
                            isPhone = isPhone,
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = if (isPhone) 16.dp else 24.dp),
                            color = Color(0x52E2E8F0),
                            thickness = 1.dp,
                        )
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun RecentSearchRow(
    recentSearch: RecentSearch,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPhone: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (isPhone) 46.dp else 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "使用最近搜索：${recentSearch.text}"
            }
            .then(
                if (isPhone) {
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                } else {
                    Modifier.padding(horizontal = 24.dp)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 14.dp),
    ) {
        SearchGlyphIcon(
            glyph = SearchGlyph.History,
            tint = Color(0xFF94A3B8),
            modifier = Modifier.size(if (isPhone) 18.dp else 20.dp),
        )
        Text(
            text = recentSearch.text,
            style = TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = if (isPhone) 15.sp else 17.sp,
                color = Color(0xFF0F172A),
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        SearchGlyphIcon(
            glyph = SearchGlyph.Enter,
            tint = Color(0xFF94A3B8),
            modifier = Modifier.size(if (isPhone) 16.dp else 18.dp),
        )
    }
}

@Composable
private fun SearchSuggestionsContent(
    query: String,
    suggestions: List<SearchSuggestion>,
    showEmptyState: Boolean,
    failure: RemoteDataError? = null,
    identityNotReady: Boolean = false,
    onRetry: (() -> Unit)? = null,
    onSuggestionClick: (SearchSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val cardShape = RoundedCornerShape(if (isPhone) 16.dp else 20.dp)

        if (suggestions.isEmpty()) {
            if (showEmptyState || failure != null || identityNotReady) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = LocalMiniPlayerClearance.current)
                        .verticalScroll(rememberScrollState())
                        .padding(
                            start = if (isPhone) 16.dp else 0.dp,
                            end = if (isPhone) 16.dp else 0.dp,
                            top = if (isPhone) 10.dp else 12.dp,
                        )
                        .shadow(
                            elevation = 6.dp,
                            shape = cardShape,
                            ambientColor = Color(0x0A0D1A33),
                            spotColor = Color(0x1400CCD1),
                        )
                        .clip(cardShape)
                        .background(Color(0xD9FFFFFF))
                        .border(1.2.dp, Color(0xBFE0E8F2), cardShape)
                        .height(180.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = if (isPhone) 16.dp else 0.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = if (identityNotReady) {
                                "搜索建议暂不可用，请重试"
                            } else when (failure) {
                                RemoteDataError.Network, RemoteDataError.Timeout -> "网络连接失败，请重试"
                                RemoteDataError.AuthRequired -> "登录状态需要重新验证"
                                RemoteDataError.InvalidResponse -> "搜索建议解析失败"
                                RemoteDataError.RateLimited -> "请求过于频繁，请稍后重试"
                                null -> "暂无相关搜索建议"
                                else -> "搜索建议服务暂不可用"
                            },
                            style = TextStyle(
                                fontFamily = FontFamily.Default,
                                fontWeight = FontWeight.Normal,
                                fontSize = 16.sp,
                                color = Color(0xFF64748B),
                            ),
                        )
                        if (failure != null || identityNotReady) {
                            onRetry?.let { retry -> TextButton(onClick = retry) { Text("重试") } }
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.fillMaxSize())
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = if (isPhone) 16.dp else 0.dp,
                        end = if (isPhone) 16.dp else 0.dp,
                        top = if (isPhone) 10.dp else 12.dp,
                    )
                    .shadow(
                        elevation = 6.dp,
                        shape = cardShape,
                        ambientColor = Color(0x0A0D1A33),
                        spotColor = Color(0x1400CCD1),
                    )
                    .clip(cardShape)
                    .background(Color(0xD9FFFFFF))
                    .border(1.2.dp, Color(0xBFE0E8F2), cardShape),
                contentPadding = PaddingValues(
                    bottom = miniPlayerScrollClearance(if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else KcpSpacing.sm),
                ),
            ) {
                items(
                    items = suggestions,
                    key = SearchSuggestion::id,
                ) { suggestion ->
                    SuggestionRow(
                        query = query,
                        suggestion = suggestion,
                        onClick = { onSuggestionClick(suggestion) },
                        isPhone = isPhone,
                    )
                    HorizontalDivider(
                        color = Color(0x80E2E8F0),
                        thickness = 1.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    query: String,
    suggestion: SearchSuggestion,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPhone: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (isPhone) 48.dp else 58.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "搜索建议：${suggestion.text}"
            }
            .then(
                if (isPhone) {
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                } else {
                    Modifier.padding(horizontal = 24.dp)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 14.dp),
    ) {
        KcpIcon(
            graphic = KcpIconGraphic.Search,
            tint = Color(0xFF64748B),
            modifier = Modifier.size(if (isPhone) 18.dp else 20.dp),
        )
        Text(
            text = highlightedSuggestionText(
                text = suggestion.text,
                query = query,
            ),
            style = TextStyle(
                fontFamily = FontFamily.Default,
                fontSize = if (isPhone) 15.sp else 17.sp,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun highlightedSuggestionText(
    text: String,
    query: String,
): AnnotatedString {
    val match = findSearchTextMatch(text, query) ?: return buildAnnotatedString {
        withStyle(
            SpanStyle(
                color = Color(0xFF111827),
                fontWeight = FontWeight.Normal,
            ),
        ) {
            append(text)
        }
    }

    return buildAnnotatedString {
        if (match.start > 0) {
            withStyle(
                SpanStyle(
                    color = Color(0xFF111827),
                    fontWeight = FontWeight.Normal,
                ),
            ) {
                append(text.substring(0, match.start))
            }
        }
        withStyle(
            SpanStyle(
                color = Color(0xFF0AA4EC),
                fontWeight = FontWeight.Medium,
            ),
        ) {
            append(text.substring(match.start, match.endExclusive))
        }
        if (match.endExclusive < text.length) {
            withStyle(
                SpanStyle(
                    color = Color(0xFF111827),
                    fontWeight = FontWeight.Normal,
                ),
            ) {
                append(text.substring(match.endExclusive))
            }
        }
    }
}
