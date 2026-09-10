package com.wenking.samoyedmusic.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SearchSongViewModelLifetimeTest {
    @Test
    fun retainedDestinationViewModelStore_reusesCompletedOwnerWithoutDuplicateRequest() = runBlocking {
        var requestCount = 0
        val repository = SearchRepository { query ->
            requestCount += 1
            RemoteDataResult.Success(results(query))
        }
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SearchSongStateOwner(repository = repository, requestScope = this@runBlocking) as T
        }

        val firstEntryOwner = ViewModelProvider(store, factory)[SearchSongStateOwner::class.java]
        firstEntryOwner.ensureSubmittedQuery("Q")
        yield()
        assertEquals(1, requestCount)
        assertEquals("Q", (firstEntryOwner.state as SearchSongRemoteState.Content).query)

        val returnedEntryOwner = ViewModelProvider(store, factory)[SearchSongStateOwner::class.java]
        assertSame(firstEntryOwner, returnedEntryOwner)
        returnedEntryOwner.ensureSubmittedQuery("Q")
        yield()

        assertEquals(1, requestCount)
        assertEquals("Q", (returnedEntryOwner.state as SearchSongRemoteState.Content).query)
        store.clear()
    }

    private fun results(title: String): SearchSongResults {
        val song = Song(
            id = "remote_kugou_song_$title",
            hash = null,
            title = title,
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = null,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        )
        return SearchSongResults(
            totalCount = 1,
            songs = listOf(SearchSongResult(song.id, song, null, null, song.id)),
        )
    }
}
