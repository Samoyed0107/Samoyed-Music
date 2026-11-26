package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProductionAuthorityRegistry
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthorityProvider
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRenditionRole
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.search.remote.normalizeKugouArtwork
import com.wenking.samoyedmusic.feature.video.LiteVideoForegroundNavigationHandoff
import com.wenking.samoyedmusic.feature.video.LiteVideoForegroundNavigationHandoffRegistry
import com.wenking.samoyedmusic.feature.video.LiteVideoSearch2IntegrationState
import com.wenking.samoyedmusic.feature.video.LiteVideoSearch2OwnerIntegration
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.defaultLiteVideoSearch2OwnerIntegration
import com.wenking.samoyedmusic.feature.video.defaultVideoRelationRepository
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
        val pagination: SearchPaginationState = SearchPaginationState.firstPage(
            loadedCount = results.videos.size,
            providerTotal = results.totalCount,
            pageSize = 30,
        ),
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
    private val liteVideo1Integration: LiteVideoSearch2OwnerIntegration =
        defaultLiteVideoSearch2OwnerIntegration(),
    private val liteVideoRealAuthorityProvider: LiteVideoRealPlaybackAuthorityProvider =
        LiteVideoProductionAuthorityRegistry,
) : ViewModel() {
    internal var artworkRepository: com.wenking.samoyedmusic.feature.video.remote.KugouVideoArtworkRepository? = null
    private val artworkJobs = mutableListOf<Job>()
    private var artworkActive = true
    private var visibleArtworkIds = emptyList<String>()
    private val generation = AtomicLong(0L)

    private fun cancelArtworkLoads() {
        artworkJobs.forEach(Job::cancel)
        artworkJobs.clear()
    }

    fun setArtworkActive(active: Boolean) {
        if (artworkActive == active) return
        artworkActive = active
        if (!active) {
            cancelArtworkLoads()
            return
        }
        // Resume the retained viewport, or the bounded first page before layout is available.
        val current = state as? SearchVideoRemoteState.Content ?: return
        val identity = current.requestIdentity ?: return
        val operation = acceptedOperation ?: return
        val routed = current.routedResults ?: return
        if (routed.routeBinding.actualBackend != KugouBackend.STANDARD) return
        val visible = visibleArtworkIds.toSet()
        val rows = if (visible.isEmpty()) routed.videos.take(30)
            else routed.videos.filter { it.result.video.id in visible }.take(30)
        enrichRoutedPosters(operation, identity.requestEpoch, routed.copy(videos = rows), identity)
    }

    fun loadVisibleArtwork(videoIds: List<String>) {
        if (videoIds.isEmpty()) return
        val current = state as? SearchVideoRemoteState.Content ?: return
        val identity = current.requestIdentity ?: return
        val operation = acceptedOperation ?: return
        val routed = current.routedResults ?: return
        val visible = videoIds.take(30).toSet()
        val rows = routed.videos.filter { it.result.video.id in visible }.take(30)
        visibleArtworkIds = rows.map { it.result.video.id }
        enrichRoutedPosters(operation, identity.requestEpoch, routed.copy(videos = rows), identity)
    }
    private var acceptedQuery: String? = null
    private var acceptedOperation: SearchSubmittedOperation? = null
    private var liteVideoAuthorityPreference: KugouBackendPreferenceState? = null
    private var liteVideoAuthorityRevision = 0L
    private var liteVideoEpochContext = LiteVideoSearch2EpochContext.anonymous(0L)
    private var liteVideoEpochFromRealAuthority = false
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

    /** Search composition refreshes backend preference and, when present, the current registered
     * Lite 5.2.9 namespace/credential epoch. Absence of real authority remains an anonymous
     * lifecycle fence and therefore cannot pass the real dispatch admission.
     */
    fun updateLiteVideo1Authority(preference: KugouBackendPreferenceState) {
        val current = liteVideoAuthorityPreference
        if (current != null && preference.preferenceRevision < current.preferenceRevision) return
        val realEpoch = if (preference.backend == KugouBackend.LITE) {
            liteVideoRealAuthorityProvider.current()?.let { authority ->
                LiteVideoSearch2EpochContext(
                    namespace = authority.namespace,
                    namespaceEpoch = authority.namespaceEpoch,
                    credentialSubject = authority.credentialSubject,
                    credentialEpoch = authority.credentialEpoch,
                )
            }
        } else {
            null
        }
        val preferenceChanged = current != preference
        val authorityChanged = when {
            realEpoch != null -> !liteVideoEpochFromRealAuthority || liteVideoEpochContext != realEpoch
            else -> liteVideoEpochFromRealAuthority
        }
        if (!preferenceChanged && !authorityChanged) return
        liteVideoAuthorityPreference = preference
        liteVideoAuthorityRevision = Math.addExact(liteVideoAuthorityRevision, 1L)
        liteVideoEpochFromRealAuthority = realEpoch != null
        liteVideoEpochContext = realEpoch
            ?: LiteVideoSearch2EpochContext.anonymous(liteVideoAuthorityRevision)
        liteVideo1Integration.onBackendChanged(preference.backend)
        liteVideo1Integration.onEpochChanged(liteVideoEpochContext)
    }

    fun acceptSubmittedQuery(query: String?) {
        val normalized = query?.trim()?.takeIf(String::isNotEmpty)
        if (acceptedQuery == normalized) return
        cancelArtworkLoads()
        visibleArtworkIds = emptyList()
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
        cancelArtworkLoads()
        visibleArtworkIds = emptyList()
        generation.incrementAndGet()
        liteVideo1Integration.invalidate()
        acceptedOperation = operation
        acceptedQuery = operation?.query
        // Historical submitted metadata only bootstraps when no live preference exists.
        // Equal revision does not equate conflicting backend authority on category reentry.
        operation?.takeIf { liteVideoAuthorityPreference == null }?.let {
            updateLiteVideo1Authority(
                KugouBackendPreferenceState(
                    backend = it.requestedBackend,
                    preferenceRevision = it.preferenceRevision,
                ),
            )
        }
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

    fun loadMoreSubmittedOperation(operation: SearchSubmittedOperation) {
        val content = state as? SearchVideoRemoteState.Content ?: return
        val identity = content.requestIdentity ?: return
        val routed = content.routedResults ?: return
        if (!identity.matches(operation, SearchResultCategory.Videos) ||
            !content.pagination.hasMore || content.pagination.loadingMore
        ) return
        val page = content.pagination.nextPage
        state = content.copy(pagination = content.pagination.beginAppend())
        (requestScope ?: viewModelScope).launch {
            val portResult = routedPort.search(operation.query, operation.requestedBackend, page)
            if (!isCurrent(operation, identity.requestEpoch)) return@launch
            val current = state as? SearchVideoRemoteState.Content ?: return@launch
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
                            val next = runCatching { qualifySearchVideoResults(result.value, portResult.binding) }
                                .getOrElse {
                                    return@launch if (isCurrent(operation, identity.requestEpoch)) {
                                        state = current.copy(
                                            pagination = current.pagination.appendFailed(RemoteDataError.InvalidResponse),
                                        )
                                    } else Unit
                                }
                            // The previous page's artwork may have completed while append was in flight.
                            val mergedRows = ((current.routedResults ?: routed).videos + next.videos)
                                .distinctBy(RoutedSearchVideoResult::qualifiedRowKey)
                            val total = maxOf(result.value.totalCount, mergedRows.size)
                            val merged = RoutedSearchVideoResults(total, mergedRows, routed.routeBinding)
                            val updated = current.copy(
                                results = merged.unqualifiedResults,
                                routedResults = merged,
                                pagination = current.pagination.appendSucceeded(
                                    mergedRows.size,
                                    total,
                                    page,
                                    next.videos.isNotEmpty(),
                                ),
                            )
                            liteVideo1Integration.updateAvailableCandidatesWithoutRetiringActiveSession(
                                observedBackend = portResult.binding.actualBackend,
                                epochContext = liteVideoEpochContext,
                                candidates = merged.videos.mapNotNull { it.liteVideo1RouteCandidateOrNull() },
                            )
                            if (portResult.binding.actualBackend == KugouBackend.STANDARD) {
                                state = updated
                                enrichRoutedRelations(operation, identity.requestEpoch, next, identity)
                                enrichRoutedPosters(operation, identity.requestEpoch, next, identity)
                                return@launch
                            }
                            updated
                        }
                    }
                }
            }
        }
    }

    fun prepareLiteVideo1ForegroundNavigation(result: SearchVideoResult): Boolean {
        // Registration may have changed while this Search owner stayed alive. Refresh
        // the real namespace/credential epoch on the explicit new click; stale in-flight
        // callbacks remain fenced by the integration/dispatcher.
        liteVideoAuthorityPreference?.let(::updateLiteVideo1Authority)
        val content = state as? SearchVideoRemoteState.Content ?: return false
        val row = content.routedResults?.videos?.singleOrNull {
            it.result.video.id == result.video.id
        } ?: return false
        val candidate = row.liteVideo1RouteCandidateOrNull() ?: return false
        // Returning from Single Video does not rerun Search2. Re-arm the retained result set
        // only on an explicit new row click; this retires the old owner and its callbacks.
        if (liteVideo1Integration.snapshot() !is LiteVideoSearch2IntegrationState.AwaitingRenditionRole) {
            liteVideo1Integration.observeSearch2Candidates(
                observedBackend = content.routedResults.routeBinding.actualBackend,
                epochContext = liteVideoEpochContext,
                candidates = content.routedResults.videos.mapNotNull {
                    it.liteVideo1RouteCandidateOrNull()
                },
            )
        }
        val opened = liteVideo1Integration.openCandidate(
            candidate = candidate,
            role = LiteVideoRenditionRole.Mp4Sd,
        ) as? LiteVideoSearch2IntegrationState.OwnerActive ?: return false
        if (opened.binding.qualifiedRowKey != row.qualifiedRowKey) return false

        val provisionalRendition = VideoRendition(
            videoRef = result.video.remoteRef,
            providerFamily = result.video.remoteRef.provider,
            codecFamily = "AVC_H264",
            providerTier = "lite-mp4-sd-detail-pending",
            providerHash = opened.binding.selection.searchMkvHash.value,
            containerFamily = "mp4",
        )
        LiteVideoForegroundNavigationHandoffRegistry.publish(
            LiteVideoForegroundNavigationHandoff(
                video = result.video,
                relationSongRef = result.relatedSongRef,
                provisionalRendition = provisionalRendition,
                integration = liteVideo1Integration,
            ),
        )
        return true
    }

    /**
     * Song-row MV relation results have canonical Video identity but no Lite Search2 MvHash
     * provenance. Resolve that missing provider evidence with a bounded, exact-identity Search2
     * lookup before navigation. Navigation is published only after the same canonical Video ID
     * is qualified as a real Lite Search2 candidate under the current authority epoch.
     */
    fun prepareLiteVideo1ForegroundNavigationFromCanonicalRelation(
        result: SearchVideoResult,
        onPrepared: (SearchVideoResult) -> Unit,
    ): Boolean {
        liteVideoAuthorityPreference?.let(::updateLiteVideo1Authority)
        val preference = liteVideoAuthorityPreference
            ?.takeIf { it.backend == KugouBackend.LITE }
            ?: return false
        if (!liteVideoEpochFromRealAuthority) return false
        val query = buildList {
            result.video.title.trim().takeIf(String::isNotEmpty)?.let(::add)
            result.video.artistDisplayNames
                .joinToString(separator = " ")
                .trim()
                .takeIf(String::isNotEmpty)
                ?.let(::add)
        }.joinToString(separator = " ").trim()
        if (query.isEmpty()) return false

        val authorityRevisionAtDispatch = liteVideoAuthorityRevision
        val preferenceRevisionAtDispatch = preference.preferenceRevision
        val epochAtDispatch = liteVideoEpochContext
        (requestScope ?: viewModelScope).launch {
            var observed = 0
            for (page in 1..5) {
                if (!isSameLiteVideoAuthority(
                        authorityRevisionAtDispatch,
                        preferenceRevisionAtDispatch,
                        epochAtDispatch,
                    )
                ) return@launch
                val routed = routedPort.search(query, KugouBackend.LITE, page)
                    as? SearchCategoryPortResult.Routed
                    ?: return@launch
                if (routed.binding.actualBackend != KugouBackend.LITE) return@launch
                val successful = routed.result as? RemoteDataResult.Success ?: return@launch
                val qualified = try {
                    qualifySearchVideoResults(successful.value, routed.binding)
                } catch (_: RuntimeException) {
                    return@launch
                }
                observed += qualified.videos.size
                val row = qualified.videos.singleOrNull {
                    it.result.video.remoteRef == result.video.remoteRef
                }
                if (row != null) {
                    val candidate = row.liteVideo1RouteCandidateOrNull() ?: return@launch
                    if (!isSameLiteVideoAuthority(
                            authorityRevisionAtDispatch,
                            preferenceRevisionAtDispatch,
                            epochAtDispatch,
                        )
                    ) return@launch
                    liteVideo1Integration.observeSearch2Candidates(
                        observedBackend = KugouBackend.LITE,
                        epochContext = epochAtDispatch,
                        candidates = listOf(candidate),
                    )
                    val opened = liteVideo1Integration.openCandidate(
                        candidate = candidate,
                        role = LiteVideoRenditionRole.Mp4Sd,
                    ) as? LiteVideoSearch2IntegrationState.OwnerActive ?: return@launch
                    if (opened.binding.qualifiedRowKey != row.qualifiedRowKey) return@launch
                    val provisionalRendition = VideoRendition(
                        videoRef = result.video.remoteRef,
                        providerFamily = result.video.remoteRef.provider,
                        codecFamily = "AVC_H264",
                        providerTier = "lite-mp4-sd-detail-pending",
                        providerHash = opened.binding.selection.searchMkvHash.value,
                        containerFamily = "mp4",
                    )
                    LiteVideoForegroundNavigationHandoffRegistry.publish(
                        LiteVideoForegroundNavigationHandoff(
                            video = result.video,
                            relationSongRef = result.relatedSongRef,
                            provisionalRendition = provisionalRendition,
                            integration = liteVideo1Integration,
                        ),
                    )
                    onPrepared(result)
                    return@launch
                }
                if (qualified.videos.isEmpty() || observed >= qualified.totalCount) return@launch
            }
        }
        return true
    }

    private fun isSameLiteVideoAuthority(
        authorityRevision: Long,
        preferenceRevision: Long,
        epoch: LiteVideoSearch2EpochContext,
    ): Boolean =
        liteVideoAuthorityRevision == authorityRevision &&
            liteVideoAuthorityPreference?.backend == KugouBackend.LITE &&
            liteVideoAuthorityPreference?.preferenceRevision == preferenceRevision &&
            liteVideoEpochFromRealAuthority &&
            liteVideoEpochContext == epoch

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
        val liteVideoEpochAtDispatch = liteVideoEpochContext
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
                                pagination = SearchPaginationState.firstPage(
                                    routed.videos.size,
                                    routed.totalCount,
                                    30,
                                ),
                            )
                            liteVideo1Integration.observeSearch2Candidates(
                                observedBackend = portResult.binding.actualBackend,
                                epochContext = liteVideoEpochAtDispatch,
                                candidates = routed.videos.mapNotNull {
                                    it.liteVideo1RouteCandidateOrNull()
                                },
                            )
                            if (portResult.binding.actualBackend == KugouBackend.STANDARD) {
                                enrichRoutedRelations(operation, requestEpoch, routed, identity)
                                enrichRoutedPosters(operation, requestEpoch, routed, identity)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun enrichRoutedPosters(
        operation: SearchSubmittedOperation,
        epoch: Long,
        routed: RoutedSearchVideoResults,
        identity: SearchCategoryRequestIdentity,
    ) {
        val reader = artworkRepository ?: return
        if (!artworkActive || !isCurrent(operation, epoch) ||
            routed.routeBinding.actualBackend != KugouBackend.STANDARD) return
        val currentResults = (state as? SearchVideoRemoteState.Content)?.results ?: return
        val pageIds = routed.videos.map { it.result.video.id }.toSet()
        val ids = currentResults.videos.filter { it.video.id in pageIds && it.relationArtworkUrl == null }
            .map { it.video.remoteRef.nativeId }.distinct()
        if (ids.isEmpty()) return
        artworkJobs.removeAll { it.isCompleted }
        artworkJobs += (requestScope ?: viewModelScope).launch {
            val posters = reader.loadPosters(ids)
            if (!artworkActive || !isCurrent(operation, epoch)) return@launch
            val current = state as? SearchVideoRemoteState.Content ?: return@launch
            val currentRouted = current.routedResults ?: return@launch
            if (current.requestIdentity != identity || currentRouted.routeBinding != routed.routeBinding) return@launch
            val results = current.results.copy(videos = current.results.videos.map { row ->
                row.copy(relationArtworkUrl = row.relationArtworkUrl ?: posters[row.video.remoteRef.nativeId])
            })
            state = current.copy(results = results, routedResults = qualifySearchVideoResults(results, currentRouted.routeBinding))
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
        val current = state as? SearchVideoRemoteState.Content ?: return
        val currentRouted = current.routedResults ?: return
        if (current.requestIdentity != identity || currentRouted.routeBinding != routed.routeBinding) return
        val relatedSet = relatedSongRefs.toSet()
        val updatedResults = current.results.copy(
            videos = current.results.videos.map { result ->
                if (result.relatedSongRef in relatedSet) {
                    result.withRelationArtwork(relationResult.value)
                } else {
                    result
                }
            },
        )
        val updatedRouted = try {
            qualifySearchVideoResults(updatedResults, currentRouted.routeBinding)
        } catch (_: RuntimeException) {
            state = SearchVideoRemoteState.Error(operation.query, RemoteDataError.InvalidResponse, identity)
            return
        }
        state = SearchVideoRemoteState.Content(
            query = operation.query,
            results = updatedResults,
            routedResults = updatedRouted,
            requestIdentity = identity,
            pagination = current.pagination,
        )
    }

    private fun isCurrent(operation: SearchSubmittedOperation, epoch: Long): Boolean =
        generation.get() == epoch && acceptedOperation == operation

    override fun onCleared() {
        cancelArtworkLoads()
        liteVideo1Integration.dispose()
        super.onCleared()
    }
}

private fun SearchVideoResult.withRelationArtwork(batch: VideoRelationBatch): SearchVideoResult {
    val songRef = relatedSongRef ?: return this
    val relation = batch.relationsFor(songRef)
        .firstOrNull { candidate -> candidate.videoRef == video.remoteRef }
        ?: return this
    val normalized = normalizeKugouArtwork(batch.rawArtworkFor(relation))
    val usableArtwork = normalized?.takeIf { candidate -> candidate.toHttpUrlOrNull() != null }
    return copy(relationArtworkUrl = usableArtwork ?: relationArtworkUrl)
}
