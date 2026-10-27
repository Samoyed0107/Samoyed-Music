package com.wenking.samoyedmusic.feature.account.rank.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import com.wenking.samoyedmusic.diagnostics.RankPadDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.RankPadParseOutcome
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankLoadResult
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext

/** The only Rank network owner. No Stage-1, Recent, or Profile data is consulted. */
internal class KugouListeningRankRepository(
    private val protocol: KugouListeningRankProtocol = KugouListeningRankProtocol(),
) : ListeningRankRepository {
    override suspend fun load(context: AuthenticatedRequestContext, period: ListeningRankPeriod): ListeningRankLoadResult {
        val diagnosticAttemptId = currentCoroutineContext()[RankPadDiagnosticAttempt]?.attemptId
            ?: FourIssuePadDiagnostics.nextRankAttemptId()
        val backend = context.sessionNamespace.backend
        FourIssuePadDiagnostics.rankRequestStart(diagnosticAttemptId, backend, period.listType)
        val response = try {
            context.executor.execute(KugouListeningRankProtocol.request(period, context.sessionNamespace.backend))
        } catch (error: CancellationException) {
            throw error
        } catch (_: RuntimeException) {
            FourIssuePadDiagnostics.rankHttpResult(diagnosticAttemptId, backend, period.listType, null)
            FourIssuePadDiagnostics.rankParseResult(
                diagnosticAttemptId,
                backend,
                period.listType,
                RankPadParseOutcome.NETWORK,
                failure = RemoteDataError.Network,
            )
            return ListeningRankLoadResult.Failure(RemoteDataError.Network)
        }
        FourIssuePadDiagnostics.rankHttpResult(diagnosticAttemptId, backend, period.listType, response.statusCode)
        FourIssuePadDiagnostics.rankProviderEnvelope(diagnosticAttemptId, backend, period.listType, response.body)
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) {
            FourIssuePadDiagnostics.rankParseResult(
                diagnosticAttemptId,
                backend,
                period.listType,
                RankPadParseOutcome.STALE,
            )
            return ListeningRankLoadResult.Stale
        }
        val failure = when (response.statusCode) {
            in 200..299 -> null
            401 -> RemoteDataError.AuthRequired
            403 -> RemoteDataError.AccessDenied
            429 -> RemoteDataError.RateLimited
            599 -> RemoteDataError.Network
            else -> RemoteDataError.ProviderFailure(response.statusCode, null)
        }
        if (failure != null) {
            FourIssuePadDiagnostics.rankParseResult(
                diagnosticAttemptId,
                backend,
                period.listType,
                RankPadParseOutcome.HTTP_FAILURE,
                failure = failure,
            )
            return ListeningRankLoadResult.Failure(failure)
        }
        return when (val parsed = protocol.parse(response.body, context, period)) {
            is RemoteDataResult.Success -> {
                FourIssuePadDiagnostics.rankParseResult(
                    diagnosticAttemptId,
                    backend,
                    period.listType,
                    RankPadParseOutcome.SUCCESS,
                    parsedRows = parsed.value.entries.size,
                )
                ListeningRankLoadResult.Success(parsed.value)
            }
            is RemoteDataResult.Failure -> {
                val outcome = when (parsed.error) {
                    RemoteDataError.InvalidResponse -> RankPadParseOutcome.INVALID_RESPONSE
                    is RemoteDataError.ProviderFailure -> RankPadParseOutcome.PROVIDER_FAILURE
                    else -> RankPadParseOutcome.OTHER_FAILURE
                }
                FourIssuePadDiagnostics.rankParseResult(
                    diagnosticAttemptId,
                    backend,
                    period.listType,
                    outcome,
                    failure = parsed.error,
                )
                ListeningRankLoadResult.Failure(parsed.error)
            }
        }
    }
}
