package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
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
            401 -> KugouAuthenticatedTrackerFailure.TransientAuthFailure(AuthFailure.InvalidCredentials)
            403 -> KugouAuthenticatedTrackerFailure.AccessDenied
            404 -> KugouAuthenticatedTrackerFailure.SourceMissing
            429 -> KugouAuthenticatedTrackerFailure.RateLimited
            599 -> KugouAuthenticatedTrackerFailure.Transport
            else -> KugouAuthenticatedTrackerFailure.ProviderFailure(response.statusCode)
        }
        if (transportFailure != null) return failure(transportFailure)
        return when (val result = parser.parse(response.body, lookup)) {
            is RemoteDataResult.Failure -> failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
            is RemoteDataResult.Success -> KugouAuthenticatedTrackerDataResult.Success(result.value)
        }
    }
}
