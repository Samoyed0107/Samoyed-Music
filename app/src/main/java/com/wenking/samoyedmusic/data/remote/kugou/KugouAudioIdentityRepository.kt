package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecords
import com.wenking.samoyedmusic.diagnostics.PlaybackPreFinalInvalidReason
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.core.model.AudioQuality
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
        if (transportFailure != null) return KugouAuthenticatedTrackerDataResult.Failure(
            transportFailure, automaticRecoveryAllowed = response.automaticRecoveryAllowed)
        val result = parser.parseDetailed(response.body, lookup)
        coroutineContext[PlaybackDiagnosticAttempt]?.let { attempt ->
            emitAudioIdentityDiagnostics(attempt, result, lookup.requiredQuality)
        }
        return when (result) {
            is KugouAudioIdentityParseResult.Failure -> {
                coroutineContext[PlaybackDiagnosticAttempt]?.let { attempt ->
                    PlaybackVipRankDiagnostics.emit(
                        PlaybackDiagnosticRecords.preFinalInvalid(attempt, result.reason.toDiagnosticReason(lookup.requiredQuality)),
                    )
                }
                failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
            }
            is KugouAudioIdentityParseResult.Success -> KugouAuthenticatedTrackerDataResult.Success(result.value)
        }
    }
}

internal fun emitAudioIdentityDiagnostics(
    attempt: PlaybackDiagnosticAttempt,
    result: KugouAudioIdentityParseResult,
    selectedQuality: AudioQuality? = null,
) {
    result.observations.distinct().forEach { category ->
        PlaybackVipRankDiagnostics.emit(PlaybackDiagnosticRecords.identityObservation(attempt, category))
    }
    if (result is KugouAudioIdentityParseResult.Failure) {
        if (result.reason.isSelectedRenditionFailure(selectedQuality)) {
            PlaybackVipRankDiagnostics.emit(PlaybackDiagnosticRecords.renditionLocalReject(attempt, selectedQuality!!, result.reason))
        } else {
            PlaybackVipRankDiagnostics.emit(PlaybackDiagnosticRecords.identityReject(attempt, result.reason))
        }
    }
}

private fun KugouAudioIdentityInvalidReason.isSelectedRenditionFailure(quality: AudioQuality?): Boolean = when (quality) {
    AudioQuality.HighQuality -> this == KugouAudioIdentityInvalidReason.HQ_HASH_INVALID || this == KugouAudioIdentityInvalidReason.HQ_HASH_CONFLICT
    AudioQuality.SuperQuality -> this == KugouAudioIdentityInvalidReason.SQ_HASH_INVALID || this == KugouAudioIdentityInvalidReason.SQ_HASH_CONFLICT
    AudioQuality.HiRes -> this == KugouAudioIdentityInvalidReason.HIRES_HASH_INVALID || this == KugouAudioIdentityInvalidReason.HIRES_HASH_CONFLICT
    else -> false
}

internal fun KugouAudioIdentityInvalidReason.toDiagnosticReason(selectedQuality: AudioQuality?): PlaybackPreFinalInvalidReason =
    if (isSelectedRenditionFailure(selectedQuality)) {
        if (this == KugouAudioIdentityInvalidReason.HQ_HASH_CONFLICT || this == KugouAudioIdentityInvalidReason.SQ_HASH_CONFLICT || this == KugouAudioIdentityInvalidReason.HIRES_HASH_CONFLICT)
            PlaybackPreFinalInvalidReason.RENDITION_LOCAL_HASH_CONFLICT
        else PlaybackPreFinalInvalidReason.RENDITION_LOCAL_HASH_INVALID
    } else toDiagnosticReason()

internal fun KugouAudioIdentityInvalidReason.toDiagnosticReason(): PlaybackPreFinalInvalidReason = when (this) {
    KugouAudioIdentityInvalidReason.STATUS_INVALID -> PlaybackPreFinalInvalidReason.IDENTITY_STATUS
    KugouAudioIdentityInvalidReason.PROVIDER_ERROR -> PlaybackPreFinalInvalidReason.IDENTITY_PROVIDER_ERROR
    KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_MISSING,
    KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_INVALID_TYPE,
    KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_INVALID_VALUE,
    -> PlaybackPreFinalInvalidReason.IDENTITY_ALBUM_AUDIO_ID
    KugouAudioIdentityInvalidReason.LOCATOR_CONFLICT,
    KugouAudioIdentityInvalidReason.LOCATOR_FIELDS_CONFLICT,
    -> PlaybackPreFinalInvalidReason.IDENTITY_LOCATOR_CONFLICT
    KugouAudioIdentityInvalidReason.BASE_ALBUM_ID_CONFLICT,
    KugouAudioIdentityInvalidReason.ALBUM_INFO_CONFLICT,
    -> PlaybackPreFinalInvalidReason.IDENTITY_ALBUM_CONFLICT
    KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT ->
        PlaybackPreFinalInvalidReason.IDENTITY_STANDARD_HASH_CONFLICT
    KugouAudioIdentityInvalidReason.HQ_HASH_CONFLICT,
    KugouAudioIdentityInvalidReason.SQ_HASH_CONFLICT,
    KugouAudioIdentityInvalidReason.HIRES_HASH_CONFLICT,
    -> PlaybackPreFinalInvalidReason.IDENTITY_QUALITY_HASH_CONFLICT
    KugouAudioIdentityInvalidReason.DUPLICATE_KEY -> PlaybackPreFinalInvalidReason.IDENTITY_DUPLICATE_KEY
    KugouAudioIdentityInvalidReason.LOOKUP_INVALID,
    KugouAudioIdentityInvalidReason.ROOT_INVALID,
    KugouAudioIdentityInvalidReason.DATA_MISSING,
    KugouAudioIdentityInvalidReason.DATA_NOT_ARRAY,
    KugouAudioIdentityInvalidReason.DATA_ZERO_ROWS,
    KugouAudioIdentityInvalidReason.DATA_MULTIPLE_ROWS,
    KugouAudioIdentityInvalidReason.DATA_ROW_INVALID,
    KugouAudioIdentityInvalidReason.BASE_MISSING,
    KugouAudioIdentityInvalidReason.BASE_AUDIO_ID_INVALID,
    KugouAudioIdentityInvalidReason.BASE_ALBUM_ID_INVALID,
    KugouAudioIdentityInvalidReason.ALBUM_INFO_INVALID,
    KugouAudioIdentityInvalidReason.AUDIO_INFO_INVALID,
    KugouAudioIdentityInvalidReason.STANDARD_HASH_INVALID,
    KugouAudioIdentityInvalidReason.HQ_HASH_INVALID,
    KugouAudioIdentityInvalidReason.SQ_HASH_INVALID,
    KugouAudioIdentityInvalidReason.HIRES_HASH_INVALID,
    KugouAudioIdentityInvalidReason.DEPTH_INVALID,
    KugouAudioIdentityInvalidReason.JSON_PARSE_INVALID,
    -> PlaybackPreFinalInvalidReason.IDENTITY_RESPONSE_STRUCTURE
}
