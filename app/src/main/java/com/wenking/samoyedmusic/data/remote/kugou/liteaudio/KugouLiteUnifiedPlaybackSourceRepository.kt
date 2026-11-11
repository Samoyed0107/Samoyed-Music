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
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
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
    private val authenticatedContext: (() -> AuthenticatedRequestContext?)? = null,
    private val prepareLiteDevice: (suspend () -> Unit)? = null,
) : RemotePlaybackSourceRepository {
    override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult {
        if (request.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)) {
            return RemotePlaybackSourceResult.Failure(
                RemotePlaybackSourceFailure.InvalidSource("Lite playback backend is unqualified."),
            )
        }

        // Capture the occurrence authority before the first suspension. A device registration may
        // legitimately refresh the same account generation, but an A->B / A->logout transition
        // must never let the old occurrence borrow the new account's VIP/Short authority.
        val initialGeneration = sessionGeneration?.invoke()
        val initialContext = authenticatedContext?.invoke()
        val capturedAuthenticatedAttempt = authenticatedAttempt()

        fun sameCapturedAccount(): Boolean {
            val provider = authenticatedContext
            if (provider != null) {
                val current = provider()
                return if (initialContext == null) {
                    current == null && !capturedAuthenticatedAttempt
                } else {
                    current != null &&
                        current.sessionNamespace == KugouSessionNamespace.LITE &&
                        initialContext.sessionNamespace == KugouSessionNamespace.LITE &&
                        current.accountIdentity == initialContext.accountIdentity
                }
            }
            return sessionGeneration == null || sessionGeneration.invoke() == initialGeneration
        }

        fun authenticatedPathCurrent(): Boolean =
            capturedAuthenticatedAttempt && sameCapturedAccount()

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
                    if (!sameCapturedAccount() || delegate?.isCurrent() == false) retired.set(true)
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

        fun shortEligible(failure: RemotePlaybackSourceFailure): Boolean = when (failure) {
            RemotePlaybackSourceFailure.SourceMissing,
            RemotePlaybackSourceFailure.VipRequired,
            RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
            RemotePlaybackSourceFailure.ResourceRedirect,
            RemotePlaybackSourceFailure.DeviceValidationRequired,
            RemotePlaybackSourceFailure.InvalidResponse,
            -> true
            is RemotePlaybackSourceFailure.Transport ->
                failure.error == RemoteDataError.Network || failure.error == RemoteDataError.Timeout
            else -> false
        }

        suspend fun prepareDeviceIfRequired(failure: RemotePlaybackSourceFailure): Boolean {
            if (failure != RemotePlaybackSourceFailure.DeviceValidationRequired) return false
            val prepare = prepareLiteDevice ?: return false
            try {
                prepare()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return false
            }
            return true
        }

        suspend fun resolveShort(
            standardRequest: RemotePlaybackSourceRequest,
            freeFailure: RemotePlaybackSourceFailure,
        ): RemotePlaybackSourceResult? {
            val resolver = shortVip ?: return null
            if (!authenticatedPathCurrent()) return null
            val result = resolver(
                LiteVipSourceRequest(
                    standardRequest,
                    LiteVipQualityIntent.EXACT_MANUAL,
                    allowProviderFreeListenAuthorization =
                        freeFailure == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
                ),
            )
            if (!sameCapturedAccount()) return stale()
            return when (result) {
                is LiteVipSourceResult.Success -> {
                    val source = result.source
                    if (source.effectiveQuality == AudioQuality.Standard &&
                        source.resolvedQuality == AudioQuality.Standard &&
                        source.playable.resolvedQuality == AudioQuality.Standard
                    ) {
                        RemotePlaybackSourceResult.Success(source.playable)
                    } else {
                        RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.InvalidResponse)
                    }
                }
                is LiteVipSourceResult.Failure ->
                    RemotePlaybackSourceResult.Failure(result.failure.toRemoteFailure())
            }
        }

        suspend fun resolveStandard(): RemotePlaybackSourceResult {
            val standardRequest = request.copy(requestedQuality = AudioQuality.Standard)
            var freeResult = freeStandard.resolve(standardRequest)
            if (freeResult is RemotePlaybackSourceResult.Success) return freeResult
            if (capturedAuthenticatedAttempt && !sameCapturedAccount()) return stale()
            var freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure

            val eligible = shortEligible(freeFailure)
            LiteCdCampaignDiagnostics.freePathDecision(
                freeFailure,
                request.playbackAccess == PlaybackAccess.VipRequired,
                eligible,
                shortVip != null,
                sameCapturedAccount(),
            )
            if (eligible) {
                val short = resolveShort(standardRequest, freeFailure)
                if (short != null) return short
            } else {
                LiteAudioPlaybackDiagnostics.emit(
                    coroutineContext[PlaybackDiagnosticAttempt],
                    LiteAudioPlaybackDiagnostics.Stage.SHORT_PATH_NOT_ENTERED,
                    "FREE_TERMINAL",
                )
            }

            // Device preparation is branch-local. A healthy authenticated Short path is never
            // forced to wait for 529/auth refresh, and an already-valid Free request never waits.
            if (prepareDeviceIfRequired(freeFailure)) {
                freeResult = freeStandard.resolve(standardRequest)
                if (freeResult is RemotePlaybackSourceResult.Success) return freeResult
                if (capturedAuthenticatedAttempt && !sameCapturedAccount()) return stale()
                freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
                if (shortEligible(freeFailure)) {
                    resolveShort(standardRequest, freeFailure)?.let { return it }
                }
            }
            return freeResult
        }

        val quality = request.requestedQuality ?: AudioQuality.Standard
        if (quality == AudioQuality.Standard) return resolveStandard()

        val vipResult = if (authenticatedPathCurrent()) {
            vip(
                LiteVipSourceRequest(
                    playback = request,
                    qualityIntent = when (request.qualityIntent) {
                        RemotePlaybackQualityIntent.EXACT_MANUAL -> LiteVipQualityIntent.EXACT_MANUAL
                        RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK ->
                            LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK
                    },
                ),
            )
        } else {
            LiteVipSourceResult.Failure(LiteVipSourceFailure.LoggedOut)
        }
        if (!sameCapturedAccount() && capturedAuthenticatedAttempt) return stale()
        if (vipResult is LiteVipSourceResult.Success) {
            return RemotePlaybackSourceResult.Success(vipResult.source.playable)
        }
        val failure = (vipResult as LiteVipSourceResult.Failure).failure

        // Exact manual quality never auto-downgrades. Identity/backend/session failures also
        // remain real blockers for authenticated sources.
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
            coroutineContext[PlaybackDiagnosticAttempt],
            requested = quality,
            candidate = null,
            effective = AudioQuality.Standard,
            result = "STANDARD_FALLBACK_ENTERED",
        )

        val standardRequest = request.copy(requestedQuality = AudioQuality.Standard)
        var freeResult = freeStandard.resolve(standardRequest)
        if (capturedAuthenticatedAttempt && !sameCapturedAccount()) return stale()
        if (freeResult is RemotePlaybackSourceResult.Success) {
            return RemotePlaybackSourceResult.Success(bindAuthenticatedFallback(freeResult.source))
        }
        var freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure

        if (shortEligible(freeFailure)) {
            val short = resolveShort(standardRequest, freeFailure)
            if (short != null) return short
        }

        if (prepareDeviceIfRequired(freeFailure)) {
            freeResult = freeStandard.resolve(standardRequest)
            if (capturedAuthenticatedAttempt && !sameCapturedAccount()) return stale()
            if (freeResult is RemotePlaybackSourceResult.Success) {
                return RemotePlaybackSourceResult.Success(bindAuthenticatedFallback(freeResult.source))
            }
            freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
            if (shortEligible(freeFailure)) {
                val short = resolveShort(standardRequest, freeFailure)
                if (short != null) return short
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
