package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedResolutionBinding
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAccess
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticFailureClass
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecords
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticSourceKind
import com.wenking.samoyedmusic.diagnostics.PlaybackDeviceRegisteredState
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.diagnostics.privilegeFailProcessCategories
import com.wenking.samoyedmusic.diagnostics.sourceFailProcessCategories
import com.wenking.samoyedmusic.diagnostics.RuntimeIdentityType
import com.wenking.samoyedmusic.diagnostics.privilegeProviderQualityCategory
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedContentEvidence
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceResult
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceSource
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackProbe
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPurchaseScope
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

internal class KugouRemotePlaybackSourceRepository(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val httpClient: KugouHttpClient = KugouHttpClient(),
    private val privilegeDataSource: KugouPrivilegeDataSource = KugouPrivilegeRemoteDataSource(
        httpClient = httpClient,
        requestFactory = KugouPrivilegeRequestFactory(context),
    ),
    private val sourceDataSource: KugouSourceDataSource = KugouSourceRemoteDataSource(
        httpClient = httpClient,
        requestFactory = KugouSourceRequestFactory(context),
    ),
    private val authenticatedSourceDataSource: KugouAuthenticatedSourceDataSource? = null,
    private val purchasedPlaybackEvidenceSource: PurchasedPlaybackEvidenceSource? = null,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : RemotePlaybackSourceRepository {
    override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult =
        resolveCandidate(
            request = request,
            binding = authenticatedSourceDataSource?.captureResolutionBinding(),
            allowPurchasedFallback = true,
            purchasedAdmission = null,
        )

    private suspend fun resolveCandidate(
        request: RemotePlaybackSourceRequest,
        binding: KugouAuthenticatedResolutionBinding?,
        allowPurchasedFallback: Boolean,
        purchasedAdmission: StandardPurchasedAdmission?,
    ): RemotePlaybackSourceResult {
        fun bindingCurrent(): Boolean = binding?.isCurrent?.invoke() != false
        fun staleFailure(): RemotePlaybackSourceResult = failure(RemotePlaybackSourceFailure.AuthRequired)
        if (!bindingCurrent()) return staleFailure()
        val diagnostic = coroutineContext[PlaybackDiagnosticAttempt]
        var diagnosticEffectiveQuality: AudioQuality? = null
        var diagnosticAuthIdentityType = RuntimeIdentityType.NONE

        fun emitFinal(
            source: KugouSourceEvidence? = null,
            failureClass: PlaybackDiagnosticFailureClass,
            selectedUri: Boolean = false,
        ) {
            diagnostic ?: return
            val candidates = source?.let { it.urls + it.backupUrls }.orEmpty()
            PlaybackVipRankDiagnostics.emit(
                PlaybackDiagnosticRecords.finalSource(
                    attempt = diagnostic,
                    attempted = diagnostic.finalAttempted,
                    networkStarted = diagnostic.finalNetworkStarted,
                    httpStatus = diagnostic.finalHttpStatus,
                    providerStatus = source?.status ?: diagnostic.finalProviderStatus,
                    providerErrorCode = source?.errorCode ?: source?.errcode ?: diagnostic.finalProviderErrorCode,
                    failureClass = failureClass,
                    authPresent = diagnostic.finalAuthPresent,
                    openTimePresent = diagnostic.finalOpenTimePresent,
                    failProcess = sourceFailProcessCategories(source?.failProcess.orEmpty()),
                    urlCandidateCount = candidates.size,
                    safeCandidateCount = candidates.count { normalizeKugouPlayableUri(it.trim()) != null },
                    selectedUri = selectedUri,
                    requestedQuality = privilegeProviderQualityCategory(request.requestedQuality?.toKugouQuality()),
                    effectiveQuality = privilegeProviderQualityCategory(diagnosticEffectiveQuality?.toKugouQuality()),
                    authIdentityType = diagnosticAuthIdentityType,
                ),
            )
        }

        val canonicalIdentity = when (val identity = request.identity) {
            is RemotePlaybackSourceIdentity.CanonicalCatalog -> {
                if (identity.catalogRef.provider != RemoteCatalogProvider.Kugou ||
                    identity.catalogRef.entityKind != RemoteCatalogEntityKind.Song
                ) {
                    return failure(RemotePlaybackSourceFailure.InvalidSource("Unsupported remote catalog identity."))
                }
                identity
            }
            is RemotePlaybackSourceIdentity.KugouProviderNative -> null
        }
        val fileHash = request.fileHash?.trim()?.takeIf(String::isNotEmpty)
            ?: return failure(RemotePlaybackSourceFailure.SourceMissing)
        if (request.requestedQuality != null && !request.requestedQuality.isProviderRequestable) {
            return failure(RemotePlaybackSourceFailure.InvalidSource("Unknown audio quality is not a provider request tier."))
        }
        // Queue/Search/Playlist access is historical routing metadata, not authority to decide
        // whether the current Provider may be asked. Structural identity and quality admission
        // above remain hard; fresh privilege/source evidence below owns playback access.

        val privilegeResult = privilegeDataSource.fetch(fileHash)
        if (!bindingCurrent()) return staleFailure()
        val privilege = when (val result = privilegeResult) {
            is RemoteDataResult.Failure -> return failure(result.error.toSourceFailure(result.automaticRecoveryAllowed))
            is RemoteDataResult.Success -> result.value
        }
        diagnostic?.let { attempt ->
            if (attempt.sourceKind != PlaybackDiagnosticSourceKind.RANK) {
                attempt.sourceKind = when (privilege.playbackAccess) {
                    PlaybackAccess.Free -> PlaybackDiagnosticSourceKind.SEARCH_FREE
                    PlaybackAccess.VipRequired -> PlaybackDiagnosticSourceKind.SEARCH_RESTRICTED
                    else -> attempt.sourceKind
                }
            }
            if (!attempt.privilegeEmitted) {
                PlaybackVipRankDiagnostics.emit(
                    PlaybackDiagnosticRecords.privilege(
                        attempt = attempt,
                        attempted = true,
                        httpStatus = null,
                        providerStatus = null,
                        providerErrorCode = null,
                        access = privilege.playbackAccess.toDiagnosticAccess(),
                        failProcess = emptySet(),
                        failureClass = PlaybackDiagnosticFailureClass.NONE,
                    ),
                )
                attempt.privilegeEmitted = true
            }
        }
        val effectiveRendition = if (request.qualityIntent == RemotePlaybackQualityIntent.EXACT_MANUAL) {
            privilege.resolveExactRendition(request.requestedQuality)
        } else {
            privilege.resolveEffectiveRendition(request.requestedQuality)
        }
        diagnosticEffectiveQuality = effectiveRendition.quality
        if (request.qualityIntent == RemotePlaybackQualityIntent.EXACT_MANUAL &&
            request.requestedQuality != null && effectiveRendition.hash == null
        ) return failure(RemotePlaybackSourceFailure.SourceMissing)

        // Only the typed source-local missing outcome can trigger a preference retry.
        // Each lower candidate receives an independent exact admission and request.
        suspend fun fallbackAfterSourceMissing(
            terminalFailure: RemotePlaybackSourceFailure = RemotePlaybackSourceFailure.SourceMissing,
        ): RemotePlaybackSourceResult {
            if (request.qualityIntent != RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK) {
                return failure(terminalFailure)
            }
            for (quality in lowerKugouRenditionQualities(effectiveRendition.quality)) {
                if (!bindingCurrent()) return staleFailure()
                if (privilege.resolveExactRendition(quality).hash == null) continue
                val next = resolveCandidate(
                    request = request.copy(
                        requestedQuality = quality,
                        qualityIntent = RemotePlaybackQualityIntent.EXACT_MANUAL,
                    ),
                    binding = binding,
                    allowPurchasedFallback = allowPurchasedFallback,
                    purchasedAdmission = null,
                )
                if (!bindingCurrent()) return staleFailure()
                if (next is RemotePlaybackSourceResult.Success) return next
                val reason = (next as RemotePlaybackSourceResult.Failure).failure
                if (reason != RemotePlaybackSourceFailure.SourceMissing &&
                    reason !is RemotePlaybackSourceFailure.InvalidSource
                ) return next
            }
            return failure(terminalFailure)
        }
        val sourceHash = effectiveRendition.hash ?: fileHash
        if (purchasedAdmission != null) {
            val admission = purchasedAdmission
            val currentContext = binding?.context
            val currentQuality = effectiveRendition.quality
            val currentRenditionHash = normalizedRenditionHash(effectiveRendition.hash)
            val currentBaseHash = normalizedRenditionHash(privilege.qualityHashes[AudioQuality.Standard])
                ?: normalizedRenditionHash(fileHash)
            val currentAlbumAudioId = request.albumAudioId?.let(::positiveKugouIdentity)?.toLongOrNull()
            val currentAlbumId = request.albumId?.let(::positiveKugouIdentity)?.toLongOrNull()
            val admissionMismatch =
                binding !== admission.binding ||
                    currentContext != admission.context ||
                    !bindingCurrent() ||
                    admission.context.sessionNamespace != KugouSessionNamespace.STANDARD ||
                    request.remoteBinding?.provenance?.backendOrNull == KugouBackend.LITE ||
                    currentAlbumAudioId != admission.probe.albumAudioId ||
                    admission.probe.albumId != currentAlbumId ||
                    currentBaseHash != admission.probe.baseHash ||
                    currentQuality != admission.probe.renditionQuality ||
                    currentRenditionHash != admission.probe.renditionHash ||
                    !admission.evidence.matchesStandardPlaybackProbe(admission.context, admission.probe)
            if (admissionMismatch) {
                return failure(
                    RemotePlaybackSourceFailure.InvalidSource(
                        "Purchased retry no longer matches the proven exact rendition authority.",
                    ),
                )
            }
        }
        if (effectiveRendition.hash == null && effectiveRendition.quality != null) {
            val knownHashQuality = privilege.renditionQualityForHash(sourceHash)
            if (knownHashQuality != null && knownHashQuality != effectiveRendition.quality) {
                return failure(RemotePlaybackSourceFailure.SourceMissing)
            }
        }
        val effectivePrivilegeAccess = privilege.effectivePlaybackAccess(effectiveRendition.quality)
        val requiresAuthenticatedSource = when (effectivePrivilegeAccess) {
            PlaybackAccess.VipRequired -> true
            PlaybackAccess.Free -> false
            PlaybackAccess.Unresolved,
            is PlaybackAccess.Unavailable,
            -> request.playbackAccess is PlaybackAccess.VipRequired
        }
        suspend fun purchasedFallbackAfterRestrictedFailure(
            originalFailure: RemotePlaybackSourceFailure,
        ): RemotePlaybackSourceResult {
            if (!allowPurchasedFallback || purchasedAdmission != null) {
                return failure(originalFailure)
            }
            if (originalFailure != RemotePlaybackSourceFailure.VipRequired &&
                originalFailure != RemotePlaybackSourceFailure.AccessDenied &&
                originalFailure != RemotePlaybackSourceFailure.CatalogRestricted
            ) {
                return failure(originalFailure)
            }
            val evidenceSource = purchasedPlaybackEvidenceSource ?: return failure(originalFailure)
            val capturedContext = binding?.context ?: return failure(originalFailure)
            if (!bindingCurrent()) return staleFailure()
            if (capturedContext.sessionNamespace != KugouSessionNamespace.STANDARD) {
                return failure(originalFailure)
            }
            if (request.remoteBinding?.provenance?.backendOrNull == KugouBackend.LITE) {
                return failure(originalFailure)
            }

            val quality = effectiveRendition.quality ?: return failure(originalFailure)
            val renditionHash = normalizedRenditionHash(effectiveRendition.hash)
                ?: return failure(originalFailure)
            val baseHash = normalizedRenditionHash(privilege.qualityHashes[AudioQuality.Standard])
                ?: normalizedRenditionHash(fileHash)
                ?: return failure(originalFailure)

            val requestAlbumId = request.albumId?.let { raw ->
                positiveKugouIdentity(raw)?.toLongOrNull() ?: return failure(originalFailure)
            }
            val requestAlbumAudioId = request.albumAudioId?.let { raw ->
                positiveKugouIdentity(raw)?.toLongOrNull() ?: return failure(originalFailure)
            }

            val resolvedIdentity = if (canonicalIdentity != null) {
                val mixSongId = positiveKugouIdentity(canonicalIdentity.catalogRef.nativeId)
                    ?: return failure(originalFailure)
                val lookup = KugouAudioIdentityLookup(
                    mixSongId = mixSongId,
                    expectedStandardHash = privilege.qualityHashes[AudioQuality.Standard],
                    knownAlbumId = request.albumId,
                    expectedQualityHashes = mapOf(quality to renditionHash),
                    requiredQuality = quality,
                )
                val hydrated = when (
                    val result = KugouAudioIdentityRepository().hydrate(
                        lookup = lookup,
                        context = capturedContext,
                        isCurrent = { candidate -> candidate == capturedContext && bindingCurrent() },
                    )
                ) {
                    is KugouAuthenticatedTrackerDataResult.Failure -> {
                        if (!bindingCurrent()) return staleFailure()
                        return failure(originalFailure)
                    }
                    is KugouAuthenticatedTrackerDataResult.Success -> result.value
                }
                if (!bindingCurrent()) return staleFailure()
                val hydratedAlbumAudioId = positiveKugouIdentity(hydrated.albumAudioId)?.toLongOrNull()
                    ?: return failure(originalFailure)
                if (requestAlbumAudioId != null && requestAlbumAudioId != hydratedAlbumAudioId) {
                    return failure(originalFailure)
                }
                val hydratedAlbumId = hydrated.albumId?.let { raw ->
                    positiveKugouIdentity(raw)?.toLongOrNull() ?: return failure(originalFailure)
                }
                if (requestAlbumId != null && hydratedAlbumId != null && requestAlbumId != hydratedAlbumId) {
                    return failure(originalFailure)
                }
                hydratedAlbumAudioId to (hydratedAlbumId ?: requestAlbumId)
            } else {
                val providerNativeAlbumAudioId = requestAlbumAudioId ?: return failure(originalFailure)
                providerNativeAlbumAudioId to requestAlbumId
            }

            val probe = runCatching {
                PurchasedPlaybackProbe(
                    albumAudioId = resolvedIdentity.first,
                    albumId = resolvedIdentity.second,
                    baseHash = baseHash,
                    renditionQuality = quality,
                    renditionHash = renditionHash,
                )
            }.getOrNull() ?: return failure(originalFailure)

            val purchased = evidenceSource.lookup(capturedContext, probe)
            if (!bindingCurrent()) return staleFailure()
            val evidence = (purchased as? PurchasedPlaybackEvidenceResult.Current)?.evidence
                ?: return failure(originalFailure)
            if (!evidence.matchesStandardPlaybackProbe(capturedContext, probe)) {
                return failure(originalFailure)
            }
            val validatedAlbumId = probe.albumId ?: evidence.trackIdentity.albumId
            val admissionProbe = if (validatedAlbumId == probe.albumId) {
                probe
            } else {
                probe.copy(albumId = validatedAlbumId)
            }
            if (!evidence.matchesStandardPlaybackProbe(capturedContext, admissionProbe)) {
                return failure(originalFailure)
            }

            val retry = resolveCandidate(
                request = request.copy(
                    identity = RemotePlaybackSourceIdentity.KugouProviderNative(
                        albumAudioId = evidence.trackIdentity.albumAudioId.toString(),
                        albumId = admissionProbe.albumId?.toString(),
                    ),
                    playbackAccess = PlaybackAccess.VipRequired,
                    requestedQuality = quality,
                    qualityIntent = RemotePlaybackQualityIntent.EXACT_MANUAL,
                ),
                binding = binding,
                allowPurchasedFallback = false,
                purchasedAdmission = StandardPurchasedAdmission(
                    context = capturedContext,
                    binding = binding,
                    probe = admissionProbe,
                    evidence = evidence,
                ),
            )
            if (!bindingCurrent()) return staleFailure()
            return if (
                retry is RemotePlaybackSourceResult.Failure &&
                retry.failure == RemotePlaybackSourceFailure.SourceMissing &&
                request.qualityIntent == RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK
            ) {
                fallbackAfterSourceMissing()
            } else {
                retry
            }
        }
        val source = if (requiresAuthenticatedSource) {
            val authenticated = authenticatedSourceDataSource
                ?: return failure(RemotePlaybackSourceFailure.VipRequired)
            val albumAudioId = request.albumAudioId?.trim()?.takeIf(String::isNotEmpty)
            diagnosticAuthIdentityType = if (albumAudioId != null) {
                RuntimeIdentityType.ALBUM_AUDIO_ID
            } else {
                RuntimeIdentityType.MIX_SONG_ID
            }
            if (!bindingCurrent()) return staleFailure()
            val authenticatedResult = if (albumAudioId != null) {
                if (binding != null) {
                    authenticated.fetchBound(albumAudioId, request.albumId, sourceHash, effectiveRendition.quality, binding)
                } else {
                    authenticated.fetch(albumAudioId, request.albumId, sourceHash, effectiveRendition.quality)
                }
            } else {
                val canonical = canonicalIdentity
                    ?: return failure(RemotePlaybackSourceFailure.InvalidSource("Provider-native restricted playback requires a real AlbumAudioID."))
                val mixSongId = positiveKugouIdentity(canonical.catalogRef.nativeId)
                    ?: return failure(RemotePlaybackSourceFailure.InvalidSource("Identity hydration requires canonical positive MixSongID."))
                val lookup = KugouAudioIdentityLookup(
                        mixSongId = mixSongId,
                        expectedStandardHash = privilege.qualityHashes[AudioQuality.Standard],
                        knownAlbumId = request.albumId,
                        expectedQualityHashes = buildMap {
                            effectiveRendition.quality?.let { quality ->
                                effectiveRendition.hash?.let { hash -> put(quality, hash) }
                            }
                        },
                        requiredQuality = effectiveRendition.quality,
                )
                if (binding != null) {
                    authenticated.fetchHydratedBound(lookup, sourceHash, effectiveRendition.quality, binding)
                } else {
                    authenticated.fetchHydrated(lookup, sourceHash, effectiveRendition.quality)
                }
            }
            if (!bindingCurrent()) return staleFailure()
            when (
                val result = authenticatedResult
            ) {
                is KugouAuthenticatedTrackerDataResult.Failure -> {
                    val sourceFailure = result.failure.toSourceFailure(result.automaticRecoveryAllowed)
                    emitFinal(failureClass = sourceFailure.toDiagnosticFailureClass())
                    return when (sourceFailure) {
                        RemotePlaybackSourceFailure.SourceMissing -> fallbackAfterSourceMissing()
                        RemotePlaybackSourceFailure.VipRequired,
                        RemotePlaybackSourceFailure.AccessDenied,
                        RemotePlaybackSourceFailure.CatalogRestricted,
                        -> purchasedFallbackAfterRestrictedFailure(sourceFailure)
                        else -> failure(sourceFailure)
                    }
                }
                is KugouAuthenticatedTrackerDataResult.Success -> result.value
            }
        } else {
            val sourceResult = sourceDataSource.fetch(sourceHash, effectiveRendition.quality)
            if (!bindingCurrent()) return staleFailure()
            when (val result = sourceResult) {
                is RemoteDataResult.Failure -> {
                    val sourceFailure = result.error.toSourceFailure(result.automaticRecoveryAllowed)
                    emitFinal(failureClass = sourceFailure.toDiagnosticFailureClass())
                    return if (sourceFailure == RemotePlaybackSourceFailure.SourceMissing) fallbackAfterSourceMissing() else failure(sourceFailure)
                }
                is RemoteDataResult.Success -> result.value
            }
        }
        mapProviderFailure(source, privilege.playbackAccess)?.let {
            if (it == RemotePlaybackSourceFailure.DeviceValidationRequired) {
                diagnostic?.let { attempt ->
                    PlaybackVipRankDiagnostics.emit(
                        PlaybackDiagnosticRecords.deviceState(attempt, PlaybackDeviceRegisteredState.CHALLENGED),
                    )
                }
            }
            emitFinal(source, it.toDiagnosticFailureClass())
            return when (it) {
                RemotePlaybackSourceFailure.SourceMissing -> fallbackAfterSourceMissing()
                RemotePlaybackSourceFailure.VipRequired,
                RemotePlaybackSourceFailure.AccessDenied,
                RemotePlaybackSourceFailure.CatalogRestricted,
                -> purchasedFallbackAfterRestrictedFailure(it)
                else -> failure(it)
            }
        }

        if (purchasedAdmission != null && (source.hasHashOffset || source.failProcess.isNotEmpty())) {
            emitFinal(source, PlaybackDiagnosticFailureClass.ACCESS_DENIED)
            return failure(RemotePlaybackSourceFailure.AccessDenied)
        }

        if (source.status != 1) {
            emitFinal(source, PlaybackDiagnosticFailureClass.PROVIDER)
            return failure(RemotePlaybackSourceFailure.Unknown(source.error ?: "Kugou source status ${source.status}"))
        }
        val albumChildPurchasedAdmission =
            purchasedAdmission?.evidence?.purchaseScope is PurchasedPurchaseScope.AlbumChild
        if (purchasedAdmission != null && !albumChildPurchasedAdmission) {
            val expectedHash = normalizedRenditionHash(sourceHash)
            val returnedHash = normalizedRenditionHash(source.hash)
            if (expectedHash == null || (returnedHash != null && returnedHash != expectedHash)) {
                emitFinal(source, PlaybackDiagnosticFailureClass.INVALID_RESPONSE)
                return failure(
                    RemotePlaybackSourceFailure.InvalidSource(
                        "Purchased source hash conflicts with the exact requested rendition.",
                    ),
                )
            }
        }
        val candidateResult = selectKugouPlayableUri(source.urls + source.backupUrls)
        val uri = when (candidateResult) {
            is KugouUriSelection.Selected -> candidateResult.uri
            KugouUriSelection.Missing -> {
                emitFinal(source, PlaybackDiagnosticFailureClass.SOURCE_MISSING)
                return fallbackAfterSourceMissing()
            }
            is KugouUriSelection.Invalid -> {
                emitFinal(source, PlaybackDiagnosticFailureClass.URI_INVALID)
                return fallbackAfterSourceMissing(RemotePlaybackSourceFailure.InvalidSource(candidateResult.detail))
            }
        }
        val resolvedQuality = resolveKugouQuality(source, privilege)
            ?: source.qualityMarker?.let(::kugouAudioQuality).takeIf { purchasedAdmission != null }
            ?: effectiveRendition.quality.takeIf { albumChildPurchasedAdmission }
        if (purchasedAdmission != null &&
            !albumChildPurchasedAdmission &&
            effectiveRendition.quality != null &&
            resolvedQuality != effectiveRendition.quality
        ) {
            emitFinal(source, PlaybackDiagnosticFailureClass.INVALID_RESPONSE)
            return failure(
                RemotePlaybackSourceFailure.InvalidSource(
                    "Purchased source quality does not match the exact requested rendition.",
                ),
            )
        }
        val favoriteWriteMetadata = source.toFavoriteWriteMetadataOrNull()
        if (!bindingCurrent()) return staleFailure()
        val guard = purchasedAdmission?.let { admission ->
            val now = elapsedMs()
            val expiresAt = if (now > Long.MAX_VALUE - PURCHASED_SOURCE_ADMISSION_LEASE_MS) {
                Long.MAX_VALUE
            } else {
                now + PURCHASED_SOURCE_ADMISSION_LEASE_MS
            }
            StandardPurchasedSourceGuard(
                exactUri = uri,
                context = admission.context,
                binding = admission.binding,
                expiresAtElapsedMs = expiresAt,
                elapsedMs = elapsedMs,
            )
        }
        emitFinal(source, PlaybackDiagnosticFailureClass.NONE, selectedUri = true)
        return RemotePlaybackSourceResult.Success(
            RemotePlayableSource(
                uri = uri,
                resolvedQuality = resolvedQuality,
                favoriteWriteMetadata = favoriteWriteMetadata,
                guard = guard,
            ),
        )
    }
}

private data class StandardPurchasedAdmission(
    val context: AuthenticatedRequestContext,
    val binding: KugouAuthenticatedResolutionBinding,
    val probe: PurchasedPlaybackProbe,
    val evidence: PurchasedContentEvidence,
)

private const val PURCHASED_SOURCE_ADMISSION_LEASE_MS = 10L * 60_000L

private class StandardPurchasedSourceGuard(
    override val exactUri: String,
    private val context: AuthenticatedRequestContext,
    private val binding: KugouAuthenticatedResolutionBinding,
    private val expiresAtElapsedMs: Long,
    private val elapsedMs: () -> Long,
) : RemotePlaybackSourceGuard {
    private val retired = AtomicBoolean(false)
    private val activePlayback = AtomicBoolean(false)

    @Synchronized
    override fun isCurrent(): Boolean {
        if (retired.get()) return false
        if (context.sessionNamespace != KugouSessionNamespace.STANDARD ||
            binding.context != context ||
            !binding.isCurrent()
        ) {
            retired.set(true)
        }
        if (!activePlayback.get() && elapsedMs() >= expiresAtElapsedMs) {
            retired.set(true)
        }
        return !retired.get()
    }

    @Synchronized
    override fun activateForPlayback(): Boolean {
        if (!isCurrent()) return false
        activePlayback.set(true)
        if (binding.context != context || !binding.isCurrent()) {
            retired.set(true)
            return false
        }
        return true
    }

    override fun retire() {
        retired.set(true)
    }
}


private fun PurchasedContentEvidence.matchesStandardPlaybackProbe(
    context: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext,
    probe: PurchasedPlaybackProbe,
): Boolean {
    if (backendNamespace != KugouSessionNamespace.STANDARD || !authority().matches(context)) return false
    val stored = trackIdentity.normalized()
    val candidate = probe.trackIdentity().normalized()
    if (stored.providerCatalogRef != candidate.providerCatalogRef) return false
    if (stored.albumAudioId != candidate.albumAudioId) return false
    if (stored.hasKnownIdentityConflict(candidate)) return false
    if (stored.baseHash != candidate.baseHash) return false
    stored.renditionHashes[probe.renditionQuality]?.let { knownHash ->
        if (knownHash.lowercase() != probe.renditionHash.lowercase()) return false
    }
    return when (val scope = purchaseScope) {
        PurchasedPurchaseScope.Single -> true
        is PurchasedPurchaseScope.AlbumChild -> {
            val purchasedAlbumId = scope.purchasedAlbum.nativeId.toLongOrNull() ?: return false
            probe.albumId != null &&
                probe.albumId == purchasedAlbumId &&
                stored.albumId == purchasedAlbumId
        }
    }
}

private fun KugouSourceEvidence.toFavoriteWriteMetadataOrNull(): RemoteFavoriteWriteMetadata? {
    val providerHash = hash?.takeIf(String::isNotBlank) ?: return null
    val timelenMs = timeLength?.takeIf { it >= 0L } ?: return null
    val sizeBytes = fileSize?.takeIf { it > 0L } ?: return null
    val providerBitrate = bitRate?.takeIf { it >= 0 } ?: return null
    return RemoteFavoriteWriteMetadata(
        providerHash = providerHash,
        timelenMs = timelenMs,
        sizeBytes = sizeBytes,
        providerBitrate = providerBitrate,
    )
}

internal fun resolveKugouQuality(
    source: KugouSourceEvidence,
    privilege: KugouPrivilegeEvidence,
): AudioQuality? {
    val sourceHash = source.hash?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
    if (sourceHash != null) {
        privilege.renditionQualityForHash(sourceHash)?.let { return it }
    }
    val extension = source.extName?.trim()?.lowercase()
    return when {
        extension == "mp3" && source.bitRate in 120_000..136_000 -> AudioQuality.Standard
        extension == "mp3" && source.bitRate in 300_000..340_000 -> AudioQuality.HighQuality
        else -> null
    }
}

internal sealed interface KugouUriSelection {
    data class Selected(val uri: String) : KugouUriSelection
    data object Missing : KugouUriSelection
    data class Invalid(val detail: String? = null) : KugouUriSelection
}

internal fun selectKugouPlayableUri(candidates: List<String>): KugouUriSelection {
    var sawNonblank = false
    candidates.forEach { raw ->
        val candidate = raw.trim()
        if (candidate.isEmpty()) return@forEach
        sawNonblank = true
        normalizeKugouPlayableUri(candidate)?.let { return KugouUriSelection.Selected(it) }
    }
    return if (sawNonblank) {
        KugouUriSelection.Invalid("No safe playable URI in provider candidates.")
    } else {
        KugouUriSelection.Missing
    }
}

private val TRUSTED_KUGOU_AUDIO_HTTP_HOSTS = setOf(
    "fsandroid.kugou.com",
    "fsmobile.tx.kugou.com",
    "fsandroid.tx.kugou.com",
    "fsmobile.kugou.com",
    "fs.youthandroid2.kugou.com",
    "fs.youthandroid.kugou.com",
)

private fun normalizeKugouPlayableUri(raw: String): String? {
    val parsed = try {
        URI(raw)
    } catch (_: URISyntaxException) {
        return null
    }
    if (parsed.rawUserInfo != null || parsed.rawFragment != null) return null
    val host = parsed.host?.lowercase()?.takeIf(String::isNotBlank) ?: return null
    return when (parsed.scheme?.lowercase()) {
        "https" -> if (parsed.port in setOf(-1, 443)) raw else null
        "http" -> if (host in TRUSTED_KUGOU_AUDIO_HTTP_HOSTS && parsed.port in setOf(-1, 80)) {
            parsed.toASCIIString()
        } else {
            null
        }
        else -> null
    }
}

private fun mapProviderFailure(
    source: KugouSourceEvidence,
    privilegeAccess: PlaybackAccess,
): RemotePlaybackSourceFailure? {
    if (source.status == 2 && source.errcode == 20028) {
        return RemotePlaybackSourceFailure.DeviceValidationRequired
    }
    if (source.errorCode == 35104) return RemotePlaybackSourceFailure.SourceMissing
    if (source.error?.contains("illegal key", ignoreCase = true) == true || source.errcode == 20006) {
        return RemotePlaybackSourceFailure.ProtocolFailure(source.error ?: "Invalid source request signature/key.")
    }
    if (source.status == 2 && source.failProcess.any { it == "pkg" || it == "buy" }) {
        return RemotePlaybackSourceFailure.CatalogRestricted
    }
    return null
}

private fun RemoteDataError.toSourceFailure(automaticRecoveryAllowed: Boolean = false): RemotePlaybackSourceFailure = when (this) {
    RemoteDataError.AuthRequired -> RemotePlaybackSourceFailure.AuthRequired
    RemoteDataError.AccessDenied -> RemotePlaybackSourceFailure.AccessDenied
    RemoteDataError.InvalidResponse -> RemotePlaybackSourceFailure.InvalidResponse
    RemoteDataError.NotFound -> RemotePlaybackSourceFailure.SourceMissing
    else -> RemotePlaybackSourceFailure.Transport(this, automaticRecoveryAllowed)
}

private fun KugouAuthenticatedTrackerFailure.toSourceFailure(automaticRecoveryAllowed: Boolean = false): RemotePlaybackSourceFailure = when (this) {
    KugouAuthenticatedTrackerFailure.HydrationUnauthorized,
    KugouAuthenticatedTrackerFailure.Restoring,
    KugouAuthenticatedTrackerFailure.LoggedOut,
    is KugouAuthenticatedTrackerFailure.ReAuthRequired,
    KugouAuthenticatedTrackerFailure.StaleSession,
    -> RemotePlaybackSourceFailure.AuthRequired
    KugouAuthenticatedTrackerFailure.AccessDenied -> RemotePlaybackSourceFailure.AccessDenied
    KugouAuthenticatedTrackerFailure.RateLimited -> RemotePlaybackSourceFailure.Transport(RemoteDataError.RateLimited)
    KugouAuthenticatedTrackerFailure.SourceMissing -> RemotePlaybackSourceFailure.SourceMissing
    is KugouAuthenticatedTrackerFailure.PreFinalSourceMissing -> RemotePlaybackSourceFailure.InvalidResponse
    KugouAuthenticatedTrackerFailure.IdentityHydrationSourceMissing -> RemotePlaybackSourceFailure.InvalidResponse
    KugouAuthenticatedTrackerFailure.InvalidResponse -> RemotePlaybackSourceFailure.InvalidResponse
    KugouAuthenticatedTrackerFailure.Transport -> RemotePlaybackSourceFailure.Transport(RemoteDataError.Network, automaticRecoveryAllowed)
    is KugouAuthenticatedTrackerFailure.ProviderFailure ->
        RemotePlaybackSourceFailure.ProtocolFailure("Authenticated tracker provider status ${statusCode ?: "unknown"}.")
    is KugouAuthenticatedTrackerFailure.TransientAuthFailure -> when (error) {
        AuthFailure.Network -> RemotePlaybackSourceFailure.Transport(RemoteDataError.Network)
        AuthFailure.Timeout -> RemotePlaybackSourceFailure.Transport(RemoteDataError.Timeout)
        AuthFailure.RateLimited -> RemotePlaybackSourceFailure.Transport(RemoteDataError.RateLimited)
        AuthFailure.InvalidResponse -> RemotePlaybackSourceFailure.InvalidResponse
        is AuthFailure.ProviderFailure -> RemotePlaybackSourceFailure.Transport(
            RemoteDataError.ProviderFailure(error.code, error.message),
        )
        AuthFailure.AccessDenied -> RemotePlaybackSourceFailure.AccessDenied
        else -> RemotePlaybackSourceFailure.AuthRequired
    }
}

private fun PlaybackAccess.toDiagnosticAccess(): PlaybackDiagnosticAccess = when (this) {
    PlaybackAccess.Free -> PlaybackDiagnosticAccess.FREE
    PlaybackAccess.VipRequired -> PlaybackDiagnosticAccess.VIP_REQUIRED
    is PlaybackAccess.Unavailable -> PlaybackDiagnosticAccess.UNAVAILABLE
    PlaybackAccess.Unresolved -> PlaybackDiagnosticAccess.UNRESOLVED
}

private fun RemotePlaybackSourceFailure.toDiagnosticFailureClass(): PlaybackDiagnosticFailureClass = when (this) {
    is RemotePlaybackSourceFailure.InvalidSource -> PlaybackDiagnosticFailureClass.URI_INVALID
    is RemotePlaybackSourceFailure.Transport -> PlaybackDiagnosticFailureClass.TRANSPORT
    RemotePlaybackSourceFailure.DeviceValidationRequired -> PlaybackDiagnosticFailureClass.DEVICE_CHALLENGED
    RemotePlaybackSourceFailure.AuthRequired -> PlaybackDiagnosticFailureClass.AUTH_REQUIRED
    RemotePlaybackSourceFailure.VipRequired -> PlaybackDiagnosticFailureClass.ACCESS_DENIED
    RemotePlaybackSourceFailure.AccessDenied -> PlaybackDiagnosticFailureClass.ACCESS_DENIED
    RemotePlaybackSourceFailure.CatalogRestricted -> PlaybackDiagnosticFailureClass.ACCESS_DENIED
    is RemotePlaybackSourceFailure.Unavailable -> PlaybackDiagnosticFailureClass.ACCESS_DENIED
    RemotePlaybackSourceFailure.SourceMissing -> PlaybackDiagnosticFailureClass.SOURCE_MISSING
    RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired -> PlaybackDiagnosticFailureClass.ACCESS_DENIED
    RemotePlaybackSourceFailure.ResourceRedirect -> PlaybackDiagnosticFailureClass.INVALID_RESPONSE
    RemotePlaybackSourceFailure.InvalidResponse -> PlaybackDiagnosticFailureClass.INVALID_RESPONSE
    is RemotePlaybackSourceFailure.ProtocolFailure -> PlaybackDiagnosticFailureClass.PROTOCOL
    is RemotePlaybackSourceFailure.Unknown -> PlaybackDiagnosticFailureClass.UNKNOWN
}

private fun failure(failure: RemotePlaybackSourceFailure) = RemotePlaybackSourceResult.Failure(failure)
