package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.background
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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest

@Composable
internal fun SearchScreen(
    onBack: () -> Unit,
    onCancel: () -> Unit,
    searchHistoryStateOwner: SearchHistoryStateOwner,
    playerState: PlayerUiState,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onArtistClick: (ArtistRef) -> Unit,
    onAlbumClick: (SearchAlbumResult) -> Unit,
    onPlaylistClick: (SearchPlaylistResult) -> Unit,
    backendPreferenceState: KugouBackendPreferenceState = KugouBackendPreferenceState(),
    modifier: Modifier = Modifier,
    onCanonicalVideoClick: ((SearchVideoResult) -> Unit)? = null,
) {
    val state = rememberSearchUiState()
    val songStateOwner: SearchSongStateOwner = viewModel()
    val albumStateOwner: SearchAlbumStateOwner = viewModel()
    val playlistStateOwner: SearchPlaylistStateOwner = viewModel()
    val videoStateOwner: SearchVideoStateOwner = viewModel()
    val suggestionStateOwner: SearchSuggestionStateOwner = viewModel()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val isShowingResults = state.contentState == SearchContentState.Results
    val submittedOperation = state.submittedOperation
    val enabledCategoriesForOperation = enabledSearchResultCategoriesFor(submittedOperation)
    val effectiveResultCategory = effectiveSearchResultCategoryFor(
        operation = submittedOperation,
        selectedCategory = state.selectedResultCategory,
    )
    val submittedOperationMatchesPreference = submittedOperation != null &&
        submittedOperation.requestedBackend == backendPreferenceState.backend &&
        submittedOperation.preferenceRevision == backendPreferenceState.preferenceRevision
    LaunchedEffect(
        submittedOperation,
        backendPreferenceState.backend,
        backendPreferenceState.preferenceRevision,
    ) {
        val current = state.submittedOperation
        if (
            current != null &&
            (
                current.requestedBackend != backendPreferenceState.backend ||
                    current.preferenceRevision != backendPreferenceState.preferenceRevision
            )
        ) {
            state.rebindSubmittedQuery(backendPreferenceState)
        }
    }
    LaunchedEffect(
        submittedOperation,
        backendPreferenceState.backend,
        backendPreferenceState.preferenceRevision,
    ) {
        if (submittedOperationMatchesPreference) {
            submittedOperation?.let(songStateOwner::ensureSubmittedOperation)
        }
    }
    LaunchedEffect(submittedOperation, effectiveResultCategory) {
        val standardQuery = submittedOperation?.query
            ?.takeIf { submittedOperation.requestedBackend == KugouBackend.STANDARD }
        albumStateOwner.acceptSubmittedQuery(standardQuery)
        playlistStateOwner.acceptSubmittedQuery(standardQuery)
        videoStateOwner.acceptSubmittedQuery(standardQuery)
        submittedOperation?.let { operation ->
            when (effectiveResultCategory) {
                SearchResultCategory.Albums -> dispatchStandardOnlySearchResultCategory(
                    operation,
                    SearchResultCategory.Albums,
                ) { albumStateOwner.ensureSubmittedQuery(operation.query) }
                SearchResultCategory.Playlists -> dispatchStandardOnlySearchResultCategory(
                    operation,
                    SearchResultCategory.Playlists,
                ) { playlistStateOwner.ensureSubmittedQuery(operation.query) }
                SearchResultCategory.Videos -> dispatchStandardOnlySearchResultCategory(
                    operation,
                    SearchResultCategory.Videos,
                ) { videoStateOwner.ensureSubmittedQuery(operation.query) }
                SearchResultCategory.Songs -> Unit
            }
        }
    }
    LaunchedEffect(state.query, state.submittedQuery, backendPreferenceState.backend) {
        dispatchStandardOnlySearch(
            backendPreferenceState.backend,
            SearchStandardOnlyCapability.SUGGESTIONS,
        ) {
            suggestionStateOwner.updateInput(state.query, state.submittedQuery)
        }.let { outcome ->
            if (outcome is SearchStandardOnlyDispatch.Rejected) {
                suggestionStateOwner.updateInput("", null)
            }
        }
    }
    val submitSelectedText: (String) -> Unit = { selectedText ->
        if (submitSearchQuery(state, searchHistoryStateOwner, selectedText, backendPreferenceState)) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    SearchScaffold(
        query = state.query,
        onQueryChange = state::updateQuery,
        onClearQuery = state::clearQuery,
        onBack = onBack,
        onCancel = onCancel,
        onSubmit = submitSelectedText,
        resultTabs = if (isShowingResults) {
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
                    backendPreferenceState.backend == KugouBackend.STANDARD &&
                    suggestionState.query == state.query.trim()
                }
                SearchSuggestionsContent(
                    query = state.query.trim(),
                    suggestions = (remoteState as? SearchSuggestionRemoteState.Content)
                        ?.suggestions
                        .orEmpty(),
                    showEmptyState = remoteState is SearchSuggestionRemoteState.Empty ||
                        remoteState is SearchSuggestionRemoteState.Failure,
                    onSuggestionClick = { suggestion -> submitSelectedText(suggestion.text) },
                    modifier = Modifier.weight(1f),
                )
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
                                modifier = Modifier.weight(1f),
                            )

                            is SearchSongRemoteState.Error -> SearchRemoteSongStatus(
                                message = "搜索失败，请稍后重试",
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
                                SearchResultsSongs(
                                    submittedQuery = state.submittedQuery.orEmpty(),
                                    results = remoteState.results,
                                    routedResults = routed,
                                    providerActionsEnabled = providerActionsEnabled,
                                    playerState = playerState,
                                    onPlayAll = {
                                        binding?.let { routeBinding ->
                                            dispatchSearchProviderAction(
                                                routeBinding,
                                                SearchProviderAction.PLAY_ALL,
                                            ) {
                                                searchPlaybackRequest(
                                                    remoteState.results.songs,
                                                    startIndex = 0,
                                                )?.let { request ->
                                                    onPlayQueue(request.queue, request.startIndex)
                                                }
                                            }
                                        }
                                    },
                                    onPlayResult = { index ->
                                        binding?.let { routeBinding ->
                                            dispatchSearchProviderAction(
                                                routeBinding,
                                                SearchProviderAction.ROW_PLAYBACK,
                                            ) {
                                                dispatchCollectionSongRowPlayback(
                                                    collectionQueue = remoteState.results.songs.map(SearchSongResult::song),
                                                    selectedIndex = index,
                                                    playerState = playerState,
                                                    onPlayQueue = onPlayQueue,
                                                    onToggleCurrentSong = onPlayPause,
                                                )
                                            }
                                        }
                                    },
                                    onSongActionRequest = { request ->
                                        binding?.let { routeBinding ->
                                            dispatchSearchProviderAction(
                                                routeBinding,
                                                SearchProviderAction.SONG_ACTION,
                                            ) {
                                                onSongActionRequest(request)
                                            }
                                        }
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
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                SearchResultCategory.Albums -> {
                    val submittedQuery = state.submittedQuery.orEmpty()
                    val remoteState = albumStateOwner.state
                    if (remoteState.query != null && remoteState.query != submittedQuery) {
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
                                submittedQuery = submittedQuery,
                                results = SearchAlbumResults.Empty,
                                onAlbumClick = { result ->
                                    state.submittedOperation?.let { operation ->
                                        dispatchStandardOnlySearchResultCategory(
                                            operation,
                                            SearchResultCategory.Albums,
                                        ) { onAlbumClick(result) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )

                            is SearchAlbumRemoteState.Error -> SearchRemoteAlbumStatus(
                                message = "专辑搜索失败，请稍后重试",
                                onRetry = {
                                    state.submittedOperation?.let { operation ->
                                        dispatchStandardOnlySearchResultCategory(
                                            operation,
                                            SearchResultCategory.Albums,
                                        ) { albumStateOwner.retrySubmittedQuery(operation.query) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )

                            is SearchAlbumRemoteState.Content -> SearchResultsAlbums(
                                submittedQuery = submittedQuery,
                                results = remoteState.results,
                                onAlbumClick = { result ->
                                    state.submittedOperation?.let { operation ->
                                        dispatchStandardOnlySearchResultCategory(
                                            operation,
                                            SearchResultCategory.Albums,
                                        ) { onAlbumClick(result) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                SearchResultCategory.Playlists -> {
                    val submittedQuery = state.submittedQuery.orEmpty()
                    val remoteState = playlistStateOwner.state
                    if (remoteState.query != null && remoteState.query != submittedQuery) {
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
                                submittedQuery = submittedQuery,
                                results = emptyList(),
                                onPlaylistClick = { result ->
                                    state.submittedOperation?.let { operation ->
                                        dispatchStandardOnlySearchResultCategory(
                                            operation,
                                            SearchResultCategory.Playlists,
                                        ) { onPlaylistClick(result) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )

                            is SearchPlaylistRemoteState.Error -> SearchRemotePlaylistStatus(
                                message = "歌单搜索失败，请稍后重试",
                                onRetry = {
                                    state.submittedOperation?.let { operation ->
                                        dispatchStandardOnlySearchResultCategory(
                                            operation,
                                            SearchResultCategory.Playlists,
                                        ) { playlistStateOwner.retrySubmittedQuery(operation.query) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )

                            is SearchPlaylistRemoteState.Content -> SearchResultsPlaylists(
                                submittedQuery = submittedQuery,
                                results = remoteState.results.playlists,
                                onPlaylistClick = { result ->
                                    state.submittedOperation?.let { operation ->
                                        dispatchStandardOnlySearchResultCategory(
                                            operation,
                                            SearchResultCategory.Playlists,
                                        ) { onPlaylistClick(result) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                SearchResultCategory.Videos -> {
                    val submittedQuery = state.submittedQuery.orEmpty()
                    val remoteState = videoStateOwner.state
                    if (remoteState.query != null && remoteState.query != submittedQuery) {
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
                                submittedQuery = submittedQuery,
                                results = SearchVideoResults.Empty,
                                onCanonicalVideoClick = null,
                                modifier = Modifier.weight(1f),
                            )
                            is SearchVideoRemoteState.Error -> SearchRemoteVideoStatus(
                                message = "视频搜索失败，请稍后重试",
                                onRetry = {
                                    state.submittedOperation?.let { operation ->
                                        dispatchStandardOnlySearchResultCategory(
                                            operation,
                                            SearchResultCategory.Videos,
                                        ) { videoStateOwner.retrySubmittedQuery(operation.query) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            is SearchVideoRemoteState.Content -> SearchResultsVideos(
                                submittedQuery = submittedQuery,
                                results = remoteState.results,
                                onCanonicalVideoClick = onCanonicalVideoClick?.let { rootOnVideoClick ->
                                    { result ->
                                        state.submittedOperation?.let { operation ->
                                            dispatchStandardOnlySearchResultCategory(
                                                operation,
                                                SearchResultCategory.Videos,
                                            ) { rootOnVideoClick(result) }
                                        }
                                    }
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

@Composable
private fun SearchRemoteSongStatus(
    message: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
        )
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
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.xxl),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = KcpDimensions.minimumTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "最近搜索",
                style = MaterialTheme.typography.titleLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.weight(1f))
            if (recentSearches.isNotEmpty()) {
                TextButton(
                    onClick = onClearHistory,
                    modifier = Modifier
                        .height(KcpDimensions.minimumTouchTarget)
                        .semantics { contentDescription = "清空最近搜索" },
                ) {
                    Text(
                        text = "清空",
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textSecondary,
                    )
                }
            }
        }

        if (recentSearches.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "暂无最近搜索",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = KcpSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                items(
                    items = recentSearches,
                    key = RecentSearch::id,
                ) { recentSearch ->
                    RecentSearchRow(
                        recentSearch = recentSearch,
                        onClick = { onRecentSearchClick(recentSearch.text) },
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
            .clip(RoundedCornerShape(KcpRadii.lg))
            .background(KcpTheme.colors.glassSubtle.copy(alpha = 0.72f))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "使用最近搜索：${recentSearch.text}"
            }
            .padding(horizontal = KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        SearchGlyphIcon(
            glyph = SearchGlyph.History,
            tint = KcpTheme.colors.textSecondary.copy(alpha = 0.78f),
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = recentSearch.text,
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        SearchGlyphIcon(
            glyph = SearchGlyph.Enter,
            tint = KcpTheme.colors.textSecondary.copy(alpha = 0.72f),
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun SearchSuggestionsContent(
    query: String,
    suggestions: List<SearchSuggestion>,
    showEmptyState: Boolean,
    onSuggestionClick: (SearchSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (suggestions.isEmpty()) {
        if (showEmptyState) {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(top = KcpSpacing.giant),
                contentAlignment = Alignment.TopCenter,
            ) {
                Text(
                    text = "暂无相关搜索建议",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        } else {
            Spacer(modifier = modifier.fillMaxWidth())
        }
    } else {
        LazyColumn(
            modifier = modifier
                .fillMaxWidth()
                .padding(top = KcpSpacing.xl),
            contentPadding = PaddingValues(bottom = KcpSpacing.xl),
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
                    color = KcpTheme.colors.divider,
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
            .heightIn(min = 62.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "搜索建议：${suggestion.text}"
            }
            .padding(horizontal = KcpSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        KcpIcon(
            graphic = KcpIconGraphic.Search,
            tint = KcpTheme.colors.textSecondary.copy(alpha = 0.55f),
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = highlightedSuggestionText(
                text = suggestion.text,
                query = query,
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun highlightedSuggestionText(
    text: String,
    query: String,
): AnnotatedString {
    val match = findSearchTextMatch(text, query) ?: return AnnotatedString(text)
    val accent = KcpTheme.colors.accent

    return buildAnnotatedString {
        append(text.substring(0, match.start))
        withStyle(
            SpanStyle(
                color = accent,
                fontWeight = FontWeight.SemiBold,
            ),
        ) {
            append(text.substring(match.start, match.endExclusive))
        }
        append(text.substring(match.endExclusive))
    }
}
