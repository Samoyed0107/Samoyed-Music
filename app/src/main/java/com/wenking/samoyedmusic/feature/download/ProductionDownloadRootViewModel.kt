package com.wenking.samoyedmusic.feature.download

import android.app.Application
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityRepository
import com.wenking.samoyedmusic.data.remote.kugou.KugouCloudDownloadSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouAuthenticatedDownloadSourceRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouDownloadSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouLiteDownloadAuthority
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouLiteDownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.data.remote.kugou.download.LiteDownloadAdmission
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouStandardDownloadPrivilegeAuthority
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntimes
import com.wenking.samoyedmusic.feature.cloud.CloudDownloadIntent
import com.wenking.samoyedmusic.feature.download.data.mediastore.MediaStoreDownloadPublisher
import com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.FileVipPreparationLedger
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.mediaStoreAudioContentUri
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.isDownloadStructurallyRequestable
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

data class ManagedDownloadPlan(
    val selectedSongs: List<Song>,
    val alreadyDownloadedSongs: List<Song>,
    val activeSongs: List<Song>,
    val deletingSongs: List<Song>,
    val pausedSongs: List<Song>,
    val failedSongs: List<Song>,
    val deleteFailedSongs: List<Song>,
    val missingSongs: List<Song>,
    val unverifiedSongs: List<Song>,
    val eligibleMissingSongs: List<Song>,
    val unavailableSongs: List<Song>,
    val isRootReady: Boolean,
) {
    val selectedCount: Int get() = selectedSongs.size
    val alreadyDownloadedCount: Int get() = alreadyDownloadedSongs.size
    val activeCount: Int get() = activeSongs.size
    val deletingCount: Int get() = deletingSongs.size
    val pausedCount: Int get() = pausedSongs.size
    val failedCount: Int get() = failedSongs.size
    val deleteFailedCount: Int get() = deleteFailedSongs.size
    val missingCount: Int get() = missingSongs.size
    val unverifiedCount: Int get() = unverifiedSongs.size
    val eligibleMissingCount: Int get() = eligibleMissingSongs.size
    val unavailableCount: Int get() = unavailableSongs.size
    val isAllDownloaded: Boolean get() =
        isRootReady &&
            selectedCount > 0 &&
            alreadyDownloadedCount == selectedCount &&
            activeCount == 0 &&
            pausedCount == 0 &&
            failedCount == 0
    val isEnabled: Boolean get() = isRootReady && eligibleMissingSongs.isNotEmpty()
}

sealed interface ManagedDownloadAdmissionOutcome {
    data object Admitted : ManagedDownloadAdmissionOutcome
    data object AlreadyDownloaded : ManagedDownloadAdmissionOutcome
    data object AlreadyManaged : ManagedDownloadAdmissionOutcome
    data object NotReady : ManagedDownloadAdmissionOutcome
    data object NotRequestable : ManagedDownloadAdmissionOutcome
    data class Failed(val detail: String? = null) : ManagedDownloadAdmissionOutcome
}

data class ManagedDownloadBatchResult(
    val requestedCount: Int,
    val newlyAdmittedCount: Int,
    val alreadyDownloadedCount: Int,
    val alreadyManagedCount: Int,
    val notRequestableCount: Int,
    val admissionFailedCount: Int,
    val notReadyCount: Int = 0,
    internal val primaryFailureKind: DownloadConfirmationFailureKind? = null,
)

internal data class LiteStandardDownloadEligibility(
    val eligibleSongs: List<Song>,
    val notRequestableCount: Int,
    val capabilityFailureCount: Int,
)

internal suspend fun evaluateLiteStandardDownloadEligibility(
    songs: Collection<Song>,
    repository: DownloadQualityCapabilityRepository,
): LiteStandardDownloadEligibility {
    val selected = songs.distinctBy(Song::id)
    val eligible = mutableListOf<Song>()
    var notRequestable = 0
    var failures = 0
    for (song in selected) {
        val query = DownloadCapabilityQuery.fromSong(song)
        if (query == null) {
            notRequestable += 1
            continue
        }
        when (val result = repository.query(query)) {
            is DownloadCapabilityResult.Failure -> failures += 1
            is DownloadCapabilityResult.Success -> {
                val standard = result.capabilities.firstOrNull { it.quality == AudioQuality.Standard }
                val matchesRequestedIdentity = standard?.providerRenditionHash
                    ?.equals(query.providerContentHash, ignoreCase = true) == true
                if (standard?.access == DownloadAccess.Free && matchesRequestedIdentity) {
                    eligible += song
                } else {
                    notRequestable += 1
                }
            }
        }
    }
    return LiteStandardDownloadEligibility(eligible, notRequestable, failures)
}

internal fun SongActionRequest.isLiteDownloadRequest(): Boolean =
    playbackEntry?.remoteBinding?.provenance == KugouBackendProvenance.Known(KugouBackend.LITE)

/**
 * Both backends own quality-scoped Download records. A completed Lite Standard file must not
 * suppress its explicit HQ/SQ/HiRes chooser; identical-tier de-duplication stays in the
 * shared ManagedDownloadCoordinator.
 */
internal fun canOfferSongQualityUpgrade(
    request: SongActionRequest,
    completedResolvedQualities: Set<AudioQuality>,
): Boolean = completedResolvedQualities.isNotEmpty() &&
    AudioQuality.providerRequestable.any { it !in completedResolvedQualities }

data class DownloadQualityDurableState(
    val completedResolvedQualities: Set<AudioQuality> = emptySet(),
    val completedRequestedQualities: Set<AudioQuality> = emptySet(),
    val activeRequestedQualities: Set<AudioQuality> = emptySet(),
)

internal fun qualityDurableStateFor(
    song: Song,
    backend: KugouBackend,
    durableState: ManagedDownloadPersistentState,
): DownloadQualityDurableState {
    val canonical = com.wenking.samoyedmusic.core.model.RemoteCatalogRef.parseCanonicalId(song.id)
    val resource = song.hash?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
    fun DownloadRequestIdentity.matches(): Boolean {
        val canonicalResource = canonicalBaseContentKey ?: providerContentKey
        return backendProvenance == KugouBackendProvenance.Known(backend) &&
            songRef == canonical &&
            resource != null &&
            canonicalResource.equals(resource, ignoreCase = true)
    }
    return DownloadQualityDurableState(
        completedResolvedQualities = durableState.completedById.values.asSequence()
            .filter { it.requestIdentity.matches() && it.availability == ManagedDownloadAvailability.Available }
            .map(CompletedDownload::resolvedQuality)
            .toSet(),
        completedRequestedQualities = durableState.completedById.values.asSequence()
            .filter { it.requestIdentity.matches() && it.availability != ManagedDownloadAvailability.Missing }
            .map(CompletedDownload::requestedQuality)
            .toSet(),
        activeRequestedQualities = durableState.activeAttemptsById.values.asSequence()
            .filter { it.requestIdentity.matches() }
            .map { it.requestIdentity.requestedQuality }
            .toSet(),
    )
}

/**
 * Pre-chooser request intent. Standard keeps this unset until the existing quality chooser
 * produces an explicit tier; Lite has an existing product contract that requests Standard.
 */
internal fun requestedDownloadQualityFor(request: SongActionRequest): AudioQuality? =
    if (request.isLiteDownloadRequest()) AudioQuality.Standard else null

internal fun requestedDownloadBackendFor(request: SongActionRequest): KugouBackendProvenance =
    request.playbackEntry?.remoteBinding?.provenance
        ?: KugouBackendProvenance.Known(KugouBackend.STANDARD)

data class ManagedDownloadDeleteSummary(
    val requestedCount: Int,
    val deletedCount: Int,
    val failedCount: Int,
    val notFoundCount: Int,
)

enum class ManagedDownloadActivePhase {
    Starting,
    Transferring,
    Paused,
    Resuming,
    Publishing,
    FailedTransfer,
    FailedPublication,
}

enum class ManagedDownloadActiveAction {
    Pause,
    Resume,
    Retry,
    Cancel,
}

data class ActiveManagedDownload(
    val managedDownloadId: String,
    val songId: String,
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    val durationMs: Long?,
    val requestedQuality: AudioQuality,
    val resolvedQuality: AudioQuality?,
    val phase: ManagedDownloadActivePhase,
    val bytesTransferred: Long,
    val expectedBytes: Long?,
    val progressFraction: Double?,
    val failureDetail: String? = null,
    val canonicalBaseContentKey: String? = null,
)

internal fun activeManagedDownloads(rootState: ProductionDownloadRootState): List<ActiveManagedDownload> {
    if (!rootState.initialized) return emptyList()
    return rootState.durableState.activeAttemptsById.values
        .sortedByDescending(ManagedDownloadAttempt::updatedAtEpochMillis)
        .map { attempt ->
            val songId = attempt.requestIdentity.sourceKey
            val projected = rootState.projectedStateFor(attempt.requestIdentity)
            val bytesTransferred = attempt.partialDescriptor?.bytesStored ?: 0L
            val expectedBytes = attempt.expectedFileSize ?: attempt.partialDescriptor?.expectedFileSize
            val durableProgress = expectedBytes
                ?.takeIf { it > 0L }
                ?.let { expected -> (bytesTransferred.toDouble() / expected.toDouble()).coerceIn(0.0, 1.0) }
            val phase = when (projected) {
                ProductionDownloadState.Starting -> ManagedDownloadActivePhase.Starting
                is ProductionDownloadState.Transferring -> ManagedDownloadActivePhase.Transferring
                is ProductionDownloadState.Paused -> ManagedDownloadActivePhase.Paused
                is ProductionDownloadState.Resuming -> ManagedDownloadActivePhase.Resuming
                ProductionDownloadState.Publishing -> ManagedDownloadActivePhase.Publishing
                is ProductionDownloadState.FailedTransfer -> ManagedDownloadActivePhase.FailedTransfer
                is ProductionDownloadState.FailedPublication -> ManagedDownloadActivePhase.FailedPublication
                else -> when (attempt.phase) {
                    ManagedDownloadAttemptPhase.TransferInProgress -> ManagedDownloadActivePhase.Transferring
                    ManagedDownloadAttemptPhase.Paused -> ManagedDownloadActivePhase.Paused
                    ManagedDownloadAttemptPhase.TransferBytesComplete,
                    ManagedDownloadAttemptPhase.Publishing,
                    ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit,
                    -> ManagedDownloadActivePhase.Publishing
                    ManagedDownloadAttemptPhase.FailedTransfer -> ManagedDownloadActivePhase.FailedTransfer
                    ManagedDownloadAttemptPhase.FailedPublish -> ManagedDownloadActivePhase.FailedPublication
                }
            }
            val projectedProgress = when (projected) {
                is ProductionDownloadState.Transferring -> projected.progressFraction
                is ProductionDownloadState.Paused -> projected.progressFraction
                is ProductionDownloadState.Resuming -> projected.progressFraction
                else -> null
            }
            val failureDetail = when (projected) {
                is ProductionDownloadState.FailedTransfer -> projected.detail
                is ProductionDownloadState.FailedPublication -> projected.detail
                else -> attempt.failureDetail
            }
            ActiveManagedDownload(
                managedDownloadId = attempt.managedDownloadId,
                songId = songId,
                title = attempt.presentation.title,
                artist = attempt.presentation.artist,
                album = attempt.presentation.album,
                artworkUrl = attempt.presentation.artworkUrl,
                durationMs = attempt.presentation.durationMs,
                requestedQuality = attempt.requestIdentity.requestedQuality,
                resolvedQuality = attempt.resolvedQuality,
                phase = phase,
                bytesTransferred = bytesTransferred,
                expectedBytes = expectedBytes,
                progressFraction = projectedProgress ?: durableProgress,
                failureDetail = failureDetail,
                canonicalBaseContentKey = attempt.requestIdentity.canonicalBaseContentKey,
            )
        }
}

internal fun planManagedDownloads(
    songs: Collection<Song>,
    rootState: ProductionDownloadRootState,
): ManagedDownloadPlan {
    val selected = songs.distinctBy(Song::id)
    val active = mutableListOf<Song>()
    val deleting = mutableListOf<Song>()
    val paused = mutableListOf<Song>()
    val failed = mutableListOf<Song>()
    val deleteFailed = mutableListOf<Song>()
    val missing = mutableListOf<Song>()
    val unverified = mutableListOf<Song>()
    val downloaded = mutableListOf<Song>()
    val eligible = mutableListOf<Song>()
    val unavailable = mutableListOf<Song>()

    if (rootState.initialized) selected.forEach { song ->
        val projected = rootState.songStates[song.id]
        val durableCompleted = rootState.durableState.completedById.values
            .filter { completed ->
                completed.requestIdentity.matchesManagedSourceProjection(
                    song,
                    KugouBackendProvenance.Known(KugouBackend.STANDARD),
                )
            }
            .singleOrNull()
        fun classifyCompleted(completed: CompletedDownload) {
            when (completed.availability) {
                ManagedDownloadAvailability.Available -> downloaded += song
                ManagedDownloadAvailability.Unverified -> unverified += song
                ManagedDownloadAvailability.Missing -> {
                    missing += song
                    if (isDownloadStructurallyRequestable(song)) eligible += song else unavailable += song
                }
            }
        }
        val durableAsset = durableCompleted?.takeIf {
            it.availability != ManagedDownloadAvailability.Missing
        }
        val durableAssetRecognized = durableAsset != null
        durableAsset?.let(::classifyCompleted)
        when (projected) {
            ProductionDownloadState.Starting,
            is ProductionDownloadState.Transferring,
            is ProductionDownloadState.Resuming,
            ProductionDownloadState.Publishing,
            -> active += song
            ProductionDownloadState.Deleting -> {
                active += song
                deleting += song
            }
            is ProductionDownloadState.Paused -> paused += song
            is ProductionDownloadState.FailedTransfer,
            is ProductionDownloadState.FailedPublication,
            -> failed += song
            is ProductionDownloadState.DeleteFailed -> {
                failed += song
                deleteFailed += song
            }
            is ProductionDownloadState.Missing -> if (!durableAssetRecognized) {
                classifyCompleted(durableCompleted ?: projected.download)
            }
            is ProductionDownloadState.Unverified -> if (!durableAssetRecognized) {
                classifyCompleted(durableCompleted ?: projected.download)
            }
            is ProductionDownloadState.Completed -> if (!durableAssetRecognized) {
                classifyCompleted(durableCompleted ?: projected.download)
            }
            null -> if (!durableAssetRecognized && durableCompleted != null) {
                classifyCompleted(durableCompleted)
            } else if (!durableAssetRecognized && isDownloadStructurallyRequestable(song)) {
                eligible += song
            } else if (!durableAssetRecognized) {
                unavailable += song
            }
        }
    }
    return ManagedDownloadPlan(
        selectedSongs = selected,
        alreadyDownloadedSongs = downloaded,
        activeSongs = active,
        deletingSongs = deleting,
        pausedSongs = paused,
        failedSongs = failed,
        deleteFailedSongs = deleteFailed,
        missingSongs = missing,
        unverifiedSongs = unverified,
        eligibleMissingSongs = eligible,
        unavailableSongs = unavailable,
        isRootReady = rootState.initialized,
    )
}

internal fun resolveSongDownloadState(
    song: Song,
    rootState: ProductionDownloadRootState,
    requestedQuality: AudioQuality? = null,
    backendProvenance: KugouBackendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
    mapManagedState: (ProductionDownloadState, String) -> SongDownloadState,
): SongDownloadState {
    if (backendProvenance == KugouBackendProvenance.UnknownLegacy) {
        return SongDownloadState.Unsupported
    }
    if (!isDownloadStructurallyRequestable(song, requestedQuality)) return SongDownloadState.Unsupported
    val structuralRequest = requestedQuality?.let { quality ->
        downloadRequestFor(song, quality, backendProvenance)
    }
    if (!rootState.initialized) return SongDownloadState.Restoring

    val exactAttempt = structuralRequest?.let { request ->
        rootState.durableState.activeAttemptsById[request.stableId]
            ?.takeIf { it.requestIdentity.matchesManagedProjection(request) }
    }
    val exactCompleted = structuralRequest?.let { request ->
        rootState.durableState.completedById[request.stableId]
            ?.takeIf { it.requestIdentity.matchesManagedProjection(request) }
    }
    val selectedIdentity: DownloadRequestIdentity?
    val managedId: String?
    if (exactAttempt != null || exactCompleted != null) {
        selectedIdentity = requireNotNull(structuralRequest)
        managedId = exactAttempt?.managedDownloadId ?: exactCompleted?.managedDownloadId
    } else {
        val candidates = buildList {
            rootState.durableState.activeAttemptsById.values.forEach { attempt ->
                if ((structuralRequest != null &&
                        attempt.requestIdentity.matchesManagedSourceProjection(structuralRequest)) ||
                    (structuralRequest == null &&
                        attempt.requestIdentity.matchesManagedSourceProjection(song, backendProvenance))
                ) add(attempt.requestIdentity to attempt.managedDownloadId)
            }
            rootState.durableState.completedById.values.forEach { completed ->
                if ((structuralRequest != null &&
                        completed.requestIdentity.matchesManagedSourceProjection(structuralRequest)) ||
                    (structuralRequest == null &&
                        completed.requestIdentity.matchesManagedSourceProjection(song, backendProvenance))
                ) add(completed.requestIdentity to completed.managedDownloadId)
            }
        }.distinctBy { it.first.stableId }
        if (candidates.size != 1) {
            // With no exact selection, one managed rendition may safely project its state.
            // Multiple renditions are intentionally ambiguous: destructive controls stay hidden
            // and Download re-enters the quality chooser/manager truth.
            return SongDownloadState.Available
        }
        selectedIdentity = candidates.single().first
        managedId = candidates.single().second
    }

    val projected = selectedIdentity?.let(rootState::projectedStateFor)
    return when {
        projected == null -> SongDownloadState.Available
        projected is ProductionDownloadState.Missing -> SongDownloadState.Available
        managedId == null -> SongDownloadState.Unsupported
        else -> mapManagedState(projected, managedId)
    }
}

@Stable
interface DownloadLibraryProjection {
    val downloadedTracks: List<DownloadedKugouTrack>
    fun resolve(request: SongActionRequest): SongActionRequest
    fun resolveProviderNativeDownloadState(
        target: LiteAlbumDownloadCandidate,
        isAuthorized: (() -> Boolean)? = null,
    ): SongDownloadState = SongDownloadState.Available
}

@Stable
interface ProductionDownloadLibrary : DownloadLibraryProjection, StandardDownloadAdmissionRepository {
    val standardVipPreparationSupported: Boolean get() = false
    val standardDownloadCapabilities: DownloadQualityCapabilityRepository
        get() = DownloadQualityCapabilityRepository { DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired) }
    val liteDownloadCapabilities: DownloadQualityCapabilityRepository
        get() = DownloadQualityCapabilityRepository { DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired) }
    /** Actual available Standard renditions, not merely requested quality. */
    fun standardResolvedQualities(song: Song): Set<AudioQuality> = emptySet()
    fun standardCompletedRequestQualities(song: Song): Set<AudioQuality> = emptySet()
    fun standardActiveRequestQualities(song: Song): Set<AudioQuality> = emptySet()
    fun liteQualityState(song: Song): DownloadQualityDurableState = DownloadQualityDurableState()
    override suspend fun verify(song: Song, quality: AudioQuality): StandardDownloadQualityAdmission =
        StandardDownloadQualityAdmission.Unresolved
    val standardDownloadAuthorityGeneration: StandardDownloadAuthorityGeneration?
        get() = null
    fun isCurrentStandardDownloadAuthority(generation: StandardDownloadAuthorityGeneration): Boolean = false
    /** New general remote playback only: never replace an explicitly selected local file. */
    suspend fun preferStandardLocalRenditions(entries: List<PlaybackQueueEntry>): List<PlaybackQueueEntry> = entries
    /** Comments-only provenance. Must never become a remote audio playback binding. */
    fun commentIdentityForManagedPlayback(entry: PlaybackQueueEntry): KugouRemoteBinding? = null
    val downloadedVideos: List<VideoEntity>
    val activeDownloads: List<ActiveManagedDownload>
    val isRootReady: Boolean
    fun planDownloads(songs: Collection<Song>): ManagedDownloadPlan
    suspend fun confirmDownloads(plan: ManagedDownloadPlan, quality: AudioQuality): ManagedDownloadBatchResult
    suspend fun admitDownloads(songs: Collection<Song>, quality: AudioQuality? = null): ManagedDownloadBatchResult
    suspend fun admitLiteDownloads(songs: Collection<Song>, quality: AudioQuality?): ManagedDownloadBatchResult
    suspend fun admitLiteAlbumDownloads(candidates: Collection<LiteAlbumDownloadCandidate>): LiteAlbumDownloadBatchResult
    suspend fun admitLiteAlbumDownloads(
        candidates: Collection<LiteAlbumDownloadCandidate>,
        quality: AudioQuality,
    ): LiteAlbumDownloadBatchResult {
        if (quality == AudioQuality.Standard) return admitLiteAlbumDownloads(candidates)
        val requestedCount = candidates.distinctBy { it.identity.stableKey }.size
        return LiteAlbumDownloadBatchResult(
            managed = ManagedDownloadBatchResult(
                requestedCount = requestedCount,
                newlyAdmittedCount = 0,
                alreadyDownloadedCount = 0,
                alreadyManagedCount = 0,
                notRequestableCount = requestedCount,
                admissionFailedCount = 0,
                notReadyCount = 0,
            ),
            vipRequiredCount = 0,
            authRequiredCount = 0,
            unavailableCount = requestedCount,
        )
    }
    suspend fun admitCloudDownload(intent: CloudDownloadIntent): ManagedDownloadAdmissionOutcome =
        ManagedDownloadAdmissionOutcome.NotRequestable
    fun reconcileDownloads() = Unit
    fun admit(song: Song, quality: AudioQuality): Boolean
    fun performActiveDownloadAction(managedDownloadId: String, action: ManagedDownloadActiveAction): Boolean
    suspend fun prepareLocalPlayback(
        entries: List<PlaybackQueueEntry>,
        startIndex: Int,
    ): ManagedLocalPlaybackPreparation
    suspend fun deleteTracks(trackIds: Collection<String>): ManagedDownloadDeleteSummary
}

class ProductionDownloadRootViewModel @JvmOverloads constructor(
    application: Application,
    // R33: same port in Debug and non-Debug builds. Transaction authorization stays
    // behind the confirmed-download coordinator, current Standard session, and one-shot ledger.
    preparationPort: StandardVipPreparationPort? = null,
) : AndroidViewModel(application), ProductionDownloadLibrary {
    private val repository = AtomicFileManagedDownloadRepository(application)
    private val mediaStorePublisher = MediaStoreDownloadPublisher(application)
    private val productionAuthRuntime = ProductionAuthRuntime.production(application)
    private val liteAuthRuntime = ProductionAuthRuntimes.production(application).lite
    private val standardPrivilegeAuthority = KugouStandardDownloadPrivilegeAuthority(productionAuthRuntime)
    private val liteDownloadAuthority = KugouLiteDownloadAuthority(liteAuthRuntime)
    private val sourceRepository = KugouDownloadSourceRepository(
        standardPrivilegeAuthority = standardPrivilegeAuthority,
        liteDownloadAuthority = liteDownloadAuthority,
        authenticatedSourceDataSource = KugouAuthenticatedDownloadSourceRemoteDataSource(
            KugouAuthenticatedTrackerClient(productionAuthRuntime),
        ),
    )
    private val cloudDownloadSourceRepository = KugouCloudDownloadSourceRepository.production(application)
    private val standardDownloadAdmissionRepository =
        DownloadSourceStandardAdmissionRepository(sourceRepository)
    override val liteDownloadCapabilities: DownloadQualityCapabilityRepository =
        KugouLiteDownloadQualityCapabilityRepository(liteDownloadAuthority)
    private val standardAssembly = StandardVipProductionAssembly(
        privilege = standardPrivilegeAuthority,
        sources = sourceRepository,
        ledger = FileVipPreparationLedger(File(application.filesDir, "managed_download/vip_preparation.bin")),
        authority = ::currentVipPreparationAuthority,
        port = preparationPort ?: productionStandardVipPreparationPort(application, productionAuthRuntime, standardPrivilegeAuthority),
        hydrate = { request, hashes, album ->
            val current = productionAuthRuntime.authenticatedRequestContext
                ?.takeIf(productionAuthRuntime::isCurrent)
            if (current == null || request.songRef == null) null else {
                when (val result = KugouAudioIdentityRepository().hydrate(
                    KugouAudioIdentityLookup(request.songRef.nativeId, request.providerContentKey, album, hashes, strictQualityHashes = true),
                    current, productionAuthRuntime::isCurrent,
                )) {
                    is KugouAuthenticatedTrackerDataResult.Success -> result.value.albumAudioId to result.value.albumId
                    else -> null
                }
            }
        },
    )
    override val standardDownloadCapabilities: DownloadQualityCapabilityRepository = standardAssembly.capabilities
    private val preparationEnabled = standardAssembly.preparationEnabled
    override val standardVipPreparationSupported: Boolean
        get() = preparationEnabled && currentVipPreparationAuthority() != null
    private val preparedTransferSources = standardAssembly.transferSources
    private val standardDownloadConfirmation = standardAssembly.confirmation
    private val transferTransport = OkHttpDownloadTransferTransport()
    private val transferEngine = DownloadTransferEngine(transferTransport)
    private val managedTransferSources = DownloadSourceRepository { request ->
        if (request.nativeCloud != null) {
            cloudDownloadSourceRepository.resolve(request)
        } else {
            (preparedTransferSources ?: sourceRepository).resolve(request)
        }
    }
    private val transferRuntime = DownloadTransferRuntime(managedTransferSources, transferEngine)
    private val coordinator = ManagedDownloadCoordinator(repository, mediaStorePublisher)
    private val downloadScope = CoroutineScope(viewModelScope.coroutineContext + Dispatchers.IO)
    private val partialDirectory = File(application.filesDir, "managed_download/partials")

    var rootState: ProductionDownloadRootState by mutableStateOf(ProductionDownloadRootState())
        private set

    private fun qualityState(song: Song, backend: KugouBackend): DownloadQualityDurableState {
        return qualityDurableStateFor(song, backend, rootState.durableState)
    }

    override fun standardResolvedQualities(song: Song): Set<AudioQuality> =
        qualityState(song, KugouBackend.STANDARD).completedResolvedQualities

    override fun standardCompletedRequestQualities(song: Song): Set<AudioQuality> =
        qualityState(song, KugouBackend.STANDARD).completedRequestedQualities

    override fun standardActiveRequestQualities(song: Song): Set<AudioQuality> =
        qualityState(song, KugouBackend.STANDARD).activeRequestedQualities

    override fun liteQualityState(song: Song): DownloadQualityDurableState =
        qualityState(song, KugouBackend.LITE)

    override val standardDownloadAuthorityGeneration: StandardDownloadAuthorityGeneration
        get() = StandardDownloadAuthorityGeneration(
            backend = KugouBackend.STANDARD,
            sessionGeneration = productionAuthRuntime.currentSessionGeneration(),
        )

    override fun isCurrentStandardDownloadAuthority(
        generation: StandardDownloadAuthorityGeneration,
    ): Boolean = generation.backend == KugouBackend.STANDARD &&
        productionAuthRuntime.isCurrentSessionGeneration(generation.sessionGeneration)

    override suspend fun preferStandardLocalRenditions(entries: List<PlaybackQueueEntry>): List<PlaybackQueueEntry> {
        try {
            controller.reconcileLiveAssets()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Optional local preference cannot use an unverified Available snapshot.
            // The original remote entries remain authoritative for ordinary playback.
            return entries
        }
        return entries.map { entry ->
            if (entry.source != PlaybackQueueSource.RemoteCatalog ||
                entry.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.STANDARD) ||
                entry.sourceContext != PlaybackSourceContext.RemoteResolution
            ) return@map entry
            val song = entry.song ?: return@map entry
            val completed = preferredAvailableStandardCompletedForSong(
                song.id,
                rootState.durableState.completedById.values,
            ) ?: return@map entry
            entry.copy(
                song = song.copy(quality = completed.resolvedQuality),
                source = PlaybackQueueSource.ManagedDownload,
                sourceContext = PlaybackSourceContext.LocalMediaLocation(
                    mediaStoreAudioContentUri(completed.mediaStoreAssetKey),
                ),
                remoteBinding = null,
            )
        }
    }

    override fun commentIdentityForManagedPlayback(entry: PlaybackQueueEntry): KugouRemoteBinding? {
        if (entry.source != PlaybackQueueSource.ManagedDownload) return null
        val location = (entry.sourceContext as? PlaybackSourceContext.LocalMediaLocation)?.location ?: return null
        val sourceKey = entry.song?.id ?: return null
        val completed = rootState.durableState.completedById.values.firstOrNull {
            it.availability == ManagedDownloadAvailability.Available &&
                it.requestIdentity.sourceKey == sourceKey &&
                mediaStoreAudioContentUri(it.mediaStoreAssetKey) == location &&
                it.requestIdentity.backendProvenance is KugouBackendProvenance.Known
        } ?: return null
        val identity = completed.requestIdentity
        val native = when {
            identity.songRef != null -> KugouNativeIdentity(
                KugouNativeIdentityRole.MIX_SONG_ID, identity.songRef.nativeId,
            )
            identity.nativeAlbum != null -> KugouNativeIdentity(
                KugouNativeIdentityRole.ALBUM_AUDIO_ID, identity.nativeAlbum.albumAudioId.toString(),
            )
            else -> return null
        }
        return KugouRemoteBinding(identity.backendProvenance, native)
    }

    private val controller = ProductionDownloadRootController(
        repository = repository,
        coordinator = coordinator,
        executor = RuntimeDownloadAttemptExecutor(transferRuntime),
        scope = downloadScope,
        partialFileFor = ::privatePartialFile,
        now = System::currentTimeMillis,
        onStateChanged = { rootState = it },
        admitTransfer = { request, presentation, partial, timestamp ->
            if (request.nativeCloud != null) {
                coordinator.admitTransfer(request, presentation, partial, timestamp)
            } else {
                standardAssembly.admitTransfer(coordinator, request, presentation, partial, timestamp)
            }
        },
        authorizeExplicitResume = { attempt, partial ->
            if (attempt.requestIdentity.nativeCloud != null) {
                reauthorizeCloudResume(attempt, partial)
            } else {
                preparedTransferSources?.reauthorizeResume(attempt, partial)
            }
        },
        reauthorizeFailedPublication = { attempt ->
            if (attempt.requestIdentity.nativeCloud != null) {
                cloudDownloadSourceRepository.resolve(attempt.requestIdentity)
            } else if (attempt.requestIdentity.backendProvenance ==
                KugouBackendProvenance.Known(KugouBackend.LITE)
            ) {
                liteDownloadAuthority.resolve(attempt.requestIdentity)
            } else {
                null
            }
        },
        currentStandardAuthority = if (preparationEnabled) ::currentVipPreparationAuthority else null,
    )

    private suspend fun reauthorizeCloudResume(
        attempt: ManagedDownloadAttempt,
        partial: File,
    ): DownloadResumeRejection? {
        val resolved = cloudDownloadSourceRepository.resolve(attempt.requestIdentity)
        if (resolved is DownloadSourceResult.Failure) return resolved.failure.resumeRejection()
        val source = (resolved as DownloadSourceResult.Success).descriptor
        if (
            source.expectedFileSize == null || source.expectedFileSize <= 0L ||
            attempt.resolvedQuality?.let { it != source.resolvedQuality } == true ||
            attempt.providerRenditionHash?.let { !it.equals(source.providerRenditionHash, true) } == true ||
            attempt.containerFamily?.let { it != source.containerFamily } == true ||
            attempt.extension?.let { !it.equals(source.extension, true) } == true ||
            attempt.expectedFileSize?.let { it != source.expectedFileSize } == true ||
            attempt.partialDescriptor?.let { !it.isCompatibleWith(source) } == true
        ) return DownloadResumeRejection.RenditionChanged
        val compatiblePartial = runCatching {
            val length = if (partial.exists()) partial.length() else 0L
            val checkpoint = attempt.partialDescriptor
            length <= source.expectedFileSize &&
                (checkpoint == null && length == 0L || checkpoint != null && checkpoint.bytesStored == length)
        }.getOrDefault(false)
        return if (compatiblePartial) null else DownloadResumeRejection.PartialMismatch
    }

    override val downloadedTracks: List<DownloadedKugouTrack>
        get() = rootState.durableState.completedById.values
            .sortedBy(CompletedDownload::completedAtEpochMillis)
            .mapNotNull(::completedDownloadLocalTrack)

    override val downloadedVideos: List<VideoEntity> = emptyList()

    override val activeDownloads: List<ActiveManagedDownload>
        get() = activeManagedDownloads(rootState)

    override val isRootReady: Boolean
        get() = rootState.initialized

    init {
        viewModelScope.launch(Dispatchers.IO) { controller.recoverStartup() }
    }

    fun onAppForeground() {
        reconcileDownloads()
    }

    override fun reconcileDownloads() {
        viewModelScope.launch(Dispatchers.IO) { controller.reconcileLiveAssets() }
    }

    override fun resolve(request: SongActionRequest): SongActionRequest {
        val isAuthorized = request.playerMoreOccurrence?.let { authority -> { authority.authorize() } }
        val selectedManagedId = request.managedDownloadId
        if (selectedManagedId != null || request.context == com.wenking.samoyedmusic.feature.songaction.SongActionContext.DownloadCollection || request.information.origin == com.wenking.samoyedmusic.feature.songaction.SongMediaOrigin.ManagedDownload) {
            val selected = selectedManagedId?.let(rootState.durableState.completedById::get)
            val selectedUri = request.selectedLocalLocation ?: (request.playbackEntry?.sourceContext as? com.wenking.samoyedmusic.playback.PlaybackSourceContext.LocalMediaLocation)?.location
            val validSelection = rootState.initialized && selected != null &&
                selected.requestIdentity.sourceKey == request.song.id &&
                selectedUri == com.wenking.samoyedmusic.feature.localmusic.data.mediastore.mediaStoreAudioContentUri(selected.mediaStoreAssetKey)
            val exactState = if (validSelection) {
                when (selected!!.availability) {
                    ManagedDownloadAvailability.Available -> SongDownloadState.CompletedManaged {
                        if (rootState.durableState.completedById[selected.managedDownloadId] == selected) {
                            controller.deleteSelected(selected, isAuthorized)
                        }
                    }
                    ManagedDownloadAvailability.Unverified -> SongDownloadState.Unverified {
                        if (rootState.durableState.completedById[selected.managedDownloadId] == selected) {
                            controller.deleteSelected(selected, isAuthorized)
                        }
                    }
                    ManagedDownloadAvailability.Missing -> SongDownloadState.Unsupported
                }
            } else SongDownloadState.Unsupported
            return request.copy(capabilities = request.capabilities.copy(
                canDownload = false, downloadState = exactState,
            ))
        }
        val requestedQuality = requestedDownloadQualityFor(request)
        val backendProvenance = requestedDownloadBackendFor(request)
        val structurallyRequestable = isDownloadStructurallyRequestable(request.song, requestedQuality)
        val downloadState = resolveSongDownloadState(
            request.song,
            rootState,
            requestedQuality,
            backendProvenance,
        ) { projected, managedId ->
            projected.toSongDownloadState(managedId, isAuthorized)
        }
        return request.copy(
            capabilities = request.capabilities.copy(
                canDownload = structurallyRequestable,
                downloadState = downloadState,
            ),
        )
    }

    override fun resolveProviderNativeDownloadState(
        target: LiteAlbumDownloadCandidate,
        isAuthorized: (() -> Boolean)?,
    ): SongDownloadState {
        if (!rootState.initialized) return SongDownloadState.Restoring
        // AAI and compatible optional IDs identify a native source; a conflicting known base
        // rejects it even when exactly one managed rendition exists. Standard cannot match Lite.
        val candidates = buildList {
            rootState.durableState.activeAttemptsById.values.forEach { attempt ->
                if (attempt.requestIdentity.matchesProviderNativeTarget(target)
                ) {
                    add(attempt.requestIdentity to attempt.managedDownloadId)
                }
            }
            rootState.durableState.completedById.values.forEach { completed ->
                if (completed.requestIdentity.matchesProviderNativeTarget(target)
                ) {
                    add(completed.requestIdentity to completed.managedDownloadId)
                }
            }
        }.distinctBy { it.first.stableId }
        if (candidates.isEmpty()) return SongDownloadState.Available
        if (candidates.size != 1) return SongDownloadState.Available
        val (identity, managedId) = candidates.single()
        val state = rootState.projectedStateFor(identity) ?: return SongDownloadState.Available
        if (state is ProductionDownloadState.Missing) return SongDownloadState.Available
        val capturedAttempt = rootState.durableState.activeAttemptsById[managedId]
        val capturedCompletion = rootState.durableState.completedById[managedId]
        val verifyLiveTarget = {
            (isAuthorized?.invoke() != false) &&
                ((capturedAttempt != null && rootState.durableState.activeAttemptsById[managedId] == capturedAttempt) ||
                    (capturedCompletion != null && rootState.durableState.completedById[managedId] == capturedCompletion)) &&
                identity.matchesProviderNativeTarget(target)
        }
        if (state is ProductionDownloadState.FailedPublication) {
            // Native Retry must never invoke retryRecovery(), which scans unrelated attempts.
            return SongDownloadState.FailedPublication(state.detail) {
                capturedAttempt?.let { controller.retryFailedPublicationIfCurrent(it, verifyLiveTarget) }
            }
        }
        if (state is ProductionDownloadState.Transferring) {
            return SongDownloadState.Transferring(state.progressFraction) {
                capturedAttempt?.let { controller.pauseIfCurrent(it, verifyLiveTarget) }
            }
        }
        if (state is ProductionDownloadState.Paused) {
            return SongDownloadState.Paused(state.progressFraction) {
                capturedAttempt?.let { controller.resumeIfCurrent(it, verifyLiveTarget) }
            }
        }
        if (state is ProductionDownloadState.FailedTransfer) {
            return SongDownloadState.FailedTransfer(state.detail) {
                capturedAttempt?.let { controller.resumeIfCurrent(it, verifyLiveTarget) }
            }
        }
        return state.toSongDownloadState(managedId, verifyLiveTarget)
    }

    override fun planDownloads(songs: Collection<Song>): ManagedDownloadPlan =
        planManagedDownloads(songs, rootState)

    override suspend fun confirmDownloads(
        plan: ManagedDownloadPlan,
        quality: AudioQuality,
    ): ManagedDownloadBatchResult = controller.confirmDownloads(plan, quality)

    override suspend fun admitCloudDownload(intent: CloudDownloadIntent): ManagedDownloadAdmissionOutcome {
        val native = intent.requestIdentity.nativeCloud ?: return ManagedDownloadAdmissionOutcome.NotRequestable
        if (!isRootReady) return ManagedDownloadAdmissionOutcome.NotReady
        val resolved = cloudDownloadSourceRepository.resolve(intent.requestIdentity)
        if (resolved is DownloadSourceResult.Failure) {
            return ManagedDownloadAdmissionOutcome.Failed(resolved.failure.toString())
        }
        val descriptor = (resolved as DownloadSourceResult.Success).descriptor
        if (
            descriptor.containerFamily == DownloadContainerFamily.Unknown ||
            native.expectedFileSize == null ||
            native.expectedFileSize <= 0L
        ) {
            return ManagedDownloadAdmissionOutcome.NotRequestable
        }
        return controller.admitNativeAndAwait(intent.requestIdentity, intent.presentation)
    }

    override suspend fun verify(song: Song, quality: AudioQuality): StandardDownloadQualityAdmission =
        standardDownloadAdmissionRepository.verify(song, quality)

    override suspend fun admitDownloads(
        songs: Collection<Song>,
        quality: AudioQuality?,
    ): ManagedDownloadBatchResult {
        if (quality == null) return controller.admitDownloads(songs, quality)
        val authorityGeneration = standardDownloadAuthorityGeneration
        return standardDownloadConfirmation.confirm(
            songs = songs,
            quality = quality,
            authorityGeneration = authorityGeneration,
            isAuthorityCurrent = ::isCurrentStandardDownloadAuthority,
            admit = { authorizedSongs, authorizedQuality ->
                controller.admitDownloads(authorizedSongs, authorizedQuality)
            },
        )
    }

    private fun currentVipPreparationAuthority(): VipPreparationAuthority? =
        productionAuthRuntime.authenticatedRequestContext
            ?.takeIf { productionAuthRuntime.isCurrent(it) &&
                productionAuthRuntime.isCurrentSessionGeneration(it.sessionGeneration) }
            ?.let(VipPreparationAuthority::from)

    override suspend fun admitLiteDownloads(
        songs: Collection<Song>,
        quality: AudioQuality?,
    ): ManagedDownloadBatchResult {
        val selected = songs.distinctBy(Song::id)
        val traceId = LiteCdCampaignDiagnostics.nextDownloadAttempt()
        val requestedQuality = quality ?: AudioQuality.Standard
        LiteCdCampaignDiagnostics.downloadStart(traceId, requestedQuality, selected.size, isRootReady)
        fun complete(result: ManagedDownloadBatchResult): ManagedDownloadBatchResult {
            LiteCdCampaignDiagnostics.downloadEnd(traceId, result)
            return result
        }
        if (selected.isEmpty()) return complete(ManagedDownloadBatchResult(0, 0, 0, 0, 0, 0))
        if (!isRootReady) {
            LiteCdCampaignDiagnostics.downloadStage(traceId, "ROOT", "NOT_READY")
            LiteCdCampaignDiagnostics.downloadStage(traceId, "PREPARE", "NOT_ENTERED")
            LiteCdCampaignDiagnostics.downloadStage(traceId, "CONTROLLER", "NOT_ENTERED")
            LiteCdCampaignDiagnostics.downloadStage(traceId, "TRANSFER", "NOT_ENTERED")
            return complete(ManagedDownloadBatchResult(
            requestedCount = selected.size,
            newlyAdmittedCount = 0,
            alreadyDownloadedCount = 0,
            alreadyManagedCount = 0,
            notRequestableCount = 0,
            admissionFailedCount = 0,
            notReadyCount = selected.size,
        ))
        }
        LiteCdCampaignDiagnostics.downloadStage(traceId, "ROOT", "ACCEPTED")
        if (!requestedQuality.isProviderRequestable) {
            LiteCdCampaignDiagnostics.downloadStage(traceId, "QUALITY", "NOT_REQUESTABLE")
            LiteCdCampaignDiagnostics.downloadStage(traceId, "PREPARE", "NOT_ENTERED")
            LiteCdCampaignDiagnostics.downloadStage(traceId, "CONTROLLER", "NOT_ENTERED")
            LiteCdCampaignDiagnostics.downloadStage(traceId, "TRANSFER", "NOT_ENTERED")
            return complete(ManagedDownloadBatchResult(
            requestedCount = selected.size,
            newlyAdmittedCount = 0,
            alreadyDownloadedCount = 0,
            alreadyManagedCount = 0,
            notRequestableCount = selected.size,
            admissionFailedCount = 0,
        ))
        }

        var newlyAdmitted = 0
        var alreadyDownloaded = 0
        var alreadyManaged = 0
        var notRequestable = 0
        var admissionFailed = 0
        var notReady = 0
        var primaryFailureKind: DownloadConfirmationFailureKind? = null
        fun recordFailure(kind: DownloadConfirmationFailureKind) {
            if (primaryFailureKind == null) primaryFailureKind = kind
        }
        for (song in selected) {
            LiteCdCampaignDiagnostics.downloadStage(traceId, "PREPARE", "START")
            when (val admission = liteDownloadAuthority.prepareSong(song, requestedQuality)) {
                is LiteDownloadAdmission.Rejected -> {
                    LiteCdCampaignDiagnostics.downloadStage(
                        traceId, "PREPARE", LiteCdCampaignDiagnostics.prepareCode(admission.failure),
                    )
                    LiteCdCampaignDiagnostics.downloadStage(traceId, "CONTROLLER", "NOT_ENTERED")
                    LiteCdCampaignDiagnostics.downloadStage(traceId, "TRANSFER", "NOT_ENTERED")
                    recordFailure(admission.failure.toConfirmationFailureKind())
                    if (admission.failure is DownloadSourceFailure.AccessRestricted) {
                        notRequestable += 1
                    } else {
                        admissionFailed += 1
                    }
                }
                is LiteDownloadAdmission.Accepted -> {
                    LiteCdCampaignDiagnostics.downloadStage(traceId, "PREPARE", "ACCEPTED")
                    val request = admission.descriptor.requestIdentity
                    LiteCdCampaignDiagnostics.registerTransfer(request.stableId, traceId)
                    LiteCdCampaignDiagnostics.downloadStage(traceId, "CONTROLLER", "START")
                    val outcome = controller.admitExactAndAwait(song, request)
                    LiteCdCampaignDiagnostics.downloadStage(
                        traceId, "CONTROLLER", LiteCdCampaignDiagnostics.admissionCode(outcome),
                    )
                    if (outcome != ManagedDownloadAdmissionOutcome.Admitted) {
                        LiteCdCampaignDiagnostics.transferStage(request.stableId, "TRANSFER", "NOT_ENTERED", terminal = true)
                    }
                    when (outcome) {
                        ManagedDownloadAdmissionOutcome.Admitted -> newlyAdmitted += 1
                        ManagedDownloadAdmissionOutcome.AlreadyDownloaded -> {
                            liteDownloadAuthority.discard(request)
                            alreadyDownloaded += 1
                        }
                        ManagedDownloadAdmissionOutcome.AlreadyManaged -> {
                            liteDownloadAuthority.discard(request)
                            alreadyManaged += 1
                        }
                        ManagedDownloadAdmissionOutcome.NotRequestable -> {
                            liteDownloadAuthority.discard(request)
                            notRequestable += 1
                        }
                        ManagedDownloadAdmissionOutcome.NotReady -> {
                            liteDownloadAuthority.discard(request)
                            notReady += 1
                        }
                        is ManagedDownloadAdmissionOutcome.Failed -> {
                            liteDownloadAuthority.discard(request)
                            recordFailure(
                                if (outcome.detail?.contains("UnsupportedContainer", ignoreCase = true) == true) {
                                    DownloadConfirmationFailureKind.FormatUnsupported
                                } else {
                                    DownloadConfirmationFailureKind.ProviderFailure
                                },
                            )
                            admissionFailed += 1
                        }
                    }
                }
            }
        }
        return complete(ManagedDownloadBatchResult(
            requestedCount = selected.size,
            newlyAdmittedCount = newlyAdmitted,
            alreadyDownloadedCount = alreadyDownloaded,
            alreadyManagedCount = alreadyManaged,
            notRequestableCount = notRequestable,
            admissionFailedCount = admissionFailed,
            notReadyCount = notReady,
            primaryFailureKind = primaryFailureKind,
        ))
    }

    override fun admit(song: Song, quality: AudioQuality): Boolean = controller.admit(
        song = song,
        quality = quality,
    )

    override suspend fun admitLiteAlbumDownloads(
        candidates: Collection<LiteAlbumDownloadCandidate>,
    ): LiteAlbumDownloadBatchResult = admitLiteAlbumDownloads(candidates, AudioQuality.Standard)

    override suspend fun admitLiteAlbumDownloads(
        candidates: Collection<LiteAlbumDownloadCandidate>,
        quality: AudioQuality,
    ): LiteAlbumDownloadBatchResult {
        val selected = candidates.distinctBy { it.identity.stableKey }
        if (selected.isEmpty()) {
            return LiteAlbumDownloadBatchResult(ManagedDownloadBatchResult(0, 0, 0, 0, 0, 0), 0, 0, 0)
        }
        if (!isRootReady) return LiteAlbumDownloadBatchResult(
            ManagedDownloadBatchResult(selected.size, 0, 0, 0, 0, 0, selected.size), 0, 0, 0,
        )
        if (!quality.isProviderRequestable) return LiteAlbumDownloadBatchResult(
            ManagedDownloadBatchResult(selected.size, 0, 0, 0, selected.size, 0), 0, 0, selected.size,
        )

        var newlyAdmitted = 0
        var alreadyDownloaded = 0
        var alreadyManaged = 0
        var notRequestable = 0
        var admissionFailed = 0
        var notReady = 0
        var vipRequired = 0
        var authRequired = 0
        var unavailable = 0
        for (candidate in selected) {
            when (val admission = liteDownloadAuthority.prepareNativeAlbum(candidate, quality)) {
                is LiteDownloadAdmission.Rejected -> {
                    when (val failure = admission.failure) {
                        is DownloadSourceFailure.AccessRestricted -> {
                            when (failure.access) {
                                DownloadAccess.VipRequired -> vipRequired += 1
                                DownloadAccess.AuthRequired -> authRequired += 1
                                else -> unavailable += 1
                            }
                            notRequestable += 1
                        }
                        else -> admissionFailed += 1
                    }
                }
                is LiteDownloadAdmission.Accepted -> {
                    val request = admission.descriptor.requestIdentity
                    when (controller.admitNativeAndAwait(request, candidate.presentation)) {
                        ManagedDownloadAdmissionOutcome.Admitted -> newlyAdmitted += 1
                        ManagedDownloadAdmissionOutcome.AlreadyDownloaded -> {
                            liteDownloadAuthority.discard(request)
                            alreadyDownloaded += 1
                        }
                        ManagedDownloadAdmissionOutcome.AlreadyManaged -> {
                            liteDownloadAuthority.discard(request)
                            alreadyManaged += 1
                        }
                        ManagedDownloadAdmissionOutcome.NotRequestable -> {
                            liteDownloadAuthority.discard(request)
                            notRequestable += 1
                        }
                        ManagedDownloadAdmissionOutcome.NotReady -> {
                            liteDownloadAuthority.discard(request)
                            notReady += 1
                        }
                        is ManagedDownloadAdmissionOutcome.Failed -> {
                            liteDownloadAuthority.discard(request)
                            admissionFailed += 1
                        }
                    }
                }
            }
        }
        return LiteAlbumDownloadBatchResult(
            managed = ManagedDownloadBatchResult(
                requestedCount = selected.size,
                newlyAdmittedCount = newlyAdmitted,
                alreadyDownloadedCount = alreadyDownloaded,
                alreadyManagedCount = alreadyManaged,
                notRequestableCount = notRequestable,
                admissionFailedCount = admissionFailed,
                notReadyCount = notReady,
            ),
            vipRequiredCount = vipRequired,
            authRequiredCount = authRequired,
            unavailableCount = unavailable,
        )
    }

    override fun performActiveDownloadAction(
        managedDownloadId: String,
        action: ManagedDownloadActiveAction,
    ): Boolean = when (action) {
        ManagedDownloadActiveAction.Pause -> controller.pause(managedDownloadId)
        ManagedDownloadActiveAction.Resume -> controller.resume(managedDownloadId)
        ManagedDownloadActiveAction.Retry -> when (rootState.durableState.activeAttemptsById[managedDownloadId]?.phase) {
            ManagedDownloadAttemptPhase.FailedTransfer -> controller.resume(managedDownloadId)
            ManagedDownloadAttemptPhase.FailedPublish -> {
                val attempt = rootState.durableState.activeAttemptsById[managedDownloadId] ?: return false
                if (attempt.requestIdentity.nativeCloud != null) {
                    controller.retryFailedPublicationIfCurrent(attempt) {
                        isCurrentCloudDownloadAuthority(attempt.requestIdentity)
                    }
                    isCurrentCloudDownloadAuthority(attempt.requestIdentity)
                } else {
                    controller.retryRecovery()
                    true
                }
            }
            else -> false
        }
        ManagedDownloadActiveAction.Cancel -> controller.cancel(managedDownloadId)
    }

    private fun isCurrentCloudDownloadAuthority(request: DownloadRequestIdentity): Boolean {
        val native = request.nativeCloud ?: return false
        val runtime = when (native.backend) {
            KugouBackend.STANDARD -> productionAuthRuntime
            KugouBackend.LITE -> liteAuthRuntime
        }
        val current = runtime.authenticatedRequestContext ?: return false
        return current.accountIdentity == native.accountIdentity &&
            current.sessionNamespace == native.sessionNamespace &&
            current.sessionGeneration == native.sessionGeneration &&
            runtime.isCurrent(current)
    }

    override suspend fun prepareLocalPlayback(
        entries: List<PlaybackQueueEntry>,
        startIndex: Int,
    ): ManagedLocalPlaybackPreparation = controller.prepareLocalPlayback(entries, startIndex)

    override suspend fun deleteTracks(trackIds: Collection<String>): ManagedDownloadDeleteSummary {
        val requested = trackIds.toSet()
        val managedIds = downloadedTracks
            .filter { it.id in requested }
            .mapNotNull(DownloadedKugouTrack::managedDownloadId)
        val result = controller.deleteDownloads(managedIds)
        return result.copy(
            requestedCount = requested.size,
            notFoundCount = result.notFoundCount + (requested.size - managedIds.size),
        )
    }

    private fun ProductionDownloadState.toSongDownloadState(
        managedDownloadId: String,
        isAuthorized: (() -> Boolean)? = null,
    ): SongDownloadState = when (this) {
        ProductionDownloadState.Starting -> SongDownloadState.Starting
        is ProductionDownloadState.Transferring -> SongDownloadState.Transferring(progressFraction) {
            if (isAuthorized?.invoke() != false) controller.pause(managedDownloadId)
        }
        is ProductionDownloadState.Paused -> SongDownloadState.Paused(progressFraction) {
            if (isAuthorized?.invoke() != false) controller.resume(managedDownloadId)
        }
        is ProductionDownloadState.Resuming -> SongDownloadState.Resuming(progressFraction)
        ProductionDownloadState.Publishing -> SongDownloadState.Publishing
        is ProductionDownloadState.Completed -> SongDownloadState.CompletedManaged {
            if (rootState.durableState.completedById[managedDownloadId] == download) {
                controller.deleteSelected(download, isAuthorized)
            }
        }
        is ProductionDownloadState.FailedTransfer -> SongDownloadState.FailedTransfer(detail) {
            if (isAuthorized?.invoke() != false) controller.resume(managedDownloadId)
        }
        is ProductionDownloadState.FailedPublication -> SongDownloadState.FailedPublication(detail) {
            if (isAuthorized?.invoke() != false) controller.retryRecovery()
        }
        is ProductionDownloadState.Unverified -> SongDownloadState.Unverified {
            if (rootState.durableState.completedById[managedDownloadId] == download) {
                controller.deleteSelected(download, isAuthorized)
            }
        }
        is ProductionDownloadState.Missing -> SongDownloadState.Missing {
            if (rootState.durableState.completedById[managedDownloadId] == download) {
                controller.deleteSelected(download, isAuthorized)
            }
        }
        ProductionDownloadState.Deleting -> SongDownloadState.Deleting
        is ProductionDownloadState.DeleteFailed -> {
            val expected = rootState.durableState.completedById[managedDownloadId]
            if (expected == null) SongDownloadState.Unsupported else SongDownloadState.DeleteFailed(detail) {
                if (rootState.durableState.completedById[managedDownloadId] == expected) {
                    controller.deleteSelected(expected, isAuthorized)
                }
            }
        }
    }

    private fun privatePartialFile(request: DownloadRequestIdentity): File {
        check(partialDirectory.exists() || partialDirectory.mkdirs()) {
            "Managed Download private directory could not be created."
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(request.stableId.toByteArray())
            .joinToString("") { byte -> "%02x".format(byte) }
        return File(partialDirectory, "$digest.part")
    }
}

private fun DownloadSourceFailure.toConfirmationFailureKind(): DownloadConfirmationFailureKind = when (this) {
    is DownloadSourceFailure.Transport -> when (error) {
        RemoteDataError.Timeout -> DownloadConfirmationFailureKind.Timeout
        RemoteDataError.Network,
        RemoteDataError.RateLimited,
        -> DownloadConfirmationFailureKind.Network
        RemoteDataError.AuthRequired -> DownloadConfirmationFailureKind.AuthRequired
        RemoteDataError.AccessDenied -> DownloadConfirmationFailureKind.AccessRestricted
        RemoteDataError.NotFound,
        RemoteDataError.InvalidResponse,
        is RemoteDataError.ProviderFailure,
        is RemoteDataError.Unknown,
        -> DownloadConfirmationFailureKind.ProviderFailure
    }
    is DownloadSourceFailure.AccessRestricted -> if (access == DownloadAccess.AuthRequired) {
        DownloadConfirmationFailureKind.AuthRequired
    } else {
        DownloadConfirmationFailureKind.AccessRestricted
    }
    DownloadSourceFailure.RiskVerificationRequired -> DownloadConfirmationFailureKind.AccessRestricted
    is DownloadSourceFailure.InvalidSource -> if (
        detail?.contains("container", ignoreCase = true) == true ||
        detail?.contains("format", ignoreCase = true) == true
    ) {
        DownloadConfirmationFailureKind.FormatUnsupported
    } else {
        DownloadConfirmationFailureKind.ProviderFailure
    }
    DownloadSourceFailure.SourceMissing,
    DownloadSourceFailure.InvalidResponse,
    is DownloadSourceFailure.ProviderFailure,
    -> DownloadConfirmationFailureKind.ProviderFailure
}
