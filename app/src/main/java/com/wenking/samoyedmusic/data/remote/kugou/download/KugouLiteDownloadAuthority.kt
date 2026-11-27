package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.diagnostics.DownloadPadParseOutcome
import com.wenking.samoyedmusic.diagnostics.DownloadMismatchRelation
import com.wenking.samoyedmusic.diagnostics.DownloadMismatchSignatureMatch
import com.wenking.samoyedmusic.diagnostics.DownloadMismatchSubtype
import com.wenking.samoyedmusic.diagnostics.DownloadProviderLevelCategory
import com.wenking.samoyedmusic.diagnostics.DownloadQualityMismatchDiagnostic
import com.wenking.samoyedmusic.diagnostics.DownloadTopQualityCategory
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityInvalidReason
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityParseResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityResponseParser
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteDownloadSourceLogical
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteVipContentGrantWire
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteDownloadPrivilegeRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteDownloadSourceRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipEntitlementRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipIdentityRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipShortSongAuthRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipShortUserVerifyRequest
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteChargedSourceParseResult
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteChargedSourceParser
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LitePrivilegeRenditionEvidence
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipContentGrantEvidence
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipEntitlementParseResult
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipEntitlementParser
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipPrivilegeParseResult
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipPrivilegeParser
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.KugouLiteVipShortPathResolver
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipSongAuthorizationParseResult
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.isSafeLiteVipChargedMediaUri
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.parseLiteVipSongAuthorizationResult
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.parseLiteVipUserAuthorization
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.toWireOrNull
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedSessionSideEffectResult
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability
import com.wenking.samoyedmusic.feature.account.purchased.KugouPurchasedPlaybackEvidenceSource
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedDownloadEvidenceSource
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedDownloadProbe
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceResult
import com.wenking.samoyedmusic.feature.account.purchased.matchesDownloadProbe
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.DownloadTierCapabilityResult
import com.wenking.samoyedmusic.feature.download.ProgressiveDownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.DownloadSourceAuthorityScope
import com.wenking.samoyedmusic.feature.download.DownloadSourceDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadSourceResult
import com.wenking.samoyedmusic.feature.download.DownloadSessionSideEffectLease
import com.wenking.samoyedmusic.feature.download.DownloadSessionSideEffectResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.ensureActive
import java.net.URI

internal sealed interface LiteDownloadAdmission {
    data class Accepted(
        val descriptor: DownloadSourceDescriptor,
        val access: DownloadAccess,
        val albumAudioId: String,
        val accountIdentity: com.wenking.samoyedmusic.feature.account.auth.AccountIdentity,
        val sessionGeneration: com.wenking.samoyedmusic.feature.account.auth.SessionGeneration,
    ) : LiteDownloadAdmission

    data class Rejected(val failure: DownloadSourceFailure) : LiteDownloadAdmission
}

internal interface LiteDownloadAuthority {
    suspend fun queryCapabilities(request: DownloadCapabilityQuery): DownloadCapabilityResult
    suspend fun queryCapabilitiesProgressive(
        request: DownloadCapabilityQuery,
        onTier: suspend (AudioQuality, DownloadTierCapabilityResult) -> Unit,
    ): DownloadCapabilityResult = queryCapabilities(request).also { result ->
        if (result is DownloadCapabilityResult.Success) {
            val byQuality = result.capabilities.associateBy(DownloadQualityCapability::quality)
            for (quality in AudioQuality.providerRequestable) {
                onTier(quality, byQuality[quality]?.let(DownloadTierCapabilityResult::Available)
                    ?: DownloadTierCapabilityResult.Absent)
            }
        }
    }
    suspend fun prepareSong(song: Song, quality: AudioQuality): LiteDownloadAdmission
    suspend fun prepareNativeAlbum(
        candidate: com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate,
        quality: AudioQuality,
    ): LiteDownloadAdmission
    suspend fun resolve(request: DownloadRequestIdentity): DownloadSourceResult
    fun discard(request: DownloadRequestIdentity)
}

internal class KugouLiteDownloadQualityCapabilityRepository(
    private val authority: LiteDownloadAuthority,
) : ProgressiveDownloadQualityCapabilityRepository {
    override suspend fun query(request: DownloadCapabilityQuery): DownloadCapabilityResult =
        authority.queryCapabilities(request)

    override suspend fun queryProgressive(
        request: DownloadCapabilityQuery,
        onTier: suspend (AudioQuality, DownloadTierCapabilityResult) -> Unit,
    ): DownloadCapabilityResult = authority.queryCapabilitiesProgressive(request, onTier)
}

/**
 * Single current-account authority for Provider-native Lite Download D1.
 *
 * The only durable identity admitted downstream is the exact requested rendition hash. A prepared
 * descriptor is staged once so ManagedDownload/transfer consumes the already-authorized source
 * without interpreting privilege tuples a second time.
 */
internal class KugouLiteDownloadAuthority(
    private val availability: () -> ProductionMediaAuthAvailability,
    private val isCurrent: (AuthenticatedRequestContext) -> Boolean,
    private val sideEffectLease: ((AuthenticatedRequestContext) -> DownloadSessionSideEffectLease)? = null,
    private val purchasedEvidenceSource: PurchasedDownloadEvidenceSource? = null,
    private val privilegeParser: LiteVipPrivilegeParser = LiteVipPrivilegeParser(),
    private val entitlementParser: LiteVipEntitlementParser = LiteVipEntitlementParser(),
    private val identityParser: KugouAudioIdentityResponseParser = KugouAudioIdentityResponseParser(),
    private val sourceParser: LiteChargedSourceParser = LiteChargedSourceParser(),
    private val downloadSourceParser: KugouDownloadSourceResponseParser = KugouDownloadSourceResponseParser(),
) : LiteDownloadAuthority {
    constructor(runtime: ProductionAuthRuntime) : this(
        availability = { runtime.mediaAuthAvailability() },
        isCurrent = { context -> runtime.isCurrent(context) },
        sideEffectLease = { context ->
            object : DownloadSessionSideEffectLease {
                override fun isCurrent(): Boolean = runtime.isCurrent(context)
                override fun <T> runIfCurrent(action: () -> T): DownloadSessionSideEffectResult<T> =
                    when (val result = runtime.runSessionSideEffectIfCurrent(context, action)) {
                        is AuthenticatedSessionSideEffectResult.Current ->
                            DownloadSessionSideEffectResult.Current(result.value)
                        AuthenticatedSessionSideEffectResult.Stale ->
                            DownloadSessionSideEffectResult.Stale
                }
            }
        },
        purchasedEvidenceSource = KugouPurchasedPlaybackEvidenceSource(runtime),
    )

    private data class PrivilegeSelection(
        val capability: DownloadQualityCapability,
        val evidence: LitePrivilegeRenditionEvidence,
    )

    private data class PrivilegeTarget(
        val baseHash: String,
        val albumId: String?,
        val albumAudioId: String?,
    )

    private sealed interface PrivilegeResult {
        data class Success(val selection: PrivilegeSelection) : PrivilegeResult
        data object Absent : PrivilegeResult
        data class Failure(val error: RemoteDataError) : PrivilegeResult
    }

    private data class DownloadTierDiagnostic(
        val queryId: Long,
        val tierIndex: Int,
    )

    private val staged = ConcurrentHashMap<String, LiteDownloadAdmission.Accepted>()

    override suspend fun queryCapabilities(request: DownloadCapabilityQuery): DownloadCapabilityResult =
        queryCapabilitiesProgressive(request) { _, _ -> }

    override suspend fun queryCapabilitiesProgressive(
        request: DownloadCapabilityQuery,
        onTier: suspend (AudioQuality, DownloadTierCapabilityResult) -> Unit,
    ): DownloadCapabilityResult = coroutineScope {
        val queryId = FourIssuePadDiagnostics.nextDownloadQueryId()
        FourIssuePadDiagnostics.downloadQueryStart(queryId)
        val context = currentContext()
        if (context == null) {
            FourIssuePadDiagnostics.downloadQueryEnd(
                queryId, result = "FAILURE", firstFailingTier = 0, capabilityCount = 0,
                failure = RemoteDataError.AuthRequired, currentness = "STALE",
            )
            return@coroutineScope DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)
        }
        val albumId = request.providerAlbumId ?: request.nativeAlbum?.albumId?.toString()
        val semaphore = Semaphore(2)
        val results = PROVIDER_QUALITIES.mapIndexed { tierIndex, quality ->
            async {
                semaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    FourIssuePadDiagnostics.downloadTierStart(queryId, tierIndex, quality)
                    val result = fetchPrivilege(
                        context, request.providerContentHash, albumId, quality,
                        DownloadTierDiagnostic(queryId, tierIndex),
                    )
                    val tierResult = when (result) {
                        is PrivilegeResult.Success -> DownloadTierCapabilityResult.Available(result.selection.capability)
                        PrivilegeResult.Absent -> DownloadTierCapabilityResult.Absent
                        is PrivilegeResult.Failure -> DownloadTierCapabilityResult.Failed(result.error)
                    }
                    onTier(quality, tierResult)
                    Triple(tierIndex, quality, result)
                }
            }
        }.awaitAll()
        if (!isCurrentContext(context)) {
            FourIssuePadDiagnostics.downloadQueryEnd(
                queryId, result = "FAILURE", firstFailingTier = null, capabilityCount = 0,
                failure = RemoteDataError.AuthRequired, currentness = "STALE",
            )
            return@coroutineScope DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)
        }
        val authFailure = results.firstOrNull { (_, _, result) ->
            (result as? PrivilegeResult.Failure)?.error == RemoteDataError.AuthRequired
        }
        if (authFailure != null) {
            FourIssuePadDiagnostics.downloadQueryEnd(
                queryId,
                result = "FAILURE",
                firstFailingTier = authFailure.first,
                capabilityCount = 0,
                failure = RemoteDataError.AuthRequired,
                currentness = "STALE",
            )
            return@coroutineScope DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)
        }
        val capabilities = results.mapNotNull { (_, _, result) ->
            (result as? PrivilegeResult.Success)?.selection?.capability
        }
        val firstFailure = results.firstOrNull { it.third is PrivilegeResult.Failure }
        val allFailed = capabilities.isEmpty() && results.all { it.third is PrivilegeResult.Failure }
        FourIssuePadDiagnostics.downloadQueryEnd(
            queryId,
            result = if (allFailed) "FAILURE" else "SUCCESS",
            firstFailingTier = firstFailure?.first,
            capabilityCount = capabilities.size,
            failure = (firstFailure?.third as? PrivilegeResult.Failure)?.error,
        )
        if (allFailed) {
            DownloadCapabilityResult.Failure(
                (firstFailure?.third as? PrivilegeResult.Failure)?.error ?: RemoteDataError.InvalidResponse,
            )
        } else {
            DownloadCapabilityResult.Success(capabilities)
        }
    }

    override suspend fun prepareSong(song: Song, quality: AudioQuality): LiteDownloadAdmission {
        if (!quality.isProviderRequestable) return reject("Lite Download quality is not provider-requestable.")
        val query = DownloadCapabilityQuery.fromSong(song)
            ?: return reject("Lite Download requires canonical Kugou Song identity and provider hash.")
        val context = currentContext().also {
            LiteCdCampaignDiagnostics.downloadProof("CONTEXT", if (it == null) "UNAVAILABLE" else "AVAILABLE")
        } ?: return LiteDownloadAdmission.Rejected(
            DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired),
        )
        val privilege = when (val result = fetchPrivilege(context, query.providerContentHash, query.providerAlbumId, quality)) {
            PrivilegeResult.Absent -> {
                LiteCdCampaignDiagnostics.downloadProof("PRIVILEGE", "MISSING")
                return LiteDownloadAdmission.Rejected(RemoteDataError.InvalidResponse.toDownloadFailure())
            }
            is PrivilegeResult.Failure -> {
                LiteCdCampaignDiagnostics.downloadProof("PRIVILEGE", "FAILURE")
                return LiteDownloadAdmission.Rejected(result.error.toDownloadFailure())
            }
            is PrivilegeResult.Success -> {
                LiteCdCampaignDiagnostics.downloadProof("PRIVILEGE", when (result.selection.capability.access) {
                    DownloadAccess.Free -> "FREE"
                    DownloadAccess.VipRequired -> "VIP_REQUIRED"
                    DownloadAccess.AuthRequired -> "AUTH_REQUIRED"
                    DownloadAccess.Unresolved -> "UNRESOLVED"
                    else -> "OTHER"
                })
                result.selection
            }
        }
        val hydratedPurchasedIdentity = if (
            purchasedEvidenceSource != null &&
            privilege.capability.access == DownloadAccess.VipRequired &&
            privilege.evidence.albumAudioId == null
        ) {
            hydratePurchasedSongProbeIdentity(context, query, privilege)
        } else {
            null
        }
        val purchaseAwarePrivilege = when (val result = qualifyPurchasedCandidate(
            context = context,
            privilege = privilege,
            albumAudioId = privilege.evidence.albumAudioId?.toLongOrNull()?.takeIf { it > 0L }
                ?: hydratedPurchasedIdentity?.first,
            albumId = query.providerAlbumId?.toLongOrNull()?.takeIf { it > 0L }
                ?: hydratedPurchasedIdentity?.second,
        )) {
            is RemoteDataResult.Failure ->
                return LiteDownloadAdmission.Rejected(result.error.toDownloadFailure())
            is RemoteDataResult.Success -> result.value
        }
        val request = DownloadRequestIdentity(
            songRef = query.songRef,
            requestedQuality = quality,
            providerContentKey = purchaseAwarePrivilege.capability.providerRenditionHash,
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.LITE),
            canonicalBaseContentKey = query.providerContentHash,
        )
        val admission = finishAdmission(
            context = context,
            request = request,
            privilege = purchaseAwarePrivilege,
            knownAlbumId = query.providerAlbumId,
            canonicalBaseHash = query.providerContentHash.trim().lowercase(),
        )
        if (admission is LiteDownloadAdmission.Accepted) staged[admission.descriptor.requestIdentity.stableId] = admission
        return admission
    }

    override suspend fun prepareNativeAlbum(
        candidate: com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate,
        quality: AudioQuality,
    ): LiteDownloadAdmission {
        if (!quality.isProviderRequestable) {
            return reject("Lite Album Download quality is not provider-requestable.")
        }
        val context = currentContext() ?: return LiteDownloadAdmission.Rejected(
            DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired),
        )
        val baseHash = candidate.candidateHash.trim().lowercase()
        val privilege = when (val result = fetchPrivilege(
            context,
            baseHash,
            candidate.identity.albumId?.toString(),
            quality,
        )) {
            PrivilegeResult.Absent -> return LiteDownloadAdmission.Rejected(RemoteDataError.InvalidResponse.toDownloadFailure())
            is PrivilegeResult.Failure -> return LiteDownloadAdmission.Rejected(result.error.toDownloadFailure())
            is PrivilegeResult.Success -> result.selection
        }
        val purchaseAwarePrivilege = when (val result = qualifyPurchasedCandidate(
            context = context,
            privilege = privilege,
            albumAudioId = candidate.identity.albumAudioId,
            albumId = candidate.identity.albumId,
        )) {
            is RemoteDataResult.Failure ->
                return LiteDownloadAdmission.Rejected(result.error.toDownloadFailure())
            is RemoteDataResult.Success -> result.value
        }
        val request = DownloadRequestIdentity(
            songRef = null,
            requestedQuality = quality,
            providerContentKey = purchaseAwarePrivilege.capability.providerRenditionHash,
            nativeAlbum = candidate.identity,
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.LITE),
            canonicalBaseContentKey = baseHash,
        )
        val admission = finishAdmission(
            context = context,
            request = request,
            privilege = purchaseAwarePrivilege,
            knownAlbumId = candidate.identity.albumId?.toString(),
            canonicalBaseHash = baseHash,
        )
        if (admission is LiteDownloadAdmission.Accepted) staged[admission.descriptor.requestIdentity.stableId] = admission
        return admission
    }

    override suspend fun resolve(request: DownloadRequestIdentity): DownloadSourceResult {
        if (request.backendProvenance != KugouBackendProvenance.Known(KugouBackend.LITE)) {
            return DownloadSourceResult.Failure(DownloadSourceFailure.InvalidSource("Lite Download authority backend mismatch."))
        }
        staged.remove(request.stableId)?.let { accepted ->
            if (accepted.descriptor.requestIdentity != request) {
                return DownloadSourceResult.Failure(
                    DownloadSourceFailure.InvalidSource("Lite staged source identity mismatch."),
                )
            }
            val current = currentContext()
            if (current != null &&
                current.accountIdentity == accepted.accountIdentity &&
                current.sessionGeneration == accepted.sessionGeneration &&
                isCurrentContext(current)
            ) {
                return DownloadSourceResult.Success(accepted.descriptor)
            }
            return stale()
        }
        val context = currentContext() ?: return DownloadSourceResult.Failure(
            DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired),
        )
        /*
         * A persisted high-tier request only carries its exact rendition hash. The Lite privilege
         * contract is keyed by the canonical Standard/base hash plus selected quality, so a
         * post-process-death resume must recover that base identity before re-authorizing.
         */
        val privilegeTarget = if (request.nativeAlbum != null) {
            val baseHash = request.canonicalBaseContentKey
                ?: request.providerContentKey.takeIf { request.requestedQuality == AudioQuality.Standard }
                ?: return DownloadSourceResult.Failure(
                    DownloadSourceFailure.InvalidSource(
                        "Lite provider-native resume omitted the canonical Standard hash.",
                    ),
                )
            PrivilegeTarget(
                baseHash = baseHash,
                albumId = request.nativeAlbum.albumId?.toString(),
                albumAudioId = request.nativeAlbum.albumAudioId.toString(),
            )
        } else {
            val ref = request.songRef ?: return DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource("Lite Download canonical Song identity is missing."),
            )
            val identityResponse = executeCurrent(context, liteVipIdentityRequest(ref.nativeId)) ?: return stale()
            responseError(identityResponse)?.let {
                return DownloadSourceResult.Failure(it.toDownloadFailure())
            }
            val identityLookup = KugouAudioIdentityLookup(
                mixSongId = ref.nativeId,
                expectedStandardHash = request.canonicalBaseContentKey
                    ?: request.providerContentKey.takeIf { request.requestedQuality == AudioQuality.Standard },
                knownAlbumId = null,
                expectedQualityHashes = mapOf(request.requestedQuality to request.providerContentKey),
                strictQualityHashes = true,
                requiredQuality = request.requestedQuality,
            )
            val identity = when (val identityResult = identityParser.parseDetailed(identityResponse.body, identityLookup)) {
                is KugouAudioIdentityParseResult.Success -> identityResult.value
                is KugouAudioIdentityParseResult.Failure -> return DownloadSourceResult.Failure(
                    DownloadSourceFailure.InvalidSource(
                        "Lite Download resume identity hydration failed: " + identityResult.reason + ".",
                    ),
                )
            }
            if (!isCurrentContext(context)) return stale()
            val standardHash = identity.observedQualityHashes[AudioQuality.Standard]
                ?.trim()
                ?.lowercase()
                ?.takeIf(HASH::matches)
                ?: return DownloadSourceResult.Failure(
                    DownloadSourceFailure.InvalidSource(
                        "Lite Download resume identity omitted the canonical Standard hash.",
                    ),
                )
            PrivilegeTarget(
                baseHash = standardHash,
                albumId = identity.albumId,
                albumAudioId = identity.albumAudioId,
            )
        }
        val privilege = when (val result = fetchPrivilege(
            context,
            privilegeTarget.baseHash,
            privilegeTarget.albumId,
            request.requestedQuality,
        )) {
            PrivilegeResult.Absent -> return DownloadSourceResult.Failure(RemoteDataError.InvalidResponse.toDownloadFailure())
            is PrivilegeResult.Failure -> return DownloadSourceResult.Failure(result.error.toDownloadFailure())
            is PrivilegeResult.Success -> result.selection
        }
        val purchaseAwarePrivilege = when (val result = qualifyPurchasedCandidate(
            context = context,
            privilege = privilege,
            albumAudioId = privilegeTarget.albumAudioId?.toLongOrNull()?.takeIf { it > 0L },
            albumId = privilegeTarget.albumId?.toLongOrNull()?.takeIf { it > 0L },
        )) {
            is RemoteDataResult.Failure -> return DownloadSourceResult.Failure(result.error.toDownloadFailure())
            is RemoteDataResult.Success -> result.value
        }
        if (!purchaseAwarePrivilege.capability.providerRenditionHash.equals(request.providerContentKey, ignoreCase = true)) {
            return DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource("Lite privilege changed the exact requested rendition hash."),
            )
        }
        return when (val admission = finishAdmission(
            context = context,
            request = request,
            privilege = purchaseAwarePrivilege,
            knownAlbumId = privilegeTarget.albumId,
            canonicalBaseHash = privilegeTarget.baseHash,
        )) {
            is LiteDownloadAdmission.Accepted -> DownloadSourceResult.Success(admission.descriptor)
            is LiteDownloadAdmission.Rejected -> DownloadSourceResult.Failure(admission.failure)
        }
    }

    override fun discard(request: DownloadRequestIdentity) {
        staged.remove(request.stableId)
    }

    private suspend fun hydratePurchasedSongProbeIdentity(
        context: AuthenticatedRequestContext,
        query: DownloadCapabilityQuery,
        privilege: PrivilegeSelection,
    ): Pair<Long, Long?>? {
        val ref = query.songRef?.takeIf {
            it.provider == RemoteCatalogProvider.Kugou &&
                it.entityKind == RemoteCatalogEntityKind.Song
        } ?: return null
        val response = executeCurrent(context, liteVipIdentityRequest(ref.nativeId)) ?: return null
        if (responseError(response) != null) return null
        val lookup = KugouAudioIdentityLookup(
            mixSongId = ref.nativeId,
            expectedStandardHash = query.providerContentHash,
            knownAlbumId = query.providerAlbumId,
            expectedQualityHashes = mapOf(
                privilege.capability.quality to privilege.capability.providerRenditionHash,
            ),
            strictQualityHashes = true,
            requiredQuality = privilege.capability.quality,
        )
        val parsed = (identityParser.parseDetailed(response.body, lookup)
            as? KugouAudioIdentityParseResult.Success)?.value ?: return null
        if (!isCurrentContext(context)) return null
        val albumAudioId = parsed.albumAudioId.toLongOrNull()?.takeIf { it > 0L } ?: return null
        val albumId = parsed.albumId?.toLongOrNull()?.takeIf { it > 0L }
        return albumAudioId to albumId
    }

    private suspend fun qualifyPurchasedCandidate(
        context: AuthenticatedRequestContext,
        privilege: PrivilegeSelection,
        albumAudioId: Long?,
        albumId: Long?,
    ): RemoteDataResult<PrivilegeSelection> {
        val source = purchasedEvidenceSource
        if (source == null ||
            privilege.capability.access != DownloadAccess.VipRequired ||
            albumAudioId == null
        ) {
            return RemoteDataResult.Success(privilege)
        }

        val probe = PurchasedDownloadProbe(
            albumAudioId = albumAudioId,
            albumId = albumId,
            requestedQuality = privilege.capability.quality,
            providerContentHash = privilege.capability.providerRenditionHash,
        )
        val purchased = source.lookup(context, probe)
        currentCoroutineContext().ensureActive()
        if (!isCurrentContext(context)) return RemoteDataResult.Failure(RemoteDataError.AuthRequired)

        return when (purchased) {
            PurchasedPlaybackEvidenceResult.Stale ->
                RemoteDataResult.Failure(RemoteDataError.AuthRequired)
            PurchasedPlaybackEvidenceResult.InvalidIdentity ->
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            PurchasedPlaybackEvidenceResult.NotPurchased,
            is PurchasedPlaybackEvidenceResult.Unavailable,
            -> RemoteDataResult.Success(privilege)
            is PurchasedPlaybackEvidenceResult.Current -> {
                if (purchased.evidence.matchesDownloadProbe(
                        context,
                        probe,
                        KugouSessionNamespace.LITE,
                    )
                ) {
                    RemoteDataResult.Success(
                        privilege.copy(
                            capability = privilege.capability.copy(
                                access = DownloadAccess.ExactSourceCandidate,
                            ),
                        ),
                    )
                } else {
                    RemoteDataResult.Success(privilege)
                }
            }
        }
    }

    private suspend fun fetchPrivilege(
        context: AuthenticatedRequestContext,
        targetHash: String,
        albumId: String?,
        quality: AudioQuality,
        diagnostic: DownloadTierDiagnostic? = null,
    ): PrivilegeResult {
        var httpStatus: Int? = null
        fun finish(
            result: PrivilegeResult,
            parseOutcome: DownloadPadParseOutcome,
            providerStatus: Int? = null,
            providerErrorCode: Int? = null,
            access: DownloadAccess? = null,
            currentness: String = "CURRENT",
        ): PrivilegeResult {
            diagnostic?.let {
                FourIssuePadDiagnostics.downloadTierResult(
                    queryId = it.queryId,
                    tierIndex = it.tierIndex,
                    quality = quality,
                    httpStatus = httpStatus,
                    providerStatus = providerStatus,
                    providerErrorCode = providerErrorCode,
                    parseOutcome = parseOutcome,
                    access = access,
                    failure = (result as? PrivilegeResult.Failure)?.error,
                    currentness = currentness,
                )
            }
            return result
        }
        val normalizedTarget = targetHash.trim().lowercase()
        if (!HASH.matches(normalizedTarget) || !quality.isProviderRequestable) {
            return finish(
                PrivilegeResult.Failure(RemoteDataError.InvalidResponse),
                DownloadPadParseOutcome.INVALID_RESPONSE,
            )
        }
        val response = executeCurrent(context, liteDownloadPrivilegeRequest(normalizedTarget, albumId, quality))
            ?: return finish(
                PrivilegeResult.Failure(RemoteDataError.AuthRequired),
                DownloadPadParseOutcome.NO_CURRENT_CONTEXT,
                currentness = "STALE",
            )
        httpStatus = response.statusCode
        responseError(response)?.let {
            return finish(
                PrivilegeResult.Failure(it),
                DownloadPadParseOutcome.RESPONSE_REJECTED,
                currentness = if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) "STALE" else "CURRENT",
            )
        }
        val parsed = when (val parseResult = privilegeParser.parse(response.body)) {
            is LiteVipPrivilegeParseResult.Success -> parseResult.evidence
            is LiteVipPrivilegeParseResult.ProviderFailure -> return finish(
                PrivilegeResult.Failure(
                    RemoteDataError.ProviderFailure(parseResult.errorCode ?: parseResult.status, parseResult.message),
                ),
                DownloadPadParseOutcome.PROVIDER_FAILURE,
                providerStatus = parseResult.status,
                providerErrorCode = parseResult.errorCode,
            )
            LiteVipPrivilegeParseResult.InvalidResponse -> return finish(
                PrivilegeResult.Failure(RemoteDataError.InvalidResponse),
                DownloadPadParseOutcome.INVALID_RESPONSE,
            )
        }
        // The parser intentionally preserves structurally valid but untyped rows as evidence.
        // Those rows cannot prove that a requested tier is absent, because their resource
        // ownership is unknown. Safe unknown-extension children are already removed by the
        // parser, so any untyped evidence that reaches this authority is ambiguous and must
        // fail closed rather than becoming Empty/Partial Success.
        if (parsed.top.quality == null && parsed.orderedRelateGoods.isEmpty()) {
            return finish(
                PrivilegeResult.Failure(RemoteDataError.InvalidResponse),
                DownloadPadParseOutcome.INVALID_RESPONSE,
                providerStatus = parsed.providerStatus,
                providerErrorCode = parsed.providerErrorCode,
            )
        }

        // The download endpoint can return a parent plus ordered related renditions. The
        // requested quality must be authorized by its own tuple, not by a sibling or parent.
        val exactChildren = parsed.orderedRelateGoods.filter { it.quality == quality }
        val matchingTop = parsed.top.takeIf { it.quality == quality }

        var row: LitePrivilegeRenditionEvidence? = null
        // Same-quality rows are alternative evidence for one exact download rendition. Validate
        // every admission-relevant identity/authority field before selecting any row so provider
        // order cannot turn contradictory evidence into an authorization. Different-quality
        // parent/child rows intentionally remain independent.
        val sameTierEvidence = buildList {
            matchingTop?.let(::add)
            addAll(exactChildren)
        }
        val ambiguousSameTierEvidence = quality == AudioQuality.Standard && sameTierEvidence.any {
            it.hash?.trim()?.lowercase()?.takeIf(HASH::matches) == null
        }
        val admissionEvidence = if (quality == AudioQuality.Standard) {
            sameTierEvidence.filter {
                it.hash?.trim()?.lowercase()?.takeIf(HASH::matches) == normalizedTarget
            }
        } else {
            sameTierEvidence
        }
        row = admissionEvidence.firstOrNull()
        val conflicting = admissionEvidence
            .map { it.downloadAdmissionSignature() }
            .distinct()
            .size > 1
        if (row == null || conflicting || ambiguousSameTierEvidence) {
            if (BuildConfig.DEBUG) {
                diagnostic?.let {
                    FourIssuePadDiagnostics.downloadQualityMismatch(
                        queryId = it.queryId,
                        tierIndex = it.tierIndex,
                        quality = quality,
                        diagnostic = downloadQualityMismatchDiagnostic(
                            parsed = parsed,
                            exactChildren = exactChildren,
                            sameTierEvidence = sameTierEvidence,
                            targetHash = normalizedTarget,
                            rowMissing = sameTierEvidence.isEmpty(),
                        ),
                    )
                }
            }
            return finish(
                if (sameTierEvidence.isEmpty()) PrivilegeResult.Absent else PrivilegeResult.Failure(RemoteDataError.InvalidResponse),
                DownloadPadParseOutcome.QUALITY_MISMATCH,
                providerStatus = parsed.providerStatus,
                providerErrorCode = parsed.providerErrorCode,
            )
        }
        val renditionHash = row.hash?.trim()?.lowercase()?.takeIf(HASH::matches)
            ?: return finish(
                PrivilegeResult.Failure(RemoteDataError.InvalidResponse),
                DownloadPadParseOutcome.RENDITION_HASH_INVALID,
                providerStatus = parsed.providerStatus,
                providerErrorCode = parsed.providerErrorCode,
            )
        if (quality == AudioQuality.Standard && renditionHash != normalizedTarget) {
            return finish(
                PrivilegeResult.Failure(RemoteDataError.InvalidResponse),
                DownloadPadParseOutcome.RENDITION_HASH_INVALID,
                providerStatus = parsed.providerStatus,
                providerErrorCode = parsed.providerErrorCode,
            )
        }
        if (row.quality != quality) {
            return finish(
                PrivilegeResult.Failure(RemoteDataError.InvalidResponse),
                DownloadPadParseOutcome.QUALITY_MISMATCH,
                providerStatus = parsed.providerStatus,
                providerErrorCode = parsed.providerErrorCode,
            )
        }
        LiteCdCampaignDiagnostics.downloadPrivilegeTuple(
            quality = quality,
            status = row.status,
            privilege = row.privilege,
            failProcess = row.failProcess,
            payType = row.payType,
        )
        val capability = DownloadQualityCapability(
            quality = quality,
            providerRenditionHash = renditionHash,
            access = row.downloadAccess(quality),
        )
        if (!isCurrentContext(context)) {
            return finish(
                PrivilegeResult.Failure(RemoteDataError.AuthRequired),
                DownloadPadParseOutcome.NO_CURRENT_CONTEXT,
                providerStatus = parsed.providerStatus,
                providerErrorCode = parsed.providerErrorCode,
                access = capability.access,
                currentness = "STALE",
            )
        }
        return finish(
            PrivilegeResult.Success(PrivilegeSelection(capability, row)),
            DownloadPadParseOutcome.SUCCESS,
            providerStatus = parsed.providerStatus,
            providerErrorCode = parsed.providerErrorCode,
            access = capability.access,
        )
    }

    private suspend fun finishAdmission(
        context: AuthenticatedRequestContext,
        request: DownloadRequestIdentity,
        privilege: PrivilegeSelection,
        knownAlbumId: String?,
        canonicalBaseHash: String,
        permitStandardCanonicalRebind: Boolean = true,
        provenRebindAlbumAudioId: String? = null,
    ): LiteDownloadAdmission {
        if (privilege.capability.access != DownloadAccess.ExactSourceCandidate &&
            privilege.capability.access != DownloadAccess.Unresolved
        ) {
            return finishAdmissionResolved(
                context,
                request,
                privilege,
                knownAlbumId,
                canonicalBaseHash,
                permitStandardCanonicalRebind,
                provenRebindAlbumAudioId,
            )
        }

        val freeProbe = finishAdmissionResolved(
            context,
            request,
            privilege.copy(capability = privilege.capability.copy(access = DownloadAccess.Free)),
            knownAlbumId,
            canonicalBaseHash,
            permitStandardCanonicalRebind,
            provenRebindAlbumAudioId,
            candidateFreeProbe = true,
        )
        if (freeProbe is LiteDownloadAdmission.Accepted) {
            LiteCdCampaignDiagnostics.downloadCandidateResolution(request.requestedQuality, "FREE_SOURCE")
            return freeProbe
        }
        val freeFailure = (freeProbe as LiteDownloadAdmission.Rejected).failure
        if (!freeFailure.allowsProtectedCandidateRetry()) {
            LiteCdCampaignDiagnostics.downloadCandidateResolution(request.requestedQuality, "REJECTED")
            return freeProbe
        }

        LiteCdCampaignDiagnostics.downloadCandidateResolution(request.requestedQuality, "ESCALATE_PROTECTED")
        val protected = finishAdmissionResolved(
            context,
            request,
            privilege.copy(capability = privilege.capability.copy(access = DownloadAccess.VipRequired)),
            knownAlbumId,
            canonicalBaseHash,
            permitStandardCanonicalRebind,
            provenRebindAlbumAudioId,
        )
        LiteCdCampaignDiagnostics.downloadCandidateResolution(
            request.requestedQuality,
            if (protected is LiteDownloadAdmission.Accepted) "PROTECTED_SOURCE" else "REJECTED",
        )
        return protected
    }

    // A generic ProviderFailure also represents HTTP 5xx and ordinary business errors;
    // neither is evidence that the current exact rendition needs a paid download.
    private fun DownloadSourceFailure.allowsProtectedCandidateRetry(): Boolean =
        this is DownloadSourceFailure.AccessRestricted && access == DownloadAccess.VipRequired

    private suspend fun finishAdmissionResolved(
        context: AuthenticatedRequestContext,
        request: DownloadRequestIdentity,
        privilege: PrivilegeSelection,
        knownAlbumId: String?,
        canonicalBaseHash: String,
        permitStandardCanonicalRebind: Boolean = true,
        provenRebindAlbumAudioId: String? = null,
        candidateFreeProbe: Boolean = false,
    ): LiteDownloadAdmission {
        currentCoroutineContext().ensureActive()
        if (!isCurrentContext(context)) return staleAdmission()
        if (request.backendProvenance != KugouBackendProvenance.Known(KugouBackend.LITE) ||
            privilege.capability.quality != request.requestedQuality ||
            !privilege.capability.providerRenditionHash.equals(request.providerContentKey, ignoreCase = true)
        ) return reject("Lite Download privilege does not bind the exact requested rendition.")

        val access = privilege.capability.access
        val entitlement = when (access) {
            DownloadAccess.Free -> null
            DownloadAccess.VipRequired -> {
                val response = executeCurrent(context, liteVipEntitlementRequest()) ?: return staleAdmission()
                LiteCdCampaignDiagnostics.downloadEntitlementHttp(response.statusCode)
                LiteCdCampaignDiagnostics.downloadProof(
                    "ENTITLEMENT_HTTP", if (response.statusCode in 200..299) "SUCCESS" else "FAILURE",
                )
                val entitlementError = responseError(response)
                if (entitlementError != null) {
                    if (entitlementError == RemoteDataError.AuthRequired) {
                        return LiteDownloadAdmission.Rejected(entitlementError.toDownloadFailure())
                    }
                    null
                } else {
                    when (val entitlementResult = entitlementParser.parse(
                        response.body,
                        context.accountIdentity,
                        context.sessionGeneration,
                    )) {
                        is LiteVipEntitlementParseResult.Success -> {
                            LiteCdCampaignDiagnostics.downloadProof("ENTITLEMENT_PARSE", "SUCCESS")
                            if (!isCurrentContext(context)) return staleAdmission()
                            val candidateEntitlement = entitlementResult.entitlement
                            if (candidateEntitlement.accountIdentity != context.accountIdentity ||
                                candidateEntitlement.sessionGeneration != context.sessionGeneration
                            ) {
                                return staleAdmission()
                            }
                            candidateEntitlement
                        }
                        is LiteVipEntitlementParseResult.ProviderFailure,
                        LiteVipEntitlementParseResult.InvalidResponse -> null
                    }
                }
            }
            else -> return LiteDownloadAdmission.Rejected(DownloadSourceFailure.AccessRestricted(access))
        }

        LiteCdCampaignDiagnostics.downloadProof(
            "CONTENT_GRANT",
            when (privilege.evidence.grant) {
                LiteVipContentGrantEvidence.Incomplete -> "INVALID"
                null -> "MISSING"
                else -> "SUCCESS"
            },
        )
        if (privilege.evidence.grant == LiteVipContentGrantEvidence.Incomplete) {
            return reject("Lite Download privilege exposed an incomplete content grant.")
        }

        val albumAudioId: String
        val albumId: String?
        if (request.nativeAlbum != null) {
            albumAudioId = request.nativeAlbum.albumAudioId.toString()
            albumId = request.nativeAlbum.albumId?.toString()
        } else {
            val ref = request.songRef?.takeIf {
                it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song
            } ?: return reject("Lite Download canonical Song identity is missing.")
            val response = executeCurrent(context, liteVipIdentityRequest(ref.nativeId)) ?: return staleAdmission()
            responseError(response)?.let { return LiteDownloadAdmission.Rejected(it.toDownloadFailure()) }
            val normalizedBaseHash = canonicalBaseHash.trim().lowercase()
                .takeIf(HASH::matches)
                ?: return reject("Lite Download canonical Standard hash is invalid.")
            val lookup = KugouAudioIdentityLookup(
                mixSongId = ref.nativeId,
                expectedStandardHash = normalizedBaseHash,
                knownAlbumId = knownAlbumId,
                expectedQualityHashes = mapOf(request.requestedQuality to request.providerContentKey),
                strictQualityHashes = true,
                requiredQuality = request.requestedQuality,
            )
            val parsed = when (val identityResult = identityParser.parseDetailed(response.body, lookup)) {
                is KugouAudioIdentityParseResult.Success -> {
                    LiteCdCampaignDiagnostics.downloadProof("IDENTITY_HYDRATION", "SUCCESS")
                    identityResult.value
                }
                is KugouAudioIdentityParseResult.Failure -> {
                    LiteCdCampaignDiagnostics.downloadProof("IDENTITY_HYDRATION", "FAILURE")
                    if (permitStandardCanonicalRebind &&
                        request.requestedQuality == AudioQuality.Standard &&
                        identityResult.reason == KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT
                    ) {
                        LiteCdCampaignDiagnostics.downloadProof("CANONICAL_REBIND", "PERMITTED")
                        val independent = identityParser.parseDetailed(
                            response.body,
                            lookup.copy(
                                expectedStandardHash = null,
                                expectedQualityHashes = emptyMap(),
                                strictQualityHashes = false,
                                requiredQuality = AudioQuality.Standard,
                            ),
                        ) as? KugouAudioIdentityParseResult.Success
                        val verified = independent?.value
                        val freshBase = verified?.observedQualityHashes?.get(AudioQuality.Standard)
                            ?.trim()?.lowercase()?.takeIf(HASH::matches)
                            ?.takeIf { it != normalizedBaseHash }
                        val albumContinuous = knownAlbumId == null ||
                            (verified?.albumId != null && verified.albumId == knownAlbumId)
                        val preRequeryCurrent = isCurrentContext(context)
                        if (freshBase != null && albumContinuous &&
                            preRequeryCurrent
                        ) {
                            // The old privilege row is bound to the stale Standard hash that just
                            // failed canonical identity validation. Its AlbumAudioID may therefore
                            // be stale as well and must not preblock the fresh Provider requery.
                            // Safety is re-established below by requiring the fresh privilege to
                            // bind the fresh hash and its AlbumAudioID to match canonical identity.
                            val freshPrivilege = when (val refreshed = fetchPrivilege(
                                context = context,
                                targetHash = freshBase,
                                albumId = verified?.albumId ?: knownAlbumId,
                                quality = AudioQuality.Standard,
                            )) {
                                is PrivilegeResult.Success -> refreshed.selection
                                else -> null
                            }
                            val freshAaiContinuous = freshPrivilege?.evidence?.albumAudioId == null ||
                                freshPrivilege?.evidence?.albumAudioId == verified?.albumAudioId
                            val postRequeryCurrent = isCurrentContext(context)
                            val freshHashBound =
                                freshPrivilege?.capability?.providerRenditionHash == freshBase
                            val freshAccessProviderFirstEligible =
                                freshPrivilege?.capability?.access in setOf(
                                    DownloadAccess.Free,
                                    DownloadAccess.VipRequired,
                                    DownloadAccess.ExactSourceCandidate,
                                    DownloadAccess.Unresolved,
                                )
                            val freshGrantUsable =
                                freshPrivilege?.evidence?.grant != LiteVipContentGrantEvidence.Incomplete
                            if (freshPrivilege != null &&
                                freshHashBound &&
                                freshAccessProviderFirstEligible &&
                                freshGrantUsable &&
                                freshAaiContinuous &&
                                postRequeryCurrent
                            ) {
                                // Canonical rebind proves only the current exact Standard identity/hash.
                                // Unresolved/candidate privilege is not a grant: finishAdmission() must
                                // still probe the exact Free source first, and only an explicit
                                // Provider VipRequired denial may escalate to protected authorization.
                                return finishAdmission(
                                    context = context,
                                    request = DownloadRequestIdentity(
                                        songRef = request.songRef,
                                        requestedQuality = request.requestedQuality,
                                        providerContentKey = freshBase,
                                        nativeAlbum = request.nativeAlbum,
                                        backendProvenance = request.backendProvenance,
                                        canonicalBaseContentKey = freshBase,
                                    ),
                                    privilege = freshPrivilege,
                                    knownAlbumId = verified?.albumId ?: knownAlbumId,
                                    canonicalBaseHash = freshBase,
                                    permitStandardCanonicalRebind = false,
                                    provenRebindAlbumAudioId = verified?.albumAudioId,
                                )
                            }
                        }
                        LiteCdCampaignDiagnostics.downloadProof("CANONICAL_REBIND", "FAILURE")
                    }
                    return reject("Lite Download AlbumAudioID hydration failed: " + identityResult.reason + ".")
                }
            }
            if (!isCurrentContext(context)) return staleAdmission()
            if (provenRebindAlbumAudioId != null && parsed.albumAudioId != provenRebindAlbumAudioId) {
                return reject("Lite Download second hydration changed proven AlbumAudioID.")
            }
            albumAudioId = parsed.albumAudioId
            albumId = parsed.albumId ?: knownAlbumId
        }
        if (privilege.evidence.albumAudioId != null && privilege.evidence.albumAudioId != albumAudioId) {
            return reject("Lite Download privilege AlbumAudioID conflicts with canonical identity.")
        }

        val sourceGrant = privilege.evidence.grant?.toWireOrNull()

        val sourceResponse = executeCurrent(
            context,
            liteDownloadSourceRequest(
                LiteDownloadSourceLogical(
                    albumAudioId = albumAudioId,
                    albumId = albumId,
                    fileHash = request.providerContentKey,
                    quality = request.requestedQuality,
                    vipType = entitlement?.providerVipType ?: 0,
                    grant = sourceGrant,
                ),
            ),
        ) ?: return staleAdmission()
        LiteCdCampaignDiagnostics.downloadProof(
            "SOURCE_HTTP", if (sourceResponse.statusCode in 200..299) "SUCCESS" else "FAILURE",
        )
        responseError(sourceResponse)?.let { return LiteDownloadAdmission.Rejected(it.toDownloadFailure()) }

        var source = when (val sourceResult = sourceParser.parse(sourceResponse.body)) {
            is LiteChargedSourceParseResult.Success -> {
                LiteCdCampaignDiagnostics.downloadProof("SOURCE_PARSE", "SUCCESS")
                sourceResult.evidence
            }
            LiteChargedSourceParseResult.InvalidResponse -> {
                LiteCdCampaignDiagnostics.downloadProof("SOURCE_PARSE", "FAILURE")
                return reject("Invalid Lite Download source response.")
            }
        }
        var neutral = when (val sourceResult = downloadSourceParser.parse(sourceResponse.body)) {
            is RemoteDataResult.Success -> sourceResult.value
            is RemoteDataResult.Failure -> return LiteDownloadAdmission.Rejected(sourceResult.error.toDownloadFailure())
        }
        if (!isCurrentContext(context)) return staleAdmission()
        if (source.status != 1 || listOfNotNull(source.errcode, source.errorCode).any { it != 0 }) {
            LiteCdCampaignDiagnostics.downloadSourceBusiness(
                source.status, listOfNotNull(source.errcode, source.errorCode),
            )
            LiteCdCampaignDiagnostics.downloadProof("SOURCE_BUSINESS", "FAILURE")
            // Only a closed, source-level rights response from the *candidate Free probe*
            // may request protected-source verification. A nonzero business code, arbitrary
            // ProviderFailure, HTTP 5xx or transport failure must not become VIP_REQUIRED.
            val sourceCodes = listOfNotNull(source.errcode, source.errorCode)
            val providerSignalsProtectedSource = sourceCodes.all { it == 0 } &&
                (source.status == 3 ||
                    (source.status == 2 && source.failProcess.toSet() == setOf("pkg", "buy")))
            if (candidateFreeProbe && providerSignalsProtectedSource) {
                return LiteDownloadAdmission.Rejected(
                    DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired),
                )
            }
            if (access == DownloadAccess.VipRequired && sourceGrant == null) {
                /*
                 * R3.1 leaves a narrow fallback only after a real Provider-native Download failure.
                 * The official Download chain may source auth/module/open_time from song/download
                 * TrackerInfo even when privilege omits tracker_info. Hydrate that read-only grant
                 * against the exact selected rendition, then retry the exact Download source once.
                 */
                val userVerify = executeCurrent(context, liteVipShortUserVerifyRequest())
                    ?: return staleAdmission()
                responseError(userVerify)?.let {
                    LiteCdCampaignDiagnostics.downloadProof("CONTENT_GRANT_HYDRATION", "FAILURE")
                    return LiteDownloadAdmission.Rejected(it.toDownloadFailure())
                }
                val userAuthorization = parseLiteVipUserAuthorization(
                    userVerify.body,
                    context.accountIdentity.nativeUserId,
                ) ?: run {
                    LiteCdCampaignDiagnostics.downloadProof("CONTENT_GRANT_HYDRATION", "FAILURE")
                    return reject("Lite Download user authorization response is invalid.")
                }
                if (!isCurrentContext(context)) return staleAdmission()
                val songAuthorization = executeCurrent(
                    context,
                    liteVipShortSongAuthRequest(
                        albumAudioId,
                        request.providerContentKey,
                        userAuthorization,
                    ),
                ) ?: return staleAdmission()
                responseError(songAuthorization)?.let {
                    LiteCdCampaignDiagnostics.downloadProof("CONTENT_GRANT_HYDRATION", "FAILURE")
                    return LiteDownloadAdmission.Rejected(it.toDownloadFailure())
                }
                val hydratedGrant = when (
                    val authResult = parseLiteVipSongAuthorizationResult(
                        songAuthorization.body,
                        context.accountIdentity.nativeUserId,
                        albumAudioId,
                        request.providerContentKey,
                    )
                ) {
                    is LiteVipSongAuthorizationParseResult.Success -> authResult.grant
                    LiteVipSongAuthorizationParseResult.MissingGrant -> {
                        LiteCdCampaignDiagnostics.downloadProof("CONTENT_GRANT_HYDRATION", "FAILURE")
                        return LiteDownloadAdmission.Rejected(
                            DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired),
                        )
                    }
                    LiteVipSongAuthorizationParseResult.InvalidResponse -> {
                        LiteCdCampaignDiagnostics.downloadProof("CONTENT_GRANT_HYDRATION", "FAILURE")
                        return reject("Lite Download song authorization response is invalid.")
                    }
                }
                if (!isCurrentContext(context)) return staleAdmission()
                LiteCdCampaignDiagnostics.downloadProof("CONTENT_GRANT_HYDRATION", "SUCCESS")
                val retryResponse = executeCurrent(
                    context,
                    liteDownloadSourceRequest(
                        LiteDownloadSourceLogical(
                            albumAudioId = albumAudioId,
                            albumId = albumId,
                            fileHash = request.providerContentKey,
                            quality = request.requestedQuality,
                            vipType = entitlement?.providerVipType ?: 0,
                            grant = LiteVipContentGrantWire.Auth(
                                hydratedGrant.auth,
                                KugouLiteVipShortPathResolver.SHORT_MODULE_ID,
                                hydratedGrant.openTime,
                            ),
                        ),
                    ),
                ) ?: return staleAdmission()
                LiteCdCampaignDiagnostics.downloadProof(
                    "SOURCE_HTTP", if (retryResponse.statusCode in 200..299) "SUCCESS" else "FAILURE",
                )
                responseError(retryResponse)?.let {
                    return LiteDownloadAdmission.Rejected(it.toDownloadFailure())
                }
                source = when (val retryResult = sourceParser.parse(retryResponse.body)) {
                    is LiteChargedSourceParseResult.Success -> {
                        LiteCdCampaignDiagnostics.downloadProof("SOURCE_PARSE", "SUCCESS")
                        retryResult.evidence
                    }
                    LiteChargedSourceParseResult.InvalidResponse -> {
                        LiteCdCampaignDiagnostics.downloadProof("SOURCE_PARSE", "FAILURE")
                        return reject("Invalid Lite Download source response after content authorization.")
                    }
                }
                neutral = when (val retryResult = downloadSourceParser.parse(retryResponse.body)) {
                    is RemoteDataResult.Success -> retryResult.value
                    is RemoteDataResult.Failure ->
                        return LiteDownloadAdmission.Rejected(retryResult.error.toDownloadFailure())
                }
                if (!isCurrentContext(context)) return staleAdmission()
            }
            val finalSourceCodes = listOfNotNull(source.errcode, source.errorCode)
            val isRightsDenial =
                source.status == 2 ||
                    35002 in finalSourceCodes ||
                    source.failProcess.isNotEmpty() ||
                    source.hasHashOffset
            if (source.status != 1 || finalSourceCodes.any { it != 0 }) {
                LiteCdCampaignDiagnostics.downloadSourceBusiness(source.status, finalSourceCodes)
                LiteCdCampaignDiagnostics.downloadProof("SOURCE_BUSINESS", "FAILURE")
                return LiteDownloadAdmission.Rejected(
                    if (isRightsDenial) {
                        DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)
                    } else {
                        DownloadSourceFailure.ProviderFailure(
                            source.error ?: "Lite Download source rejected by Provider.",
                        )
                    },
                )
            }
        }
        LiteCdCampaignDiagnostics.downloadProof("SOURCE_BUSINESS", "SUCCESS")
        if (source.failProcess.isNotEmpty() || source.hasHashOffset) {
            return LiteDownloadAdmission.Rejected(
                DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired),
            )
        }
        val returnedHash = source.returnedHash?.trim()?.lowercase()?.takeIf(HASH::matches)
            ?: return reject("Lite Download source omitted the exact rendition hash.")
        if (!returnedHash.equals(request.providerContentKey, ignoreCase = true)) {
            LiteCdCampaignDiagnostics.downloadProof("SOURCE_IDENTITY", "FAILURE")
            return reject("Lite Download source returned a different rendition hash.")
        }
        source.standardHash?.let { returnedBaseHash ->
            if (!returnedBaseHash.equals(canonicalBaseHash, ignoreCase = true)) {
                LiteCdCampaignDiagnostics.downloadProof("SOURCE_IDENTITY", "FAILURE")
                return reject("Lite Download source Standard hash conflicts with canonical Song identity.")
            }
        }
        LiteCdCampaignDiagnostics.downloadProof("SOURCE_IDENTITY", "SUCCESS")
        val rawQualityMarker = neutral.qualityMarker?.trim()?.lowercase()
        val declaredQuality = downloadProviderQuality(rawQualityMarker)
        if (rawQualityMarker?.takeIf { it.isNotEmpty() && it != "0" } != null &&
            declaredQuality != request.requestedQuality
        ) {
            LiteCdCampaignDiagnostics.downloadProof("SOURCE_QUALITY", "FAILURE")
            return reject("Lite Download source returned a different quality marker.")
        }
        LiteCdCampaignDiagnostics.downloadProof("SOURCE_QUALITY", "SUCCESS")

        val urls = (source.urls + source.backupUrls)
            .distinct()
            .filter { it.isSafeLiteVipChargedMediaUri() }
        if (urls.isEmpty()) {
            LiteCdCampaignDiagnostics.downloadProof("SOURCE_URI", "FAILURE")
            return reject("Lite Download source URI is missing or rejected.")
        }
        LiteCdCampaignDiagnostics.downloadProof("SOURCE_URI", "SUCCESS")

        val extension = source.extName?.trim()?.lowercase()?.removePrefix(".")
            ?.takeIf(String::isNotEmpty)
            ?: inferLiteDownloadExtension(urls)
            ?: ""
        val container = when (extension) {
            "mp3" -> DownloadContainerFamily.Mp3
            "flac" -> DownloadContainerFamily.Flac
            in setOf("m4a", "aac", "ogg", "oga", "opus", "wav", "wma") -> DownloadContainerFamily.ProviderOriginal
            else -> DownloadContainerFamily.Unknown
        }
        LiteCdCampaignDiagnostics.downloadProof("SOURCE_CONTAINER", "SUCCESS")
        if (!isCurrentContext(context)) return staleAdmission()

        val descriptor = DownloadSourceDescriptor(
            requestIdentity = request,
            requestedQuality = request.requestedQuality,
            resolvedQuality = request.requestedQuality,
            providerRenditionHash = returnedHash,
            containerFamily = container,
            extension = extension,
            bitrate = source.bitRate,
            expectedFileSize = source.fileSize,
            durationMs = source.timeLengthSeconds?.let { seconds ->
                if (seconds > Long.MAX_VALUE / 1_000L) Long.MAX_VALUE else seconds * 1_000L
            },
            sourceCandidates = urls,
            providerFallback = false,
            authorityScope = DownloadSourceAuthorityScope.CurrentAccountSession,
            transferSessionCurrent = { isCurrentContext(context) },
            transferSessionLease = sideEffectLease?.invoke(context),
        )
        return LiteDownloadAdmission.Accepted(
            descriptor = descriptor,
            access = access,
            albumAudioId = albumAudioId,
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
        )
    }

    private fun currentContext(): AuthenticatedRequestContext? {
        val context = (availability() as? ProductionMediaAuthAvailability.Available)?.context ?: return null
        return context.takeIf(::isCurrentContext)
    }

    private fun isCurrentContext(context: AuthenticatedRequestContext): Boolean =
        context.sessionNamespace == KugouSessionNamespace.LITE &&
            context.sessionGeneration.namespace == KugouSessionNamespace.LITE &&
            isCurrent(context)

    private suspend fun executeCurrent(
        context: AuthenticatedRequestContext,
        request: AuthenticatedRequest,
    ): AuthenticatedResponse? {
        if (!isCurrentContext(context)) return null
        val response = context.executor.execute(request)
        if (!isCurrentContext(context)) return null
        return response
    }

    private fun responseError(response: AuthenticatedResponse): RemoteDataError? = when {
        response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> RemoteDataError.AuthRequired
        response.statusCode == 401 -> RemoteDataError.AuthRequired
        response.statusCode == 403 -> RemoteDataError.AccessDenied
        response.statusCode == 404 -> RemoteDataError.NotFound
        response.statusCode == 429 -> RemoteDataError.RateLimited
        response.statusCode == 599 && response.body.contains("Timeout", ignoreCase = true) -> RemoteDataError.Timeout
        response.statusCode == 599 -> RemoteDataError.Network
        response.statusCode !in 200..299 -> RemoteDataError.ProviderFailure(response.statusCode, null)
        else -> null
    }

    private fun LitePrivilegeRenditionEvidence.downloadAccess(quality: AudioQuality): DownloadAccess = when {
        status == null || privilege == null || failProcess == null || payType == null -> DownloadAccess.Unresolved
        status == 1 && privilege == 0 && failProcess == 0 && payType == 0 -> DownloadAccess.Free
        status == 0 && privilege == 10 && failProcess == 4 && payType == 3 -> DownloadAccess.VipRequired
        // R7 physical evidence: this exact Standard tuple is protected and succeeds only
        // after current-account entitlement + exact source authorization.
        quality == AudioQuality.Standard &&
            status == 0 && privilege == 8 && failProcess == 4 && payType == 3 ->
            DownloadAccess.VipRequired
        // Official Concept fee logic treats fail_process/pay_type as bit fields: bit 4 on
        // fail_process plus bit 1 on pay_type enters fee handling. That metadata identifies
        // a protected/ambiguous candidate, not whether this exact rendition is free or VIP.
        // Preserve the exact rendition as selectable; submit-time exact source is probed
        // first without VIP and only a provider rights denial may escalate to real entitlement.
        status == 0 && privilege > 0 &&
            (failProcess and 4) != 0 && (payType and 1) != 0 ->
            DownloadAccess.ExactSourceCandidate
        else -> DownloadAccess.Unresolved
    }

    private fun LitePrivilegeRenditionEvidence.downloadAdmissionSignature(): DownloadAdmissionSignature =
        DownloadAdmissionSignature(
            normalizedHash = hash?.trim()?.lowercase(),
            albumAudioId = albumAudioId,
            grant = grant,
            status = status,
            privilege = privilege,
            failProcess = failProcess,
            payType = payType,
        )

    private fun downloadQualityMismatchDiagnostic(
        parsed: com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LitePrivilegeEvidence,
        exactChildren: List<LitePrivilegeRenditionEvidence>,
        sameTierEvidence: List<LitePrivilegeRenditionEvidence>,
        targetHash: String,
        rowMissing: Boolean,
    ): DownloadQualityMismatchDiagnostic {
        val targetRows = sameTierEvidence.filter {
            it.hash?.trim()?.lowercase()?.takeIf(HASH::matches) == targetHash
        }
        val wholeTierConflicting = sameTierEvidence
            .map { it.downloadAdmissionSignature() }
            .distinct()
            .size > 1
        return DownloadQualityMismatchDiagnostic(
            subtype = if (rowMissing) DownloadMismatchSubtype.NO_EXACT_TIER else DownloadMismatchSubtype.SAME_TIER_SIGNATURE_CONFLICT,
            topQualityCategory = parsed.top.quality.toDownloadTopQualityCategory(),
            topProviderLevelCategory = parsed.top.level.toDownloadProviderLevelCategory(),
            exactChildCount = exactChildren.size,
            sameTierRowCount = sameTierEvidence.size,
            distinctProviderLevelCount = sameTierEvidence.mapNotNull { it.level }.distinct().size,
            sameTierSignatureMatch = when {
                sameTierEvidence.size < 2 -> DownloadMismatchSignatureMatch.NOT_COMPARABLE
                wholeTierConflicting -> DownloadMismatchSignatureMatch.FALSE
                else -> DownloadMismatchSignatureMatch.TRUE
            },
            hashRelation = sameTierEvidence.closedRelation { it.hash?.trim()?.lowercase() },
            albumAudioIdRelation = sameTierEvidence.closedRelation { it.albumAudioId },
            contentGrantRelation = sameTierEvidence.closedRelation { it.grant },
            rawPrivilegeTupleRelation = sameTierEvidence.closedRelation {
                val status = it.status ?: return@closedRelation null
                val privilege = it.privilege ?: return@closedRelation null
                val failProcess = it.failProcess ?: return@closedRelation null
                val payType = it.payType ?: return@closedRelation null
                RawPrivilegeTuple(status, privilege, failProcess, payType)
            },
            sameTierTargetHashMatchCount = targetRows.size,
            topHashVsTarget = parsed.top.hash.targetHashRelation(targetHash),
            targetRowsAlbumAudioIdRelation = targetRows.closedTargetRelation { it.albumAudioId },
            targetRowsContentGrantRelation = targetRows.closedTargetRelation { it.grant },
            targetRowsRawPrivilegeTupleRelation = targetRows.closedTargetRelation {
                val status = it.status ?: return@closedTargetRelation null
                val privilege = it.privilege ?: return@closedTargetRelation null
                val failProcess = it.failProcess ?: return@closedTargetRelation null
                val payType = it.payType ?: return@closedTargetRelation null
                RawPrivilegeTuple(status, privilege, failProcess, payType)
            },
        )
    }

    private fun AudioQuality?.toDownloadTopQualityCategory(): DownloadTopQualityCategory = when (this) {
        AudioQuality.Standard -> DownloadTopQualityCategory.STANDARD
        AudioQuality.HighQuality -> DownloadTopQualityCategory.HQ
        AudioQuality.SuperQuality -> DownloadTopQualityCategory.SQ
        AudioQuality.HiRes -> DownloadTopQualityCategory.HIRES
        AudioQuality.Unknown, null -> DownloadTopQualityCategory.MISSING
    }

    private fun Int?.toDownloadProviderLevelCategory(): DownloadProviderLevelCategory = when (this) {
        1 -> DownloadProviderLevelCategory.STANDARD_LEVEL_1
        2 -> DownloadProviderLevelCategory.STANDARD_LEVEL_2
        4 -> DownloadProviderLevelCategory.HQ_LEVEL_4
        5 -> DownloadProviderLevelCategory.SQ_LEVEL_5
        6 -> DownloadProviderLevelCategory.HIRES_LEVEL_6
        null -> DownloadProviderLevelCategory.MISSING
        else -> DownloadProviderLevelCategory.OTHER
    }

    private inline fun <T> List<LitePrivilegeRenditionEvidence>.closedRelation(
        value: (LitePrivilegeRenditionEvidence) -> T?,
    ): DownloadMismatchRelation {
        if (size < 2) return DownloadMismatchRelation.MISSING
        val values = map(value)
        if (values.any { it == null }) return DownloadMismatchRelation.MISSING
        return if (values.distinct().size == 1) {
            DownloadMismatchRelation.SAME
        } else {
            DownloadMismatchRelation.DIFFERENT
        }
    }

    private inline fun <T> List<LitePrivilegeRenditionEvidence>.closedTargetRelation(
        value: (LitePrivilegeRenditionEvidence) -> T?,
    ): DownloadMismatchRelation {
        if (isEmpty()) return DownloadMismatchRelation.MISSING
        val values = map(value)
        if (values.any { it == null }) return DownloadMismatchRelation.MISSING
        return if (values.distinct().size == 1) DownloadMismatchRelation.SAME else DownloadMismatchRelation.DIFFERENT
    }

    private fun String?.targetHashRelation(targetHash: String): DownloadMismatchRelation {
        val normalized = this?.trim()?.lowercase()?.takeIf(HASH::matches)
            ?: return DownloadMismatchRelation.MISSING
        return if (normalized == targetHash) DownloadMismatchRelation.SAME else DownloadMismatchRelation.DIFFERENT
    }

    private data class DownloadAdmissionSignature(
        val normalizedHash: String?,
        val albumAudioId: String?,
        val grant: LiteVipContentGrantEvidence?,
        val status: Int?,
        val privilege: Int?,
        val failProcess: Int?,
        val payType: Int?,
    )

    private data class RawPrivilegeTuple(
        val status: Int,
        val privilege: Int,
        val failProcess: Int,
        val payType: Int,
    )

    private fun RemoteDataError.toDownloadFailure(): DownloadSourceFailure = when (this) {
        RemoteDataError.AuthRequired -> DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)
        RemoteDataError.AccessDenied -> DownloadSourceFailure.AccessRestricted(
            DownloadAccess.Unavailable("Provider access denied."),
        )
        RemoteDataError.NotFound -> DownloadSourceFailure.SourceMissing
        RemoteDataError.Network,
        RemoteDataError.Timeout,
        RemoteDataError.RateLimited,
        -> DownloadSourceFailure.Transport(this)
        RemoteDataError.InvalidResponse -> DownloadSourceFailure.InvalidResponse
        is RemoteDataError.ProviderFailure -> DownloadSourceFailure.ProviderFailure(
            message ?: "Provider failure " + code,
        )
        is RemoteDataError.Unknown -> DownloadSourceFailure.InvalidSource(detail)
    }

    private fun reject(detail: String): LiteDownloadAdmission =
        LiteDownloadAdmission.Rejected(DownloadSourceFailure.InvalidSource(detail))

    private fun staleAdmission(): LiteDownloadAdmission =
        LiteDownloadAdmission.Rejected(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired))

    private fun stale(): DownloadSourceResult =
        DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired))

    private fun inferLiteDownloadExtension(urls: List<String>): String? {
        val known = setOf("mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "wma")
        urls.forEach { candidate ->
            val path = runCatching { URI(candidate).path }.getOrNull().orEmpty()
            val ext = path.substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
            if (ext in known) return ext
        }
        return null
    }

    private companion object {
        val HASH = Regex("[0-9a-f]{32}")
        val PROVIDER_QUALITIES = listOf(
            AudioQuality.Standard,
            AudioQuality.HighQuality,
            AudioQuality.SuperQuality,
            AudioQuality.HiRes,
        )
    }
}
