package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankInfo
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankPage
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankRef
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankSong
import com.wenking.samoyedmusic.data.remote.kugou.LitePublicRankRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LitePublicRankStateOwnerTest {
    @Test
    fun initialLoadSelectsProviderFirstRankAndPagingPreservesOrder() = runTest {
        val repo = FakeRepo()
        val owner = LitePublicRankStateOwner(repo, this)
        owner.ensureLoaded()
        advanceUntilIdle()
        val first = owner.state as LitePublicRankState.Content
        assertEquals("1", first.snapshot.selectedRank.rankId)
        assertEquals(listOf("A"), first.snapshot.songs.map { it.title })
        assertFalse(first.snapshot.endReached)

        owner.loadNextPage()
        advanceUntilIdle()
        val second = owner.state as LitePublicRankState.Content
        assertEquals(listOf("A", "B"), second.snapshot.songs.map { it.title })
        assertEquals(2, second.snapshot.page)
        assertTrue(second.snapshot.endReached)

        owner.selectRank(repo.ranks[1])
        advanceUntilIdle()
        val changed = owner.state as LitePublicRankState.Content
        assertEquals("2", changed.snapshot.selectedRank.rankId)
        assertEquals(listOf("C"), changed.snapshot.songs.map { it.title })
    }

    private class FakeRepo : LitePublicRankRepository {
        val ranks = listOf(
            KugouLitePublicRankRef("1", "10", "榜一"),
            KugouLitePublicRankRef("2", null, "榜二"),
        )

        override suspend fun loadRankList() = RemoteDataResult.Success(ranks)

        override suspend fun loadRankInfo(rank: KugouLitePublicRankRef) =
            RemoteDataResult.Success(KugouLitePublicRankInfo(rank.rankId, rank.rankCid, rank.name, null, null, null))

        override suspend fun loadRankPage(rank: KugouLitePublicRankRef, page: Int, pageSize: Int): RemoteDataResult<KugouLitePublicRankPage> {
            val titles = when {
                rank.rankId == "1" && page == 1 -> listOf("A")
                rank.rankId == "1" && page == 2 -> listOf("B")
                else -> listOf("C")
            }
            return RemoteDataResult.Success(
                KugouLitePublicRankPage(
                    rankId = rank.rankId,
                    rankCid = rank.rankCid,
                    page = page,
                    pageSize = pageSize,
                    total = if (rank.rankId == "1") 2 else 1,
                    songs = titles.map(::song),
                    endReached = rank.rankId != "1" || page >= 2,
                ),
            )
        }

        private fun song(title: String) = KugouLitePublicRankSong(
            providerAlbumAudioId = (100 + title[0].code).toString(),
            providerAudioId = (200 + title[0].code).toString(),
            providerAlbumId = (300 + title[0].code).toString(),
            providerHash = "0123456789ABCDEF0123456789ABCDEF",
            identityConflict = false,
            title = title,
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = 180_000L,
        )
    }
}
