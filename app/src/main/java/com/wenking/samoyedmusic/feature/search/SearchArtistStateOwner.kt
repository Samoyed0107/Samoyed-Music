package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal sealed interface SearchArtistRemoteState {
    val requestIdentity: SearchCategoryRequestIdentity? get() = null
    data object Idle : SearchArtistRemoteState
    data class Loading(override val requestIdentity: SearchCategoryRequestIdentity) : SearchArtistRemoteState
    data class Content(
        val results: SearchArtistResults,
        val rows: List<RoutedSearchArtistResult>,
        val pagination: SearchPaginationState,
        override val requestIdentity: SearchCategoryRequestIdentity,
    ) : SearchArtistRemoteState
    data class Empty(override val requestIdentity: SearchCategoryRequestIdentity) : SearchArtistRemoteState
    data class Error(
        val error: RemoteDataError,
        override val requestIdentity: SearchCategoryRequestIdentity,
    ) : SearchArtistRemoteState
    data class Unavailable(
        val reason: String,
        override val requestIdentity: SearchCategoryRequestIdentity,
    ) : SearchArtistRemoteState
}

internal class SearchArtistStateOwner(
    private val port: SearchArtistsPort = SearchArtistsPort(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private var acceptedOperation: SearchSubmittedOperation? = null
    private var epoch = 0L
    private var requestJob: Job? = null
    var state: SearchArtistRemoteState by mutableStateOf(SearchArtistRemoteState.Idle)
        private set

    fun acceptSubmittedOperation(operation: SearchSubmittedOperation?) {
        if (operation == acceptedOperation) return
        epoch++
        requestJob?.cancel()
        acceptedOperation = operation
        state = SearchArtistRemoteState.Idle
    }

    fun ensureSubmittedOperation(operation: SearchSubmittedOperation) {
        acceptSubmittedOperation(operation)
        if (state != SearchArtistRemoteState.Idle) return
        start(operation)
    }

    fun retrySubmittedOperation(operation: SearchSubmittedOperation) {
        if (operation != acceptedOperation || state !is SearchArtistRemoteState.Error) return
        start(operation)
    }

    private fun start(operation: SearchSubmittedOperation) {
        val identity = SearchCategoryRequestIdentity(operation, SearchResultCategory.Artists, ++epoch)
        state = SearchArtistRemoteState.Loading(identity)
        requestJob = (requestScope ?: viewModelScope).launch {
            val response = port.search(operation.query, operation.requestedBackend)
            if (!isCurrent(identity)) return@launch
            state = when (response) {
                is SearchCategoryPortResult.Unavailable -> SearchArtistRemoteState.Unavailable(response.route.reason.toString(), identity)
                is SearchCategoryPortResult.Routed -> {
                    val routedIdentity = identity.copy(routeBinding = response.binding)
                    when (val result = response.result) {
                        is RemoteDataResult.Failure -> SearchArtistRemoteState.Error(result.error, routedIdentity)
                        is RemoteDataResult.Success -> {
                            val value = result.value
                            if (value.artists.isEmpty()) SearchArtistRemoteState.Empty(routedIdentity)
                            else SearchArtistRemoteState.Content(
                                value, qualifySearchArtistResults(value, response.binding),
                                paginationFor(value, value.artists.size), routedIdentity,
                            )
                        }
                    }
                }
            }
        }
    }

    fun loadMoreSubmittedOperation(operation: SearchSubmittedOperation) {
        val content = state as? SearchArtistRemoteState.Content ?: return
        val identity = content.requestIdentity
        if (!identity.matches(operation, SearchResultCategory.Artists) || !isCurrent(identity) ||
            !content.pagination.hasMore || content.pagination.loadingMore
        ) return
        val page = content.pagination.nextPage
        state = content.copy(pagination = content.pagination.beginAppend())
        requestJob = (requestScope ?: viewModelScope).launch {
            val response = port.search(operation.query, operation.requestedBackend, page)
            if (!isCurrent(identity)) return@launch
            val current = state as? SearchArtistRemoteState.Content ?: return@launch
            if (current.requestIdentity != identity || current.pagination.nextPage != page) return@launch
            state = when (response) {
                is SearchCategoryPortResult.Unavailable -> current.copy(
                    pagination = current.pagination.appendFailed(RemoteDataError.Unknown(response.route.reason.toString())),
                )
                is SearchCategoryPortResult.Routed -> when {
                    response.binding != identity.routeBinding -> current.copy(
                        pagination = current.pagination.appendFailed(RemoteDataError.InvalidResponse),
                    )
                    else -> when (val result = response.result) {
                        is RemoteDataResult.Failure -> current.copy(pagination = current.pagination.appendFailed(result.error))
                        is RemoteDataResult.Success -> {
                            val next = result.value
                            val rows = (current.rows + qualifySearchArtistResults(next, response.binding))
                                .distinctBy(RoutedSearchArtistResult::qualifiedRowKey)
                            current.copy(
                                results = next.copy(artists = rows.map(RoutedSearchArtistResult::result)),
                                rows = rows,
                                pagination = paginationFor(next, rows.size),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun isCurrent(identity: SearchCategoryRequestIdentity) =
        identity.requestEpoch == epoch && identity.submittedOperation == acceptedOperation

    /** Provider window advances independently of filtered/duplicate display rows. */
    private fun paginationFor(page: SearchArtistResults, loadedCount: Int): SearchPaginationState {
        val offsetEnd = page.from.toLong() + maxOf(page.size, page.rawRowCount)
        val total = maxOf(page.totalCount, loadedCount)
        val more = page.rawRowCount > 0 && offsetEnd < page.totalCount && page.page < 50
        return SearchPaginationState(
            pageSize = page.pageSize,
            loadedCount = loadedCount,
            providerTotal = total,
            nextPage = page.page + 1,
            hasMore = more,
            endReason = if (more) null else when {
                loadedCount >= total -> SearchPaginationEndReason.AllAdvertisedLoaded
                page.page >= 50 -> SearchPaginationEndReason.ClientPageLimit
                else -> SearchPaginationEndReason.NoMoreAvailable
            },
        )
    }
}
