package com.wenking.samoyedmusic.feature.account.rank

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration

/** Provider boards; independent of the synthetic Stage-1 screen model. */
enum class ListeningRankPeriod(val listType: Int) {
    RecentWeek(0),
    Cumulative(1),
}

/** The provider array position supplies the ordinal. No per-song play count is known. */
data class ListeningRankEntry(val ordinal: Int, val song: Song)

data class ListeningRankSnapshot(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val period: ListeningRankPeriod,
    val entries: List<ListeningRankEntry>,
    val accountPlayTotal: Long?,
    val dataDate: String?,
)

sealed interface ListeningRankLoadResult {
    data class Success(val snapshot: ListeningRankSnapshot) : ListeningRankLoadResult
    data class Failure(val error: RemoteDataError) : ListeningRankLoadResult
    /** Auth's generation-guarded executor rejected the request; never publish this as a feature error. */
    data object Stale : ListeningRankLoadResult
}
