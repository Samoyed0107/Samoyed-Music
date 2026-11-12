package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.coroutineContext

/**
 * One Lite source entry for every qualified queue producer.
 *
 * The legacy, independently admitted device-registration source remains the authority for
 * Standard Free playback. The Stage-A resolver alone decides VIP rendition/access using current
 * Lite session evidence; a queue badge never grants VIP. There is no Standard backend fallback.
 */
internal class KugouLiteUnifiedPlaybackSourceRepository(
    private val freeStandard: RemotePlaybackSourceRepository,
    private val vip: suspend (LiteVipSourceRequest) -> LiteVipSourceResult,
    private val shortVip: (suspend (LiteVipSourceRequest) -> LiteVipSourceResult)? = null,
    private val sessionGeneration: (() -> Any?)? = null,
    private val authenticatedAttempt: () -> Boolean = { true },
    private val authenticatedContext: (() -> AuthenticatedRequestContext?)? = null,
    private val prepareLiteDevice: (suspend (AuthenticatedRequestContext?) -> Unit)? = null,
) : RemotePlaybackSourceRepository {
    override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult {
        if (request.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)) {
            return RemotePlaybackSourceResult.Failure(
                RemotePlaybackSourceFailure.InvalidSource("Lite playback backend is unqualified."),
            )
        }

        // Capture authority before any suspend. A later registration must never let an A request
        // observe B's account/session. Public Free remains independent of that auth fence.
        val initialGeneration = sessionGeneration?.invoke()
        val initialAuthContext = authenticatedContext?.invoke()
        val capturedAuthenticatedAttempt = initialAuthContext != null || authenticatedAttempt()
        fun attemptCurrent(): Boolean =
            !capturedAuthenticatedAttempt ||
                sessionGeneration == null ||
                sessionGeneration.invoke() == initialGeneration
        fun stale(): RemotePlaybackSourceResult =
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired)

        var devicePreparationAttempted = false
        var devicePreparationSucceeded = false
        suspend fun prepareDeviceOnce(): Boolean {
            if (devicePreparationAttempted) return devicePreparationSucceeded
            devicePreparationAttempted = true
            devicePreparationSucceeded = try {
                val prepare = prepareLiteDevice
                if (prepare == null) false else {
                    prepare(initialAuthContext)
                    true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            return devicePreparationSucceeded
        }
        val quality = request.requestedQuality ?: AudioQuality.Standard
        if (quality == AudioQuality.Standard) {
            val standardRequest = request.copy(requestedQuality = AudioQuality.Standard)
            var freeResult = freeStandard.resolve(standardRequest)
            if (freeResult is RemotePlaybackSourceResult.Success) return freeResult

            var freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
            if (freeFailure == RemotePlaybackSourceFailure.DeviceValidationRequired &&
                prepareDeviceOnce()
            ) {
                freeResult = freeStandard.resolve(standardRequest)
                if (freeResult is RemotePlaybackSourceResult.Success) return freeResult
                freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
            }

            val knownVipFreeRejection =
                request.playbackAccess == PlaybackAccess.VipRequired &&
                    freeFailure == RemotePlaybackSourceFailure.InvalidResponse
            val shortEligible = freeFailure in setOf(
                RemotePlaybackSourceFailure.SourceMissing,
                RemotePlaybackSourceFailure.VipRequired,
                RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
                RemotePlaybackSourceFailure.ResourceRedirect,
                RemotePlaybackSourceFailure.DeviceValidationRequired,
            ) || knownVipFreeRejection
            LiteCdCampaignDiagnostics.freePathDecision(
                freeFailure,
                request.playbackAccess == PlaybackAccess.VipRequired,
                shortEligible,
                shortVip != null,
                attemptCurrent(),
            )
            if (!shortEligible) {
                LiteAudioPlaybackDiagnostics.emit(
                    coroutineContext[PlaybackDiagnosticAttempt],
                    LiteAudioPlaybackDiagnostics.Stage.SHORT_PATH_NOT_ENTERED,
                    "FREE_TERMINAL",
                )
                return freeResult
            }

            // A request that started anonymous must not borrow an account that appears later.
            if (!capturedAuthenticatedAttempt) return freeResult
            prepareDeviceOnce()
            if (!attemptCurrent()) return stale()

            val sourceRequest = LiteVipSourceRequest(
                playback = standardRequest,
                qualityIntent = when (request.qualityIntent) {
                    RemotePlaybackQualityIntent.EXACT_MANUAL -> LiteVipQualityIntent.EXACT_MANUAL
                    RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK -> LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK
                },
                allowProviderFreeListenAuthorization =
                    freeFailure == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
                expectedAuthContext = initialAuthContext,
            )
            val shortResolver = shortVip
            val sourceResult = if (shortResolver != null) shortResolver(sourceRequest) else vip(sourceRequest)
            if (!attemptCurrent()) return stale()
            return when (sourceResult) {
                is LiteVipSourceResult.Success -> {
                    val source = sourceResult.source
                    if (source.effectiveQuality == AudioQuality.Standard &&
                        source.resolvedQuality == AudioQuality.Standard &&
                        source.playable.resolvedQuality == AudioQuality.Standard
                    ) RemotePlaybackSourceResult.Success(source.playable)
                    else RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.InvalidResponse)
                }
                is LiteVipSourceResult.Failure -> {
                    if (shortResolver != null) {
                        RemotePlaybackSourceResult.Failure(sourceResult.failure.toRemoteFailure())
                    } else if (sourceResult.failure == LiteVipSourceFailure.LoggedOut ||
                        sourceResult.failure == LiteVipSourceFailure.Restoring
                    ) {
                        freeResult
                    } else {
                        RemotePlaybackSourceResult.Failure(sourceResult.failure.toRemoteFailure())
                    }
                }
            }
        }

        // High/VIP resolution is account-bound. Capture-before-suspend prevents an old request
        // from borrowing a newly logged-in account; preference fallback may still use public Free.
        val vipResult = if (!capturedAuthenticatedAttempt) {
            LiteVipSourceResult.Failure(LiteVipSourceFailure.LoggedOut)
        } else {
            prepareDeviceOnce()
            if (!attemptCurrent()) {
                LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession)
            } else {
                vip(
                    LiteVipSourceRequest(
                        playback = request,
                        qualityIntent = when (request.qualityIntent) {
                            RemotePlaybackQualityIntent.EXACT_MANUAL -> LiteVipQualityIntent.EXACT_MANUAL
                            RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK ->
                                LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK
                        },
                        expectedAuthContext = initialAuthContext,
                    ),
                )
            }
        }
        val fencedVipResult = if (
            vipResult is LiteVipSourceResult.Success &&
            capturedAuthenticatedAttempt &&
            !attemptCurrent()
        ) {
            LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession)
        } else {
            vipResult
        }
        if (fencedVipResult is LiteVipSourceResult.Success) {
            return RemotePlaybackSourceResult.Success(fencedVipResult.source.playable)
        }
        val failure = (fencedVipResult as LiteVipSourceResult.Failure).failure

        // Exact Manual never silently downgrades. Invalid source identity is also terminal.
        if (request.qualityIntent == RemotePlaybackQualityIntent.EXACT_MANUAL ||
            failure in setOf(
                LiteVipSourceFailure.WrongBackend,
                LiteVipSourceFailure.InvalidIdentity,
            )
        ) {
            return RemotePlaybackSourceResult.Failure(failure.toRemoteFailure())
        }

        LiteAudioPlaybackDiagnostics.emitRenditionDecision(
            coroutineContext[PlaybackDiagnosticAttempt],
            requested = quality,
            candidate = null,
            effective = AudioQuality.Standard,
            result = "STANDARD_FALLBACK_ENTERED",
        )

        val standardRequest = request.copy(requestedQuality = AudioQuality.Standard)
        var freeResult = freeStandard.resolve(standardRequest)
        if (freeResult is RemotePlaybackSourceResult.Success) return freeResult

        var freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
        if (freeFailure == RemotePlaybackSourceFailure.DeviceValidationRequired &&
            prepareDeviceOnce()
        ) {
            freeResult = freeStandard.resolve(standardRequest)
            if (freeResult is RemotePlaybackSourceResult.Success) return freeResult
            freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
        }

        if (freeFailure in setOf(
                RemotePlaybackSourceFailure.SourceMissing,
                RemotePlaybackSourceFailure.VipRequired,
                RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
                RemotePlaybackSourceFailure.ResourceRedirect,
                RemotePlaybackSourceFailure.DeviceValidationRequired,
            )
        ) {
            // Short is independently authorized but still account-bound. Never borrow a later login.
            if (capturedAuthenticatedAttempt) {
                prepareDeviceOnce()
                if (!attemptCurrent()) return stale()
                val shortResult = shortVip?.invoke(
                    LiteVipSourceRequest(
                        playback = standardRequest,
                        qualityIntent = LiteVipQualityIntent.EXACT_MANUAL,
                        allowProviderFreeListenAuthorization =
                            freeFailure == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
                        expectedAuthContext = initialAuthContext,
                    ),
                )
                if (!attemptCurrent()) return stale()
                if (shortResult is LiteVipSourceResult.Success) {
                    val source = shortResult.source
                    if (source.effectiveQuality == AudioQuality.Standard &&
                        source.resolvedQuality == AudioQuality.Standard &&
                        source.playable.resolvedQuality == AudioQuality.Standard
                    ) return RemotePlaybackSourceResult.Success(source.playable)
                    return RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.InvalidResponse)
                }
                if (shortResult is LiteVipSourceResult.Failure &&
                    shortResult.failure in setOf(
                        LiteVipSourceFailure.AccessDenied,
                        LiteVipSourceFailure.StaleSession,
                        LiteVipSourceFailure.InvalidIdentity,
                        LiteVipSourceFailure.InvalidProviderResponse,
                        LiteVipSourceFailure.MissingContentAuthorization,
                        LiteVipSourceFailure.Network,
                        LiteVipSourceFailure.Timeout,
                        LiteVipSourceFailure.RateLimited,
                    )
                ) return RemotePlaybackSourceResult.Failure(shortResult.failure.toRemoteFailure())
                if (shortResult is LiteVipSourceResult.Failure &&
                    shortResult.failure is LiteVipSourceFailure.ReAuthRequired
                ) return RemotePlaybackSourceResult.Failure(shortResult.failure.toRemoteFailure())
            }
        }
        return RemotePlaybackSourceResult.Failure(
            freeFailure.takeUnless {
                it == RemotePlaybackSourceFailure.SourceMissing ||
                    it == RemotePlaybackSourceFailure.VipRequired ||
                    it == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired
            } ?: failure.toRemoteFailure(),
        )
    }
}

internal fun LiteVipSourceFailure.toRemoteFailure(): RemotePlaybackSourceFailure = when (this) {
    LiteVipSourceFailure.WrongBackend, LiteVipSourceFailure.InvalidIdentity ->
        RemotePlaybackSourceFailure.InvalidSource("Lite playback identity is unqualified.")
    LiteVipSourceFailure.Restoring, LiteVipSourceFailure.LoggedOut ->
        RemotePlaybackSourceFailure.AuthRequired
    is LiteVipSourceFailure.ReAuthRequired -> RemotePlaybackSourceFailure.AuthRequired
    LiteVipSourceFailure.DeviceValidationRequired -> RemotePlaybackSourceFailure.DeviceValidationRequired
    LiteVipSourceFailure.Network -> RemotePlaybackSourceFailure.Transport(RemoteDataError.Network)
    LiteVipSourceFailure.Timeout -> RemotePlaybackSourceFailure.Transport(RemoteDataError.Timeout)
    LiteVipSourceFailure.RateLimited -> RemotePlaybackSourceFailure.Transport(RemoteDataError.RateLimited)
    LiteVipSourceFailure.AccessDenied -> RemotePlaybackSourceFailure.AccessDenied
    LiteVipSourceFailure.StaleSession -> RemotePlaybackSourceFailure.AuthRequired
    is LiteVipSourceFailure.TransientAuthFailure -> RemotePlaybackSourceFailure.AuthRequired
    LiteVipSourceFailure.InsufficientEntitlement -> RemotePlaybackSourceFailure.VipRequired
    LiteVipSourceFailure.MissingContentAuthorization -> RemotePlaybackSourceFailure.CatalogRestricted
    LiteVipSourceFailure.UnsupportedPageAuthorization ->
        RemotePlaybackSourceFailure.InvalidSource("Lite page authorization is unsupported.")
    LiteVipSourceFailure.IdentityHydrationFailed ->
        RemotePlaybackSourceFailure.InvalidSource("Lite audio identity could not be qualified.")
    is LiteVipSourceFailure.RenditionIdentityMismatch -> RemotePlaybackSourceFailure.SourceMissing
    LiteVipSourceFailure.SourceUnavailable -> RemotePlaybackSourceFailure.SourceMissing
    LiteVipSourceFailure.MediaUriRejected, LiteVipSourceFailure.InvalidProviderResponse ->
        RemotePlaybackSourceFailure.InvalidResponse
    is LiteVipSourceFailure.ProviderFailure ->
        RemotePlaybackSourceFailure.Transport(RemoteDataError.ProviderFailure(statusCode, null))
}
