package com.wenking.samoyedmusic.feature.account.rank

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import com.wenking.samoyedmusic.diagnostics.RankPadDiagnosticAttempt
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.PrivateDataAuthority
import com.wenking.samoyedmusic.feature.account.auth.privateDataAuthority
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ListeningRankState {
    data object LoginRequired : ListeningRankState
    data object Idle : ListeningRankState
    data class Loading(val period: ListeningRankPeriod) : ListeningRankState
    data class Content(
        val snapshot: ListeningRankSnapshot,
        val isRefreshing: Boolean = false,
        val refreshFailure: RemoteDataError? = null,
    ) : ListeningRankState
    data class Empty(val period: ListeningRankPeriod, val snapshot: ListeningRankSnapshot) : ListeningRankState
    data class Error(val period: ListeningRankPeriod, val failure: RemoteDataError) : ListeningRankState
}

/** Single feature authority for both the future Rank screen and read-only Profile projection. */
class ListeningRankStateOwner(
    private val repository: ListeningRankRepository = KugouListeningRankRepository(),
    private val currentContext: () -> AuthenticatedRequestContext?,
    requestScope: CoroutineScope? = null,
) : ViewModel() {
    private data class RankRequest(
        val authority: PrivateDataAuthority,
        val period: ListeningRankPeriod,
        val generation: Long,
    )

    private val scope = requestScope ?: viewModelScope
    private var requestGeneration = 0L
    private var boundAuthority: PrivateDataAuthority? = null
    private var requestedPeriod: ListeningRankPeriod? = null
    private var inFlightRequest: RankRequest? = null
    private val completedByPeriod = mutableMapOf<ListeningRankPeriod, ListeningRankState>()

    var state: ListeningRankState by mutableStateOf(ListeningRankState.Idle)
        private set

    /**
     * Synchronous presentation fence used during backend/account switches. Compose can recompose
     * before the LaunchedEffect that calls [refreshAuthBinding], so never expose a snapshot or
     * loading/error state bound to an old account/session even for a single frame.
     */
    fun stateFor(context: AuthenticatedRequestContext?): ListeningRankState {
        if (context == null) return ListeningRankState.LoginRequired
        return if (boundAuthority == context.privateDataAuthority()) state else ListeningRankState.Idle
    }

    fun refreshAuthBinding() {
        val authority = currentContext()?.privateDataAuthority()
        if (authority == boundAuthority) return
        requestGeneration++
        boundAuthority = authority
        completedByPeriod.clear()
        requestedPeriod = null
        inFlightRequest = null
        state = if (authority == null) ListeningRankState.LoginRequired else ListeningRankState.Idle
    }

    fun load(period: ListeningRankPeriod, reuseCompleted: Boolean = false) {
        val context = currentContext()
        if (context == null) {
            refreshAuthBinding()
            state = ListeningRankState.LoginRequired
            return
        }
        val authority = context.privateDataAuthority()
        if (currentContext()?.privateDataAuthority() != authority) {
            refreshAuthBinding()
            return
        }
        if (boundAuthority != authority) completedByPeriod.clear()
        if (reuseCompleted && boundAuthority == authority) {
            completedByPeriod[period]?.let { cached ->
                requestGeneration++
                requestedPeriod = period
                inFlightRequest = null
                state = cached
                return
            }
        }
        if (!reuseCompleted) completedByPeriod.remove(period)
        if (inFlightRequest?.let { it.authority == authority && it.period == period } == true) return
        val previousContent = (state as? ListeningRankState.Content)?.takeIf {
            boundAuthority == authority &&
                it.snapshot.accountIdentity == context.accountIdentity &&
                it.snapshot.sessionGeneration == context.sessionGeneration &&
                it.snapshot.period == period
        }
        val generation = ++requestGeneration
        val diagnosticAttemptId = FourIssuePadDiagnostics.nextRankAttemptId()
        boundAuthority = authority
        requestedPeriod = period
        val request = RankRequest(authority, period, generation)
        inFlightRequest = request
        state = previousContent?.copy(isRefreshing = true, refreshFailure = null)
            ?: ListeningRankState.Loading(period)
        FourIssuePadDiagnostics.rankStateResult(
            diagnosticAttemptId,
            context.sessionNamespace.backend,
            period.listType,
            "LOADING",
            "CURRENT",
        )
        scope.launch {
            try {
                val result = withContext(RankPadDiagnosticAttempt(diagnosticAttemptId)) {
                    repository.load(context, period)
                }
                if (generation != requestGeneration || requestedPeriod != period ||
                    currentContext()?.privateDataAuthority() != authority || boundAuthority != authority
                ) {
                    FourIssuePadDiagnostics.rankStateResult(
                        diagnosticAttemptId,
                        context.sessionNamespace.backend,
                        period.listType,
                        "STALE_DROPPED",
                        "STALE",
                    )
                    return@launch
                }
                val nextState = when (result) {
                    ListeningRankLoadResult.Stale -> ListeningRankState.Idle
                    is ListeningRankLoadResult.Failure -> if (
                        result.error == RemoteDataError.AuthRequired ||
                        result.error == RemoteDataError.AccessDenied
                    ) {
                        // Auth-denied private Rank data cannot be retained as a visual cache.
                        ListeningRankState.Error(period, result.error)
                    } else {
                        previousContent?.copy(
                            isRefreshing = false,
                            refreshFailure = result.error,
                        ) ?: ListeningRankState.Error(period, result.error)
                    }
                    is ListeningRankLoadResult.Success -> {
                        val snapshot = result.snapshot
                        if (snapshot.accountIdentity != context.accountIdentity ||
                            snapshot.sessionGeneration != context.sessionGeneration || snapshot.period != period
                        ) previousContent?.copy(
                            isRefreshing = false,
                            refreshFailure = RemoteDataError.InvalidResponse,
                        ) ?: ListeningRankState.Error(period, RemoteDataError.InvalidResponse)
                        else if (snapshot.entries.isEmpty()) ListeningRankState.Empty(period, snapshot)
                        else ListeningRankState.Content(snapshot)
                    }
                }
                state = nextState
                if (nextState is ListeningRankState.Error &&
                    nextState.failure in setOf(RemoteDataError.AuthRequired, RemoteDataError.AccessDenied)
                ) completedByPeriod.clear()
                if (nextState is ListeningRankState.Content || nextState is ListeningRankState.Empty) {
                    completedByPeriod[period] = nextState
                }
                FourIssuePadDiagnostics.rankStateResult(
                    diagnosticAttemptId,
                    context.sessionNamespace.backend,
                    period.listType,
                    when (nextState) {
                        ListeningRankState.LoginRequired -> "LOGIN_REQUIRED"
                        ListeningRankState.Idle -> "IDLE"
                        is ListeningRankState.Loading -> "LOADING"
                        is ListeningRankState.Content -> "CONTENT"
                        is ListeningRankState.Empty -> "EMPTY"
                        is ListeningRankState.Error -> "ERROR"
                    },
                    if (result == ListeningRankLoadResult.Stale) "STALE" else "CURRENT",
                )
            } finally {
                if (inFlightRequest == request) inFlightRequest = null
            }
        }
    }

    companion object {
        fun productionFactory(
            currentContext: () -> AuthenticatedRequestContext?,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(ListeningRankStateOwner::class.java))
                return ListeningRankStateOwner(currentContext = currentContext) as T
            }
        }
    }
}
