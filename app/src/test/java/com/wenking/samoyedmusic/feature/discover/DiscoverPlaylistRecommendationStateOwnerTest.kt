package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverPlaylistRecommendationStateOwnerTest {
    @Test
    fun owner_startsIdle_thenLoadingToContent_withoutDuplicateEnsure() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<List<DiscoverPlaylistRecommendation>>>()
        val repository = CountingRepository { pending.await() }
        val owner = owner(repository)
        assertEquals(DiscoverPlaylistRecommendationState.Idle, owner.state)

        owner.ensureLoaded()
        owner.ensureLoaded()
        yield()
        assertEquals(1, repository.count)
        assertEquals(DiscoverPlaylistRecommendationState.Loading, owner.state)

        pending.complete(RemoteDataResult.Success(listOf(item("A"))))
        yield()
        assertEquals(listOf("A"), (owner.state as DiscoverPlaylistRecommendationState.Content).items.map { it.title })
    }

    @Test
    fun successfulZeroUsableItems_becomesEmpty() = runBlocking {
        val owner = owner(CountingRepository { RemoteDataResult.Success(emptyList()) })
        owner.ensureLoaded()
        yield()
        assertEquals(DiscoverPlaylistRecommendationState.Empty, owner.state)
    }

    @Test
    fun errorRetryAndExplicitRefresh_areIndependentExplicitAttempts() = runBlocking {
        val repository = CountingRepository {
            when (count) {
                1 -> RemoteDataResult.Failure(RemoteDataError.Network)
                else -> RemoteDataResult.Success(listOf(item("R$count")))
            }
        }
        val owner = owner(repository)

        owner.ensureLoaded()
        yield()
        assertEquals(DiscoverPlaylistRecommendationState.Error(RemoteDataError.Network), owner.state)
        owner.retry()
        yield()
        assertTrue(owner.state is DiscoverPlaylistRecommendationState.Content)
        owner.refresh()
        yield()

        assertEquals(3, repository.count)
        assertEquals("R3", (owner.state as DiscoverPlaylistRecommendationState.Content).items.single().title)
    }

    @Test
    fun lateOlderRefreshCannotOverwriteNewerRefresh() = runBlocking {
        val first = CompletableDeferred<RemoteDataResult<List<DiscoverPlaylistRecommendation>>>()
        val second = CompletableDeferred<RemoteDataResult<List<DiscoverPlaylistRecommendation>>>()
        val repository = CountingRepository { if (count == 1) first.await() else second.await() }
        val owner = owner(repository)

        owner.refresh()
        yield()
        owner.refresh()
        yield()
        second.complete(RemoteDataResult.Success(listOf(item("B"))))
        yield()
        first.complete(RemoteDataResult.Success(listOf(item("A"))))
        yield()

        assertEquals("B", (owner.state as DiscoverPlaylistRecommendationState.Content).items.single().title)
    }

    private fun CoroutineScope.owner(repository: DiscoverPlaylistRecommendationRepository) =
        DiscoverPlaylistRecommendationStateOwner(repository = repository, requestScope = this)

    private class CountingRepository(
        private val result: suspend CountingRepository.() -> RemoteDataResult<List<DiscoverPlaylistRecommendation>>,
    ) : DiscoverPlaylistRecommendationRepository {
        var count: Int = 0
            private set

        override suspend fun loadRecommendations(): RemoteDataResult<List<DiscoverPlaylistRecommendation>> {
            count++
            return result()
        }
    }

    private fun item(title: String): DiscoverPlaylistRecommendation = DiscoverPlaylistRecommendation(
        playlist = PlaylistSummary(
            id = "remote_kugou_playlist_$title",
            title = title,
            songCount = null,
            description = null,
            origin = PlaylistOrigin.RemoteCatalog,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        artworkUrl = null,
        creatorName = null,
        creatorId = null,
        playCount = null,
    )
}
