package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteAlbumStateOwnerTest {
    @Test
    fun staysLoadingUntilRepositoryPublishesCompleteAlbum_thenSameIdIsIdempotent() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<RemoteAlbumLoad>>()
        val repository = FakeRepository { pending.await() }
        val owner = owner(repository)

        owner.ensureAlbum("A")
        yield()
        assertEquals(RemoteAlbumState.Loading("A"), owner.state)
        owner.ensureAlbum("A")
        yield()
        assertEquals(listOf("A"), repository.ids)

        pending.complete(RemoteDataResult.Success(RemoteAlbumLoad.Content(album("A", listOf("S1", "S2", "S3")))))
        yield()
        val content = owner.state as RemoteAlbumState.Content
        assertEquals(listOf("S1", "S2", "S3"), content.album.songs.map(Song::title))
    }

    @Test
    fun errorRequiresExplicitRetry_andEmptyIsTruthful() = runBlocking {
        var attempt = 0
        val owner = owner(FakeRepository { id ->
            attempt++
            if (attempt == 1) RemoteDataResult.Failure(RemoteDataError.Network)
            else RemoteDataResult.Success(RemoteAlbumLoad.Content(album(id, listOf("S"))))
        })
        owner.ensureAlbum("R")
        yield()
        assertEquals(RemoteAlbumState.Error("R", RemoteDataError.Network), owner.state)
        owner.ensureAlbum("R")
        yield()
        assertEquals(1, attempt)
        owner.retry("R")
        yield()
        assertEquals(2, attempt)
        assertTrue(owner.state is RemoteAlbumState.Content)

        val empty = owner(FakeRepository { RemoteDataResult.Success(RemoteAlbumLoad.Empty) })
        empty.ensureAlbum("E")
        yield()
        assertEquals(RemoteAlbumState.Empty("E"), empty.state)
    }

    @Test
    fun lateAlbumA_cannotOverwriteNewerAlbumB() = runBlocking {
        val a = CompletableDeferred<RemoteDataResult<RemoteAlbumLoad>>()
        val b = CompletableDeferred<RemoteDataResult<RemoteAlbumLoad>>()
        val owner = owner(FakeRepository { id -> if (id == "A") a.await() else b.await() })
        owner.ensureAlbum("A")
        yield()
        owner.ensureAlbum("B")
        yield()
        b.complete(RemoteDataResult.Success(RemoteAlbumLoad.Content(album("B", listOf("B1")))))
        yield()
        a.complete(RemoteDataResult.Success(RemoteAlbumLoad.Content(album("A", listOf("A1")))))
        yield()
        assertEquals("B", (owner.state as RemoteAlbumState.Content).canonicalAlbumId)
    }

    private fun CoroutineScope.owner(repository: FakeRepository) = RemoteAlbumStateOwner(repository, this)

    private class FakeRepository(
        private val result: suspend (String) -> RemoteDataResult<RemoteAlbumLoad>,
    ) : RemoteAlbumRepository {
        val ids = mutableListOf<String>()
        override suspend fun loadAlbum(canonicalAlbumId: String): RemoteDataResult<RemoteAlbumLoad> {
            ids += canonicalAlbumId
            return result(canonicalAlbumId)
        }
    }

    private fun album(id: String, titles: List<String>) = AlbumDetail(
        id = id,
        title = id,
        artist = "Artist",
        year = null,
        genre = null,
        songs = titles.map(::song),
        providerSongTotal = titles.size,
    )

    private fun song(title: String) = Song(
        id = "song-$title",
        hash = null,
        title = title,
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = null,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )
}
