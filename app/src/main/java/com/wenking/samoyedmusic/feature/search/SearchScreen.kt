package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import com.wenking.samoyedmusic.SamoyedApplication
import com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationResult
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest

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
    onSaveLiteGidOnlyPlaylist: ((com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveCandidate) -> Unit)? = null,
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
    val suggestionStateOwner: SearchSuggestionStateOwner = viewModel(
        factory = SearchSuggestionStateOwner.factory(LocalContext.current.applicationContext),
    )
    val appContext = LocalContext.current.applicationContext
    val liteRegistration = remember(appContext) {
        (appContext as? SamoyedApplication)?.liteProductionRegistration
    }
    var registrationDialogVisible by remember { mutableStateOf(false) }
    var registrationMessage by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val isShowingResults = state.contentState == SearchContentState.Results
    val submittedOperation = state.submittedOperation
    val enabledCategoriesForOperation = enabledSearchResultCategoriesFor(submittedOperation)
    val effectiveResultCategory = effectiveSearchResultCategoryFor(
        operation = submittedOperation,
        selectedCategory = state.selectedResultCategory,
    )
    LaunchedEffect(backendPreferenceState.backend, backendPreferenceState.preferenceRevision) {
        videoStateOwner.updateLiteVideo1Authority(backendPreferenceState)
    }
    LaunchedEffect(submittedOperation) {
        submittedOperation?.let(songStateOwner::ensureSubmittedOperation)
    }
    LaunchedEffect(submittedOperation, effectiveResultCategory) {
        val albumOperation = submittedOperation.takeIf { effectiveResultCategory == SearchResultCategory.Albums }
        val playlistOperation = submittedOperation.takeIf { effectiveResultCategory == SearchResultCategory.Playlists }
        val videoOperation = submittedOperation.takeIf { effectiveResultCategory == SearchResultCategory.Videos }
        albumStateOwner.acceptSubmittedOperation(albumOperation)
        playlistStateOwner.acceptSubmittedOperation(playlistOperation)
        videoStateOwner.acceptSubmittedOperation(videoOperation)
        submittedOperation?.let { operation ->
            when (effectiveResultCategory) {
                SearchResultCategory.Albums -> albumStateOwner.ensureSubmittedOperation(operation)
                SearchResultCategory.Playlists -> playlistStateOwner.ensureSubmittedOperation(operation)
                SearchResultCategory.Videos -> videoStateOwner.ensureSubmittedOperation(operation)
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
        if (changed && previousOperation != null) {
            songStateOwner.invalidateSubmittedOperation(previousOperation)
        }
    }
    val clearQuery: () -> Unit = {
        val previousOperation = state.submittedOperation
        val changed = state.query.isNotEmpty()
        state.clearQuery()
        if (changed && previousOperation != null) {
            songStateOwner.invalidateSubmittedOperation(previousOperation)
        }
    }

    val songResultState = songStateOwner.state
    val songResultsOwnScrollHeader = isShowingResults &&
        effectiveResultCategory == SearchResultCategory.Songs &&
        submittedOperation != null &&
        songResultState.requestIdentity?.matches(submittedOperation) == true &&
        (songResultState is SearchSongRemoteState.Content || songResultState is SearchSongRemoteState.Empty)
    val albumResultState = albumStateOwner.state
    val playlistResultState = playlistStateOwner.state
    val videoResultState = videoStateOwner.state
    val albumsOwnScrollHeader = isShowingResults &&
        effectiveResultCategory == SearchResultCategory.Albums &&
        submittedOperation != null &&
        albumResultState.requestIdentity?.matches(submittedOperation, SearchResultCategory.Albums) == true &&
        albumResultState is SearchAlbumRemoteState.Content
    val playlistsOwnScrollHeader = isShowingResults &&
        effectiveResultCategory == SearchResultCategory.Playlists &&
        submittedOperation != null &&
        playlistResultState.requestIdentity?.matches(submittedOperation, SearchResultCategory.Playlists) == true &&
        playlistResultState is SearchPlaylistRemoteState.Content
    val videosOwnScrollHeader = isShowingResults &&
        effectiveResultCategory == SearchResultCategory.Videos &&
        submittedOperation != null &&
        videoResultState.requestIdentity?.matches(submittedOperation, SearchResultCategory.Videos) == true &&
        videoResultState is SearchVideoRemoteState.Content
    val resultsOwnScrollHeader = songResultsOwnScrollHeader || albumsOwnScrollHeader ||
        playlistsOwnScrollHeader || videosOwnScrollHeader
    val scrollableSearchHeader: @Composable () -> Unit = {
        SearchHeader(
            query = state.query,
            onQueryChange = updateQuery,
            onClearQuery = clearQuery,
            onBack = onBack,
            onCancel = onCancel,
            onSubmit = submitSelectedText,
        )
        SearchResultTabs(
            selectedCategory = effectiveResultCategory,
            enabledCategories = enabledCategoriesForOperation,
            onCategorySelected = { category ->
                state.selectResultCategory(category, enabledCategoriesForOperation)
            },
        )
    }

    SearchScaffold(
        query = state.query,
        onQueryChange = updateQuery,
        onClearQuery = clearQuery,
        onBack = onBack,
        onCancel = onCancel,
        onSubmit = submitSelectedText,
        headerInContent = resultsOwnScrollHeader,
        resultTabs = if (isShowingResults && !resultsOwnScrollHeader) {
            {
                SearchResultTabs(
                    selectedCategory = effectiveResultCategory,
                    enabledCategories = enabledCategoriesForOperation,
                    onCategorySelected = { category ->
                        state.selectResultCategory(category, enabledCategoriesForOperation)
                    },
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
                modifier = Modifier.weight(1f),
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
                    registrationMessage = registrationMessage.takeUnless {
                        remoteState is SearchSuggestionRemoteState.Content ||
                            remoteState is SearchSuggestionRemoteState.Empty
                    },
                    onRetry = suggestionStateOwner::retryCurrentQuery,
                    onRegistrationRequested = if (liteRegistration != null) {
                        { registrationDialogVisible = true }
                    } else null,
                    onSuggestionClick = { suggestion -> submitSelectedText(suggestion.text) },
                    modifier = Modifier.weight(1f),
                )
                if (registrationDialogVisible && liteRegistration != null) {
                    LiteRegistrationConsentDialog(
                        coordinator = liteRegistration,
                        onDismiss = { registrationDialogVisible = false },
                        onComplete = { result ->
                            registrationDialogVisible = false
                            registrationMessage = when (result) {
                                LiteProductionRegistrationResult.PROVIDER_ACCEPTED ->
                                    "Lite 设备身份注册成功，正在重新搜索"
                                LiteProductionRegistrationResult.ALREADY_REGISTERED ->
                                    "Lite 设备已注册"
                                LiteProductionRegistrationResult.LOCAL_PREPARATION_FAILED ->
                                    "本地设备信息准备失败，未发送注册请求"
                                LiteProductionRegistrationResult.PROVIDER_REJECTED ->
                                    "Lite 服务拒绝注册；不会自动重试"
                                LiteProductionRegistrationResult.RECOVERY_NOT_SAFE ->
                                    "注册结果未知；已停止重复发送"
                                LiteProductionRegistrationResult.CONSENT_REQUIRED ->
                                    "需要确认后才能注册"
                                LiteProductionRegistrationResult.PROVIDER_ACCEPTED_AUTH_REFRESH_PENDING ->
                                    "设备已注册，但 Lite 登录身份仍需重新验证"
                            }
                            if (result == LiteProductionRegistrationResult.PROVIDER_ACCEPTED ||
                                result == LiteProductionRegistrationResult.PROVIDER_ACCEPTED_AUTH_REFRESH_PENDING ||
                                result == LiteProductionRegistrationResult.ALREADY_REGISTERED
                            ) suggestionStateOwner.retryCurrentQuery()
                        },
                    )
                }
            }

            SearchContentState.Results -> when (effectiveResultCategory) {
                SearchResultCategory.Songs -> {
                    val remoteState = songStateOwner.state
                    val activeOperation = state.submittedOperation
                    val matchesActiveRequest = activeOperation != null &&
                        remoteState.requestIdentity?.matches(activeOperation) == true
                    if (!matchesActiveRequest) {
                        SearchRemoteSongStatus(
                            message = "正在搜索…",
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        when (remoteState) {
                            SearchSongRemoteState.Idle -> SearchRemoteSongStatus(
                                message = "正在搜索…",
                                modifier = Modifier.weight(1f),
                            )

                            is SearchSongRemoteState.Loading -> SearchRemoteSongStatus(
                                message = "正在搜索…",
                                modifier = Modifier.weight(1f),
                            )

                            is SearchSongRemoteState.Empty -> SearchResultsSongs(
                                submittedQuery = state.submittedQuery.orEmpty(),
                                results = SearchSongResults.Empty,
                                playerState = playerState,
                                onPlayAll = {},
                                onPlayResult = {},
                                onSongActionRequest = onSongActionRequest,
                                onArtistClick = onArtistClick,
                                scrollHeader = if (songResultsOwnScrollHeader) scrollableSearchHeader else null,
                                modifier = Modifier.weight(1f),
                            )

                            is SearchSongRemoteState.Error -> SearchRemoteSongStatus(
                                message = "搜索失败，请稍后重试",
                                onRetry = {
                                    activeOperation?.let(songStateOwner::retrySubmittedOperation)
                                },
                                modifier = Modifier.weight(1f),
                            )

                            is SearchSongRemoteState.Unavailable -> SearchRemoteSongStatus(
                                message = "当前默认音乐服务暂不支持歌曲搜索",
                                modifier = Modifier.weight(1f),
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
                                                // Lite collection writes are testable in Debug; the production
                                                // action owner still checks Root, identity, metadata and gate.
                                                val bounded = if (routeBinding.actualBackend == KugouBackend.LITE &&
                                                    !com.wenking.samoyedmusic.BuildConfig.DEBUG
                                                ) {
                                                    qualified.copy(
                                                        capabilities = qualified.capabilities.copy(
                                                            favoriteSong = null,
                                                            playlistSong = null,
                                                            canAddToPlaylist = false,
                                                            favoriteUnavailableReason = null,
                                                            addToPlaylistUnavailableReason = null,
                                                        ),
                                                    )
                                                } else {
                                                    qualified
                                                }
                                                onSongActionRequest(bounded)
                                            }
                                        }
                                    },
                                    onMvResult = if (binding?.actualBackend == KugouBackend.LITE) {
                                        onLiteCanonicalVideoClick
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
                                    scrollHeader = if (songResultsOwnScrollHeader) scrollableSearchHeader else null,
                                    onLoadMore = {
                                        songStateOwner.loadMoreSubmittedOperation(activeOperation)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                SearchResultCategory.Albums -> {
                    val activeOperation = state.submittedOperation
                    val remoteState = albumStateOwner.state
                    val matchesActiveRequest = activeOperation != null &&
                        remoteState.requestIdentity?.matches(activeOperation, SearchResultCategory.Albums) == true
                    if (!matchesActiveRequest) {
                        SearchRemoteAlbumStatus(
                            message = "正在搜索专辑…",
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        when (remoteState) {
                            SearchAlbumRemoteState.Idle -> SearchRemoteAlbumStatus(
                                message = "正在搜索专辑…",
                                modifier = Modifier.weight(1f),
                            )
                            is SearchAlbumRemoteState.Loading -> SearchRemoteAlbumStatus(
                                message = "正在搜索专辑…",
                                modifier = Modifier.weight(1f),
                            )
                            is SearchAlbumRemoteState.Empty -> SearchResultsAlbums(
                                submittedQuery = activeOperation.query,
                                results = SearchAlbumResults.Empty,
                                onAlbumClick = null,
                                modifier = Modifier.weight(1f),
                            )
                            is SearchAlbumRemoteState.Error -> SearchRemoteAlbumStatus(
                                message = "专辑搜索失败，请稍后重试",
                                onRetry = { albumStateOwner.retrySubmittedOperation(activeOperation) },
                                modifier = Modifier.weight(1f),
                            )
                            is SearchAlbumRemoteState.Unavailable -> SearchRemoteAlbumStatus(
                                message = "当前默认音乐服务暂不支持专辑搜索",
                                modifier = Modifier.weight(1f),
                            )
                            is SearchAlbumRemoteState.Content -> {
                                val routed = remoteState.routedResults
                                SearchResultsAlbums(
                                    submittedQuery = activeOperation.query,
                                    results = remoteState.results,
                                    scrollHeader = if (albumsOwnScrollHeader) scrollableSearchHeader else null,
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
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                SearchResultCategory.Playlists -> {
                    val activeOperation = state.submittedOperation
                    val remoteState = playlistStateOwner.state
                    val matchesActiveRequest = activeOperation != null &&
                        remoteState.requestIdentity?.matches(activeOperation, SearchResultCategory.Playlists) == true
                    if (!matchesActiveRequest) {
                        SearchRemotePlaylistStatus(
                            message = "正在搜索歌单…",
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        when (remoteState) {
                            SearchPlaylistRemoteState.Idle -> SearchRemotePlaylistStatus(
                                message = "正在搜索歌单…",
                                modifier = Modifier.weight(1f),
                            )
                            is SearchPlaylistRemoteState.Loading -> SearchRemotePlaylistStatus(
                                message = "正在搜索歌单…",
                                modifier = Modifier.weight(1f),
                            )
                            is SearchPlaylistRemoteState.Empty -> SearchResultsPlaylists(
                                submittedQuery = activeOperation.query,
                                results = emptyList(),
                                onPlaylistClick = null,
                                modifier = Modifier.weight(1f),
                            )
                            is SearchPlaylistRemoteState.Error -> SearchRemotePlaylistStatus(
                                message = "歌单搜索失败，请稍后重试",
                                onRetry = { playlistStateOwner.retrySubmittedOperation(activeOperation) },
                                modifier = Modifier.weight(1f),
                            )
                            is SearchPlaylistRemoteState.Unavailable -> SearchRemotePlaylistStatus(
                                message = "当前默认音乐服务暂不支持公开歌单搜索",
                                modifier = Modifier.weight(1f),
                            )
                            is SearchPlaylistRemoteState.Content -> {
                                val routed = remoteState.routedResults
                                val standardActions = routed?.routeBinding?.actualBackend == KugouBackend.STANDARD
                                val liteDetail = routed?.routeBinding?.actualBackend == KugouBackend.LITE
                                val gidOnlySaveCandidates = if (
                                    liteDetail && routed != null &&
                                    canSaveLiteGidOnlyPlaylist != null && onSaveLiteGidOnlyPlaylist != null
                                ) {
                                    routed.playlists.mapNotNull { row ->
                                        val candidate = com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveCandidate
                                            .fromQualifiedSearchRow(row.result, row.qualifiedRowKey, activeOperation.query)
                                        if (candidate != null &&
                                            row.remoteBinding.nativeIdentity.value == candidate.canonicalPlaylist.nativeId &&
                                            canSaveLiteGidOnlyPlaylist(candidate)
                                        ) row.result.playlist.id to candidate else null
                                    }.toMap()
                                } else emptyMap()
                                SearchResultsPlaylists(
                                    submittedQuery = activeOperation.query,
                                    results = remoteState.results.playlists,
                                    scrollHeader = if (playlistsOwnScrollHeader) scrollableSearchHeader else null,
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
                                    gidOnlySaveEligible = gidOnlySaveCandidates.keys,
                                    onGidOnlySave = if (onSaveLiteGidOnlyPlaylist != null) { result ->
                                        val candidate = gidOnlySaveCandidates[result.playlist.id]
                                        if (candidate != null && canSaveLiteGidOnlyPlaylist?.invoke(candidate) == true) {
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
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                SearchResultCategory.Videos -> {
                    val activeOperation = state.submittedOperation
                    val remoteState = videoStateOwner.state
                    val matchesActiveRequest = activeOperation != null &&
                        remoteState.requestIdentity?.matches(activeOperation, SearchResultCategory.Videos) == true
                    if (!matchesActiveRequest) {
                        SearchRemoteVideoStatus(
                            message = "正在搜索视频…",
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        when (remoteState) {
                            SearchVideoRemoteState.Idle -> SearchRemoteVideoStatus(
                                message = "正在搜索视频…",
                                modifier = Modifier.weight(1f),
                            )
                            is SearchVideoRemoteState.Loading -> SearchRemoteVideoStatus(
                                message = "正在搜索视频…",
                                modifier = Modifier.weight(1f),
                            )
                            is SearchVideoRemoteState.Empty -> SearchResultsVideos(
                                submittedQuery = activeOperation.query,
                                results = SearchVideoResults.Empty,
                                onCanonicalVideoClick = null,
                                modifier = Modifier.weight(1f),
                            )
                            is SearchVideoRemoteState.Error -> SearchRemoteVideoStatus(
                                message = "视频搜索失败，请稍后重试",
                                onRetry = { videoStateOwner.retrySubmittedOperation(activeOperation) },
                                modifier = Modifier.weight(1f),
                            )
                            is SearchVideoRemoteState.Unavailable -> SearchRemoteVideoStatus(
                                message = "当前默认音乐服务暂不支持视频搜索",
                                modifier = Modifier.weight(1f),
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
                                    scrollHeader = if (videosOwnScrollHeader) scrollableSearchHeader else null,
                                    onCanonicalVideoClick = routedClick,
                                    qualifiedRowKeys = routed?.videos
                                        ?.associate { row -> row.result.video.id to row.qualifiedRowKey }
                                        .orEmpty(),
                                    pagination = remoteState.pagination,
                                    onLoadMore = {
                                        videoStateOwner.loadMoreSubmittedOperation(activeOperation)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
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
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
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
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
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
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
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
private fun SearchInitialContent(
    recentSearches: List<RecentSearch>,
    onClearHistory: () -> Unit,
    onRecentSearchClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(20.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .shadow(
                elevation = 6.dp,
                shape = cardShape,
                ambientColor = Color(0x0A0D1A33),
                spotColor = Color(0x1400CCD1),
            )
            .clip(cardShape)
            .background(Color(0xD9FFFFFF))
            .border(1.2.dp, Color(0xBFE0E8F2), cardShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "最近搜索",
                style = TextStyle(
                    fontFamily = FontFamily.Default,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = Color(0xFF0F172A),
                ),
            )
            Spacer(modifier = Modifier.weight(1f))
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
                contentPadding = PaddingValues(bottom = KcpSpacing.sm),
            ) {
                items(
                    items = recentSearches,
                    key = RecentSearch::id,
                ) { recentSearch ->
                    RecentSearchRow(
                        recentSearch = recentSearch,
                        onClick = { onRecentSearchClick(recentSearch.text) },
                    )
                    HorizontalDivider(
                        color = Color(0x66E2E8F0),
                        thickness = 1.dp,
                    )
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
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "使用最近搜索：${recentSearch.text}"
            }
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SearchGlyphIcon(
            glyph = SearchGlyph.History,
            tint = Color(0xFF94A3B8),
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = recentSearch.text,
            style = TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 17.sp,
                color = Color(0xFF0F172A),
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        SearchGlyphIcon(
            glyph = SearchGlyph.Enter,
            tint = Color(0xFF94A3B8),
            modifier = Modifier.size(18.dp),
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
    registrationMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    onRegistrationRequested: (() -> Unit)? = null,
    onSuggestionClick: (SearchSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(20.dp)

    if (suggestions.isEmpty()) {
        if (showEmptyState || failure != null || identityNotReady || registrationMessage != null) {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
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
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = registrationMessage ?: if (identityNotReady) {
                            "Lite 设备身份尚未初始化"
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
                        if (identityNotReady) {
                            onRegistrationRequested?.let { start ->
                                TextButton(onClick = start) { Text("初始化 Lite 设备身份") }
                            }
                        }
                    }
                }
            }
        } else {
            Spacer(modifier = modifier.fillMaxWidth())
        }
    } else {
        LazyColumn(
            modifier = modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .shadow(
                    elevation = 6.dp,
                    shape = cardShape,
                    ambientColor = Color(0x0A0D1A33),
                    spotColor = Color(0x1400CCD1),
                )
                .clip(cardShape)
                .background(Color(0xD9FFFFFF))
                .border(1.2.dp, Color(0xBFE0E8F2), cardShape),
            contentPadding = PaddingValues(bottom = KcpSpacing.sm),
        ) {
            items(
                items = suggestions,
                key = SearchSuggestion::id,
            ) { suggestion ->
                SuggestionRow(
                    query = query,
                    suggestion = suggestion,
                    onClick = { onSuggestionClick(suggestion) },
                )
                HorizontalDivider(
                    color = Color(0x80E2E8F0),
                    thickness = 1.dp,
                )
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
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "搜索建议：${suggestion.text}"
            }
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        KcpIcon(
            graphic = KcpIconGraphic.Search,
            tint = Color(0xFF64748B),
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = highlightedSuggestionText(
                text = suggestion.text,
                query = query,
            ),
            style = TextStyle(
                fontFamily = FontFamily.Default,
                fontSize = 17.sp,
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
