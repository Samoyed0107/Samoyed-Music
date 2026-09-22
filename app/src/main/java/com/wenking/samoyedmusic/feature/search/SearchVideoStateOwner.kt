package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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

sealed interface SearchVideoRemoteState {
    val query: String?

    data object Idle : SearchVideoRemoteState { override val query: String? = null }
    data class Loading(override val query: String) : SearchVideoRemoteState
    data class Content(override val query: String, val results: SearchVideoResults) : SearchVideoRemoteState
    data class Empty(override val query: String) : SearchVideoRemoteState
    data class Error(override val query: String, val error: RemoteDataError) : SearchVideoRemoteState
}

@Stable
class SearchVideoStateOwner(
    private val repository: SearchVideoRepository = defaultSearchVideoRepository(),
    private val videoRelationRepository: VideoRelationRepository = defaultVideoRelationRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)
    private var acceptedQuery: String? = null

    var state: SearchVideoRemoteState by mutableStateOf(SearchVideoRemoteState.Idle)
        private set

    fun acceptSubmittedQuery(query: String?) {
        val normalized = query?.trim()?.takeIf(String::isNotEmpty)
        if (acceptedQuery == normalized) return
        generation.incrementAndGet()
        acceptedQuery = normalized
        state = SearchVideoRemoteState.Idle
    }

    fun ensureSubmittedQuery(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        if (acceptedQuery != normalized) acceptSubmittedQuery(normalized)
        if (state.query == normalized) return
        startRequest(normalized)
    }

    fun retrySubmittedQuery(query: String) {
        val normalized = query.trim()
        val current = state
        if (normalized.isEmpty() || acceptedQuery != normalized || current !is SearchVideoRemoteState.Error || current.query != normalized) return
        startRequest(normalized)
    }

    private fun startRequest(normalized: String) {
        val requestGeneration = generation.incrementAndGet()
        state = SearchVideoRemoteState.Loading(normalized)
        (requestScope ?: viewModelScope).launch {
            val result = repository.searchVideos(normalized)
            if (generation.get() != requestGeneration || acceptedQuery != normalized) return@launch
            when (result) {
                is RemoteDataResult.Failure -> {
                    state = SearchVideoRemoteState.Error(normalized, result.error)
                }
                is RemoteDataResult.Success -> {
                    val searchResults = result.value
                    if (searchResults.videos.isEmpty()) {
                        state = SearchVideoRemoteState.Empty(normalized)
                        return@launch
                    }

                    state = SearchVideoRemoteState.Content(normalized, searchResults)
                    val relatedSongRefs = searchResults.videos
                        .mapNotNull { searchResult -> searchResult.relatedSongRef }
                        .distinct()
                    if (relatedSongRefs.isEmpty()) return@launch

                    val relationResult = videoRelationRepository.loadRelations(relatedSongRefs)
                    if (generation.get() != requestGeneration || acceptedQuery != normalized) return@launch
                    if (relationResult is RemoteDataResult.Success) {
                        state = SearchVideoRemoteState.Content(
                            query = normalized,
                            results = searchResults.copy(
                                videos = searchResults.videos.map { searchResult ->
                                    searchResult.withRelationArtwork(relationResult.value)
                                },
                            ),
                        )
                    }
                }
            }
        }
    }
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
