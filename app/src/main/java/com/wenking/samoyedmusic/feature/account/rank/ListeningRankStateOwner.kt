package com.wenking.samoyedmusic.feature.account.rank

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

sealed interface ListeningRankState {
    data object LoginRequired : ListeningRankState
    data object Idle : ListeningRankState
    data class Loading(val period: ListeningRankPeriod) : ListeningRankState
    data class Content(val snapshot: ListeningRankSnapshot) : ListeningRankState
    data class Empty(val period: ListeningRankPeriod, val snapshot: ListeningRankSnapshot) : ListeningRankState
    data class Error(val period: ListeningRankPeriod, val failure: RemoteDataError) : ListeningRankState
}

/** Single feature authority for both the future Rank screen and read-only Profile projection. */
class ListeningRankStateOwner(
    private val repository: ListeningRankRepository = KugouListeningRankRepository(),
    private val currentContext: () -> AuthenticatedRequestContext?,
    requestScope: CoroutineScope? = null,
) {
    private val ownedScope = if (requestScope == null) CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) else null
    private val scope = requestScope ?: ownedScope!!
    private var requestGeneration = 0L
    private var boundIdentity: AccountIdentity? = null
    private var boundSession: SessionGeneration? = null
    private var requestedPeriod: ListeningRankPeriod? = null

    var state: ListeningRankState by mutableStateOf(ListeningRankState.Idle)
        private set

    fun refreshAuthBinding() {
        val context = currentContext()
        if (context?.accountIdentity == boundIdentity && context?.sessionGeneration == boundSession) return
        requestGeneration++
        boundIdentity = context?.accountIdentity
        boundSession = context?.sessionGeneration
        requestedPeriod = null
        state = if (context == null) ListeningRankState.LoginRequired else ListeningRankState.Idle
    }

    fun load(period: ListeningRankPeriod) {
        val context = currentContext()
        if (context == null) {
            refreshAuthBinding()
            state = ListeningRankState.LoginRequired
            return
        }
        val generation = ++requestGeneration
        boundIdentity = context.accountIdentity
        boundSession = context.sessionGeneration
        requestedPeriod = period
        state = ListeningRankState.Loading(period)
        scope.launch {
            val result = repository.load(context, period)
            val latest = currentContext()
            if (generation != requestGeneration || requestedPeriod != period ||
                latest?.accountIdentity != context.accountIdentity ||
                latest.sessionGeneration != context.sessionGeneration ||
                boundIdentity != context.accountIdentity || boundSession != context.sessionGeneration
            ) return@launch
            state = when (result) {
                ListeningRankLoadResult.Stale -> ListeningRankState.Idle
                is ListeningRankLoadResult.Failure -> ListeningRankState.Error(period, result.error)
                is ListeningRankLoadResult.Success -> {
                    val snapshot = result.snapshot
                    if (snapshot.accountIdentity != context.accountIdentity ||
                        snapshot.sessionGeneration != context.sessionGeneration || snapshot.period != period
                    ) ListeningRankState.Error(period, RemoteDataError.InvalidResponse)
                    else if (snapshot.entries.isEmpty()) ListeningRankState.Empty(period, snapshot)
                    else ListeningRankState.Content(snapshot)
                }
            }
        }
    }

    fun close() {
        requestGeneration++
        ownedScope?.cancel()
    }
}
