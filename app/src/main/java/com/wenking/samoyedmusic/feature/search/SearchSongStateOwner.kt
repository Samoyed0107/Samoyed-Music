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
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteOutcome
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal data class SearchRequestIdentity(
    val normalizedQuery: String,
    val requestedBackend: KugouBackend,
    val preferenceRevision: Long,
    val requestEpoch: Long,
) {
    init {
        require(normalizedQuery.isNotBlank())
        require(preferenceRevision >= 0L)
        require(requestEpoch > 0L)
    }

    fun matches(operation: SearchSubmittedOperation): Boolean =
        normalizedQuery == operation.query.trim() &&
            requestedBackend == operation.requestedBackend &&
            preferenceRevision == operation.preferenceRevision
}

internal sealed interface SearchSongRemoteState {
    val query: String?
    val requestIdentity: SearchRequestIdentity?

    data object Idle : SearchSongRemoteState {
        override val query: String? = null
        override val requestIdentity: SearchRequestIdentity? = null
    }

    data class Loading(
        override val query: String,
        override val requestIdentity: SearchRequestIdentity? = null,
    ) : SearchSongRemoteState

    data class Content(
        override val query: String,
        val results: SearchSongResults,
        override val requestIdentity: SearchRequestIdentity? = null,
        val routedResults: RoutedSearchSongResults? = null,
        val pagination: SearchPaginationState = SearchPaginationState.firstPage(
            loadedCount = results.songs.size,
            providerTotal = results.totalCount,
            pageSize = 30,
        ),
    ) : SearchSongRemoteState

    data class Empty(
        override val query: String,
        override val requestIdentity: SearchRequestIdentity? = null,
        val routeBinding: KugouOperationRouteBinding? = null,
    ) : SearchSongRemoteState

    data class Error(
        override val query: String,
        val error: RemoteDataError,
        override val requestIdentity: SearchRequestIdentity? = null,
    ) : SearchSongRemoteState

    data class Unavailable(
        override val query: String,
        override val requestIdentity: SearchRequestIdentity,
        val route: KugouRouteOutcome.Unavailable,
    ) : SearchSongRemoteState
}

@Stable
internal class SearchSongStateOwner(
    private val repository: SearchRepository? = null,
    private val searchPort: SearchSongsPort = defaultSearchSongsPort(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)

    var state: SearchSongRemoteState by mutableStateOf(SearchSongRemoteState.Idle)
        private set

    fun ensureSubmittedQuery(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty() || state.query == normalized) return

        startLegacyRequest(normalized)
    }

    fun retrySubmittedQuery(query: String) {
        val normalized = query.trim()
        val current = state
        if (normalized.isEmpty() || current !is SearchSongRemoteState.Error || current.query != normalized) return

        startLegacyRequest(normalized)
    }

    fun ensureSubmittedOperation(operation: SearchSubmittedOperation) {
        val normalized = operation.query.trim()
        if (normalized.isEmpty()) return
        val currentIdentity = state.requestIdentity
        if (currentIdentity != null && currentIdentity.matches(operation)) return
        startRoutedRequest(
            operation.copy(query = normalized),
        )
    }

    fun retrySubmittedOperation(operation: SearchSubmittedOperation) {
        val normalized = operation.query.trim()
        val current = state
        if (
            normalized.isEmpty() ||
            current !is SearchSongRemoteState.Error ||
            current.requestIdentity?.matches(operation) != true
        ) {
            return
        }
        startRoutedRequest(operation.copy(query = normalized))
    }

    fun loadMoreSubmittedOperation(operation: SearchSubmittedOperation) {
        val content = state as? SearchSongRemoteState.Content ?: return
        val identity = content.requestIdentity ?: return
        val routed = content.routedResults ?: return
        if (!identity.matches(operation) || !content.pagination.hasMore || content.pagination.loadingMore) return
        val page = content.pagination.nextPage
        state = content.copy(pagination = content.pagination.beginAppend())
        (requestScope ?: viewModelScope).launch {
            val execution = searchPort.search(operation.query, operation.requestedBackend, page)
            if (generation.get() != identity.requestEpoch) return@launch
            val current = state as? SearchSongRemoteState.Content ?: return@launch
            if (current.requestIdentity != identity || current.pagination.nextPage != page) return@launch
            state = when (execution) {
                is SearchSongsPortResult.Unavailable -> current.copy(
                    pagination = current.pagination.appendFailed(
                        RemoteDataError.Unknown(execution.route.reason.toString()),
                    ),
                )
                is SearchSongsPortResult.Routed -> {
                    if (execution.binding != routed.routeBinding) {
                        current.copy(pagination = current.pagination.appendFailed(RemoteDataError.InvalidResponse))
                    } else when (val result = execution.result) {
                        is RemoteDataResult.Failure -> current.copy(
                            pagination = if (current.pagination.contextualOutOfRange(result.error)) {
                                current.pagination.endReached()
                            } else {
                                current.pagination.appendFailed(result.error)
                            },
                        )
                        is RemoteDataResult.Success -> {
                            val next = runCatching { qualifySearchSongResults(result.value, execution.binding) }
                                .getOrElse {
                                    return@launch if (generation.get() == identity.requestEpoch) {
                                        state = current.copy(
                                            pagination = current.pagination.appendFailed(RemoteDataError.InvalidResponse),
                                        )
                                    } else Unit
                                }
                            val mergedRows = (routed.songs + next.songs).distinctBy(RoutedSearchSongResult::qualifiedRowKey)
                            val total = maxOf(result.value.totalCount, mergedRows.size)
                            val merged = RoutedSearchSongResults(total, mergedRows, routed.routeBinding)
                            current.copy(
                                results = merged.unqualifiedResults,
                                routedResults = merged,
                                pagination = current.pagination.appendSucceeded(
                                    loadedCount = mergedRows.size,
                                    providerTotal = total,
                                    completedPage = page,
                                    pageHadRows = next.songs.isNotEmpty(),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Ends the authority of the currently accepted routed Song operation after a meaningful UI
     * edit/clear. Generation invalidation is authoritative even if cancellation is late or
     * non-cooperative; a later explicit submission of the same query/backend/revision is therefore
     * a fresh request occurrence rather than a deduplicated continuation of stale Loading/Error.
     */
    fun invalidateSubmittedOperation(operation: SearchSubmittedOperation) {
        val currentIdentity = state.requestIdentity ?: return
        if (!currentIdentity.matches(operation)) return
        generation.incrementAndGet()
        state = SearchSongRemoteState.Idle
    }

    private fun startLegacyRequest(normalized: String) {
        val requestGeneration = generation.incrementAndGet()
        state = SearchSongRemoteState.Loading(normalized)
        (requestScope ?: viewModelScope).launch {
            val result = (repository ?: defaultSearchRepository()).searchSongs(normalized)
            if (generation.get() != requestGeneration) return@launch

            state = when (result) {
                is RemoteDataResult.Failure -> SearchSongRemoteState.Error(normalized, result.error)
                is RemoteDataResult.Success -> {
                    if (result.value.songs.isEmpty()) {
                        SearchSongRemoteState.Empty(normalized)
                    } else {
                        SearchSongRemoteState.Content(normalized, result.value)
                    }
                }
            }
        }
    }

    private fun startRoutedRequest(operation: SearchSubmittedOperation) {
        val requestGeneration = generation.incrementAndGet()
        val identity = SearchRequestIdentity(
            normalizedQuery = operation.query,
            requestedBackend = operation.requestedBackend,
            preferenceRevision = operation.preferenceRevision,
            requestEpoch = requestGeneration,
        )
        state = SearchSongRemoteState.Loading(operation.query, identity)
        (requestScope ?: viewModelScope).launch {
            val execution = searchPort.search(
                query = operation.query,
                requestedBackend = operation.requestedBackend,
            )
            if (generation.get() != requestGeneration) return@launch

            state = when (execution) {
                is SearchSongsPortResult.Unavailable -> SearchSongRemoteState.Unavailable(
                    query = operation.query,
                    requestIdentity = identity,
                    route = execution.route,
                )

                is SearchSongsPortResult.Routed -> when (val result = execution.result) {
                    is RemoteDataResult.Failure -> SearchSongRemoteState.Error(
                        query = operation.query,
                        error = result.error,
                        requestIdentity = identity,
                    )

                    is RemoteDataResult.Success -> {
                        if (result.value.songs.isEmpty()) {
                            SearchSongRemoteState.Empty(
                                query = operation.query,
                                requestIdentity = identity,
                                routeBinding = execution.binding,
                            )
                        } else {
                            val routed = runCatching {
                                qualifySearchSongResults(result.value, execution.binding)
                            }.getOrElse {
                                return@launch if (generation.get() == requestGeneration) {
                                    state = SearchSongRemoteState.Error(
                                        query = operation.query,
                                        error = RemoteDataError.InvalidResponse,
                                        requestIdentity = identity,
                                    )
                                } else {
                                    Unit
                                }
                            }
                            SearchSongRemoteState.Content(
                                query = operation.query,
                                results = routed.unqualifiedResults,
                                requestIdentity = identity,
                                routedResults = routed,
                                pagination = SearchPaginationState.firstPage(
                                    routed.songs.size,
                                    routed.totalCount,
                                    30,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}
