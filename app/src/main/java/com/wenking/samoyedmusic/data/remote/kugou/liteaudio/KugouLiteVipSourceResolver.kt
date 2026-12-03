package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityParseResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityInvalidReason
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityResponseParser
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentity
import com.wenking.samoyedmusic.data.remote.kugou.KugouIdentityPresenceCategory
import com.wenking.samoyedmusic.data.remote.kugou.KugouIdentityRelationCategory
import com.wenking.samoyedmusic.data.remote.kugou.emitAudioIdentityDiagnostics
import com.wenking.samoyedmusic.data.remote.kugou.toKugouQuality
import com.wenking.samoyedmusic.data.remote.kugou.normalizedRenditionHash
import com.wenking.samoyedmusic.data.remote.kugou.toDiagnosticReason
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_CHARGED_SOURCE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_ENTITLEMENT_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_IDENTITY_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_PRIVILEGE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteVipChargedSourceLogical
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteVipContentGrantWire
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipChargedSourceRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipEntitlementRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipIdentityRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipPrivilegeRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipShortSongAuthRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipShortUserVerifyRequest
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedContentEvidence
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceResult
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceSource
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackProbe
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPurchaseScope
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecords
import com.wenking.samoyedmusic.diagnostics.PlaybackPrivilegeBackend
import com.wenking.samoyedmusic.diagnostics.privilegeFailProcessTupleCategory
import com.wenking.samoyedmusic.diagnostics.privilegePayTypeCategory
import com.wenking.samoyedmusic.diagnostics.privilegeProviderQualityCategory
import com.wenking.samoyedmusic.diagnostics.privilegeStatusCategory
import com.wenking.samoyedmusic.diagnostics.privilegeValueCategory
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

internal data class LiteVipSourceRequest(
    val playback: RemotePlaybackSourceRequest,
    val qualityIntent: LiteVipQualityIntent = LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK,
    val pageContext: LiteVipPageContext? = null,
    val module: String = "",
    val allowProviderFreeListenAuthorization: Boolean = false,
    val expectedAuthContext: AuthenticatedRequestContext? = null,
) {
    init {
        require(module.none(Char::isISOControl))
    }
}

internal data class LiteVipPageContext(
    val pageId: String,
    val parentPageIds: String,
) {
    init {
        require(pageId.matches(Regex("[1-9][0-9]*")))
        require(parentPageIds.matches(Regex("[0-9]+(?:,[0-9]+)*")))
    }
}

internal data class LiteVipResolvedSource(
    val playable: RemotePlayableSource,
    val requestedQuality: AudioQuality,
    val effectiveQuality: AudioQuality,
    val effectiveRenditionHash: String,
    val resolvedQuality: AudioQuality,
)

internal sealed interface LiteVipSourceFailure {
    data object WrongBackend : LiteVipSourceFailure
    data object InvalidIdentity : LiteVipSourceFailure
    data object Restoring : LiteVipSourceFailure
    data object LoggedOut : LiteVipSourceFailure
    data class ReAuthRequired(val detail: String? = null) : LiteVipSourceFailure
    data object DeviceValidationRequired : LiteVipSourceFailure
    data object Network : LiteVipSourceFailure
    data object Timeout : LiteVipSourceFailure
    data object RateLimited : LiteVipSourceFailure
    data object AccessDenied : LiteVipSourceFailure
    data class TransientAuthFailure(val detail: String? = null) : LiteVipSourceFailure
    data object StaleSession : LiteVipSourceFailure
    data object InsufficientEntitlement : LiteVipSourceFailure
    data object MissingContentAuthorization : LiteVipSourceFailure
    data object UnsupportedPageAuthorization : LiteVipSourceFailure
    data object IdentityHydrationFailed : LiteVipSourceFailure
    data class RenditionIdentityMismatch(val quality: AudioQuality) : LiteVipSourceFailure
    data object SourceUnavailable : LiteVipSourceFailure
    data object MediaUriRejected : LiteVipSourceFailure
    data object InvalidProviderResponse : LiteVipSourceFailure
    data class ProviderFailure(val statusCode: Int?, val detail: String? = null) : LiteVipSourceFailure
}

internal sealed interface LiteVipSourceResult {
    data class Success(val source: LiteVipResolvedSource) : LiteVipSourceResult
    data class Failure(val failure: LiteVipSourceFailure, val automaticRecoveryAllowed: Boolean = false) : LiteVipSourceResult
}

private data class LiteCanonicalRebindProof(
    val albumAudioId: String,
    val context: AuthenticatedRequestContext,
    val albumId: String?,
    val renditionHash: String,
    val quality: AudioQuality,
)

internal interface LiteVipAuthRuntime {
    fun availability(): ProductionMediaAuthAvailability
    fun isCurrent(context: AuthenticatedRequestContext): Boolean
}

private class ProductionLiteVipAuthRuntime(
    private val runtime: ProductionAuthRuntime,
) : LiteVipAuthRuntime {
    override fun availability(): ProductionMediaAuthAvailability = runtime.mediaAuthAvailability()
    override fun isCurrent(context: AuthenticatedRequestContext): Boolean = runtime.isCurrent(context)
}

/**
 * Stage-A production resolver. It is deliberately not installed into PlaybackService yet.
 * Every network dispatch flows through the already generation-bound R51 Lite context executor.
 */
internal class KugouLiteVipSourceResolver(
    private val authRuntime: LiteVipAuthRuntime,
    private val elapsedMs: () -> Long,
    private val entitlementParser: LiteVipEntitlementParser = LiteVipEntitlementParser(),
    private val privilegeParser: LiteVipPrivilegeParser = LiteVipPrivilegeParser(),
    private val identityParser: KugouAudioIdentityResponseParser = KugouAudioIdentityResponseParser(),
    private val sourceParser: LiteChargedSourceParser = LiteChargedSourceParser(),
    private val purchasedPlaybackEvidenceSource: PurchasedPlaybackEvidenceSource? = null,
) {
    suspend fun resolve(request: LiteVipSourceRequest): LiteVipSourceResult = try {
        resolveInternal(request).also { result ->
            if (result is LiteVipSourceResult.Failure) {
                LiteAudioPlaybackDiagnostics.emit(
                    coroutineContext[PlaybackDiagnosticAttempt],
                    LiteAudioPlaybackDiagnostics.Stage.VIP_SOURCE_RESULT,
                    detail = "FAILURE",
                )
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (unexpected: Exception) {
        // Diagnostic only: preserve the caller's existing error conversion and cancellation semantics.
        LiteAudioPlaybackDiagnostics.emit(
            coroutineContext[PlaybackDiagnosticAttempt],
            LiteAudioPlaybackDiagnostics.Stage.VIP_RESOLVER_EXCEPTION,
            detail = "UNKNOWN",
        )
        throw unexpected
    }

    private suspend fun resolveInternal(
        request: LiteVipSourceRequest,
        permitCanonicalRebind: Boolean = true,
        rebindProof: LiteCanonicalRebindProof? = null,
    ): LiteVipSourceResult {
        val diagnosticAttempt = coroutineContext[PlaybackDiagnosticAttempt]
        fun trace(
            stage: LiteAudioPlaybackDiagnostics.Stage,
            detail: String = "NONE",
            httpStatus: Int? = null,
        ) = LiteAudioPlaybackDiagnostics.emit(diagnosticAttempt, stage, detail, httpStatus)
        trace(LiteAudioPlaybackDiagnostics.Stage.VIP_RESOLVER_ENTERED)
        val playback = request.playback
        if (!isQualifiedLiteIdentity(playback)) return failure(LiteVipSourceFailure.WrongBackend)
        if (request.pageContext?.pageId == SPECIAL_PAGE_TICKET_ID) {
            return failure(LiteVipSourceFailure.UnsupportedPageAuthorization)
        }
        val baseHash = playback.fileHash?.trim()?.lowercase()
            ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
            ?: return failure(LiteVipSourceFailure.InvalidIdentity)
        val requestedQuality = playback.requestedQuality ?: AudioQuality.Standard
        if (!requestedQuality.isProviderRequestable) return failure(LiteVipSourceFailure.InvalidIdentity)

        val context = when (val availability = authRuntime.availability()) {
            is ProductionMediaAuthAvailability.Available -> {
                trace(LiteAudioPlaybackDiagnostics.Stage.VIP_AUTH_AVAILABILITY, "AVAILABLE")
                availability.context
            }
            ProductionMediaAuthAvailability.Restoring -> {
                trace(LiteAudioPlaybackDiagnostics.Stage.VIP_AUTH_AVAILABILITY, "RESTORING")
                return failure(LiteVipSourceFailure.Restoring)
            }
            ProductionMediaAuthAvailability.LoggedOut -> {
                trace(LiteAudioPlaybackDiagnostics.Stage.VIP_AUTH_AVAILABILITY, "LOGGED_OUT")
                return failure(LiteVipSourceFailure.LoggedOut)
            }
            is ProductionMediaAuthAvailability.ReAuthRequired -> {
                val sourceFailure =
                    when (availability.error) {
                        is AuthFailure.DeviceValidationRequired ->
                            LiteVipSourceFailure.DeviceValidationRequired
                        AuthFailure.AccessDenied -> LiteVipSourceFailure.AccessDenied
                        else -> LiteVipSourceFailure.ReAuthRequired(availability.error.toString())
                    }
                trace(
                    LiteAudioPlaybackDiagnostics.Stage.VIP_AUTH_AVAILABILITY,
                    diagnosticTransportCategory(sourceFailure, fallback = "REAUTH_REQUIRED"),
                )
                return failure(sourceFailure)
            }
            is ProductionMediaAuthAvailability.TransientFailure -> {
                val sourceFailure =
                    when (availability.error) {
                        AuthFailure.Network -> LiteVipSourceFailure.Network
                        AuthFailure.Timeout -> LiteVipSourceFailure.Timeout
                        AuthFailure.RateLimited -> LiteVipSourceFailure.RateLimited
                        is AuthFailure.ProviderFailure -> LiteVipSourceFailure.ProviderFailure(
                            availability.error.code,
                            availability.error.message,
                        )
                        else -> LiteVipSourceFailure.TransientAuthFailure(availability.error.toString())
                    }
                trace(
                    LiteAudioPlaybackDiagnostics.Stage.VIP_AUTH_AVAILABILITY,
                    diagnosticTransportCategory(sourceFailure, fallback = "TRANSIENT_FAILURE"),
                )
                return failure(sourceFailure)
            }
        }
        request.expectedAuthContext?.let { expected ->
            if (
                context.accountIdentity != expected.accountIdentity ||
                context.sessionGeneration != expected.sessionGeneration ||
                context.sessionNamespace != expected.sessionNamespace
            ) return failure(LiteVipSourceFailure.StaleSession)
        }
        if (context.sessionNamespace != KugouSessionNamespace.LITE ||
            context.sessionGeneration.namespace != KugouSessionNamespace.LITE
        ) {
            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_NAMESPACE_CURRENTNESS, "NAMESPACE_MISMATCH")
            return failure(LiteVipSourceFailure.StaleSession)
        }
        if (!authRuntime.isCurrent(context)) {
            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_NAMESPACE_CURRENTNESS, "NOT_CURRENT")
            return failure(LiteVipSourceFailure.StaleSession)
        }
        if (rebindProof != null &&
            (context.accountIdentity != rebindProof.context.accountIdentity ||
                context.sessionGeneration != rebindProof.context.sessionGeneration ||
                playback.albumId != rebindProof.albumId ||
                requestedQuality != rebindProof.quality ||
                !authRuntime.isCurrent(rebindProof.context))
        ) return failure(LiteVipSourceFailure.StaleSession)
        trace(LiteAudioPlaybackDiagnostics.Stage.VIP_NAMESPACE_CURRENTNESS, "CURRENT")

        val privilegeResponse = executeCurrent(
            context,
            liteVipPrivilegeRequest(baseHash, playback.albumId, 0),
        ) ?: run {
            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_PRIVILEGE_RESULT, "STALE_RESPONSE")
            return failure(LiteVipSourceFailure.StaleSession)
        }
        responseFailure(privilegeResponse)?.let { sourceFailure ->
            trace(
                LiteAudioPlaybackDiagnostics.Stage.VIP_PRIVILEGE_RESULT,
                diagnosticTransportCategory(
                    sourceFailure,
                    fallback = privilegeResponse.failureCategory?.name
                        ?.takeIf { it == "LOCAL_POLICY_REJECT" || it == "PROVIDER_HTTP_ERROR" } ?: "HTTP_ERROR",
                ),
                privilegeResponse.statusCode,
            )
            return failure(sourceFailure, privilegeResponse.automaticRecoveryAllowed)
        }
        val privilege = when (val parsed = privilegeParser.parse(privilegeResponse.body)) {
            is LiteVipPrivilegeParseResult.Success -> parsed.evidence
            is LiteVipPrivilegeParseResult.ProviderFailure -> {
                trace(
                    LiteAudioPlaybackDiagnostics.Stage.VIP_PRIVILEGE_RESULT,
                    "PROVIDER_ERROR",
                    privilegeResponse.statusCode,
                )
                return failure(LiteVipSourceFailure.ProviderFailure(parsed.errorCode ?: parsed.status, parsed.message))
            }
            LiteVipPrivilegeParseResult.InvalidResponse -> {
                if (BuildConfig.DEBUG) {
                    trace(
                        LiteAudioPlaybackDiagnostics.Stage.VIP_PRIVILEGE_PARSE_REASON,
                        privilegeParser.failureReason(privilegeResponse.body).name,
                    )
                }
                trace(
                    LiteAudioPlaybackDiagnostics.Stage.VIP_PRIVILEGE_RESULT,
                    "PARSE_ERROR",
                    privilegeResponse.statusCode,
                )
                return failure(LiteVipSourceFailure.InvalidProviderResponse)
            }
        }
        if (!authRuntime.isCurrent(context)) {
            trace(
                LiteAudioPlaybackDiagnostics.Stage.VIP_PRIVILEGE_RESULT,
                "STALE_RESPONSE",
                privilegeResponse.statusCode,
            )
            return failure(LiteVipSourceFailure.StaleSession)
        }
        if (BuildConfig.DEBUG) {
            coroutineContext[PlaybackDiagnosticAttempt]?.let { attempt ->
                (listOf(privilege.top) + privilege.orderedRelateGoods).forEach { tuple ->
                    PlaybackVipRankDiagnostics.emit(
                        PlaybackDiagnosticRecords.privilegeTuple(
                            attempt = attempt,
                            backend = PlaybackPrivilegeBackend.LITE,
                            quality = privilegeProviderQualityCategory(tuple.quality?.toKugouQuality()),
                            status = privilegeStatusCategory(tuple.status),
                            privilege = privilegeValueCategory(tuple.privilege),
                            failProcess = privilegeFailProcessTupleCategory(tuple.failProcess),
                            payType = privilegePayTypeCategory(tuple.payType),
                        ),
                    )
                }
            }
        }
        trace(
            LiteAudioPlaybackDiagnostics.Stage.VIP_PRIVILEGE_RESULT,
            "SUCCESS",
            privilegeResponse.statusCode,
        )

        val candidateQualities = when {
            request.qualityIntent == LiteVipQualityIntent.EXACT_MANUAL -> listOf(requestedQuality)
            requestedQuality == AudioQuality.HiRes ->
                listOf(AudioQuality.HiRes, AudioQuality.SuperQuality, AudioQuality.HighQuality)
            requestedQuality == AudioQuality.SuperQuality ->
                listOf(AudioQuality.SuperQuality, AudioQuality.HighQuality)
            requestedQuality == AudioQuality.HighQuality -> listOf(AudioQuality.HighQuality)
            requestedQuality == AudioQuality.Standard -> listOf(AudioQuality.Standard)
            else -> emptyList()
        }
        // Privilege describes the candidate's own access before VIP membership is queried.
        val privilegeTopHash = normalizedRenditionHash(privilege.top.hash)
        if (privilegeTopHash != null && privilegeTopHash != baseHash) {
            return failure(LiteVipSourceFailure.InvalidIdentity)
        }
        // Preserve candidates until reached: a free first tier must not suppress
        // entitlement checks for a later VIP tier after quality-local denial.
        var entitlement: LiteAccountEntitlement? = null
        var entitlementChecked = false
        suspend fun observeEntitlement(): LiteVipSourceFailure? {
            if (entitlementChecked) return null
            val response = executeCurrent(context, liteVipEntitlementRequest())
                ?: return LiteVipSourceFailure.StaleSession
            responseFailure(response)?.let { sourceFailure ->
                trace(
                    LiteAudioPlaybackDiagnostics.Stage.VIP_ENTITLEMENT_RESULT,
                    diagnosticTransportCategory(
                        sourceFailure,
                        fallback = response.failureCategory?.name
                            ?.takeIf { it == "LOCAL_POLICY_REJECT" || it == "PROVIDER_HTTP_ERROR" } ?: "HTTP_ERROR",
                    ),
                    response.statusCode,
                )
                entitlementChecked = true
                return when (sourceFailure) {
                    LiteVipSourceFailure.StaleSession,
                    is LiteVipSourceFailure.ReAuthRequired,
                    -> sourceFailure
                    else -> null
                }
            }
            val parsedEntitlement = when (val parsed = entitlementParser.parse(
                response.body, context.accountIdentity, context.sessionGeneration,
            )) {
                is LiteVipEntitlementParseResult.Success -> parsed.entitlement
                is LiteVipEntitlementParseResult.ProviderFailure -> {
                    trace(LiteAudioPlaybackDiagnostics.Stage.VIP_ENTITLEMENT_RESULT, "PROVIDER_ERROR", response.statusCode)
                    entitlementChecked = true
                    return null
                }
                LiteVipEntitlementParseResult.InvalidResponse -> {
                    trace(LiteAudioPlaybackDiagnostics.Stage.VIP_ENTITLEMENT_RESULT, "PARSE_ERROR", response.statusCode)
                    return LiteVipSourceFailure.InvalidProviderResponse
                }
            }
            if (!authRuntime.isCurrent(context) || parsedEntitlement.sessionGeneration != context.sessionGeneration) {
                trace(LiteAudioPlaybackDiagnostics.Stage.VIP_ENTITLEMENT_RESULT, "STALE_RESPONSE", response.statusCode)
                return LiteVipSourceFailure.StaleSession
            }
            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_ENTITLEMENT_RESULT, "SUCCESS", response.statusCode)
            entitlement = parsedEntitlement
            entitlementChecked = true
            return null
        }
        fun selectProviderPlaybackCandidate(quality: AudioQuality): LiteVipSelectedEvidence? =
            privilege.selectLiteVipRenditionEvidence(
                requested = quality,
                intent = LiteVipQualityIntent.EXACT_MANUAL,
                allowUnresolvedProviderAttempt = true,
            ) { it.access == PlaybackAccess.Free }
                ?: privilege.selectLiteVipRenditionEvidence(
                    requested = quality,
                    intent = LiteVipQualityIntent.EXACT_MANUAL,
                    allowUnresolvedProviderAttempt = true,
                ) { it.access == PlaybackAccess.VipRequired }
                ?: privilege.selectLiteVipRenditionEvidence(
                    requested = quality,
                    intent = LiteVipQualityIntent.EXACT_MANUAL,
                    allowUnresolvedProviderAttempt = true,
                ) { it.access == PlaybackAccess.Unresolved }
        val selections = candidateQualities.mapNotNull(::selectProviderPlaybackCandidate)
        val initialSelection = selections.firstOrNull()
            ?: return failure(LiteVipSourceFailure.InsufficientEntitlement)
        val selected = initialSelection.rendition
        if (selected.access == PlaybackAccess.VipRequired ||
            selected.access == PlaybackAccess.Unresolved
        ) {
            observeEntitlement()?.let { return failure(it) }
        }
        val baselinePrimarySelection = selections.firstOrNull()
        val purchasedCandidateMode =
            baselinePrimarySelection == null && purchasedPlaybackEvidenceSource != null
        val primarySelection = baselinePrimarySelection
            ?: selections.firstOrNull { it.rendition.access == PlaybackAccess.VipRequired }
            ?: return failure(LiteVipSourceFailure.InsufficientEntitlement)
        if (baselinePrimarySelection == null && !purchasedCandidateMode) {
            return failure(LiteVipSourceFailure.InsufficientEntitlement)
        }
        trace(LiteAudioPlaybackDiagnostics.Stage.VIP_RENDITION_SELECTION)
        val selectedEvidence = primarySelection.evidence
        if (rebindProof != null &&
            !primarySelection.rendition.hash.equals(rebindProof.renditionHash, ignoreCase = true)
        ) return failure(LiteVipSourceFailure.IdentityHydrationFailed)
        if (selectedEvidence.grant == LiteVipContentGrantEvidence.Incomplete) {
            return failure(LiteVipSourceFailure.MissingContentAuthorization)
        }
        trace(LiteAudioPlaybackDiagnostics.Stage.VIP_CONTENT_GRANT_CLASS)
        // /v2/get_res_privilege/lite is requested with the Standard hash and album_id;
        // Samoyed does not send album_audio_id on that wire. Treat returned album_audio_id
        // as advisory metadata, never as an identity echo that can override the queue-owned
        // provider identity or the canonical identity-hydration result.
        var hydratedIdentity: KugouAudioIdentity? = null
        val albumAudioId = when (val identity = playback.identity) {
            is RemotePlaybackSourceIdentity.KugouProviderNative -> {
                identity.albumAudioId
            }
            is RemotePlaybackSourceIdentity.CanonicalCatalog -> {
                val alreadyKnown = identity.albumAudioId
                if (alreadyKnown != null && !purchasedCandidateMode) {
                    if (!alreadyKnown.matches(Regex("[1-9][0-9]*"))) {
                        return failure(LiteVipSourceFailure.InvalidIdentity)
                    }
                    alreadyKnown
                } else {
                    if (alreadyKnown != null && !alreadyKnown.matches(Regex("[1-9][0-9]*"))) {
                        return failure(LiteVipSourceFailure.InvalidIdentity)
                    }
                    val mixSongId = identity.catalogRef.nativeId
                    trace(LiteAudioPlaybackDiagnostics.Stage.VIP_IDENTITY_HYDRATION)
                    val hydrationResponse = executeCurrent(context, liteVipIdentityRequest(mixSongId))
                        ?: return failure(LiteVipSourceFailure.StaleSession)
                    responseFailure(hydrationResponse)?.let { return failure(it, hydrationResponse.automaticRecoveryAllowed) }
                    val lookup = KugouAudioIdentityLookup(
                        mixSongId = mixSongId,
                        expectedStandardHash = baseHash,
                        knownAlbumId = playback.albumId,
                        // Purchased authority is candidate-local. Hydration here proves the
                        // whole-song anchors only; malformed/mismatched high-tier observations
                        // are retained on KugouAudioIdentity and rejected in the candidate loop.
                        expectedQualityHashes = emptyMap(),
                        strictQualityHashes = false,
                        requiredQuality = null,
                    )
                    val parsedIdentity = identityParser.parseDetailed(hydrationResponse.body, lookup)
                    coroutineContext[PlaybackDiagnosticAttempt]?.let { attempt ->
                        emitAudioIdentityDiagnostics(attempt, parsedIdentity)
                        if (BuildConfig.DEBUG) {
                            val inspection = identityParser.inspectRelations(
                                body = hydrationResponse.body,
                                expectedStandardHash = baseHash,
                                selectedPrivilegeAlbumAudioId = selectedEvidence.albumAudioId,
                                requestedAlbumId = playback.albumId,
                                requestedQuality = requestedQuality,
                                selectedPrivilegeRenditionHash = if (primarySelection.rendition.quality == requestedQuality) {
                                    selectedEvidence.hash
                                } else {
                                    null
                                },
                            )
                            PlaybackVipRankDiagnostics.emit(
                                PlaybackDiagnosticRecords.identityHydrationRelation(
                                    attempt = attempt,
                                    requestedQuality = privilegeProviderQualityCategory(requestedQuality.toKugouQuality()),
                                    baseHashPresent = baseHash.closedPresence(HASH_32),
                                    privilegeTopHashVsBase = closedRelation(
                                        normalizedRenditionHash(privilege.top.hash),
                                        baseHash,
                                        HASH_32,
                                    ),
                                    selectedPrivilegeAlbumAudioIdPresent =
                                        selectedEvidence.albumAudioId.closedPresence(POSITIVE_PROVIDER_ID),
                                    privilegeTopAlbumAudioIdPresent =
                                        privilege.top.albumAudioId.closedPresence(POSITIVE_PROVIDER_ID),
                                    hydratedKmrAlbumAudioIdPresent = inspection.hydratedAlbumAudioIdPresent,
                                    selectedPrivilegeAlbumAudioIdVsKmr =
                                        inspection.selectedPrivilegeAlbumAudioIdVsHydrated,
                                    privilegeTopAlbumAudioIdVsSelected = closedRelation(
                                        privilege.top.albumAudioId,
                                        selectedEvidence.albumAudioId,
                                        POSITIVE_PROVIDER_ID,
                                    ),
                                    kmrStandardHashVsBase = inspection.standardHashVsBase,
                                    requestedAlbumVsHydratedAlbum = inspection.requestedAlbumVsHydrated,
                                    selectedRenditionHashPresent =
                                        selectedEvidence.hash.closedPresence(HASH_32),
                                    kmrRequestedQualityHashPresent = inspection.requestedQualityHashPresent,
                                    kmrRequestedQualityHashVsSelectedPrivilege =
                                        inspection.requestedQualityHashVsSelectedPrivilege,
                                    hydrationFailure =
                                        (parsedIdentity as? KugouAudioIdentityParseResult.Failure)?.reason,
                                ),
                            )
                        }
                    }
                    val hydrated = when (parsedIdentity) {
                        is KugouAudioIdentityParseResult.Success -> {
                            trace(
                                LiteAudioPlaybackDiagnostics.Stage.VIP_IDENTITY_HYDRATION,
                                "CANONICAL_IDENTITY_SUCCESS",
                                hydrationResponse.statusCode,
                            )
                            parsedIdentity.value
                        }
                        is KugouAudioIdentityParseResult.Failure -> {
                            // An account Favorites item can carry a stale Standard/base hash.
                            // Never treat a KMR hash conflict as authorization. For an exact
                            // ordinary high-tier rendition, independently prove current KMR
                            // identity, repeat Privilege against the fresh canonical base, then
                            // rerun every normal admission fence once (no recursion).
                            if (permitCanonicalRebind &&
                                requestedQuality in setOf(
                                    AudioQuality.HighQuality,
                                    AudioQuality.SuperQuality,
                                    AudioQuality.HiRes,
                                ) &&
                                primarySelection.rendition.quality == requestedQuality &&
                                parsedIdentity.reason == KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT
                            ) {
                                LiteCdCampaignDiagnostics.canonicalRebind("CANDIDATE")
                                val selectedHash = primarySelection.rendition.hash
                                val independent = identityParser.parseDetailed(
                                    hydrationResponse.body,
                                    lookup.copy(
                                        expectedStandardHash = null,
                                        expectedQualityHashes = mapOf(requestedQuality to selectedHash),
                                        strictQualityHashes = true,
                                        requiredQuality = requestedQuality,
                                    ),
                                ) as? KugouAudioIdentityParseResult.Success
                                val verified = independent?.value
                                val freshBase = verified?.observedQualityHashes?.get(AudioQuality.Standard)
                                    ?.takeIf { it.matches(Regex("[a-f0-9]{32}")) }
                                    ?.takeIf { it != baseHash }
                                val exactRendition = verified?.observedQualityHashes?.get(requestedQuality)
                                    ?.equals(selectedHash, ignoreCase = true) == true
                                val exactAai = selectedEvidence.albumAudioId != null &&
                                    selectedEvidence.albumAudioId == verified?.albumAudioId &&
                                    privilege.top.albumAudioId == verified?.albumAudioId
                                val exactAlbum = playback.albumId != null &&
                                    playback.albumId == verified?.albumId
                                if (freshBase != null && exactRendition && exactAai && exactAlbum &&
                                    authRuntime.isCurrent(context)
                                ) {
                                    val freshResponse = executeCurrent(
                                        context, liteVipPrivilegeRequest(freshBase, playback.albumId, 0),
                                    )
                                    val freshPrivilege = freshResponse
                                        ?.takeIf { responseFailure(it) == null && authRuntime.isCurrent(context) }
                                        ?.let {
                                            (privilegeParser.parse(it.body) as? LiteVipPrivilegeParseResult.Success)?.evidence
                                        }
                                    val refreshed = freshPrivilege?.selectLiteVipRenditionEvidence(
                                        requestedQuality, LiteVipQualityIntent.EXACT_MANUAL,
                                        allowUnresolvedProviderAttempt = true,
                                    ) {
                                        it.access == PlaybackAccess.Free ||
                                            it.access == PlaybackAccess.VipRequired ||
                                            it.access == PlaybackAccess.Unresolved
                                    }
                                    if (freshPrivilege != null &&
                                        normalizedRenditionHash(freshPrivilege.top.hash) == freshBase &&
                                        refreshed != null &&
                                        refreshed.rendition.hash == selectedHash &&
                                        refreshed.evidence.albumAudioId == verified?.albumAudioId &&
                                        freshPrivilege.top.albumAudioId == verified?.albumAudioId &&
                                        refreshed.evidence.grant != LiteVipContentGrantEvidence.Incomplete &&
                                        authRuntime.isCurrent(context)
                                    ) {
                                        LiteCdCampaignDiagnostics.canonicalRebind("REQUERY_PROVEN")
                                        return resolveInternal(
                                            request.copy(playback = playback.copy(fileHash = freshBase)),
                                            permitCanonicalRebind = false,
                                            rebindProof = LiteCanonicalRebindProof(
                                                albumAudioId = verified!!.albumAudioId,
                                                context = context,
                                                albumId = playback.albumId,
                                                renditionHash = selectedHash,
                                                quality = requestedQuality,
                                            ),
                                        )
                                    }
                                }
                                LiteCdCampaignDiagnostics.canonicalRebind("REQUERY_REJECTED")
                            }
                            coroutineContext[PlaybackDiagnosticAttempt]?.let { attempt ->
                                PlaybackVipRankDiagnostics.emit(
                                    PlaybackDiagnosticRecords.preFinalInvalid(
                                        attempt,
                                        parsedIdentity.reason.toDiagnosticReason(),
                                    ),
                                )
                            }
                            trace(
                                LiteAudioPlaybackDiagnostics.Stage.VIP_IDENTITY_HYDRATION,
                                "CANONICAL_IDENTITY_CONFLICT",
                                hydrationResponse.statusCode,
                            )
                            return failure(LiteVipSourceFailure.IdentityHydrationFailed)
                        }
                    }
                    if (!authRuntime.isCurrent(context)) {
                        return failure(
                            LiteVipSourceFailure.StaleSession,
                        )
                    }
                    hydratedIdentity = hydrated
                    if (purchasedCandidateMode && alreadyKnown != null && hydrated.albumAudioId != alreadyKnown) {
                        return failure(LiteVipSourceFailure.IdentityHydrationFailed)
                    }
                    if (rebindProof != null && hydrated.albumAudioId != rebindProof.albumAudioId) {
                        return failure(LiteVipSourceFailure.IdentityHydrationFailed)
                    }
                    hydrated.albumAudioId
                }
            }
        }

        var purchasedCandidateAttempted = false
        for (provisional in selections) {
            if (!authRuntime.isCurrent(context)) return failure(LiteVipSourceFailure.StaleSession)
            if (provisional.rendition.access == PlaybackAccess.VipRequired ||
                provisional.rendition.access == PlaybackAccess.Unresolved
            ) {
                observeEntitlement()?.let { return failure(it) }
            }
            val baselineSelection = selectProviderPlaybackCandidate(provisional.rendition.quality)
            val purchasedSelection = if (
                baselinePrimarySelection == null &&
                baselineSelection == null &&
                purchasedPlaybackEvidenceSource != null &&
                provisional.rendition.access == PlaybackAccess.VipRequired
            ) {
                privilege.selectLiteVipRenditionEvidence(
                    provisional.rendition.quality,
                    LiteVipQualityIntent.EXACT_MANUAL,
                ) { candidate ->
                    candidate.access == PlaybackAccess.VipRequired &&
                        candidate.hash.equals(provisional.rendition.hash, ignoreCase = true)
                }
            } else {
                null
            }
            val selection = baselineSelection ?: purchasedSelection
            if (selection == null) {
                if (request.qualityIntent == LiteVipQualityIntent.EXACT_MANUAL) {
                    return failure(LiteVipSourceFailure.InsufficientEntitlement)
                }
                continue
            }
            val usingPurchasedAuthority = baselineSelection == null
            val candidate = selection.rendition
            val candidateEvidence = selection.evidence
            LiteAudioPlaybackDiagnostics.emitRenditionDecision(
                coroutineContext[PlaybackDiagnosticAttempt],
                requested = requestedQuality,
                candidate = candidate.quality,
                effective = null,
                result = "CANDIDATE_ATTEMPT",
            )
            val playbackHash = when (candidate.quality) {
                AudioQuality.Standard -> privilege.ogg128Hash ?: candidate.hash
                AudioQuality.HighQuality -> privilege.ogg320Hash ?: candidate.hash
                else -> candidate.hash
            }
            val oggRendition = playbackHash != candidate.hash &&
                candidate.quality in setOf(AudioQuality.Standard, AudioQuality.HighQuality)
            if (candidateEvidence.grant == LiteVipContentGrantEvidence.Incomplete) {
                return failure(LiteVipSourceFailure.MissingContentAuthorization)
            }
            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_CONTENT_GRANT_CLASS)
            if (candidate.quality in HIGH_TIER_QUALITIES) {
                if (candidate.quality in (hydratedIdentity?.malformedQualityHashes ?: emptySet())) {
                    trace(LiteAudioPlaybackDiagnostics.Stage.VIP_IDENTITY_HYDRATION, "RENDITION_LOCAL_MALFORMED")
                    LiteAudioPlaybackDiagnostics.emitRenditionDecision(
                        coroutineContext[PlaybackDiagnosticAttempt],
                        requested = requestedQuality,
                        candidate = candidate.quality,
                        effective = null,
                        result = "RENDITION_LOCAL_MALFORMED",
                    )
                    if (request.qualityIntent == LiteVipQualityIntent.EXACT_MANUAL) {
                        return failure(LiteVipSourceFailure.RenditionIdentityMismatch(candidate.quality))
                    }
                    continue
                }
                val observedHash = hydratedIdentity?.observedQualityHashes?.get(candidate.quality)
                if (observedHash != null && !observedHash.equals(candidate.hash, ignoreCase = true)) {
                    trace(
                        LiteAudioPlaybackDiagnostics.Stage.VIP_IDENTITY_HYDRATION,
                        "RENDITION_LOCAL_MISMATCH",
                    )
                    LiteAudioPlaybackDiagnostics.emitRenditionDecision(
                        coroutineContext[PlaybackDiagnosticAttempt],
                        requested = requestedQuality,
                        candidate = candidate.quality,
                        effective = null,
                        result = "RENDITION_LOCAL_MISMATCH",
                    )
                    if (request.qualityIntent == LiteVipQualityIntent.EXACT_MANUAL) {
                        return failure(LiteVipSourceFailure.RenditionIdentityMismatch(candidate.quality))
                    }
                    continue
                }
            }

            if (usingPurchasedAuthority) {
                if (candidateEvidence.albumAudioId != null &&
                    candidateEvidence.albumAudioId != albumAudioId
                ) {
                    if (request.qualityIntent == LiteVipQualityIntent.EXACT_MANUAL) {
                        return failure(LiteVipSourceFailure.InvalidIdentity)
                    }
                    continue
                }
                val probe = litePurchasedPlaybackProbeOrNull(
                    albumAudioId = albumAudioId,
                    albumId = playback.albumId,
                    baseHash = baseHash,
                    quality = candidate.quality,
                    renditionHash = candidate.hash,
                )
                if (probe == null) {
                    if (request.qualityIntent == LiteVipQualityIntent.EXACT_MANUAL) {
                        return failure(LiteVipSourceFailure.InsufficientEntitlement)
                    }
                    continue
                }
                if (!authRuntime.isCurrent(context)) {
                    return failure(LiteVipSourceFailure.StaleSession)
                }
                val purchased = purchasedPlaybackEvidenceSource!!.lookup(context, probe)
                if (!authRuntime.isCurrent(context)) {
                    return failure(LiteVipSourceFailure.StaleSession)
                }
                val currentEvidence = (purchased as? PurchasedPlaybackEvidenceResult.Current)?.evidence
                if (purchased is PurchasedPlaybackEvidenceResult.Stale) {
                    return failure(LiteVipSourceFailure.StaleSession)
                }
                if (currentEvidence == null ||
                    !currentEvidence.matchesLitePurchasedPlaybackProbe(context, probe)
                ) {
                    if (request.qualityIntent == LiteVipQualityIntent.EXACT_MANUAL) {
                        return failure(LiteVipSourceFailure.InsufficientEntitlement)
                    }
                    continue
                }
                purchasedCandidateAttempted = true
            }

            var sourceGrant = candidateEvidence.grant?.toWireOrNull()
            fun sourceRequest(grant: LiteVipContentGrantWire?) = liteVipChargedSourceRequest(
                LiteVipChargedSourceLogical(
                    albumAudioId = albumAudioId,
                    albumId = playback.albumId,
                    fileHash = playbackHash,
                    quality = candidate.quality,
                    vipType = if (usingPurchasedAuthority) 0 else entitlement
                        ?.takeIf {
                            it.hasProviderReportedGeneralVip || it.hasProviderReportedConceptVip
                        }
                        ?.providerVipType
                        ?: 0,
                    // Concept CommonSettingPrefs.B1(userid) stores mediastore_paid_record and
                    // defaults to 0. Stage A owns no Provider paid-record mutation/cache authority.
                    ptype = 0,
                    module = request.module,
                    grant = grant,
                    pageId = request.pageContext?.pageId,
                    parentPageIds = request.pageContext?.parentPageIds,
                ),
            )
            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_CHARGED_REQUEST)
            val sourceResponse = executeCurrent(context, sourceRequest(sourceGrant))
                ?: run {
                    LiteAudioPlaybackDiagnostics.emitChargedReject(
                        diagnosticAttempt, candidate.quality, "STALE_SESSION", "TERMINAL_FAILURE",
                    )
                    return failure(LiteVipSourceFailure.StaleSession)
                }
            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_CHARGED_RESPONSE)
            LiteAudioPlaybackDiagnostics.emitChargedTransport(
                diagnosticAttempt,
                candidate.quality,
                chargedTransportCategory(sourceResponse),
                sourceResponse.statusCode,
            )
            responseFailure(sourceResponse)?.let { sourceFailure ->
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt,
                    candidate.quality,
                    chargedTransportRejectReason(sourceResponse, sourceFailure),
                    "TERMINAL_FAILURE",
                    (sourceFailure as? LiteVipSourceFailure.ProviderFailure)?.statusCode,
                )
                return failure(sourceFailure, sourceResponse.automaticRecoveryAllowed)
            }
            var sourceEvidence = when (val parsed = sourceParser.parse(sourceResponse.body)) {
                is LiteChargedSourceParseResult.Success -> parsed.evidence
                LiteChargedSourceParseResult.InvalidResponse -> {
                    val parseReason = sourceParser.failureReason(sourceResponse.body).name
                    LiteAudioPlaybackDiagnostics.emitChargedParseReject(
                        diagnosticAttempt, candidate.quality, parseReason,
                    )
                    LiteAudioPlaybackDiagnostics.emitChargedReject(
                        diagnosticAttempt,
                        candidate.quality,
                        "PARSE_$parseReason",
                        "TERMINAL_FAILURE",
                    )
                    return failure(LiteVipSourceFailure.InvalidProviderResponse)
                }
            }
            val firstBusinessCodes = listOfNotNull(sourceEvidence.errcode, sourceEvidence.errorCode)
                .filter { it != 0 }
            val mayHydrateProtectedGrant = when (candidate.access) {
                PlaybackAccess.Unresolved -> true
                PlaybackAccess.VipRequired ->
                    usingPurchasedAuthority ||
                        entitlement?.let {
                            it.hasProviderReportedGeneralVip || it.hasProviderReportedConceptVip
                        } == true
                PlaybackAccess.Free -> false
                is PlaybackAccess.Unavailable -> false
            }
            if (sourceGrant == null &&
                candidate.quality in HIGH_TIER_QUALITIES &&
                mayHydrateProtectedGrant &&
                sourceEvidence.status == QUALITY_UNAVAILABLE_STATUS &&
                firstBusinessCodes.isEmpty()
            ) {
                /*
                 * Concept's charged-source wire accepts auth/module_id/open_time. Download already
                 * hydrates that exact Provider grant after a real source-level rights rejection.
                 * Playback does the same narrowly: status=3 remains a denial, but when the first
                 * exact high-tier request carried no grant we may obtain the song-scoped grant and
                 * retry the same rendition once. Failure to hydrate is advisory and falls through
                 * to the original Provider denial; stale/re-auth state remains terminal.
                 */
                LiteAudioPlaybackDiagnostics.emitChargedBusiness(
                    diagnosticAttempt,
                    candidate.quality,
                    sourceEvidence.status,
                    sourceEvidence.errcode,
                    sourceEvidence.errorCode,
                )
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt,
                    candidate.quality,
                    "QUALITY_DENIAL_STATUS_3",
                    "CONTENT_GRANT_RETRY",
                )
                val (hydratedGrant, terminalHydrationFailure) = hydrateExactContentGrant(
                    context = context,
                    albumAudioId = albumAudioId,
                    renditionHash = playbackHash,
                )
                if (terminalHydrationFailure != null) {
                    return failure(terminalHydrationFailure)
                }
                if (hydratedGrant != null) {
                    sourceGrant = hydratedGrant
                    trace(LiteAudioPlaybackDiagnostics.Stage.VIP_CHARGED_REQUEST)
                    val retryResponse = executeCurrent(context, sourceRequest(sourceGrant))
                        ?: return failure(LiteVipSourceFailure.StaleSession)
                    trace(LiteAudioPlaybackDiagnostics.Stage.VIP_CHARGED_RESPONSE)
                    LiteAudioPlaybackDiagnostics.emitChargedTransport(
                        diagnosticAttempt,
                        candidate.quality,
                        chargedTransportCategory(retryResponse),
                        retryResponse.statusCode,
                    )
                    responseFailure(retryResponse)?.let { retryFailure ->
                        LiteAudioPlaybackDiagnostics.emitChargedReject(
                            diagnosticAttempt,
                            candidate.quality,
                            chargedTransportRejectReason(retryResponse, retryFailure),
                            "TERMINAL_FAILURE",
                            (retryFailure as? LiteVipSourceFailure.ProviderFailure)?.statusCode,
                        )
                        return failure(retryFailure, retryResponse.automaticRecoveryAllowed)
                    }
                    sourceEvidence = when (val parsed = sourceParser.parse(retryResponse.body)) {
                        is LiteChargedSourceParseResult.Success -> parsed.evidence
                        LiteChargedSourceParseResult.InvalidResponse -> {
                            val parseReason = sourceParser.failureReason(retryResponse.body).name
                            LiteAudioPlaybackDiagnostics.emitChargedParseReject(
                                diagnosticAttempt, candidate.quality, parseReason,
                            )
                            LiteAudioPlaybackDiagnostics.emitChargedReject(
                                diagnosticAttempt,
                                candidate.quality,
                                "PARSE_$parseReason",
                                "TERMINAL_FAILURE",
                            )
                            return failure(LiteVipSourceFailure.InvalidProviderResponse)
                        }
                    }
                }
            }
            LiteAudioPlaybackDiagnostics.emitChargedBusiness(
                diagnosticAttempt,
                candidate.quality,
                sourceEvidence.status,
                sourceEvidence.errcode,
                sourceEvidence.errorCode,
            )
            LiteAudioPlaybackDiagnostics.emitChargedContentAuth(
                diagnosticAttempt,
                candidate.quality,
                sourceEvidence.failProcess.isNotEmpty(),
                sourceEvidence.hasHashOffset,
            )
            val returnedHashState = sourceIdentityState(sourceEvidence.returnedHash, playbackHash)
            val standardHashState = sourceIdentityState(sourceEvidence.standardHash, baseHash)
            val sourceCandidates = sourceEvidence.urls + sourceEvidence.backupUrls
            val containerState = sourceContainerState(
                candidate.quality,
                sourceEvidence.extName,
                oggRendition,
                sourceCandidates,
            )
            LiteAudioPlaybackDiagnostics.emitChargedIdentity(
                diagnosticAttempt,
                candidate.quality,
                returnedHashState,
                standardHashState,
                containerState,
            )
            val safeUris = sourceCandidates.filter { it.isSafeLiteVipPlaybackMediaUri() }
            val rejectedUri = sourceCandidates.firstOrNull { !it.isSafeLiteVipPlaybackMediaUri() }
            when {
                sourceCandidates.isEmpty() ->
                    LiteAudioPlaybackDiagnostics.emitChargedUri(
                        diagnosticAttempt, candidate.quality, "URI_NONE",
                    )
                safeUris.isNotEmpty() ->
                    LiteAudioPlaybackDiagnostics.emitChargedUri(
                        diagnosticAttempt, candidate.quality, "URI_PRESENT_SAFE",
                    )
                else ->
                    LiteAudioPlaybackDiagnostics.emitChargedUri(
                        diagnosticAttempt,
                        candidate.quality,
                        "URI_PRESENT_REJECTED",
                        chargedUriRejectCategory(rejectedUri!!),
                    )
            }
            if (!authRuntime.isCurrent(context)) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "STALE_SESSION", "TERMINAL_FAILURE",
                )
                return failure(LiteVipSourceFailure.StaleSession)
            }

            // Denial responses may omit success-only fields, but any fields that are
            // present must still agree with the selected protected resource.
            if (returnedHashState == "CONFLICT") {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "RETURNED_HASH_CONFLICT", "TERMINAL_FAILURE",
                )
                return failure(LiteVipSourceFailure.InvalidProviderResponse)
            }
            if (standardHashState == "CONFLICT") {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "STANDARD_HASH_CONFLICT", "TERMINAL_FAILURE",
                )
                return failure(LiteVipSourceFailure.InvalidProviderResponse)
            }
            // Trial fragments and unimplemented additional purchase/auth flows are not
            // full-song source grants, even if a response also contains playable URLs.
            if (sourceEvidence.failProcess.isNotEmpty() || sourceEvidence.hasHashOffset) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "CONTENT_AUTH_REQUIRED", "TERMINAL_FAILURE",
                )
                return failure(LiteVipSourceFailure.MissingContentAuthorization)
            }

            val businessCodes = listOfNotNull(sourceEvidence.errcode, sourceEvidence.errorCode)
                .filter { it != 0 }
            val terminalCode = businessCodes.firstOrNull { it != QUALITY_SPECIFIC_DENIAL_CODE }
            if (terminalCode != null) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt,
                    candidate.quality,
                    if (terminalCode == 20018) "PROVIDER_CODE_20018" else "PROVIDER_CODE_OTHER",
                    "TERMINAL_FAILURE",
                    terminalCode,
                )
                return failure(LiteVipSourceFailure.ProviderFailure(terminalCode, sourceEvidence.error))
            }
            val candidateNotPlayable =
                QUALITY_SPECIFIC_DENIAL_CODE in businessCodes ||
                    sourceEvidence.status == NEED_PROCESS_STATUS ||
                    sourceEvidence.status == QUALITY_UNAVAILABLE_STATUS
            if (rejectedUri != null && (candidateNotPlayable || safeUris.isEmpty())) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "URI_REJECTED", "TERMINAL_FAILURE",
                )
                return failure(LiteVipSourceFailure.MediaUriRejected)
            }
            if (candidateNotPlayable) {
                val rejectionReason = when {
                    QUALITY_SPECIFIC_DENIAL_CODE in businessCodes -> "QUALITY_DENIAL_35002"
                    sourceEvidence.status == NEED_PROCESS_STATUS -> "NEED_PROCESS_STATUS_2_NO_SOURCE"
                    else -> "QUALITY_DENIAL_STATUS_3"
                }
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, rejectionReason, "CANDIDATE_CONTINUE",
                    if (QUALITY_SPECIFIC_DENIAL_CODE in businessCodes) QUALITY_SPECIFIC_DENIAL_CODE else null,
                )
                LiteAudioPlaybackDiagnostics.emitRenditionDecision(
                    coroutineContext[PlaybackDiagnosticAttempt],
                    requested = requestedQuality,
                    candidate = candidate.quality,
                    effective = null,
                    result = "CANDIDATE_REJECTED",
                )
                continue
            }
            if (sourceEvidence.status != 1) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt,
                    candidate.quality,
                    "PROVIDER_STATUS_OTHER",
                    "TERMINAL_FAILURE",
                    sourceEvidence.status,
                )
                return failure(
                    LiteVipSourceFailure.ProviderFailure(
                        sourceEvidence.status,
                        sourceEvidence.error,
                    ),
                )
            }
            if (sourceEvidence.returnedHash != playbackHash) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "RETURNED_HASH_MISSING", "TERMINAL_FAILURE",
                )
                return failure(LiteVipSourceFailure.InvalidProviderResponse)
            }
            if (sourceCandidates.isNotEmpty() && safeUris.isEmpty()) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "URI_REJECTED", "TERMINAL_FAILURE",
                )
                return failure(LiteVipSourceFailure.MediaUriRejected)
            }
            // Missing extName is not missing protected rendition identity.
            val resolvedQuality = candidateEvidence.quality
                ?.takeIf { normalizedRenditionHash(candidateEvidence.hash) == candidate.hash }
                ?: run {
                    LiteAudioPlaybackDiagnostics.emitChargedReject(
                        diagnosticAttempt, candidate.quality, "RENDITION_EVIDENCE_MISMATCH", "TERMINAL_FAILURE",
                    )
                    return failure(LiteVipSourceFailure.InvalidProviderResponse)
                }
            if (resolvedQuality != candidate.quality) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "RENDITION_EVIDENCE_MISMATCH", "TERMINAL_FAILURE",
                )
                return failure(LiteVipSourceFailure.InvalidProviderResponse)
            }
            if (sourceCandidates.isEmpty()) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "SOURCE_URL_EMPTY", "CANDIDATE_CONTINUE",
                )
                LiteAudioPlaybackDiagnostics.emitRenditionDecision(
                    coroutineContext[PlaybackDiagnosticAttempt],
                    requested = requestedQuality,
                    candidate = candidate.quality,
                    effective = null,
                    result = "SOURCE_UNAVAILABLE",
                )
                continue
            }
            val uri = sourceCandidates.firstOrNull(String::isSafeLiteVipPlaybackMediaUri)
                ?: run {
                    LiteAudioPlaybackDiagnostics.emitChargedReject(
                        diagnosticAttempt, candidate.quality, "URI_REJECTED", "TERMINAL_FAILURE",
                    )
                    return failure(LiteVipSourceFailure.MediaUriRejected)
                }
            if (!authRuntime.isCurrent(context)) {
                LiteAudioPlaybackDiagnostics.emitChargedReject(
                    diagnosticAttempt, candidate.quality, "STALE_SESSION", "TERMINAL_FAILURE",
                )
                return failure(LiteVipSourceFailure.StaleSession)
            }

            val now = elapsedMs()
            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_URI_ADMISSION)
            val expiresAt = if (now > Long.MAX_VALUE - SOURCE_LEASE_MS) Long.MAX_VALUE else now + SOURCE_LEASE_MS
            val guard = CurrentLiteVipSourceGuard(
                exactUri = uri,
                context = context,
                expiresAtElapsedMs = expiresAt,
                elapsedMs = elapsedMs,
                current = authRuntime::isCurrent,
            )
            val favoriteWriteMetadata = sourceEvidence.toFavoriteWriteMetadataOrNull(playbackHash)
            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_SOURCE_RESULT, "SUCCESS")
            LiteAudioPlaybackDiagnostics.emitRenditionDecision(
                coroutineContext[PlaybackDiagnosticAttempt],
                requested = requestedQuality,
                candidate = candidate.quality,
                effective = resolvedQuality,
                result = "SUCCESS",
            )
            return LiteVipSourceResult.Success(
                LiteVipResolvedSource(
                    playable = RemotePlayableSource(
                        uri = uri,
                        resolvedQuality = resolvedQuality,
                        favoriteWriteMetadata = favoriteWriteMetadata,
                        guard = guard,
                    ),
                    requestedQuality = requestedQuality,
                    effectiveQuality = candidate.quality,
                    effectiveRenditionHash = playbackHash,
                    resolvedQuality = resolvedQuality,
                ),
            )
        }
        LiteAudioPlaybackDiagnostics.emitRenditionDecision(
            coroutineContext[PlaybackDiagnosticAttempt],
            requested = requestedQuality,
            candidate = null,
            effective = null,
            result = "HIGH_TIER_EXHAUSTED",
        )
        return failure(
            if (baselinePrimarySelection == null && !purchasedCandidateAttempted) {
                LiteVipSourceFailure.InsufficientEntitlement
            } else {
                LiteVipSourceFailure.SourceUnavailable
            },
        )
    }

    private suspend fun executeCurrent(
        context: AuthenticatedRequestContext,
        request: AuthenticatedRequest,
    ): AuthenticatedResponse? {
        if (!authRuntime.isCurrent(context)) return null
        val response = context.executor.execute(request)
        if (!authRuntime.isCurrent(context)) return null
        return response
    }

    private suspend fun hydrateExactContentGrant(
        context: AuthenticatedRequestContext,
        albumAudioId: String,
        renditionHash: String,
    ): Pair<LiteVipContentGrantWire.Auth?, LiteVipSourceFailure?> {
        val userVerify = executeCurrent(context, liteVipShortUserVerifyRequest())
            ?: return null to LiteVipSourceFailure.StaleSession
        responseFailure(userVerify)?.let { sourceFailure ->
            return null to sourceFailure.takeIf {
                it == LiteVipSourceFailure.StaleSession || it is LiteVipSourceFailure.ReAuthRequired
            }
        }
        val userAuthorization = parseLiteVipUserAuthorization(
            userVerify.body,
            context.accountIdentity.nativeUserId,
        ) ?: return null to null
        if (!authRuntime.isCurrent(context)) return null to LiteVipSourceFailure.StaleSession

        val songAuthorization = executeCurrent(
            context,
            liteVipShortSongAuthRequest(albumAudioId, renditionHash, userAuthorization),
        ) ?: return null to LiteVipSourceFailure.StaleSession
        responseFailure(songAuthorization)?.let { sourceFailure ->
            return null to sourceFailure.takeIf {
                it == LiteVipSourceFailure.StaleSession || it is LiteVipSourceFailure.ReAuthRequired
            }
        }
        val grant = parseLiteVipSongAuthorization(
            songAuthorization.body,
            context.accountIdentity.nativeUserId,
            albumAudioId,
            renditionHash,
        ) ?: return null to null
        if (!authRuntime.isCurrent(context)) return null to LiteVipSourceFailure.StaleSession
        return LiteVipContentGrantWire.Auth(
            grant.auth,
            KugouLiteVipShortPathResolver.SHORT_MODULE_ID,
            grant.openTime,
        ) to null
    }

    private fun responseFailure(response: AuthenticatedResponse): LiteVipSourceFailure? = when {
        response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> LiteVipSourceFailure.StaleSession
        response.statusCode == 401 -> LiteVipSourceFailure.ReAuthRequired("Provider rejected Lite credentials.")
        response.statusCode == 403 -> LiteVipSourceFailure.AccessDenied
        response.statusCode == 429 -> LiteVipSourceFailure.RateLimited
        response.statusCode == 599 && response.body.contains("Timeout", ignoreCase = true) ->
            LiteVipSourceFailure.Timeout
        response.statusCode == 599 && response.body.contains("Network", ignoreCase = true) ->
            LiteVipSourceFailure.Network
        response.statusCode !in 200..299 -> LiteVipSourceFailure.ProviderFailure(response.statusCode)
        else -> null
    }

    private fun diagnosticTransportCategory(
        failure: LiteVipSourceFailure,
        fallback: String = "HTTP_ERROR",
    ): String = when (failure) {
        LiteVipSourceFailure.Network -> "NETWORK"
        LiteVipSourceFailure.Timeout -> "TIMEOUT"
        LiteVipSourceFailure.RateLimited -> "RATE_LIMITED"
        LiteVipSourceFailure.AccessDenied -> "ACCESS_DENIED"
        is LiteVipSourceFailure.ReAuthRequired -> "REAUTH_REQUIRED"
        LiteVipSourceFailure.StaleSession -> "STALE_RESPONSE"
        else -> fallback
    }

    private fun chargedTransportCategory(response: AuthenticatedResponse): String = when {
        response.statusCode == 599 && response.body.contains("Timeout", ignoreCase = true) -> "TIMEOUT"
        response.statusCode == 599 && response.body.contains("Network", ignoreCase = true) -> "NETWORK"
        response.statusCode in 200..299 -> "HTTP_2XX"
        response.statusCode == 401 -> "HTTP_401"
        response.statusCode == 403 -> "HTTP_403"
        response.statusCode == 429 -> "HTTP_429"
        response.statusCode in 500..599 -> "HTTP_5XX"
        else -> "OTHER_HTTP"
    }

    private fun chargedTransportRejectReason(
        response: AuthenticatedResponse,
        failure: LiteVipSourceFailure,
    ): String = when {
        failure == LiteVipSourceFailure.StaleSession -> "STALE_SESSION"
        failure == LiteVipSourceFailure.Network -> "TRANSPORT_NETWORK"
        failure == LiteVipSourceFailure.Timeout -> "TRANSPORT_TIMEOUT"
        response.statusCode == 401 -> "TRANSPORT_401"
        response.statusCode == 403 -> "TRANSPORT_403"
        response.statusCode == 429 -> "TRANSPORT_429"
        response.statusCode in 500..599 -> "TRANSPORT_5XX"
        else -> "TRANSPORT_OTHER_HTTP"
    }

    private fun sourceIdentityState(actual: String?, expected: String): String = when {
        actual == null -> "MISSING"
        actual == expected -> "MATCH"
        else -> "CONFLICT"
    }

    private fun chargedUriRejectCategory(uri: String): String {
        return uri.liteVipPlaybackMediaUriAdmission().name
    }

    private fun failure(value: LiteVipSourceFailure, automaticRecoveryAllowed: Boolean = false): LiteVipSourceResult =
        LiteVipSourceResult.Failure(value, automaticRecoveryAllowed)

    companion object {
        /** Samoyed-local safety bound; Concept 5.2.9 did not expose an official charged URL TTL. */
        const val SOURCE_LEASE_MS = 10L * 60_000L
        private const val SPECIAL_PAGE_TICKET_ID = "810079944"
        // Concept 5.2.9 parses charged-source status=2 as "need process" / error 11.
        // Without a playable URL or actionable preview/process evidence, it is not a source success
        // and the current rendition may be skipped, but it must not be mislabeled as forbidden.
        private const val NEED_PROCESS_STATUS = 2
        private const val QUALITY_UNAVAILABLE_STATUS = 3
        private const val QUALITY_SPECIFIC_DENIAL_CODE = 35002
        private val HIGH_TIER_QUALITIES = setOf(
            AudioQuality.HiRes,
            AudioQuality.SuperQuality,
            AudioQuality.HighQuality,
        )

        fun production(
            runtime: ProductionAuthRuntime,
            purchasedPlaybackEvidenceSource: PurchasedPlaybackEvidenceSource? = null,
            elapsedMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
        ): KugouLiteVipSourceResolver =
            KugouLiteVipSourceResolver(
                ProductionLiteVipAuthRuntime(runtime),
                elapsedMs,
                purchasedPlaybackEvidenceSource = purchasedPlaybackEvidenceSource,
            )
    }
}


internal fun litePurchasedPlaybackProbeOrNull(
    albumAudioId: String,
    albumId: String?,
    baseHash: String,
    quality: AudioQuality,
    renditionHash: String,
): PurchasedPlaybackProbe? {
    val parsedAlbumAudioId = albumAudioId.takeIf(POSITIVE_PROVIDER_ID::matches)?.toLongOrNull()
        ?: return null
    val parsedAlbumId = albumId?.let { value ->
        value.takeIf(POSITIVE_PROVIDER_ID::matches)?.toLongOrNull() ?: return null
    }
    return runCatching {
        PurchasedPlaybackProbe(
            albumAudioId = parsedAlbumAudioId,
            albumId = parsedAlbumId,
            baseHash = baseHash,
            renditionQuality = quality,
            renditionHash = renditionHash,
        )
    }.getOrNull()
}

internal fun PurchasedContentEvidence.matchesLitePurchasedPlaybackProbe(
    context: AuthenticatedRequestContext,
    probe: PurchasedPlaybackProbe,
): Boolean {
    if (backendNamespace != KugouSessionNamespace.LITE || !authority().matches(context)) return false
    val stored = trackIdentity.normalized()
    val candidate = probe.trackIdentity().normalized()
    if (stored.providerCatalogRef != candidate.providerCatalogRef) return false
    if (stored.albumAudioId != candidate.albumAudioId) return false
    if (stored.hasKnownIdentityConflict(candidate)) return false
    if (stored.baseHash != candidate.baseHash) return false
    stored.renditionHashes[probe.renditionQuality]?.let { knownHash ->
        if (!knownHash.equals(probe.renditionHash, ignoreCase = true)) return false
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

private val HASH_32 = Regex("[0-9a-fA-F]{32}")
private val POSITIVE_PROVIDER_ID = Regex("[1-9][0-9]*")

private fun String?.closedPresence(pattern: Regex): KugouIdentityPresenceCategory = when {
    this == null -> KugouIdentityPresenceCategory.FALSE
    pattern.matches(this) -> KugouIdentityPresenceCategory.TRUE
    else -> KugouIdentityPresenceCategory.UNKNOWN
}

private fun closedRelation(
    first: String?,
    second: String?,
    validPattern: Regex,
): KugouIdentityRelationCategory = when {
    first == null || second == null -> KugouIdentityRelationCategory.MISSING
    !validPattern.matches(first) || !validPattern.matches(second) -> KugouIdentityRelationCategory.UNKNOWN
    first.equals(second, ignoreCase = true) -> KugouIdentityRelationCategory.SAME
    else -> KugouIdentityRelationCategory.DIFFERENT
}

private fun LiteChargedSourceEvidence.toFavoriteWriteMetadataOrNull(
    effectiveHash: String,
): RemoteFavoriteWriteMetadata? {
    val seconds = timeLengthSeconds?.takeIf { it >= 0L } ?: return null
    if (seconds > Long.MAX_VALUE / 1_000L) return null
    val sizeBytes = fileSize?.takeIf { it > 0L } ?: return null
    val providerBitrate = bitRate?.takeIf { it >= 0 } ?: return null
    return RemoteFavoriteWriteMetadata(
        providerHash = effectiveHash,
        timelenMs = seconds * 1_000L,
        sizeBytes = sizeBytes,
        providerBitrate = providerBitrate,
    )
}

private fun sourceContainerState(
    quality: AudioQuality,
    extName: String?,
    oggRendition: Boolean = false,
    sourceCandidates: List<String>,
): String {
    val expected = when (quality) {
        AudioQuality.Standard, AudioQuality.HighQuality -> if (oggRendition) "ogg" else "mp3"
        AudioQuality.SuperQuality, AudioQuality.HiRes -> "flac"
        AudioQuality.Unknown -> return "CONFLICT"
    }
    val provider = extName?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
    if (provider == expected) return "MATCH"

    // Only an absent label or a small evidence-backed set of non-container quality labels may
    // defer to the already-bound URI extension. Explicit AAC/WAV/etc. remains contradictory.
    val weakQualityLabel = provider in setOf("high", "lossless")
    if (provider != null && !weakQualityLabel) return "CONFLICT"

    val uriConfirmsExpected = sourceCandidates.isNotEmpty() && sourceCandidates.all { candidate ->
        val path = runCatching { java.net.URI(candidate).path }.getOrNull() ?: return@all false
        path.substringAfterLast('.', "").lowercase() == expected
    }
    return when {
        uriConfirmsExpected -> "COMPATIBLE"
        provider == null -> "MISSING"
        else -> "CONFLICT"
    }
}

private class CurrentLiteVipSourceGuard(
    override val exactUri: String,
    private val context: AuthenticatedRequestContext,
    private val expiresAtElapsedMs: Long,
    private val elapsedMs: () -> Long,
    private val current: (AuthenticatedRequestContext) -> Boolean,
) : RemotePlaybackSourceGuard {
    private val retired = AtomicBoolean(false)
    private val activePlayback = AtomicBoolean(false)

    @Synchronized
    override fun isCurrent(): Boolean {
        if (retired.get()) return false
        if (!current(context)) retired.set(true)
        if (!activePlayback.get() && elapsedMs() >= expiresAtElapsedMs) retired.set(true)
        return !retired.get()
    }

    @Synchronized
    override fun activateForPlayback(): Boolean {
        if (retired.get() || elapsedMs() >= expiresAtElapsedMs || !current(context)) {
            retired.set(true)
            return false
        }
        activePlayback.set(true)
        if (!current(context)) {
            retired.set(true)
            return false
        }
        return true
    }

    @Synchronized
    override fun retire() {
        retired.set(true)
    }
}

private fun isQualifiedLiteIdentity(request: RemotePlaybackSourceRequest): Boolean {
    val binding = request.remoteBinding ?: return false
    if (binding.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)) return false
    return when (val identity = request.identity) {
        is RemotePlaybackSourceIdentity.CanonicalCatalog ->
            binding.nativeIdentity.role == KugouNativeIdentityRole.MIX_SONG_ID &&
                binding.nativeIdentity.value == identity.catalogRef.nativeId &&
                identity.catalogRef.nativeId.matches(Regex("[1-9][0-9]*"))
        is RemotePlaybackSourceIdentity.KugouProviderNative ->
            binding.nativeIdentity.role == KugouNativeIdentityRole.ALBUM_AUDIO_ID &&
                binding.nativeIdentity.value == identity.albumAudioId
    }
}
