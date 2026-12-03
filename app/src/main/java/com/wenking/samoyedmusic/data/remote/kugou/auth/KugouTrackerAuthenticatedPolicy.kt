package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_SOURCE_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityRepository
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestSigner
import com.wenking.samoyedmusic.data.remote.kugou.KugouSourceKeySigner
import com.wenking.samoyedmusic.data.remote.kugou.KugouTrackerBehavior
import com.wenking.samoyedmusic.data.remote.kugou.kugouAndroidHeaders
import com.wenking.samoyedmusic.data.remote.kugou.kugouAudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.toKugouQuality
import com.wenking.samoyedmusic.diagnostics.PlaybackDeviceRegisteredState
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticFailureClass
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecords
import com.wenking.samoyedmusic.diagnostics.PlaybackPreFinalInvalidReason
import com.wenking.samoyedmusic.diagnostics.PlaybackSessionProfile
import com.wenking.samoyedmusic.diagnostics.PlaybackSigningFamily
import com.wenking.samoyedmusic.diagnostics.PlaybackTrackerStage
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability
import com.wenking.samoyedmusic.feature.account.auth.ProviderSessionInvalidation
import com.wenking.samoyedmusic.feature.account.auth.ProviderSessionInvalidationResult
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import kotlin.coroutines.coroutineContext

internal val KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE = AuthenticatedRequestPurpose("tracker-source")
internal const val KUGOU_TRACKER_USER_VERIFY_ENDPOINT = "/v1/user_verify"
internal const val KUGOU_TRACKER_AUTHORIZATION_ENDPOINT = "/v1/authorization"
internal const val KUGOU_TRACKER_SOURCE_ENDPOINT = "/v5/url"
private const val KUGOU_TRACKER_AUTH_CLIENT_VERSION = "11561"
private const val KUGOU_TRACKER_MODULE_ID = "51"

internal fun kugouTrackerUserVerifyRequest(): AuthenticatedRequest = AuthenticatedRequest(
    backend = KugouBackend.STANDARD,
    purpose = KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE,
    endpoint = KUGOU_TRACKER_USER_VERIFY_ENDPOINT,
)

internal fun kugouTrackerAuthorizationRequest(
    albumAudioId: String,
    fileHash: String,
    userAuthorization: String,
): AuthenticatedRequest = AuthenticatedRequest(
    backend = KugouBackend.STANDARD,
    purpose = KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE,
    endpoint = KUGOU_TRACKER_AUTHORIZATION_ENDPOINT,
    query = linkedMapOf(
        "authorization" to userAuthorization,
        "album_audio_id" to albumAudioId,
        "hash" to fileHash.trim().lowercase(),
    ),
)

internal fun kugouAuthenticatedTrackerRequest(
    albumAudioId: String,
    albumId: String?,
    fileHash: String,
    requestedQuality: AudioQuality?,
    behavior: KugouTrackerBehavior,
    trackAuthorization: String,
    openTime: String,
): AuthenticatedRequest {
    val normalizedHash = fileHash.trim().lowercase().takeIf(String::isNotEmpty)
        ?: throw IllegalArgumentException("Authenticated tracker FileHash must be nonblank.")
    val quality = when (requestedQuality) {
        null -> requireNotNull(AudioQuality.Standard.toKugouQuality())
        else -> requestedQuality.toKugouQuality()
            ?: throw IllegalArgumentException("Unknown audio quality is not an authenticated tracker tier.")
    }
    return AuthenticatedRequest(
        backend = KugouBackend.STANDARD,
        purpose = KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE,
        endpoint = KUGOU_TRACKER_SOURCE_ENDPOINT,
        method = "GET",
        query = linkedMapOf<String, String>().apply {
            put("album_audio_id", albumAudioId)
            albumId?.let { put("album_id", it) }
            put("hash", normalizedHash)
            put("quality", quality)
            put("behavior", behavior.wireValue)
            put("auth", trackAuthorization)
            put("open_time", openTime)
        },
    )
}

internal class KugouTrackerAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : StandardKugouAuthenticatedRequestPolicy() {
    override fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        if (request.purpose != KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE) rejectTracker("Tracker purpose mismatch.")
        if (request.method != "GET") rejectTracker("Tracker accepts only GET.")
        if (request.body != null || request.binaryBody != null) rejectTracker("Tracker request body is forbidden.")
        if (credential.accountIdentity.provider != AccountProvider.KUGOU) rejectTracker("Tracker requires Kugou credentials.")

        val userId = credential.accountIdentity.nativeUserId.trim().takeIf(String::isNotEmpty)
            ?: rejectTracker("Tracker userid is unavailable.")
        val token = credential.token.trim().takeIf(String::isNotEmpty)
            ?: rejectTracker("Tracker token is unavailable.")
        val dfid = device.dfid?.trim()?.takeIf(String::isNotEmpty) ?: "-"
        val context = KugouAnonymousContext(
            mid = device.mid,
            uuid = device.uuid,
            dfid = dfid,
            userId = userId,
        )
        val prepared = when (request.endpoint) {
            KUGOU_TRACKER_USER_VERIFY_ENDPOINT -> {
                if (request.query.isNotEmpty()) rejectTracker("Tracker user verification query mismatch.")
                buildGrantRequest(context, token, request.endpoint, KUGOU_CLIENT_VERSION, emptyMap())
            }
            KUGOU_TRACKER_AUTHORIZATION_ENDPOINT -> {
                if (request.query.keys != AUTHORIZATION_LOGICAL_KEYS) {
                    rejectTracker("Tracker authorization query mismatch.")
                }
                val albumAudioId = requirePositiveId(request.query.getValue("album_audio_id"), "album audio")
                val hash = requireHash(request.query.getValue("hash"))
                val authorization = request.query.getValue("authorization").takeIf(String::isNotBlank)
                    ?: rejectTracker("Tracker user authorization is unavailable.")
                buildGrantRequest(
                    context,
                    token,
                    request.endpoint,
                    KUGOU_TRACKER_AUTH_CLIENT_VERSION,
                    linkedMapOf(
                        "authorization" to authorization,
                        "album_audio_id" to albumAudioId,
                        "hash" to hash,
                    ),
                )
            }
            KUGOU_TRACKER_SOURCE_ENDPOINT -> prepareFinalSource(request, context, token)
            else -> rejectTracker("Tracker endpoint mismatch.")
        }
        return KugouPreparedAuthenticatedRequest(prepared)
    }

    private fun prepareFinalSource(
        request: AuthenticatedRequest,
        context: KugouAnonymousContext,
        token: String,
    ): Request {
        if (request.query.keys !in TRACKER_FINAL_LOGICAL_KEY_SETS) {
            rejectTracker("Tracker final logical query mismatch.")
        }
        val albumAudioId = requirePositiveId(request.query.getValue("album_audio_id"), "album audio")
        val albumId = request.query["album_id"]?.let { requirePositiveId(it, "album") }
        val hash = requireHash(request.query.getValue("hash"))
        val quality = kugouAudioQuality(request.query.getValue("quality"))
            ?: rejectTracker("Tracker quality is unsupported.")
        val behavior = when (request.query.getValue("behavior")) {
            KugouTrackerBehavior.Play.wireValue -> KugouTrackerBehavior.Play
            KugouTrackerBehavior.Download.wireValue -> KugouTrackerBehavior.Download
            else -> rejectTracker("Tracker behavior is unsupported.")
        }
        val trackAuthorization = request.query.getValue("auth").takeIf(String::isNotBlank)
            ?: rejectTracker("Tracker per-track authorization is unavailable.")
        val openTime = request.query.getValue("open_time").takeIf { it.isNotBlank() && it != "0" }
            ?: rejectTracker("Tracker open time is unavailable.")
        return buildAuthenticatedSourceRequest(
            context = context,
            token = token,
            albumAudioId = albumAudioId,
            albumId = albumId,
            fileHash = hash,
            requestedQuality = quality,
            behavior = behavior,
            trackAuthorization = trackAuthorization,
            openTime = openTime,
        )
    }

    private fun buildGrantRequest(
        context: KugouAnonymousContext,
        token: String,
        endpoint: String,
        clientVersion: String,
        extras: Map<String, String>,
    ): Request {
        val clientTime = clockSeconds().toString()
        val parameters = authenticatedCommonParameters(context, token, clientVersion, clientTime).apply {
            putAll(extras)
        }
        parameters["signature"] = KugouRequestSigner.sign(parameters)
        val url = "https://trackercdngz.kugou.com$endpoint".toHttpUrl().newBuilder()
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        return Request.Builder().url(url).get().kugouAndroidHeaders(context = context, clientTime = clientTime).build()
    }

    private fun buildAuthenticatedSourceRequest(
        context: KugouAnonymousContext,
        token: String,
        albumAudioId: String,
        albumId: String?,
        fileHash: String,
        requestedQuality: AudioQuality,
        behavior: KugouTrackerBehavior,
        trackAuthorization: String,
        openTime: String,
    ): Request {
        val clientTime = clockSeconds().toString()
        val parameters = authenticatedCommonParameters(
            context,
            token,
            KUGOU_TRACKER_AUTH_CLIENT_VERSION,
            clientTime,
        ).apply {
            albumId?.let { put("album_id", it) }
            put("area_code", "1")
            put("module", "")
            put("hash", fileHash)
            put("need_m", "0")
            put("ssa_flag", "is_fromtrack")
            put("version", KUGOU_SOURCE_CLIENT_VERSION)
            put("open_time", openTime)
            put("ptype", "0")
            // Download must retain the advertised MP3/FLAC rendition identity, not an OGG transcode.
            put("need_ogg", if (behavior == KugouTrackerBehavior.Download) "0" else "1")
            put("page_id", "151369488")
            put("auth", trackAuthorization)
            put("mtype", "0")
            put("quality", requireNotNull(requestedQuality.toKugouQuality()))
            put("album_audio_id", albumAudioId)
            put("behavior", behavior.wireValue)
            put("pid", "2")
            put("cmd", "26")
            put("ppage_id", "463467626,350369493,788954147")
            put("pidversion", "3001")
            put("cdnBackup", "1")
        }
        parameters["key"] = KugouSourceKeySigner.sign(fileHash, context.mid, KUGOU_APP_ID, context.userId)
        parameters["signature"] = KugouRequestSigner.sign(parameters)
        val url = "https://gateway.kugou.com/v5/url".toHttpUrl().newBuilder()
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        return Request.Builder().url(url).get()
            .kugouAndroidHeaders("trackercdn.kugou.com", context, clientTime)
            .build()
    }
}

internal sealed interface KugouAuthenticatedTrackerFailure {
    data object HydrationUnauthorized : KugouAuthenticatedTrackerFailure
    data object Restoring : KugouAuthenticatedTrackerFailure
    data object LoggedOut : KugouAuthenticatedTrackerFailure
    data class ReAuthRequired(val error: AuthFailure) : KugouAuthenticatedTrackerFailure
    data class TransientAuthFailure(val error: AuthFailure) : KugouAuthenticatedTrackerFailure
    data object StaleSession : KugouAuthenticatedTrackerFailure
    data object AccessDenied : KugouAuthenticatedTrackerFailure
    data object RateLimited : KugouAuthenticatedTrackerFailure
    data object SourceMissing : KugouAuthenticatedTrackerFailure
    data class PreFinalSourceMissing(val stage: TrackerDispatchStage) : KugouAuthenticatedTrackerFailure
    data object IdentityHydrationSourceMissing : KugouAuthenticatedTrackerFailure
    data object InvalidResponse : KugouAuthenticatedTrackerFailure
    data object Transport : KugouAuthenticatedTrackerFailure
    data class ProviderFailure(val statusCode: Int?) : KugouAuthenticatedTrackerFailure
}

internal sealed interface KugouAuthenticatedTrackerDataResult<out T> {
    data class Success<T>(val value: T) : KugouAuthenticatedTrackerDataResult<T>
    data class Failure(val failure: KugouAuthenticatedTrackerFailure, val automaticRecoveryAllowed: Boolean = false) : KugouAuthenticatedTrackerDataResult<Nothing>
}

internal enum class TrackerDispatchStage { USER_VERIFY, TRACK_AUTHORIZATION, FINAL_SOURCE }

internal class KugouAuthenticatedResolutionBinding(
    val context: AuthenticatedRequestContext?,
    val isCurrent: () -> Boolean,
)

internal class KugouAuthenticatedTrackerClient(
    private val runtime: ProductionAuthRuntime,
    private val beforeStageDispatch: (TrackerDispatchStage) -> Unit = {},
) {
    fun captureResolutionBinding(): KugouAuthenticatedResolutionBinding {
        val captured = runtime.authenticatedRequestContext
        return KugouAuthenticatedResolutionBinding(captured) {
            if (captured == null) runtime.authenticatedRequestContext == null
            else runtime.isCurrent(captured)
        }
    }

    suspend fun fetch(
        albumAudioId: String,
        albumId: String?,
        fileHash: String,
        requestedQuality: AudioQuality?,
        behavior: KugouTrackerBehavior,
        identityLookup: KugouAudioIdentityLookup? = null,
        binding: KugouAuthenticatedResolutionBinding? = null,
    ): KugouAuthenticatedTrackerDataResult<String> {
        val diagnostic = coroutineContext[PlaybackDiagnosticAttempt]
        fun preFinalInvalid(reason: PlaybackPreFinalInvalidReason): KugouAuthenticatedTrackerDataResult.Failure {
            diagnostic?.let { attempt ->
                PlaybackVipRankDiagnostics.emit(PlaybackDiagnosticRecords.preFinalInvalid(attempt, reason))
            }
            return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
        }
        if (binding != null && !binding.isCurrent()) {
            return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession)
        }
        val context = if (binding != null) {
            binding.context ?: return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.LoggedOut)
        } else when (val availability = runtime.mediaAuthAvailability()) {
            is ProductionMediaAuthAvailability.Available -> availability.context
            ProductionMediaAuthAvailability.Restoring ->
                return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.Restoring)
            ProductionMediaAuthAvailability.LoggedOut ->
                return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.LoggedOut)
            is ProductionMediaAuthAvailability.ReAuthRequired ->
                return KugouAuthenticatedTrackerDataResult.Failure(
                    KugouAuthenticatedTrackerFailure.ReAuthRequired(availability.error),
                )
            is ProductionMediaAuthAvailability.TransientFailure ->
                return KugouAuthenticatedTrackerDataResult.Failure(
                    KugouAuthenticatedTrackerFailure.TransientAuthFailure(availability.error),
                )
        }
        diagnostic?.let { attempt ->
            val sessionMetadata = runtime.sessionDiagnosticMetadata(context)
            val profile = sessionMetadata?.protocolProfile.toPlaybackSessionProfile()
            PlaybackVipRankDiagnostics.emit(
                PlaybackDiagnosticRecords.sessionProfile(
                    attempt = attempt,
                    profile = profile,
                    appId = if (profile == PlaybackSessionProfile.STANDARD) KUGOU_APP_ID.toIntOrNull() else null,
                    clientVersion = if (profile == PlaybackSessionProfile.STANDARD) KUGOU_TRACKER_AUTH_CLIENT_VERSION.toIntOrNull() else null,
                    signingFamily = when (profile) {
                        PlaybackSessionProfile.STANDARD -> PlaybackSigningFamily.STANDARD_ANDROID
                        PlaybackSessionProfile.LITE -> PlaybackSigningFamily.LITE_ANDROID
                        PlaybackSessionProfile.UNKNOWN -> PlaybackSigningFamily.UNKNOWN
                    },
                    currentGeneration = runtime.isCurrent(context),
                    tokenPresent = sessionMetadata?.tokenPresent == true,
                ),
            )
            val dfidPresent = !context.deviceContext.dfid.isNullOrBlank()
            PlaybackVipRankDiagnostics.emit(PlaybackDiagnosticRecords.dfid(attempt, dfidPresent))
            PlaybackVipRankDiagnostics.emit(
                PlaybackDiagnosticRecords.deviceState(
                    attempt,
                    if (dfidPresent) PlaybackDeviceRegisteredState.PRESENT_UNVERIFIED else PlaybackDeviceRegisteredState.MISSING,
                ),
            )
        }
        val hydratedIdentity = if (identityLookup != null) {
            when (val result = KugouAudioIdentityRepository().hydrate(identityLookup, context, runtime::isCurrent)) {
                is KugouAuthenticatedTrackerDataResult.Failure -> {
                    if (result.failure == KugouAuthenticatedTrackerFailure.HydrationUnauthorized) {
                        val invalidation = runtime.invalidateProviderSessionIfCurrent(
                            context, ProviderSessionInvalidation.Revoked,
                        )
                        return KugouAuthenticatedTrackerDataResult.Failure(
                            when (invalidation) {
                                ProviderSessionInvalidationResult.Stale -> KugouAuthenticatedTrackerFailure.StaleSession
                                ProviderSessionInvalidationResult.Invalidated ->
                                    KugouAuthenticatedTrackerFailure.ReAuthRequired(AuthFailure.InvalidCredentials)
                            },
                        )
                    }
                    return if (result.failure == KugouAuthenticatedTrackerFailure.SourceMissing) {
                        KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.IdentityHydrationSourceMissing)
                    } else result
                }
                is KugouAuthenticatedTrackerDataResult.Success -> result.value
            }
        } else null
        val normalizedAlbumAudioId = (hydratedIdentity?.albumAudioId ?: albumAudioId).trim().takeIf { POSITIVE_ID.matches(it) }
            ?: return preFinalInvalid(PlaybackPreFinalInvalidReason.TRACKER_ALBUM_AUDIO_ID_NORMALIZATION)
        val sourceAlbumId = albumId ?: hydratedIdentity?.albumId
        val normalizedAlbumId = sourceAlbumId?.trim()?.takeIf { POSITIVE_ID.matches(it) }
            ?: if (sourceAlbumId == null) null else {
                return preFinalInvalid(PlaybackPreFinalInvalidReason.TRACKER_ALBUM_ID_NORMALIZATION)
            }
        val normalizedHash = fileHash.trim().lowercase().takeIf { TRACKER_HASH.matches(it) }
            ?: return preFinalInvalid(PlaybackPreFinalInvalidReason.TRACKER_HASH_NORMALIZATION)

        val userVerify = executeCurrent(context, kugouTrackerUserVerifyRequest(), TrackerDispatchStage.USER_VERIFY)
        val userVerifyBody = when (userVerify) {
            is KugouAuthenticatedTrackerDataResult.Failure -> {
                diagnostic?.emitTrackerStage(
                    stage = PlaybackTrackerStage.USER_VERIFY,
                    failureClass = userVerify.failure.toDiagnosticFailureClass(
                        missingDfid = context.deviceContext.dfid.isNullOrBlank(),
                        observation = diagnostic.trackerObservation(PlaybackTrackerStage.USER_VERIFY),
                    ),
                )
                return userVerify
            }
            is KugouAuthenticatedTrackerDataResult.Success -> userVerify.value
        }
        val userAuthorization = parseUserAuthorization(
            userVerifyBody,
            context.accountIdentity.nativeUserId,
        )
        if (userAuthorization == null) {
            diagnostic?.let { attempt ->
                PlaybackVipRankDiagnostics.emit(
                    PlaybackDiagnosticRecords.preFinalInvalid(attempt, PlaybackPreFinalInvalidReason.USER_VERIFY_PARSE),
                )
            }
            diagnostic?.emitTrackerStage(
                stage = PlaybackTrackerStage.USER_VERIFY,
                failureClass = PlaybackDiagnosticFailureClass.INVALID_RESPONSE,
            )
            return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
        }
        diagnostic?.emitTrackerStage(
            stage = PlaybackTrackerStage.USER_VERIFY,
            failureClass = PlaybackDiagnosticFailureClass.NONE,
            authPresent = true,
        )

        val authorization = executeCurrent(
            context,
            kugouTrackerAuthorizationRequest(normalizedAlbumAudioId, normalizedHash, userAuthorization),
            TrackerDispatchStage.TRACK_AUTHORIZATION,
        )
        val authorizationBody = when (authorization) {
            is KugouAuthenticatedTrackerDataResult.Failure -> {
                diagnostic?.emitTrackerStage(
                    stage = PlaybackTrackerStage.TRACK_AUTH,
                    failureClass = authorization.failure.toDiagnosticFailureClass(),
                )
                return authorization
            }
            is KugouAuthenticatedTrackerDataResult.Success -> authorization.value
        }
        val trackGrant = parseTrackAuthorization(
            authorizationBody,
            normalizedAlbumAudioId,
            normalizedHash,
            context.accountIdentity.nativeUserId,
        )
        if (trackGrant == null) {
            diagnostic?.let { attempt ->
                PlaybackVipRankDiagnostics.emit(
                    PlaybackDiagnosticRecords.preFinalInvalid(attempt, PlaybackPreFinalInvalidReason.TRACK_AUTH_PARSE),
                )
            }
            diagnostic?.emitTrackerStage(
                stage = PlaybackTrackerStage.TRACK_AUTH,
                failureClass = PlaybackDiagnosticFailureClass.INVALID_RESPONSE,
            )
            return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
        }
        diagnostic?.emitTrackerStage(
            stage = PlaybackTrackerStage.TRACK_AUTH,
            failureClass = PlaybackDiagnosticFailureClass.NONE,
            authPresent = true,
            openTimePresent = true,
        )
        diagnostic?.finalAuthPresent = trackGrant.authorization.isNotBlank()
        diagnostic?.finalOpenTimePresent = trackGrant.openTime.isNotBlank()

        return executeCurrent(
            context,
            kugouAuthenticatedTrackerRequest(
                albumAudioId = normalizedAlbumAudioId,
                albumId = normalizedAlbumId,
                fileHash = normalizedHash,
                requestedQuality = requestedQuality,
                behavior = behavior,
                trackAuthorization = trackGrant.authorization,
                openTime = trackGrant.openTime,
            ),
            TrackerDispatchStage.FINAL_SOURCE,
        )
    }

    private suspend fun executeCurrent(
        context: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext,
        request: AuthenticatedRequest,
        stage: TrackerDispatchStage,
    ): KugouAuthenticatedTrackerDataResult<String> {
        val diagnostic = coroutineContext[PlaybackDiagnosticAttempt]
        val diagnosticStage = stage.toPlaybackTrackerStage()
        diagnostic?.beginTrackerStage(diagnosticStage)
        beforeStageDispatch(stage)
        if (!runtime.isCurrent(context)) {
            return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession)
        }
        val response = context.executor.execute(request)
        diagnostic?.let { attempt ->
            val provider = response.safeTrackerProviderStatus()
            attempt.recordTrackerResponse(
                stage = diagnosticStage,
                httpStatus = response.statusCode,
                providerStatus = provider.first,
                providerErrorCode = provider.second,
            )
            if (provider.second == 20028) {
                PlaybackVipRankDiagnostics.emit(
                    PlaybackDiagnosticRecords.deviceState(attempt, PlaybackDeviceRegisteredState.CHALLENGED),
                )
            }
            if (diagnosticStage == PlaybackTrackerStage.FINAL_SOURCE) {
                val observation = attempt.trackerObservation(diagnosticStage)
                attempt.finalNetworkStarted = observation.networkStarted
                attempt.finalHttpStatus = observation.httpStatus
                attempt.finalProviderStatus = observation.providerStatus
                attempt.finalProviderErrorCode = observation.providerErrorCode
            }
        }
        if (!runtime.isCurrent(context)) {
            return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession)
        }
        val failure = responseFailure(response, context, stage)
        return if (failure == null) {
            KugouAuthenticatedTrackerDataResult.Success(response.body)
        } else {
            KugouAuthenticatedTrackerDataResult.Failure(failure,
                automaticRecoveryAllowed = response.automaticRecoveryAllowed)
        }
    }

    private fun responseFailure(
        response: AuthenticatedResponse,
        context: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext,
        stage: TrackerDispatchStage,
    ): KugouAuthenticatedTrackerFailure? = when (response.statusCode) {
        in 200..299 -> null
        AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> KugouAuthenticatedTrackerFailure.StaleSession
        401 -> when (runtime.invalidateProviderSessionIfCurrent(context, ProviderSessionInvalidation.Revoked)) {
            ProviderSessionInvalidationResult.Stale -> KugouAuthenticatedTrackerFailure.StaleSession
            ProviderSessionInvalidationResult.Invalidated ->
                KugouAuthenticatedTrackerFailure.ReAuthRequired(AuthFailure.InvalidCredentials)
        }
        403 -> KugouAuthenticatedTrackerFailure.AccessDenied
        404 -> if (stage == TrackerDispatchStage.FINAL_SOURCE) {
            KugouAuthenticatedTrackerFailure.SourceMissing
        } else {
            KugouAuthenticatedTrackerFailure.PreFinalSourceMissing(stage)
        }
        429 -> KugouAuthenticatedTrackerFailure.RateLimited
        599 -> KugouAuthenticatedTrackerFailure.Transport
        400, 501 -> KugouAuthenticatedTrackerFailure.InvalidResponse
        else -> KugouAuthenticatedTrackerFailure.ProviderFailure(response.statusCode)
    }
}

private fun TrackerDispatchStage.toPlaybackTrackerStage(): PlaybackTrackerStage = when (this) {
    TrackerDispatchStage.USER_VERIFY -> PlaybackTrackerStage.USER_VERIFY
    TrackerDispatchStage.TRACK_AUTHORIZATION -> PlaybackTrackerStage.TRACK_AUTH
    TrackerDispatchStage.FINAL_SOURCE -> PlaybackTrackerStage.FINAL_SOURCE
}

private fun String?.toPlaybackSessionProfile(): PlaybackSessionProfile = when {
    this == null -> PlaybackSessionProfile.UNKNOWN
    contains("standard", ignoreCase = true) -> PlaybackSessionProfile.STANDARD
    contains("lite", ignoreCase = true) || contains("concept", ignoreCase = true) -> PlaybackSessionProfile.LITE
    else -> PlaybackSessionProfile.UNKNOWN
}

private fun PlaybackDiagnosticAttempt.emitTrackerStage(
    stage: PlaybackTrackerStage,
    failureClass: PlaybackDiagnosticFailureClass,
    authPresent: Boolean = false,
    openTimePresent: Boolean = false,
) {
    val observation = trackerObservation(stage)
    PlaybackVipRankDiagnostics.emit(
        PlaybackDiagnosticRecords.trackerStage(
            attempt = this,
            stage = stage,
            attempted = true,
            networkStarted = observation.networkStarted,
            httpStatus = observation.httpStatus,
            providerStatus = observation.providerStatus,
            providerErrorCode = observation.providerErrorCode,
            failureClass = failureClass,
            authPresent = authPresent,
            openTimePresent = openTimePresent,
        ),
    )
}

private fun KugouAuthenticatedTrackerFailure.toDiagnosticFailureClass(
    missingDfid: Boolean = false,
    observation: com.wenking.samoyedmusic.diagnostics.PlaybackTrackerWireObservation? = null,
): PlaybackDiagnosticFailureClass {
    if (missingDfid && observation?.networkStarted == false) return PlaybackDiagnosticFailureClass.MISSING_DFID
    return when (this) {
        KugouAuthenticatedTrackerFailure.HydrationUnauthorized -> PlaybackDiagnosticFailureClass.AUTH_REQUIRED
        KugouAuthenticatedTrackerFailure.Restoring,
        KugouAuthenticatedTrackerFailure.LoggedOut,
        is KugouAuthenticatedTrackerFailure.ReAuthRequired,
        -> PlaybackDiagnosticFailureClass.AUTH_REQUIRED
        is KugouAuthenticatedTrackerFailure.TransientAuthFailure -> when (error) {
            AuthFailure.Network, AuthFailure.Timeout -> PlaybackDiagnosticFailureClass.TRANSPORT
            AuthFailure.RateLimited -> PlaybackDiagnosticFailureClass.RATE_LIMITED
            AuthFailure.InvalidResponse -> PlaybackDiagnosticFailureClass.INVALID_RESPONSE
            AuthFailure.AccessDenied -> PlaybackDiagnosticFailureClass.ACCESS_DENIED
            is AuthFailure.ProviderFailure -> PlaybackDiagnosticFailureClass.PROVIDER
            else -> PlaybackDiagnosticFailureClass.AUTH_REQUIRED
        }
        KugouAuthenticatedTrackerFailure.StaleSession -> PlaybackDiagnosticFailureClass.STALE_SESSION
        KugouAuthenticatedTrackerFailure.AccessDenied -> PlaybackDiagnosticFailureClass.ACCESS_DENIED
        KugouAuthenticatedTrackerFailure.RateLimited -> PlaybackDiagnosticFailureClass.RATE_LIMITED
        KugouAuthenticatedTrackerFailure.SourceMissing,
        is KugouAuthenticatedTrackerFailure.PreFinalSourceMissing,
        KugouAuthenticatedTrackerFailure.IdentityHydrationSourceMissing -> PlaybackDiagnosticFailureClass.SOURCE_MISSING
        KugouAuthenticatedTrackerFailure.InvalidResponse -> PlaybackDiagnosticFailureClass.INVALID_RESPONSE
        KugouAuthenticatedTrackerFailure.Transport -> PlaybackDiagnosticFailureClass.TRANSPORT
        is KugouAuthenticatedTrackerFailure.ProviderFailure -> PlaybackDiagnosticFailureClass.PROVIDER
    }
}

private fun AuthenticatedResponse.safeTrackerProviderStatus(): Pair<Int?, Int?> = try {
    val root = JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject ?: return null to null
    val status = root.text("status")?.toIntOrNull()
    val errorCode = (root.text("error_code") ?: root.text("errcode"))?.toIntOrNull()
    status to errorCode
} catch (_: RuntimeException) {
    null to null
}

private fun rejectTracker(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private data class TrackGrant(val authorization: String, val openTime: String)

private fun parseUserAuthorization(body: String, expectedUserId: String): String? {
    val data = parseGrantData(body) ?: return null
    if (!grantIdentityMatches(data, expectedUserId)) return null
    return data.text("auth")?.takeIf(String::isNotBlank)
}

private fun parseTrackAuthorization(
    body: String,
    expectedAlbumAudioId: String,
    expectedHash: String,
    expectedUserId: String,
): TrackGrant? {
    val data = parseGrantData(body) ?: return null
    if (!grantIdentityMatches(data, expectedUserId)) return null
    data.text("album_audio_id")?.let { if (it != expectedAlbumAudioId) return null }
    data.text("hash")?.let { if (!it.equals(expectedHash, ignoreCase = true)) return null }
    val authorization = data.text("auth")?.takeIf(String::isNotBlank) ?: return null
    val openTime = data.text("open_time")?.takeIf { it.isNotBlank() && it != "0" } ?: return null
    return TrackGrant(authorization, openTime)
}

private fun parseGrantData(body: String): JsonObject? {
    return try {
        val envelope = JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject ?: return null
        if (envelope.text("status") != "1") return null
        val error = envelope.text("error_code") ?: envelope.text("errcode") ?: "0"
        if (error != "0") return null
        envelope.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
    } catch (_: RuntimeException) {
        null
    }
}

private fun grantIdentityMatches(data: JsonObject, expectedUserId: String): Boolean {
    data.text("userid")?.let { if (it != expectedUserId.trim()) return false }
    data.text("module_id")?.let { if (it != KUGOU_TRACKER_MODULE_ID) return false }
    return true
}

private fun JsonObject.text(name: String): String? = try {
    get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf(String::isNotEmpty)
} catch (_: RuntimeException) {
    null
}

private fun authenticatedCommonParameters(
    context: KugouAnonymousContext,
    token: String,
    clientVersion: String,
    clientTime: String,
): LinkedHashMap<String, String> = linkedMapOf(
    "appid" to KUGOU_APP_ID,
    "clientver" to clientVersion,
    "clienttime" to clientTime,
    "dfid" to context.dfid,
    "mid" to context.mid,
    "uuid" to context.uuid,
    "userid" to context.userId,
    "token" to token,
    "module_id" to KUGOU_TRACKER_MODULE_ID,
)

private fun requireHash(value: String): String = value.trim().lowercase().takeIf(TRACKER_HASH::matches)
    ?: rejectTracker("Tracker FileHash is malformed.")

private fun requirePositiveId(value: String, label: String): String = value.trim().takeIf(POSITIVE_ID::matches)
    ?: rejectTracker("Tracker $label identity is malformed.")

private val AUTHORIZATION_LOGICAL_KEYS = setOf("authorization", "album_audio_id", "hash")
private val TRACKER_FINAL_REQUIRED_KEYS = setOf("album_audio_id", "hash", "quality", "behavior", "auth", "open_time")
private val TRACKER_FINAL_LOGICAL_KEY_SETS = setOf(TRACKER_FINAL_REQUIRED_KEYS, TRACKER_FINAL_REQUIRED_KEYS + "album_id")
private val TRACKER_HASH = Regex("[0-9a-f]{32}")
private val POSITIVE_ID = Regex("[1-9][0-9]*")
