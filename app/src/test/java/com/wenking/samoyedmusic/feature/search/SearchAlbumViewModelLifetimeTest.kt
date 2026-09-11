package com.wenking.samoyedmusic.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SearchAlbumViewModelLifetimeTest {
    @Test
    fun retainedSearchDestinationStore_reusesAlbumOwnerAndCompletedResult() = runBlocking {
        var requestCount = 0
        val repository = SearchAlbumRepository { query ->
            requestCount += 1
            RemoteDataResult.Success(
                SearchAlbumResults(
                    totalCount = 1,
                    albums = listOf(SearchAlbumResult("remote_kugou_album_fixture", query, null)),
                ),
            )
        }
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SearchAlbumStateOwner(repository = repository, requestScope = this@runBlocking) as T
        }

        val first = ViewModelProvider(store, factory)[SearchAlbumStateOwner::class.java]
        first.acceptSubmittedQuery("Q")
        first.ensureSubmittedQuery("Q")
        yield()
        assertEquals(1, requestCount)
        assertEquals("Q", (first.state as SearchAlbumRemoteState.Content).query)

        val returned = ViewModelProvider(store, factory)[SearchAlbumStateOwner::class.java]
        assertSame(first, returned)
        returned.ensureSubmittedQuery("Q")
        yield()
        assertEquals(1, requestCount)
        assertEquals("Q", (returned.state as SearchAlbumRemoteState.Content).query)
        store.clear()
    }
}
