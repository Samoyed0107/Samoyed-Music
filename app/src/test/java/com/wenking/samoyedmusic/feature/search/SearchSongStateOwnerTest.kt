package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSongStateOwnerTest {
    @Test
    fun loadingToContent() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val owner = SearchSongStateOwner(SearchRepository { pending.await() })

        val job = launch { owner.search("new") }
        yield()
        assertEquals(SearchSongRemoteState.Loading, owner.state)

        pending.complete(RemoteDataResult.Success(results("new")))
        job.join()
        assertTrue(owner.state is SearchSongRemoteState.Content)
    }

    @Test
    fun loadingToEmpty() = runBlocking {
        val owner = SearchSongStateOwner(
            SearchRepository { RemoteDataResult.Success(SearchSongResults.Empty) },
        )

        owner.search("none")

        assertEquals(SearchSongRemoteState.Empty, owner.state)
    }

    @Test
    fun loadingToError() = runBlocking {
        val owner = SearchSongStateOwner(
            SearchRepository { RemoteDataResult.Failure(RemoteDataError.Network) },
        )

        owner.search("offline")

        assertEquals(SearchSongRemoteState.Error(RemoteDataError.Network), owner.state)
    }

    @Test
    fun staleOlderResultCannotOverwriteNewerQuery() = runBlocking {
        val first = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val second = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val owner = SearchSongStateOwner(
            SearchRepository { query -> if (query == "A") first.await() else second.await() },
        )

        val jobA = launch { owner.search("A") }
        yield()
        val jobB = launch { owner.search("B") }
        yield()

        second.complete(RemoteDataResult.Success(results("B")))
        jobB.join()
        first.complete(RemoteDataResult.Success(results("A")))
        jobA.join()

        val content = owner.state as SearchSongRemoteState.Content
        assertEquals("B", content.results.songs.single().song.title)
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
            songs = listOf(
                SearchSongResult(
                    id = song.id,
                    song = song,
                    albumTitle = null,
                    qualityLabel = null,
                    artworkIdentity = song.id,
                ),
            ),
        )
    }
}
