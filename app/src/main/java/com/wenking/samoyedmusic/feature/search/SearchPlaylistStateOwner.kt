package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal sealed interface SearchPlaylistRemoteState {
    val query: String?
    val requestIdentity: SearchCategoryRequestIdentity? get() = null

    data object Idle : SearchPlaylistRemoteState {
        override val query: String? = null
    }

    data class Loading(
        override val query: String,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
    ) : SearchPlaylistRemoteState

    data class Content(
        override val query: String,
        val results: SearchPlaylistResults,
        val routedResults: RoutedSearchPlaylistResults? = null,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
        val pagination: SearchPaginationState = SearchPaginationState.firstPage(
            loadedCount = results.playlists.size,
            providerTotal = results.totalCount,
            pageSize = 30,
        ),
    ) : SearchPlaylistRemoteState

    data class Empty(
        override val query: String,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
    ) : SearchPlaylistRemoteState

    data class Error(
        override val query: String,
        val error: RemoteDataError,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
    ) : SearchPlaylistRemoteState

    data class Unavailable(
        override val query: String,
        val reason: String,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
    ) : SearchPlaylistRemoteState
}

@Stable
internal class SearchPlaylistStateOwner(
    private val repository: SearchPlaylistRepository? = null,
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)
    private var acceptedQuery: String? = null
    private var acceptedOperation: SearchSubmittedOperation? = null
    private val routedPort: SearchPlaylistsPort by lazy {
        repository?.let { injected ->
            SearchPlaylistsPort(
                KugouRepositoryRegistry(
                    standardPlaylistSearchRepository = injected,
                    litePlaylistSearchRepository = injected,
                ),
            )
        } ?: defaultSearchPlaylistsPort()
    }

    var state: SearchPlaylistRemoteState by mutableStateOf(SearchPlaylistRemoteState.Idle)
        private set

    fun acceptSubmittedQuery(query: String?) {
        val normalized = query?.trim()?.takeIf(String::isNotEmpty)
        if (acceptedQuery == normalized) return
        generation.incrementAndGet()
        acceptedQuery = normalized
        acceptedOperation = normalized?.let { SearchSubmittedOperation(it, KugouBackend.STANDARD, 0L) }
        state = SearchPlaylistRemoteState.Idle
    }

    fun ensureSubmittedQuery(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        if (acceptedQuery != normalized) acceptSubmittedQuery(normalized)
        if (state.query == normalized) return
        startLegacyRequest(normalized)
    }

    fun retrySubmittedQuery(query: String) {
        val normalized = query.trim()
        val current = state
        if (
            normalized.isEmpty() ||
            acceptedQuery != normalized ||
            current !is SearchPlaylistRemoteState.Error ||
            current.query != normalized
        ) return
        startLegacyRequest(normalized)
    }

    fun acceptSubmittedOperation(operation: SearchSubmittedOperation?) {
        if (acceptedOperation == operation) return
        generation.incrementAndGet()
        acceptedOperation = operation
        acceptedQuery = operation?.query
        state = SearchPlaylistRemoteState.Idle
    }

    fun ensureSubmittedOperation(operation: SearchSubmittedOperation) {
        if (acceptedOperation != operation) acceptSubmittedOperation(operation)
        if (state.requestIdentity?.matches(operation, SearchResultCategory.Playlists) == true) return
        startOperation(operation)
    }

    fun retrySubmittedOperation(operation: SearchSubmittedOperation) {
        val current = state
        if (
            acceptedOperation != operation ||
            current !is SearchPlaylistRemoteState.Error ||
            current.requestIdentity?.matches(operation, SearchResultCategory.Playlists) != true
        ) return
        startOperation(operation)
    }

    fun loadMoreSubmittedOperation(operation: SearchSubmittedOperation) {
        val content = state as? SearchPlaylistRemoteState.Content ?: return
        val identity = content.requestIdentity ?: return
        val routed = content.routedResults ?: return
        if (!identity.matches(operation, SearchResultCategory.Playlists) ||
            !content.pagination.hasMore || content.pagination.loadingMore
        ) return
        val page = content.pagination.nextPage
        state = content.copy(pagination = content.pagination.beginAppend())
        (requestScope ?: viewModelScope).launch {
            val portResult = routedPort.search(operation.query, operation.requestedBackend, page)
            if (!isCurrent(operation, identity.requestEpoch)) return@launch
            val current = state as? SearchPlaylistRemoteState.Content ?: return@launch
            if (current.requestIdentity != identity || current.pagination.nextPage != page) return@launch
            state = when (portResult) {
                is SearchCategoryPortResult.Unavailable -> current.copy(
                    pagination = current.pagination.appendFailed(
                        RemoteDataError.Unknown(portResult.route.reason.toString()),
                    ),
                )
                is SearchCategoryPortResult.Routed -> {
                    if (portResult.binding != routed.routeBinding) {
                        current.copy(pagination = current.pagination.appendFailed(RemoteDataError.InvalidResponse))
                    } else when (val result = portResult.result) {
                        is RemoteDataResult.Failure -> current.copy(
                            pagination = if (current.pagination.contextualOutOfRange(result.error)) {
                                current.pagination.endReached()
                            } else current.pagination.appendFailed(result.error),
                        )
                        is RemoteDataResult.Success -> {
                            val next = runCatching { qualifySearchPlaylistResults(result.value, portResult.binding) }
                                .getOrElse {
                                    return@launch if (isCurrent(operation, identity.requestEpoch)) {
                                        state = current.copy(
                                            pagination = current.pagination.appendFailed(RemoteDataError.InvalidResponse),
                                        )
                                    } else Unit
                                }
                            val mergedRows = (routed.playlists + next.playlists)
                                .distinctBy(RoutedSearchPlaylistResult::qualifiedRowKey)
                            val total = maxOf(result.value.totalCount, mergedRows.size)
                            val merged = RoutedSearchPlaylistResults(total, mergedRows, routed.routeBinding)
                            current.copy(
                                results = merged.unqualifiedResults,
                                routedResults = merged,
                                pagination = current.pagination.appendSucceeded(
                                    mergedRows.size,
                                    total,
                                    page,
                                    next.playlists.isNotEmpty(),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun startLegacyRequest(normalized: String) {
        val requestGeneration = generation.incrementAndGet()
        state = SearchPlaylistRemoteState.Loading(normalized)
        (requestScope ?: viewModelScope).launch {
            val result = (repository ?: defaultSearchPlaylistRepository()).searchPlaylists(normalized)
            if (generation.get() != requestGeneration || acceptedQuery != normalized) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> SearchPlaylistRemoteState.Error(normalized, result.error)
                is RemoteDataResult.Success -> if (result.value.playlists.isEmpty()) {
                    SearchPlaylistRemoteState.Empty(normalized)
                } else {
                    SearchPlaylistRemoteState.Content(normalized, result.value)
                }
            }
        }
    }

    private fun startOperation(operation: SearchSubmittedOperation) {
        val requestEpoch = generation.incrementAndGet()
        val pending = SearchCategoryRequestIdentity(operation, SearchResultCategory.Playlists, requestEpoch)
        state = SearchPlaylistRemoteState.Loading(operation.query, pending)
        (requestScope ?: viewModelScope).launch {
            when (val portResult = routedPort.search(operation.query, operation.requestedBackend)) {
                is SearchCategoryPortResult.Unavailable -> {
                    if (!isCurrent(operation, requestEpoch)) return@launch
                    state = SearchPlaylistRemoteState.Unavailable(
                        query = operation.query,
                        reason = portResult.route.reason.toString(),
                        requestIdentity = pending,
                    )
                }
                is SearchCategoryPortResult.Routed -> {
                    if (!isCurrent(operation, requestEpoch)) return@launch
                    val identity = pending.copy(routeBinding = portResult.binding)
                    state = when (val result = portResult.result) {
                        is RemoteDataResult.Failure -> SearchPlaylistRemoteState.Error(
                            query = operation.query,
                            error = result.error,
                            requestIdentity = identity,
                        )
                        is RemoteDataResult.Success -> try {
                            val routed = qualifySearchPlaylistResults(result.value, portResult.binding)
                            if (routed.playlists.isEmpty()) {
                                SearchPlaylistRemoteState.Empty(operation.query, identity)
                            } else {
                                SearchPlaylistRemoteState.Content(
                                    query = operation.query,
                                    results = routed.unqualifiedResults,
                                    routedResults = routed,
                                    requestIdentity = identity,
                                    pagination = SearchPaginationState.firstPage(
                                        routed.playlists.size,
                                        routed.totalCount,
                                        30,
                                    ),
                                )
                            }
                        } catch (_: RuntimeException) {
                            SearchPlaylistRemoteState.Error(
                                query = operation.query,
                                error = RemoteDataError.InvalidResponse,
                                requestIdentity = identity,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun isCurrent(operation: SearchSubmittedOperation, epoch: Long): Boolean =
        generation.get() == epoch && acceptedOperation == operation
}
