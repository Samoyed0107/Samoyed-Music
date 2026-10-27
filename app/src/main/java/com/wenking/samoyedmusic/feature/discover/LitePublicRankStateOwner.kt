package com.wenking.samoyedmusic.feature.discover

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankInfo
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankPage
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankRef
import com.wenking.samoyedmusic.data.remote.kugou.LitePublicRankRepository
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankSong
import com.wenking.samoyedmusic.data.remote.kugou.defaultKugouLitePublicRankRepository
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal data class LitePublicRankSnapshot(
    val ranks: List<KugouLitePublicRankRef>,
    val selectedRank: KugouLitePublicRankRef,
    val info: KugouLitePublicRankInfo?,
    val songs: List<KugouLitePublicRankSong>,
    val page: Int,
    val pageSize: Int,
    val total: Int?,
    val endReached: Boolean,
)

internal sealed interface LitePublicRankState {
    data object Idle : LitePublicRankState
    data object Loading : LitePublicRankState
    data object Empty : LitePublicRankState
    data class Content(val snapshot: LitePublicRankSnapshot, val loadingNextPage: Boolean = false) : LitePublicRankState
    data class Error(val error: RemoteDataError, val ranks: List<KugouLitePublicRankRef> = emptyList()) : LitePublicRankState
}

@Stable
internal class LitePublicRankStateOwner(
    private val repository: LitePublicRankRepository = defaultKugouLitePublicRankRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)

    var state: LitePublicRankState by mutableStateOf(LitePublicRankState.Idle)
        private set

    fun ensureLoaded() {
        if (state != LitePublicRankState.Idle) return
        loadInitial()
    }

    fun retry() {
        when (val current = state) {
            is LitePublicRankState.Error -> {
                if (current.ranks.isEmpty()) loadInitial()
                else selectRank(current.ranks.first())
            }
            else -> Unit
        }
    }

    fun selectRank(rank: KugouLitePublicRankRef) {
        val currentRanks = when (val current = state) {
            is LitePublicRankState.Content -> current.snapshot.ranks
            is LitePublicRankState.Error -> current.ranks
            else -> emptyList()
        }
        if (rank !in currentRanks) return
        loadRank(rank, currentRanks)
    }

    fun loadNextPage() {
        val content = state as? LitePublicRankState.Content ?: return
        if (content.loadingNextPage || content.snapshot.endReached) return
        val requestGeneration = generation.incrementAndGet()
        state = content.copy(loadingNextPage = true)
        (requestScope ?: viewModelScope).launch {
            val nextPage = content.snapshot.page + 1
            when (val result = repository.loadRankPage(content.snapshot.selectedRank, nextPage, content.snapshot.pageSize)) {
                is RemoteDataResult.Failure -> {
                    if (generation.get() == requestGeneration) state = content
                }
                is RemoteDataResult.Success -> {
                    if (generation.get() != requestGeneration) return@launch
                    val page = result.value
                    if (page.rankId != content.snapshot.selectedRank.rankId || page.page != nextPage) {
                        state = LitePublicRankState.Error(RemoteDataError.InvalidResponse, content.snapshot.ranks)
                        return@launch
                    }
                    val merged = content.snapshot.songs + page.songs
                    state = LitePublicRankState.Content(
                        content.snapshot.copy(
                            songs = merged,
                            page = page.page,
                            total = page.total ?: content.snapshot.total,
                            endReached = page.endReached,
                        ),
                    )
                }
            }
        }
    }

    private fun loadInitial() {
        val requestGeneration = generation.incrementAndGet()
        state = LitePublicRankState.Loading
        (requestScope ?: viewModelScope).launch {
            when (val result = repository.loadRankList()) {
                is RemoteDataResult.Failure -> if (generation.get() == requestGeneration) {
                    state = LitePublicRankState.Error(result.error)
                }
                is RemoteDataResult.Success -> if (generation.get() == requestGeneration) {
                    val ranks = result.value
                    if (ranks.isEmpty()) state = LitePublicRankState.Empty
                    else loadRank(ranks.first(), ranks)
                }
            }
        }
    }

    private fun loadRank(rank: KugouLitePublicRankRef, ranks: List<KugouLitePublicRankRef>) {
        val requestGeneration = generation.incrementAndGet()
        state = LitePublicRankState.Loading
        (requestScope ?: viewModelScope).launch {
            val info = when (val result = repository.loadRankInfo(rank)) {
                is RemoteDataResult.Failure -> {
                    if (generation.get() == requestGeneration) state = LitePublicRankState.Error(result.error, ranks)
                    return@launch
                }
                is RemoteDataResult.Success -> result.value
            }
            when (val result = repository.loadRankPage(rank, page = 1)) {
                is RemoteDataResult.Failure -> if (generation.get() == requestGeneration) {
                    state = LitePublicRankState.Error(result.error, ranks)
                }
                is RemoteDataResult.Success -> {
                    if (generation.get() != requestGeneration) return@launch
                    state = LitePublicRankState.Content(result.value.toSnapshot(ranks, rank, info))
                }
            }
        }
    }
}

private fun KugouLitePublicRankPage.toSnapshot(
    ranks: List<KugouLitePublicRankRef>,
    selectedRank: KugouLitePublicRankRef,
    info: KugouLitePublicRankInfo?,
): LitePublicRankSnapshot = LitePublicRankSnapshot(
    ranks = ranks,
    selectedRank = selectedRank,
    info = info,
    songs = songs,
    page = page,
    pageSize = pageSize,
    total = total,
    endReached = endReached,
)
