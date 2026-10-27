package com.wenking.samoyedmusic.feature.account.rank.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankLoadResult
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankRepository
import kotlinx.coroutines.CancellationException

/** The only Rank network owner. No Stage-1, Recent, or Profile data is consulted. */
internal class KugouListeningRankRepository(
    private val protocol: KugouListeningRankProtocol = KugouListeningRankProtocol(),
) : ListeningRankRepository {
    override suspend fun load(context: AuthenticatedRequestContext, period: ListeningRankPeriod): ListeningRankLoadResult {
        val response = try {
            context.executor.execute(KugouListeningRankProtocol.request(period, context.sessionNamespace.backend))
        } catch (error: CancellationException) {
            throw error
        } catch (_: RuntimeException) {
            return ListeningRankLoadResult.Failure(RemoteDataError.Network)
        }
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) return ListeningRankLoadResult.Stale
        val failure = when (response.statusCode) {
            in 200..299 -> null
            401 -> RemoteDataError.AuthRequired
            403 -> RemoteDataError.AccessDenied
            429 -> RemoteDataError.RateLimited
            599 -> RemoteDataError.Network
            else -> RemoteDataError.ProviderFailure(response.statusCode, null)
        }
        if (failure != null) return ListeningRankLoadResult.Failure(failure)
        return when (val parsed = protocol.parse(response.body, context, period)) {
            is RemoteDataResult.Success -> ListeningRankLoadResult.Success(parsed.value)
            is RemoteDataResult.Failure -> ListeningRankLoadResult.Failure(parsed.error)
        }
    }
}
