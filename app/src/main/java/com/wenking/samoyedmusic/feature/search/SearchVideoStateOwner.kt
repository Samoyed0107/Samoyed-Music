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
import com.wenking.samoyedmusic.feature.search.remote.normalizeKugouArtwork
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.defaultVideoRelationRepository
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal sealed interface SearchVideoRemoteState {
    val query: String?
    val requestIdentity: SearchCategoryRequestIdentity? get() = null

    data object Idle : SearchVideoRemoteState { override val query: String? = null }

    data class Loading(
        override val query: String,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
    ) : SearchVideoRemoteState

    data class Content(
        override val query: String,
        val results: SearchVideoResults,
        val routedResults: RoutedSearchVideoResults? = null,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
    ) : SearchVideoRemoteState

    data class Empty(
        override val query: String,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
    ) : SearchVideoRemoteState

    data class Error(
        override val query: String,
        val error: RemoteDataError,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
    ) : SearchVideoRemoteState

    data class Unavailable(
        override val query: String,
        val reason: String,
        override val requestIdentity: SearchCategoryRequestIdentity? = null,
    ) : SearchVideoRemoteState
}

@Stable
internal class SearchVideoStateOwner(
    private val repository: SearchVideoRepository? = null,
    private val videoRelationRepository: VideoRelationRepository = defaultVideoRelationRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)
    private var acceptedQuery: String? = null
    private var acceptedOperation: SearchSubmittedOperation? = null
    private val routedPort: SearchVideosPort by lazy {
        repository?.let { injected ->
            SearchVideosPort(
                KugouRepositoryRegistry(
                    standardVideoSearchRepository = injected,
                    liteVideoSearchRepository = injected,
                ),
            )
        } ?: defaultSearchVideosPort()
    }

    var state: SearchVideoRemoteState by mutableStateOf(SearchVideoRemoteState.Idle)
        private set

    fun acceptSubmittedQuery(query: String?) {
        val normalized = query?.trim()?.takeIf(String::isNotEmpty)
        if (acceptedQuery == normalized) return
        generation.incrementAndGet()
        acceptedQuery = normalized
        acceptedOperation = normalized?.let { SearchSubmittedOperation(it, KugouBackend.STANDARD, 0L) }
        state = SearchVideoRemoteState.Idle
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
            current !is SearchVideoRemoteState.Error ||
            current.query != normalized
        ) return
        startLegacyRequest(normalized)
    }

    fun acceptSubmittedOperation(operation: SearchSubmittedOperation?) {
        if (acceptedOperation == operation) return
        generation.incrementAndGet()
        acceptedOperation = operation
        acceptedQuery = operation?.query
        state = SearchVideoRemoteState.Idle
    }

    fun ensureSubmittedOperation(operation: SearchSubmittedOperation) {
        if (acceptedOperation != operation) acceptSubmittedOperation(operation)
        if (state.requestIdentity?.matches(operation, SearchResultCategory.Videos) == true) return
        startOperation(operation)
    }

    fun retrySubmittedOperation(operation: SearchSubmittedOperation) {
        val current = state
        if (
            acceptedOperation != operation ||
            current !is SearchVideoRemoteState.Error ||
            current.requestIdentity?.matches(operation, SearchResultCategory.Videos) != true
        ) return
        startOperation(operation)
    }

    private fun startLegacyRequest(normalized: String) {
        val requestGeneration = generation.incrementAndGet()
        state = SearchVideoRemoteState.Loading(normalized)
        (requestScope ?: viewModelScope).launch {
            val result = (repository ?: defaultSearchVideoRepository()).searchVideos(normalized)
            if (generation.get() != requestGeneration || acceptedQuery != normalized) return@launch
            when (result) {
                is RemoteDataResult.Failure -> state = SearchVideoRemoteState.Error(normalized, result.error)
                is RemoteDataResult.Success -> {
                    val searchResults = result.value
                    if (searchResults.videos.isEmpty()) {
                        state = SearchVideoRemoteState.Empty(normalized)
                        return@launch
                    }
                    state = SearchVideoRemoteState.Content(normalized, searchResults)
                    enrichLegacyRelations(normalized, requestGeneration, searchResults)
                }
            }
        }
    }

    private suspend fun enrichLegacyRelations(
        normalized: String,
        requestGeneration: Long,
        searchResults: SearchVideoResults,
    ) {
        val relatedSongRefs = searchResults.videos.mapNotNull(SearchVideoResult::relatedSongRef).distinct()
        if (relatedSongRefs.isEmpty()) return
        val relationResult = videoRelationRepository.loadRelations(relatedSongRefs)
        if (generation.get() != requestGeneration || acceptedQuery != normalized) return
        if (relationResult is RemoteDataResult.Success) {
            state = SearchVideoRemoteState.Content(
                query = normalized,
                results = searchResults.copy(
                    videos = searchResults.videos.map { it.withRelationArtwork(relationResult.value) },
                ),
            )
        }
    }

    private fun startOperation(operation: SearchSubmittedOperation) {
        val requestEpoch = generation.incrementAndGet()
        val pending = SearchCategoryRequestIdentity(operation, SearchResultCategory.Videos, requestEpoch)
        state = SearchVideoRemoteState.Loading(operation.query, pending)
        (requestScope ?: viewModelScope).launch {
            when (val portResult = routedPort.search(operation.query, operation.requestedBackend)) {
                is SearchCategoryPortResult.Unavailable -> {
                    if (!isCurrent(operation, requestEpoch)) return@launch
                    state = SearchVideoRemoteState.Unavailable(
                        query = operation.query,
                        reason = portResult.route.reason.toString(),
                        requestIdentity = pending,
                    )
                }
                is SearchCategoryPortResult.Routed -> {
                    if (!isCurrent(operation, requestEpoch)) return@launch
                    val identity = pending.copy(routeBinding = portResult.binding)
                    when (val result = portResult.result) {
                        is RemoteDataResult.Failure -> state = SearchVideoRemoteState.Error(
                            query = operation.query,
                            error = result.error,
                            requestIdentity = identity,
                        )
                        is RemoteDataResult.Success -> {
                            val routed = try {
                                qualifySearchVideoResults(result.value, portResult.binding)
                            } catch (_: RuntimeException) {
                                state = SearchVideoRemoteState.Error(
                                    query = operation.query,
                                    error = RemoteDataError.InvalidResponse,
                                    requestIdentity = identity,
                                )
                                return@launch
                            }
                            if (routed.videos.isEmpty()) {
                                state = SearchVideoRemoteState.Empty(operation.query, identity)
                                return@launch
                            }
                            state = SearchVideoRemoteState.Content(
                                query = operation.query,
                                results = routed.unqualifiedResults,
                                routedResults = routed,
                                requestIdentity = identity,
                            )
                            if (portResult.binding.actualBackend == KugouBackend.STANDARD) {
                                enrichRoutedRelations(operation, requestEpoch, routed, identity)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun enrichRoutedRelations(
        operation: SearchSubmittedOperation,
        requestEpoch: Long,
        routed: RoutedSearchVideoResults,
        identity: SearchCategoryRequestIdentity,
    ) {
        val relatedSongRefs = routed.videos.mapNotNull { it.result.relatedSongRef }.distinct()
        if (relatedSongRefs.isEmpty()) return
        val relationResult = videoRelationRepository.loadRelations(relatedSongRefs)
        if (!isCurrent(operation, requestEpoch) || relationResult !is RemoteDataResult.Success) return
        val updatedResults = routed.unqualifiedResults.copy(
            videos = routed.unqualifiedResults.videos.map { it.withRelationArtwork(relationResult.value) },
        )
        val updatedRouted = try {
            qualifySearchVideoResults(updatedResults, routed.routeBinding)
        } catch (_: RuntimeException) {
            state = SearchVideoRemoteState.Error(operation.query, RemoteDataError.InvalidResponse, identity)
            return
        }
        state = SearchVideoRemoteState.Content(
            query = operation.query,
            results = updatedResults,
            routedResults = updatedRouted,
            requestIdentity = identity,
        )
    }

    private fun isCurrent(operation: SearchSubmittedOperation, epoch: Long): Boolean =
        generation.get() == epoch && acceptedOperation == operation
}

private fun SearchVideoResult.withRelationArtwork(batch: VideoRelationBatch): SearchVideoResult {
    val songRef = relatedSongRef ?: return copy(relationArtworkUrl = null)
    val relation = batch.relationsFor(songRef)
        .firstOrNull { candidate -> candidate.videoRef == video.remoteRef }
        ?: return copy(relationArtworkUrl = null)
    val normalized = normalizeKugouArtwork(batch.rawArtworkFor(relation))
    val usableArtwork = normalized?.takeIf { candidate -> candidate.toHttpUrlOrNull() != null }
    return copy(relationArtworkUrl = usableArtwork)
}
