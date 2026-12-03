package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityParseResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityResponseParser
import com.wenking.samoyedmusic.data.remote.kugou.emitAudioIdentityDiagnostics
import com.wenking.samoyedmusic.data.remote.kugou.toDiagnosticReason
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_CHARGED_SOURCE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_ENTITLEMENT_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_IDENTITY_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_SHORT_SONG_AUTH_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_SHORT_USER_VERIFY_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteVipChargedSourceLogical
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteVipContentGrantWire
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipChargedSourceRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipEntitlementRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipShortIdentityRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipShortSongAuthRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipShortUserVerifyRequest
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecords
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceResult
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceSource
import java.io.StringReader
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException

/**
 * Standard-only authenticated route backed by Concept 5.2.9/5.26:
 * user_verify -> per-song authorization -> charged v5 URL. It deliberately keeps the account
 * entitlement check, but never invokes or parses Privilege v2.
 */
internal class KugouLiteVipShortPathResolver(
    private val authRuntime: LiteVipAuthRuntime,
    private val elapsedMs: () -> Long,
    private val entitlementParser: LiteVipEntitlementParser = LiteVipEntitlementParser(),
    private val identityParser: KugouAudioIdentityResponseParser = KugouAudioIdentityResponseParser(),
    private val sourceParser: LiteChargedSourceParser = LiteChargedSourceParser(),
    private val purchasedPlaybackEvidenceSource: PurchasedPlaybackEvidenceSource? = null,
) {
    suspend fun resolve(request: LiteVipSourceRequest): LiteVipSourceResult = try {
        resolveInternal(request)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, "FAILURE")
        LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse)
    }

    private suspend fun resolveInternal(request: LiteVipSourceRequest): LiteVipSourceResult {
        trace(LiteAudioPlaybackDiagnostics.Stage.SHORT_PATH_ENTERED)
        val playback = request.playback
        if (!isQualifiedLiteShortIdentity(playback)) return fail(LiteVipSourceFailure.WrongBackend)
        val requestedQuality = playback.requestedQuality ?: AudioQuality.Standard
        if (requestedQuality != AudioQuality.Standard) return fail(LiteVipSourceFailure.InvalidIdentity)
        val baseHash = playback.fileHash?.trim()?.lowercase()
            ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
            ?: return fail(LiteVipSourceFailure.InvalidIdentity)

        val context = when (val availability = authRuntime.availability()) {
            is ProductionMediaAuthAvailability.Available -> availability.context
            ProductionMediaAuthAvailability.Restoring -> return fail(LiteVipSourceFailure.Restoring)
            ProductionMediaAuthAvailability.LoggedOut -> return fail(LiteVipSourceFailure.LoggedOut)
            is ProductionMediaAuthAvailability.ReAuthRequired -> return fail(
                when (availability.error) {
                    is AuthFailure.DeviceValidationRequired -> LiteVipSourceFailure.DeviceValidationRequired
                    AuthFailure.AccessDenied -> LiteVipSourceFailure.AccessDenied
                    else -> LiteVipSourceFailure.ReAuthRequired(availability.error.toString())
                },
            )
            is ProductionMediaAuthAvailability.TransientFailure -> return fail(
                when (availability.error) {
                    AuthFailure.Network -> LiteVipSourceFailure.Network
                    AuthFailure.Timeout -> LiteVipSourceFailure.Timeout
                    AuthFailure.RateLimited -> LiteVipSourceFailure.RateLimited
                    else -> LiteVipSourceFailure.TransientAuthFailure(availability.error.toString())
                },
            )
        }
        request.expectedAuthContext?.let { expected ->
            if (
                context.accountIdentity != expected.accountIdentity ||
                context.sessionGeneration != expected.sessionGeneration ||
                context.sessionNamespace != expected.sessionNamespace
            ) return fail(LiteVipSourceFailure.StaleSession)
        }
        if (context.sessionNamespace != KugouSessionNamespace.LITE ||
            context.sessionGeneration.namespace != KugouSessionNamespace.LITE ||
            !authRuntime.isCurrent(context)
        ) return fail(LiteVipSourceFailure.StaleSession)

        var purchasedAuthorityRequired = false
        val entitlement = if (request.allowProviderFreeListenAuthorization) {
            // Concept FreeListen does not require account VIP. The account/session is still
            // current and exact-song authority is established below by user_verify +
            // /v1/authorization before any source URL can be admitted.
            trace(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_RIGHTS, "FREE_LISTEN_AUTH")
            null
        } else {
            val entitlementResponse = executeCurrent(context, liteVipEntitlementRequest())
                ?: return fail(LiteVipSourceFailure.StaleSession)
            val membershipTransportFailure = responseFailure(entitlementResponse)
            if (membershipTransportFailure != null) {
                when (membershipTransportFailure) {
                    LiteVipSourceFailure.StaleSession,
                    is LiteVipSourceFailure.ReAuthRequired,
                    -> return fail(membershipTransportFailure, entitlementResponse.automaticRecoveryAllowed)
                    else -> {
                        trace(
                            LiteAudioPlaybackDiagnostics.Stage.AUTHORIZATION_ADMISSION,
                            "MEMBERSHIP_UNAVAILABLE_PROVIDER_FIRST",
                        )
                        null
                    }
                }
            } else {
                // Core/account contradictions remain hard failures. Membership business failure
                // itself is advisory to playback and must not pre-block exact-song authorization.
                if (!hasStructurallySafeShortMembershipEnvelope(entitlementResponse.body)) {
                    return fail(LiteVipSourceFailure.InvalidProviderResponse)
                }
                val parsedEntitlement = when (
                    val parsed = entitlementParser.parse(
                        entitlementResponse.body,
                        context.accountIdentity,
                        context.sessionGeneration,
                    )
                ) {
                    is LiteVipEntitlementParseResult.Success -> parsed.entitlement
                    is LiteVipEntitlementParseResult.ProviderFailure -> {
                        trace(
                            LiteAudioPlaybackDiagnostics.Stage.AUTHORIZATION_ADMISSION,
                            "MEMBERSHIP_PROVIDER_FAILURE_PROVIDER_FIRST",
                        )
                        null
                    }
                    LiteVipEntitlementParseResult.InvalidResponse ->
                        return fail(LiteVipSourceFailure.InvalidProviderResponse)
                }
                if (parsedEntitlement == null) {
                    null
                } else {
                    if (!authRuntime.isCurrent(context) ||
                        parsedEntitlement.sessionGeneration != context.sessionGeneration
                    ) {
                        return fail(LiteVipSourceFailure.StaleSession)
                    }
                    val providerGeneralVip = parsedEntitlement.hasProviderReportedGeneralVip
                    val providerConceptVip = parsedEntitlement.hasProviderReportedConceptVip
                    trace(
                        LiteAudioPlaybackDiagnostics.Stage.PROVIDER_VIP,
                        if (providerGeneralVip) "SUCCESS" else "FAILURE",
                    )
                    trace(
                        LiteAudioPlaybackDiagnostics.Stage.PROVIDER_RIGHTS,
                        if (providerConceptVip) "SUCCESS" else "FAILURE",
                    )
                    trace(
                        LiteAudioPlaybackDiagnostics.Stage.AUTHORIZATION_ADMISSION,
                        if (providerGeneralVip || providerConceptVip) "SUCCESS" else "PROVIDER_FIRST",
                    )
                    parsedEntitlement
                }
            }
        }

        val albumAudioId = when (val identity = playback.identity) {
            is RemotePlaybackSourceIdentity.KugouProviderNative -> identity.albumAudioId
                .takeIf { it.matches(Regex("[1-9][0-9]*")) }
                ?: return fail(LiteVipSourceFailure.InvalidIdentity)
            is RemotePlaybackSourceIdentity.CanonicalCatalog -> {
                val alreadyKnown = identity.albumAudioId
                if (alreadyKnown != null && !alreadyKnown.matches(Regex("[1-9][0-9]*"))) {
                    return fail(LiteVipSourceFailure.InvalidIdentity)
                }
                if (alreadyKnown != null && !purchasedAuthorityRequired) {
                    alreadyKnown
                } else {
                    val mixSongId = identity.catalogRef.nativeId
                    trace(LiteAudioPlaybackDiagnostics.Stage.VIP_IDENTITY_HYDRATION)
                    val hydration = executeCurrent(context, liteVipShortIdentityRequest(mixSongId))
                        ?: return fail(LiteVipSourceFailure.StaleSession)
                    responseFailure(hydration)?.let {
                        trace(
                            LiteAudioPlaybackDiagnostics.Stage.VIP_IDENTITY_HYDRATION,
                            hydration.failureCategory?.name
                                ?.takeIf { it == "LOCAL_POLICY_REJECT" || it == "PROVIDER_HTTP_ERROR" } ?: "FAILURE",
                            hydration.statusCode,
                        )
                        return fail(it, hydration.automaticRecoveryAllowed)
                    }
                    val lookup = KugouAudioIdentityLookup(
                        mixSongId = mixSongId,
                        expectedStandardHash = baseHash,
                        knownAlbumId = playback.albumId,
                        expectedQualityHashes = emptyMap(),
                    )
                    val parsedIdentity = identityParser.parseDetailed(hydration.body, lookup)
                    coroutineContext[PlaybackDiagnosticAttempt]?.let { attempt ->
                        emitAudioIdentityDiagnostics(attempt, parsedIdentity)
                    }
                    val hydratedAlbumAudioId = when (parsedIdentity) {
                        is KugouAudioIdentityParseResult.Success -> {
                            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_IDENTITY_HYDRATION, "SUCCESS", hydration.statusCode)
                            parsedIdentity.value.albumAudioId
                        }
                        is KugouAudioIdentityParseResult.Failure -> {
                            coroutineContext[PlaybackDiagnosticAttempt]?.let { attempt ->
                                PlaybackVipRankDiagnostics.emit(
                                    PlaybackDiagnosticRecords.preFinalInvalid(
                                        attempt,
                                        parsedIdentity.reason.toDiagnosticReason(),
                                    ),
                                )
                            }
                            trace(LiteAudioPlaybackDiagnostics.Stage.VIP_IDENTITY_HYDRATION, "PARSE_ERROR", hydration.statusCode)
                            return fail(LiteVipSourceFailure.IdentityHydrationFailed)
                        }
                    }
                    if (purchasedAuthorityRequired && alreadyKnown != null && alreadyKnown != hydratedAlbumAudioId) {
                        return fail(LiteVipSourceFailure.IdentityHydrationFailed)
                    }
                    hydratedAlbumAudioId
                }
            }
        }

        if (purchasedAuthorityRequired) {
            val probe = litePurchasedPlaybackProbeOrNull(
                albumAudioId = albumAudioId,
                albumId = playback.albumId,
                baseHash = baseHash,
                quality = AudioQuality.Standard,
                renditionHash = baseHash,
            ) ?: return fail(LiteVipSourceFailure.InsufficientEntitlement)
            if (!authRuntime.isCurrent(context)) return fail(LiteVipSourceFailure.StaleSession)
            val purchased = purchasedPlaybackEvidenceSource!!.lookup(context, probe)
            if (!authRuntime.isCurrent(context)) return fail(LiteVipSourceFailure.StaleSession)
            if (purchased is PurchasedPlaybackEvidenceResult.Stale) {
                return fail(LiteVipSourceFailure.StaleSession)
            }
            val evidence = (purchased as? PurchasedPlaybackEvidenceResult.Current)?.evidence
            if (evidence == null || !evidence.matchesLitePurchasedPlaybackProbe(context, probe)) {
                return fail(LiteVipSourceFailure.InsufficientEntitlement)
            }
        }

        val userVerify = executeCurrent(context, liteVipShortUserVerifyRequest())
            ?: return fail(LiteVipSourceFailure.StaleSession)
        responseFailure(userVerify)?.let {
            trace(LiteAudioPlaybackDiagnostics.Stage.SONG_AUTH_RESULT, "FAILURE", userVerify.statusCode)
            return fail(it, userVerify.automaticRecoveryAllowed)
        }
        val userAuthorization = parseLiteVipUserAuthorization(userVerify.body, context.accountIdentity.nativeUserId)
            ?: run {
                trace(LiteAudioPlaybackDiagnostics.Stage.SONG_AUTH_RESULT, "PARSE_ERROR", userVerify.statusCode)
                return fail(LiteVipSourceFailure.InvalidProviderResponse)
            }

        val songAuth = executeCurrent(
            context,
            liteVipShortSongAuthRequest(albumAudioId, baseHash, userAuthorization),
        ) ?: return fail(LiteVipSourceFailure.StaleSession)
        responseFailure(songAuth)?.let {
            trace(LiteAudioPlaybackDiagnostics.Stage.SONG_AUTH_RESULT, "FAILURE", songAuth.statusCode)
            return fail(it, songAuth.automaticRecoveryAllowed)
        }
        val grant = when (
            val authorization = parseLiteVipSongAuthorizationResult(
                songAuth.body,
                context.accountIdentity.nativeUserId,
                albumAudioId,
                baseHash,
            )
        ) {
            is LiteVipSongAuthorizationParseResult.Success -> authorization.grant
            LiteVipSongAuthorizationParseResult.MissingGrant -> {
                trace(LiteAudioPlaybackDiagnostics.Stage.SONG_AUTH_RESULT, "MISSING_GRANT", songAuth.statusCode)
                return fail(LiteVipSourceFailure.MissingContentAuthorization)
            }
            LiteVipSongAuthorizationParseResult.InvalidResponse -> {
                trace(LiteAudioPlaybackDiagnostics.Stage.SONG_AUTH_RESULT, "PARSE_ERROR", songAuth.statusCode)
                return fail(LiteVipSourceFailure.InvalidProviderResponse)
            }
        }
        trace(LiteAudioPlaybackDiagnostics.Stage.SONG_AUTH_RESULT, "SUCCESS", songAuth.statusCode)

        val sourceRequest = liteVipChargedSourceRequest(
            LiteVipChargedSourceLogical(
                albumAudioId = albumAudioId,
                albumId = playback.albumId,
                fileHash = baseHash,
                quality = AudioQuality.Standard,
                vipType = if (purchasedAuthorityRequired) 0 else entitlement?.providerVipType ?: 0,
                ptype = 0,
                module = request.module,
                grant = LiteVipContentGrantWire.Auth(grant.auth, SHORT_MODULE_ID, grant.openTime),
                pageId = request.pageContext?.pageId,
                parentPageIds = request.pageContext?.parentPageIds,
                needOgg = false,
            ),
        )
        val sourceResponse = executeCurrent(context, sourceRequest)
            ?: return fail(LiteVipSourceFailure.StaleSession)
        responseFailure(sourceResponse)?.let {
            trace(LiteAudioPlaybackDiagnostics.Stage.AUTH_URL_RESULT, "FAILURE", sourceResponse.statusCode)
            return fail(it, sourceResponse.automaticRecoveryAllowed)
        }
        trace(LiteAudioPlaybackDiagnostics.Stage.AUTH_URL_RESULT, "SUCCESS", sourceResponse.statusCode)
        val source = when (val parsed = sourceParser.parse(sourceResponse.body)) {
            is LiteChargedSourceParseResult.Success -> parsed.evidence
            LiteChargedSourceParseResult.InvalidResponse -> {
                trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, "SOURCE_PARSE_ERROR")
                return fail(LiteVipSourceFailure.InvalidProviderResponse)
            }
        }
        if (source.status == 3) {
            trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, "SOURCE_STATUS_3")
            return fail(LiteVipSourceFailure.ProviderFailure(3))
        }
        if (source.status != 1) {
            trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, "SOURCE_STATUS_OTHER")
            return fail(LiteVipSourceFailure.SourceUnavailable)
        }
        val businessCode = source.errorCode?.takeIf { it != 0 } ?: source.errcode?.takeIf { it != 0 }
        if (businessCode != null) {
            trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, "SOURCE_BUSINESS_ERROR")
            return fail(LiteVipSourceFailure.ProviderFailure(businessCode, source.error))
        }
        if (source.failProcess.isNotEmpty()) {
            trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, "SOURCE_FAIL_PROCESS")
            return fail(LiteVipSourceFailure.SourceUnavailable)
        }
        if (source.hasHashOffset) {
            trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_IDENTITY_ADMISSION, "HASH_OFFSET")
            return fail(LiteVipSourceFailure.SourceUnavailable)
        }
        // Concept 5.2.9's charged-source parser treats hash/std_hash/extName as optional
        // response echoes. The exact request is already account/session/song bound by the
        // signed charged-source wire plus the preceding /v1/authorization grant. Reject
        // contradictory echoes, but do not invent a contradiction when the Provider omits one.
        // Concept 5.2.9 tracker type 3 treats response hash/std_hash as Provider
        // resource metadata, not mandatory echoes of the request hash. A differing "hash"
        // activates needCheckHash and updates the effective playback hash; std_hash mismatch
        // is diagnostic-only in the official client. The exact-song boundary is established
        // earlier by the hydrated album_audio_id plus /v1/authorization auth/open_time.
        val effectiveResourceHash = source.returnedHash ?: baseHash
        // An extName echo is not a protected song identity. Allow the authorized source
        // to be decoded by Media3 even when its metadata label differs from the URI.
        trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_IDENTITY_ADMISSION, "SUCCESS")
        val candidates = source.urls + source.backupUrls
        if (candidates.isEmpty()) {
            trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, "URI_EMPTY")
            return fail(LiteVipSourceFailure.SourceUnavailable)
        }
        val admitted = candidates
            .map { it to it.liteVipShortPathMediaUriAdmission() }
            .firstOrNull { it.second == LiteVipChargedMediaUriAdmission.SAFE }
        val uri = admitted?.first
        if (uri == null) {
            val detail = when (candidates.first().liteVipShortPathMediaUriAdmission()) {
                LiteVipChargedMediaUriAdmission.SAFE -> "URI_FORMAT"
                LiteVipChargedMediaUriAdmission.FORMAT -> "URI_FORMAT"
                LiteVipChargedMediaUriAdmission.SCHEME -> "URI_SCHEME"
                LiteVipChargedMediaUriAdmission.PORT -> "URI_PORT"
                LiteVipChargedMediaUriAdmission.HOST -> "URI_HOST"
                LiteVipChargedMediaUriAdmission.PATH -> "URI_PATH"
                LiteVipChargedMediaUriAdmission.EXTENSION -> "URI_EXTENSION"
            }
            trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, detail)
            return fail(LiteVipSourceFailure.MediaUriRejected)
        }
        if (!authRuntime.isCurrent(context)) {
            trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, "SESSION_STALE")
            return fail(LiteVipSourceFailure.StaleSession)
        }

        val now = elapsedMs()
        val expiry = if (now > Long.MAX_VALUE - SOURCE_LEASE_MS) Long.MAX_VALUE else now + SOURCE_LEASE_MS
        val guard = ShortPathSourceGuard(uri, context, expiry, elapsedMs, authRuntime::isCurrent)
        val favoriteWriteMetadata = source.toShortPathFavoriteWriteMetadataOrNull(effectiveResourceHash)
        trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_READY, "SUCCESS")
        return LiteVipSourceResult.Success(
            LiteVipResolvedSource(
                playable = RemotePlayableSource(
                    uri = uri,
                    resolvedQuality = AudioQuality.Standard,
                    favoriteWriteMetadata = favoriteWriteMetadata,
                    guard = guard,
                ),
                requestedQuality = AudioQuality.Standard,
                effectiveQuality = AudioQuality.Standard,
                effectiveRenditionHash = effectiveResourceHash,
                resolvedQuality = AudioQuality.Standard,
            ),
        )
    }

    private suspend fun executeCurrent(
        context: AuthenticatedRequestContext,
        request: AuthenticatedRequest,
    ): AuthenticatedResponse? {
        if (!authRuntime.isCurrent(context)) return null
        val response = context.executor.execute(request)
        return response.takeIf { authRuntime.isCurrent(context) }
    }

    private fun responseFailure(response: AuthenticatedResponse): LiteVipSourceFailure? = when {
        response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> LiteVipSourceFailure.StaleSession
        response.statusCode == 401 -> LiteVipSourceFailure.ReAuthRequired("Provider rejected Lite credentials.")
        response.statusCode == 403 -> LiteVipSourceFailure.AccessDenied
        response.statusCode == 429 -> LiteVipSourceFailure.RateLimited
        response.statusCode == 599 && response.body.contains("Timeout", ignoreCase = true) -> LiteVipSourceFailure.Timeout
        response.statusCode == 599 && response.body.contains("Network", ignoreCase = true) -> LiteVipSourceFailure.Network
        response.statusCode !in 200..299 -> LiteVipSourceFailure.ProviderFailure(response.statusCode)
        else -> null
    }

    private suspend fun fail(failure: LiteVipSourceFailure, automaticRecoveryAllowed: Boolean = false): LiteVipSourceResult {
        trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_FAILURE, failure.toShortPathDiagnosticCategory())
        return LiteVipSourceResult.Failure(failure, automaticRecoveryAllowed)
    }

    private suspend fun trace(
        stage: LiteAudioPlaybackDiagnostics.Stage,
        detail: String = "NONE",
        httpStatus: Int? = null,
    ) = LiteAudioPlaybackDiagnostics.emit(
        coroutineContext[PlaybackDiagnosticAttempt],
        stage,
        detail,
        httpStatus,
    )

    companion object {
        const val SOURCE_LEASE_MS = 10L * 60_000L
        const val SHORT_MODULE_ID = 51

        fun production(
            runtime: ProductionAuthRuntime,
            purchasedPlaybackEvidenceSource: PurchasedPlaybackEvidenceSource? = null,
            elapsedMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
        ): KugouLiteVipShortPathResolver = KugouLiteVipShortPathResolver(
            authRuntime = object : LiteVipAuthRuntime {
                override fun availability(): ProductionMediaAuthAvailability = runtime.mediaAuthAvailability()
                override fun isCurrent(context: AuthenticatedRequestContext): Boolean = runtime.isCurrent(context)
            },
            elapsedMs = elapsedMs,
            purchasedPlaybackEvidenceSource = purchasedPlaybackEvidenceSource,
        )
    }
}

private fun LiteChargedSourceEvidence.toShortPathFavoriteWriteMetadataOrNull(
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

private fun LiteVipSourceFailure.toShortPathDiagnosticCategory(): String = when (this) {
    LiteVipSourceFailure.WrongBackend -> "FAIL_WRONG_BACKEND"
    LiteVipSourceFailure.InvalidIdentity -> "FAIL_INVALID_IDENTITY"
    LiteVipSourceFailure.Restoring -> "FAIL_RESTORING"
    LiteVipSourceFailure.LoggedOut -> "FAIL_LOGGED_OUT"
    is LiteVipSourceFailure.ReAuthRequired -> "FAIL_REAUTH_REQUIRED"
    LiteVipSourceFailure.DeviceValidationRequired -> "FAIL_DEVICE_VALIDATION"
    LiteVipSourceFailure.Network -> "FAIL_NETWORK"
    LiteVipSourceFailure.Timeout -> "FAIL_TIMEOUT"
    LiteVipSourceFailure.RateLimited -> "FAIL_RATE_LIMITED"
    LiteVipSourceFailure.AccessDenied -> "FAIL_ACCESS_DENIED"
    is LiteVipSourceFailure.TransientAuthFailure -> "FAIL_TRANSIENT_AUTH"
    LiteVipSourceFailure.StaleSession -> "FAIL_STALE_SESSION"
    LiteVipSourceFailure.InsufficientEntitlement -> "FAIL_INSUFFICIENT_ENTITLEMENT"
    LiteVipSourceFailure.MissingContentAuthorization -> "FAIL_MISSING_AUTHORIZATION"
    LiteVipSourceFailure.UnsupportedPageAuthorization -> "FAIL_UNSUPPORTED_PAGE"
    LiteVipSourceFailure.IdentityHydrationFailed -> "FAIL_IDENTITY_HYDRATION"
    is LiteVipSourceFailure.RenditionIdentityMismatch -> "FAIL_SOURCE_UNAVAILABLE"
    LiteVipSourceFailure.SourceUnavailable -> "FAIL_SOURCE_UNAVAILABLE"
    LiteVipSourceFailure.MediaUriRejected -> "FAIL_MEDIA_URI_REJECTED"
    LiteVipSourceFailure.InvalidProviderResponse -> "FAIL_INVALID_PROVIDER_RESPONSE"
    is LiteVipSourceFailure.ProviderFailure -> "FAIL_PROVIDER"
}

internal data class LiteVipSongAuthorizationGrant(val auth: String, val openTime: String)

internal sealed interface LiteVipSongAuthorizationParseResult {
    data class Success(val grant: LiteVipSongAuthorizationGrant) : LiteVipSongAuthorizationParseResult
    data object MissingGrant : LiteVipSongAuthorizationParseResult
    data object InvalidResponse : LiteVipSongAuthorizationParseResult
}

internal fun parseLiteVipUserAuthorization(body: String, expectedUserId: String): String? {
    val data = parseShortGrantData(body) ?: return null
    if (!data.validShortDataFields("userid", "module_id", "auth")) return null
    data.shortText("userid")?.let { if (it != expectedUserId.trim()) return null }
    data.shortText("module_id")?.let { if (it != KugouLiteVipShortPathResolver.SHORT_MODULE_ID.toString()) return null }
    return data.shortText("auth")
}

internal fun parseLiteVipSongAuthorization(
    body: String,
    expectedUserId: String,
    expectedAlbumAudioId: String,
    expectedHash: String,
): LiteVipSongAuthorizationGrant? =
    (parseLiteVipSongAuthorizationResult(body, expectedUserId, expectedAlbumAudioId, expectedHash)
        as? LiteVipSongAuthorizationParseResult.Success)?.grant

internal fun parseLiteVipSongAuthorizationResult(
    body: String,
    expectedUserId: String,
    expectedAlbumAudioId: String,
    expectedHash: String,
): LiteVipSongAuthorizationParseResult {
    if (!hasUniqueProtectedShortFields(body)) return LiteVipSongAuthorizationParseResult.InvalidResponse
    val root = runCatching { JsonParser.parseString(body) }.getOrNull()
        ?.takeIf { it.isJsonObject }?.asJsonObject
        ?: return LiteVipSongAuthorizationParseResult.InvalidResponse
    if (!root.validShortRootFields("status", "error_code", "errcode")) {
        return LiteVipSongAuthorizationParseResult.InvalidResponse
    }
    if (root.shortText("status") != "1") return LiteVipSongAuthorizationParseResult.InvalidResponse
    for (name in listOf("error_code", "errcode")) {
        if (root.has(name) && root.shortText(name) != "0") {
            return LiteVipSongAuthorizationParseResult.InvalidResponse
        }
    }
    val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
        ?: return LiteVipSongAuthorizationParseResult.InvalidResponse
    if (!data.validShortDataFields("userid", "module_id", "album_audio_id", "hash", "auth", "open_time")) {
        return LiteVipSongAuthorizationParseResult.InvalidResponse
    }
    data.shortText("userid")?.let {
        if (it != expectedUserId.trim()) return LiteVipSongAuthorizationParseResult.InvalidResponse
    }
    data.shortText("module_id")?.let {
        if (it != KugouLiteVipShortPathResolver.SHORT_MODULE_ID.toString()) {
            return LiteVipSongAuthorizationParseResult.InvalidResponse
        }
    }
    data.shortText("album_audio_id")?.let {
        if (it != expectedAlbumAudioId) return LiteVipSongAuthorizationParseResult.InvalidResponse
    }
    data.shortText("hash")?.let {
        if (!it.equals(expectedHash, ignoreCase = true)) {
            return LiteVipSongAuthorizationParseResult.InvalidResponse
        }
    }
    val auth = data.shortText("auth") ?: return LiteVipSongAuthorizationParseResult.MissingGrant
    val openTime = data.shortText("open_time")?.takeIf { it != "0" }
        ?: return LiteVipSongAuthorizationParseResult.MissingGrant
    return LiteVipSongAuthorizationParseResult.Success(LiteVipSongAuthorizationGrant(auth, openTime))
}

private fun hasStructurallySafeShortMembershipEnvelope(body: String): Boolean = runCatching {
    if (!hasUniqueProtectedShortFields(body)) return false
    val root = JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject ?: return false
    if (!root.validShortRootFields("status", "error_code", "errcode")) return false
    val status = root.shortText("status") ?: return false
    val errorCode = root.shortText("error_code")
    val providerBusinessFailure = status != "1" || (errorCode != null && errorCode != "0")
    if (providerBusinessFailure) return true

    // A declared-success membership payload still has to be unambiguous. The shared entitlement
    // parser performs the authoritative data/account checks; keep the short-path-specific errcode
    // contradiction fail-closed here instead of treating it as advisory.
    root.shortText("errcode")?.let { if (it != "0") return false }
    true
}.getOrDefault(false)

private fun parseShortGrantData(body: String): JsonObject? = runCatching {
    if (!hasUniqueProtectedShortFields(body)) return null
    val root = JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject ?: return null
    if (root.shortText("status") != "1") return null
    if (!root.validShortRootFields("status", "error_code", "errcode")) return null
    for (name in listOf("error_code", "errcode")) {
        if (root.has(name) && root.shortText(name) != "0") return null
    }
    root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
}.getOrNull()

private fun JsonObject.validShortRootFields(vararg names: String): Boolean = names.all { name ->
    if (!has(name)) true else get(name)?.let { element ->
        element.isJsonPrimitive && element.asJsonPrimitive.let { it.isString || it.isNumber } &&
            element.asString.trim().matches(Regex("-?[0-9]+"))
    } == true
}

private fun JsonObject.validShortDataFields(vararg names: String): Boolean = names.all { name ->
    if (!has(name)) true else get(name)?.let { element ->
        if (!element.isJsonPrimitive) return@let false
        val primitive = element.asJsonPrimitive
        val raw = runCatching { primitive.asString.trim() }.getOrNull().orEmpty()
        when (name) {
            "auth", "hash" -> primitive.isString && raw.isNotEmpty()
            "userid", "module_id", "album_audio_id", "open_time" ->
                (primitive.isString || primitive.isNumber) && raw.matches(Regex("[0-9]+"))
            else -> false
        }
    } == true
}

private val SHORT_ROOT_PROTECTED_FIELDS = setOf("status", "error_code", "errcode", "data")
private val SHORT_DATA_PROTECTED_FIELDS =
    setOf("userid", "module_id", "album_audio_id", "hash", "auth", "open_time")

private fun hasUniqueProtectedShortFields(body: String): Boolean = try {
    JsonReader(StringReader(body)).use { reader ->
        reader.isLenient = false
        if (reader.peek() != JsonToken.BEGIN_OBJECT) return false
        val rootSeen = mutableSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            if (name in SHORT_ROOT_PROTECTED_FIELDS && !rootSeen.add(name)) return false
            if (name == "data" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                val dataSeen = mutableSetOf<String>()
                reader.beginObject()
                while (reader.hasNext()) {
                    val dataName = reader.nextName()
                    if (dataName in SHORT_DATA_PROTECTED_FIELDS && !dataSeen.add(dataName)) return false
                    reader.skipValue()
                }
                reader.endObject()
            } else {
                reader.skipValue()
            }
        }
        reader.endObject()
        reader.peek() == JsonToken.END_DOCUMENT
    }
} catch (_: Exception) {
    false
}

private fun JsonObject.shortText(name: String): String? = runCatching {
    get(name)?.takeIf {
        it.isJsonPrimitive && it.asJsonPrimitive.let { primitive -> primitive.isString || primitive.isNumber }
    }?.asString?.trim()?.takeIf(String::isNotEmpty)
}.getOrNull()

private class ShortPathSourceGuard(
    override val exactUri: String,
    private val context: AuthenticatedRequestContext,
    private val expiresAtElapsedMs: Long,
    private val elapsedMs: () -> Long,
    private val current: (AuthenticatedRequestContext) -> Boolean,
) : RemotePlaybackSourceGuard {
    private val retired = AtomicBoolean(false)
    private val activePlayback = AtomicBoolean(false)

    override fun isCurrent(): Boolean {
        if (retired.get()) return false
        if (!current(context)) retired.set(true)
        if (!activePlayback.get() && elapsedMs() >= expiresAtElapsedMs) retired.set(true)
        return !retired.get()
    }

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

    override fun retire() {
        retired.set(true)
    }
}

private fun isQualifiedLiteShortIdentity(request: com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest): Boolean {
    val binding = request.remoteBinding ?: return false
    if (binding.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)) return false
    return when (val identity = request.identity) {
        is RemotePlaybackSourceIdentity.CanonicalCatalog ->
            binding.nativeIdentity.role == KugouNativeIdentityRole.MIX_SONG_ID &&
                binding.nativeIdentity.value == identity.catalogRef.nativeId &&
                identity.catalogRef.nativeId.matches(Regex("[1-9][0-9]*"))
        is RemotePlaybackSourceIdentity.KugouProviderNative ->
            binding.nativeIdentity.role == KugouNativeIdentityRole.ALBUM_AUDIO_ID &&
                binding.nativeIdentity.value == identity.albumAudioId &&
                identity.albumAudioId.matches(Regex("[1-9][0-9]*"))
    }
}
