package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult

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
) : RemotePlaybackSourceRepository {
    override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult {
        if (request.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)) {
            return RemotePlaybackSourceResult.Failure(
                RemotePlaybackSourceFailure.InvalidSource("Lite playback backend is unqualified."),
            )
        }
        val quality = request.requestedQuality ?: AudioQuality.Standard
        if (quality == AudioQuality.Standard) {
            // Even an otherwise VIP-labeled song may have a genuinely Free Standard rendition.
            // Free success is meaningful only when the original Provider validates the source.
            val freeResult = freeStandard.resolve(request.copy(requestedQuality = AudioQuality.Standard))
            if (freeResult is RemotePlaybackSourceResult.Success) return freeResult
            val sourceRequest = LiteVipSourceRequest(
                request,
                qualityIntent = when (request.qualityIntent) {
                    RemotePlaybackQualityIntent.EXACT_MANUAL -> LiteVipQualityIntent.EXACT_MANUAL
                    RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK -> LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK
                },
            )
            val shortResolver = shortVip
            val vipResult = if (shortResolver != null) shortResolver(sourceRequest) else vip(sourceRequest)
            return when (vipResult) {
                is LiteVipSourceResult.Success -> RemotePlaybackSourceResult.Success(vipResult.source.playable)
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
        if (vipResult is LiteVipSourceResult.Success) {
            return RemotePlaybackSourceResult.Success(vipResult.source.playable)
        }
        val failure = (vipResult as LiteVipSourceResult.Failure).failure
        if (request.qualityIntent == RemotePlaybackQualityIntent.EXACT_MANUAL ||
            failure !in setOf(
                LiteVipSourceFailure.LoggedOut,
                LiteVipSourceFailure.Restoring,
                LiteVipSourceFailure.InsufficientEntitlement,
                LiteVipSourceFailure.SourceUnavailable,
            )
        ) {
            return RemotePlaybackSourceResult.Failure(failure.toRemoteFailure())
        }

        // Preference fallback may only use an independently verified Free Standard source.
        // A failed Free request never becomes a fabricated Success.
        val freeResult = freeStandard.resolve(request.copy(requestedQuality = AudioQuality.Standard))
        return if (freeResult is RemotePlaybackSourceResult.Success) freeResult
        else RemotePlaybackSourceResult.Failure(failure.toRemoteFailure())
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
    LiteVipSourceFailure.InsufficientEntitlement, LiteVipSourceFailure.MissingContentAuthorization ->
        RemotePlaybackSourceFailure.VipRequired
    LiteVipSourceFailure.UnsupportedPageAuthorization ->
        RemotePlaybackSourceFailure.InvalidSource("Lite page authorization is unsupported.")
    LiteVipSourceFailure.IdentityHydrationFailed ->
        RemotePlaybackSourceFailure.InvalidSource("Lite audio identity could not be qualified.")
    LiteVipSourceFailure.SourceUnavailable -> RemotePlaybackSourceFailure.SourceMissing
    LiteVipSourceFailure.MediaUriRejected, LiteVipSourceFailure.InvalidProviderResponse ->
        RemotePlaybackSourceFailure.InvalidResponse
    is LiteVipSourceFailure.ProviderFailure ->
        RemotePlaybackSourceFailure.Transport(RemoteDataError.ProviderFailure(statusCode, null))
}
