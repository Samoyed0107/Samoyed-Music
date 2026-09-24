package com.wenking.samoyedmusic.feature.account.rank

import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext

fun interface ListeningRankRepository {
    suspend fun load(context: AuthenticatedRequestContext, period: ListeningRankPeriod): ListeningRankLoadResult
}
