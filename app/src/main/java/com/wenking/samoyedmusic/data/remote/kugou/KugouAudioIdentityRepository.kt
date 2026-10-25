package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecords
import com.wenking.samoyedmusic.diagnostics.PlaybackPreFinalInvalidReason
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal class KugouAudioIdentityRepository(
    private val parser: KugouAudioIdentityResponseParser = KugouAudioIdentityResponseParser(),
) {
    suspend fun hydrate(
        lookup: KugouAudioIdentityLookup,
        context: AuthenticatedRequestContext,
        isCurrent: (AuthenticatedRequestContext) -> Boolean,
    ): KugouAuthenticatedTrackerDataResult<KugouAudioIdentity> {
        fun failure(reason: KugouAuthenticatedTrackerFailure) = KugouAuthenticatedTrackerDataResult.Failure(reason)
        coroutineContext.ensureActive()
        if (!isCurrent(context)) return failure(KugouAuthenticatedTrackerFailure.StaleSession)
        if (positiveKugouIdentity(lookup.mixSongId) == null) return failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
        val response = context.executor.execute(kugouAudioIdentityRequest(lookup))
        coroutineContext.ensureActive()
        if (!isCurrent(context)) return failure(KugouAuthenticatedTrackerFailure.StaleSession)
        val transportFailure = when (response.statusCode) {
            in 200..299 -> null
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> KugouAuthenticatedTrackerFailure.StaleSession
            401 -> KugouAuthenticatedTrackerFailure.HydrationUnauthorized
            403 -> KugouAuthenticatedTrackerFailure.AccessDenied
            404 -> KugouAuthenticatedTrackerFailure.SourceMissing
            429 -> KugouAuthenticatedTrackerFailure.RateLimited
            599 -> KugouAuthenticatedTrackerFailure.Transport
            else -> KugouAuthenticatedTrackerFailure.ProviderFailure(response.statusCode)
        }
        if (transportFailure != null) return failure(transportFailure)
        return when (val result = parser.parseDetailed(response.body, lookup)) {
            is KugouAudioIdentityParseResult.Failure -> {
                coroutineContext[PlaybackDiagnosticAttempt]?.let { attempt ->
                    PlaybackVipRankDiagnostics.emit(
                        PlaybackDiagnosticRecords.preFinalInvalid(attempt, result.reason.toDiagnosticReason()),
                    )
                }
                failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
            }
            is KugouAudioIdentityParseResult.Success -> KugouAuthenticatedTrackerDataResult.Success(result.value)
        }
    }
}

internal fun KugouAudioIdentityInvalidReason.toDiagnosticReason(): PlaybackPreFinalInvalidReason = when (this) {
    KugouAudioIdentityInvalidReason.RESPONSE_STRUCTURE -> PlaybackPreFinalInvalidReason.IDENTITY_RESPONSE_STRUCTURE
    KugouAudioIdentityInvalidReason.STATUS -> PlaybackPreFinalInvalidReason.IDENTITY_STATUS
    KugouAudioIdentityInvalidReason.PROVIDER_ERROR -> PlaybackPreFinalInvalidReason.IDENTITY_PROVIDER_ERROR
    KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID -> PlaybackPreFinalInvalidReason.IDENTITY_ALBUM_AUDIO_ID
    KugouAudioIdentityInvalidReason.LOCATOR_CONFLICT -> PlaybackPreFinalInvalidReason.IDENTITY_LOCATOR_CONFLICT
    KugouAudioIdentityInvalidReason.ALBUM_CONFLICT -> PlaybackPreFinalInvalidReason.IDENTITY_ALBUM_CONFLICT
    KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT -> PlaybackPreFinalInvalidReason.IDENTITY_STANDARD_HASH_CONFLICT
    KugouAudioIdentityInvalidReason.QUALITY_HASH_CONFLICT -> PlaybackPreFinalInvalidReason.IDENTITY_QUALITY_HASH_CONFLICT
    KugouAudioIdentityInvalidReason.DUPLICATE_KEY -> PlaybackPreFinalInvalidReason.IDENTITY_DUPLICATE_KEY
}
