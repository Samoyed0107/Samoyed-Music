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
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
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
    private val prepareLiteDevice: (suspend () -> Unit)? = null,
) : RemotePlaybackSourceRepository {
    override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult {
        if (request.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)) {
            return RemotePlaybackSourceResult.Failure(
                RemotePlaybackSourceFailure.InvalidSource("Lite playback backend is unqualified."),
            )
        }
        // Acquire a source-backed device registration on first actual Lite
        // playback use, not at Application startup and not behind a manual UI.
        // Failure does NOT block other independent authenticated source routes.
        try {
            prepareLiteDevice?.invoke()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Provider paths report their own failures; never fabricate a DFID.
        }
        // Bind the whole high -> free -> short attempt to its initial Lite authority.
        // In particular, an A->B switch must not silently authorize B for A's queue attempt.
        val initialGeneration = sessionGeneration?.invoke()
        val capturedAuthenticatedAttempt = authenticatedAttempt()
        fun attemptCurrent(): Boolean = sessionGeneration == null || sessionGeneration.invoke() == initialGeneration
        fun stale(): RemotePlaybackSourceResult =
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AccessDenied)
        fun bindAuthenticatedFallback(source: RemotePlayableSource): RemotePlayableSource {
            if (sessionGeneration == null || !capturedAuthenticatedAttempt) return source
            val delegate = source.guard
            val retired = AtomicBoolean(false)
            val fenced = object : RemotePlaybackSourceGuard {
                override val exactUri: String = source.uri
                override fun isCurrent(): Boolean {
                    if (retired.get()) return false
                    if (!attemptCurrent() || delegate?.isCurrent() == false) retired.set(true)
                    return !retired.get()
                }
                override fun activateForPlayback(): Boolean {
                    if (!isCurrent() || delegate?.activateForPlayback() == false) {
                        retire()
                        return false
                    }
                    return isCurrent()
                }
                override fun retire() {
                    retired.set(true)
                    delegate?.retire()
                }
            }
            return source.copy(guard = fenced)
        }
        val quality = request.requestedQuality ?: AudioQuality.Standard
        if (quality == AudioQuality.Standard) {
            // Even an otherwise VIP-labeled song may have a genuinely Free Standard rendition.
            // Free success is meaningful only when the original Provider validates the source.
            val freeResult = freeStandard.resolve(request.copy(requestedQuality = AudioQuality.Standard))
            if (freeResult is RemotePlaybackSourceResult.Success) return freeResult
            if (!attemptCurrent()) return stale()
            val freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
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
            val sourceRequest = LiteVipSourceRequest(
                request,
                qualityIntent = when (request.qualityIntent) {
                    RemotePlaybackQualityIntent.EXACT_MANUAL -> LiteVipQualityIntent.EXACT_MANUAL
                    RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK -> LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK
                },
                allowProviderFreeListenAuthorization =
                    freeFailure == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
            )
            val shortResolver = shortVip
            val vipResult = if (shortResolver != null) shortResolver(sourceRequest) else vip(sourceRequest)
            if (!attemptCurrent()) return stale()
            return when (vipResult) {
                is LiteVipSourceResult.Success -> {
                    val source = vipResult.source
                    if (source.effectiveQuality == AudioQuality.Standard &&
                        source.resolvedQuality == AudioQuality.Standard &&
                        source.playable.resolvedQuality == AudioQuality.Standard
                    ) RemotePlaybackSourceResult.Success(source.playable)
                    else RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.InvalidResponse)
                }
                is LiteVipSourceResult.Failure -> {
                    if (shortResolver != null) {
                        RemotePlaybackSourceResult.Failure(vipResult.failure.toRemoteFailure())
                    } else if (vipResult.failure == LiteVipSourceFailure.LoggedOut ||
                        vipResult.failure == LiteVipSourceFailure.Restoring
                    ) {
                        freeResult
                    } else {
                        RemotePlaybackSourceResult.Failure(vipResult.failure.toRemoteFailure())
                    }
                }
            }
        }

        val vipResult = vip(
            LiteVipSourceRequest(
                playback = request,
                qualityIntent = when (request.qualityIntent) {
                    RemotePlaybackQualityIntent.EXACT_MANUAL -> LiteVipQualityIntent.EXACT_MANUAL
                    RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK ->
                        LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK
                },
            ),
        )
        if (!attemptCurrent()) return stale()
        if (vipResult is LiteVipSourceResult.Success) {
            return RemotePlaybackSourceResult.Success(vipResult.source.playable)
        }
        val failure = (vipResult as LiteVipSourceResult.Failure).failure
        // High-quality denial (including HTTP 400) never grants VIP audio.
        // It also cannot deny an independently authorized Standard source:
        // resolve each source on its own backend/session/provider merits.
        if (request.qualityIntent == RemotePlaybackQualityIntent.EXACT_MANUAL ||
            failure in setOf(
                LiteVipSourceFailure.WrongBackend,
                LiteVipSourceFailure.InvalidIdentity,
                LiteVipSourceFailure.StaleSession,
            )
        ) {
            return RemotePlaybackSourceResult.Failure(failure.toRemoteFailure())
        }

        LiteAudioPlaybackDiagnostics.emitRenditionDecision(
            kotlin.coroutines.coroutineContext[com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt],
            requested = quality,
            candidate = null,
            effective = AudioQuality.Standard,
            result = "STANDARD_FALLBACK_ENTERED",
        )
        // First prefer an independently admitted Free Standard source. If it is absent,
        // a valid Lite session may independently authorize VIP Standard via the Short Path.
        // Never reuse the high-tier rendition, hash, grant or source URL as Standard.
        val standardRequest = request.copy(requestedQuality = AudioQuality.Standard)
        val freeResult = freeStandard.resolve(standardRequest)
        if (!attemptCurrent()) return stale()
        if (freeResult is RemotePlaybackSourceResult.Success) {
            return RemotePlaybackSourceResult.Success(bindAuthenticatedFallback(freeResult.source))
        }
        if ((freeResult as? RemotePlaybackSourceResult.Failure)?.failure in setOf(
                RemotePlaybackSourceFailure.SourceMissing,
                RemotePlaybackSourceFailure.VipRequired,
                RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
                RemotePlaybackSourceFailure.ResourceRedirect,
                RemotePlaybackSourceFailure.DeviceValidationRequired,
            )
        ) {
            val freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
            val shortResult = shortVip?.invoke(
                LiteVipSourceRequest(
                    standardRequest,
                    LiteVipQualityIntent.EXACT_MANUAL,
                    allowProviderFreeListenAuthorization =
                        freeFailure == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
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
        val terminalFreeFailure = (freeResult as? RemotePlaybackSourceResult.Failure)?.failure
        return RemotePlaybackSourceResult.Failure(
            terminalFreeFailure?.takeUnless {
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
    LiteVipSourceFailure.AccessDenied, LiteVipSourceFailure.StaleSession ->
        RemotePlaybackSourceFailure.AccessDenied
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
