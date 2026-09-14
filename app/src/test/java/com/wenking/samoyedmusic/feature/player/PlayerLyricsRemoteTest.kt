package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerLyricsRemoteTest {
    @Test
    fun lateSongACompletion_neverOverwritesCurrentSongB() = runTest {
        val pending = mutableMapOf<String, MutableList<Continuation<RemoteDataResult<LyricsContent>>>>()
        val repository = PlayerLyricsRepository { song ->
            suspendCoroutine { continuation ->
                pending.getOrPut(song.id, ::mutableListOf).add(continuation)
            }
        }
        val owner = PlayerLyrics(repository, this)
        val songA = remoteSong("A")
        val songB = remoteSong("B")

        owner.acceptCurrentSong(songA)
        runCurrent()
        owner.acceptCurrentSong(songB)
        runCurrent()

        pending.getValue(songA.id).single().resume(success("stale A"))
        runCurrent()
        assertEquals(PlayerLyricsLoadState.Loading(songB.id), owner.state)
        assertEquals(null, owner.content)

        pending.getValue(songB.id).single().resume(success("current B"))
        runCurrent()
        assertEquals(
            LyricsContent.PlainText(listOf("current B")),
            owner.content,
        )
    }

    @Test
    fun lateSongAError_neverPublishesAfterSongBBecomesCurrent() = runTest {
        val pending = mutableMapOf<String, MutableList<Continuation<RemoteDataResult<LyricsContent>>>>()
        val repository = PlayerLyricsRepository { song ->
            suspendCoroutine { continuation ->
                pending.getOrPut(song.id, ::mutableListOf).add(continuation)
            }
        }
        val owner = PlayerLyrics(repository, this)
        val songA = remoteSong("A-error")
        val songB = remoteSong("B-current")

        owner.acceptCurrentSong(songA)
        runCurrent()
        owner.acceptCurrentSong(songB)
        runCurrent()

        pending.getValue(songA.id).single().resume(RemoteDataResult.Failure(RemoteDataError.Network))
        runCurrent()
        assertEquals(PlayerLyricsLoadState.Loading(songB.id), owner.state)
        assertEquals(null, owner.content)

        pending.getValue(songB.id).single().resume(success("current B"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("current B")), owner.content)
    }

    @Test
    fun errorState_doesNotProjectToSuccessfulNone() = runTest {
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { RemoteDataResult.Failure(RemoteDataError.InvalidResponse) },
            requestScope = this,
        )
        val song = remoteSong("error-projection")

        owner.acceptCurrentSong(song)
        runCurrent()

        assertEquals(PlayerLyricsLoadState.Error(song.id, RemoteDataError.InvalidResponse), owner.state)
        assertEquals(null, owner.content)
    }

    @Test
    fun retry_createsNewGenerationAndOnlyRunsFromCurrentError() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<LyricsContent>>>()
        val repository = PlayerLyricsRepository {
            suspendCoroutine { continuation -> pending += continuation }
        }
        val owner = PlayerLyrics(repository, this)
        val song = remoteSong("retry")

        owner.acceptCurrentSong(song)
        runCurrent()
        owner.retryCurrentSong()
        runCurrent()
        assertEquals(1, pending.size)

        pending[0].resume(RemoteDataResult.Failure(RemoteDataError.Network))
        runCurrent()
        assertTrue(owner.state is PlayerLyricsLoadState.Error)

        owner.retryCurrentSong()
        runCurrent()
        assertEquals(2, pending.size)
        assertEquals(PlayerLyricsLoadState.Loading(song.id), owner.state)

        pending[1].resume(success("retried"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("retried")), owner.content)
    }

    @Test
    fun nonRemoteSong_keepsExistingStaticLyricsWithoutProviderRequest() = runTest {
        var calls = 0
        val owner = PlayerLyrics(PlayerLyricsRepository {
            calls++
            RemoteDataResult.Success(LyricsContent.None)
        }, this)

        owner.acceptCurrentSong(
            Song(
                id = "song-001",
                hash = null,
                title = "Fixture",
                artist = "Fixture",
                album = null,
                artworkUrl = null,
                durationMs = null,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Free,
            ),
        )

        assertEquals(PlayerLyricsCatalog.forSong("song-001"), owner.content)
        assertEquals(0, calls)
    }

    private fun success(text: String): RemoteDataResult<LyricsContent> =
        RemoteDataResult.Success(LyricsContent.PlainText(listOf(text)))

    private fun remoteSong(nativeId: String) = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            nativeId,
        ).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = nativeId,
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 120_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )
}
