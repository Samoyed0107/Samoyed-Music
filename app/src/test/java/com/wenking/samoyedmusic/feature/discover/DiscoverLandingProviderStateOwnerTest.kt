package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverLandingProviderStateOwnerTest {
    @Test
    fun genuineNewSongFailure_keepsLandingFailClosed() = runTest {
        val owner = owner(
            album = AlbumRepository { RemoteDataResult.Success(listOf(album("a"))) },
            newSong = NewSongRepository { RemoteDataResult.Failure(RemoteDataError.InvalidResponse) },
            today = TodayRepository { RemoteDataResult.Success(listOf(song("t"))) },
        )
        owner.ensureLoaded()
        advanceUntilIdle()

        assertEquals(
            DiscoverLandingProviderState.Error(DiscoverLandingProviderSource.NewSong, RemoteDataError.InvalidResponse),
            owner.state,
        )
    }

    @Test
    fun loadingToContent_commitsOneHeroPerFeedAndTodayQueue() = runTest {
        val albumPending = CompletableDeferred<RemoteDataResult<List<DiscoverAlbumProviderItem>>>()
        val newSongPending = CompletableDeferred<RemoteDataResult<List<DiscoverNewSongProviderItem>>>()
        val todayPending = CompletableDeferred<RemoteDataResult<List<Song>>>()
        val owner = owner(
            album = AlbumRepository { albumPending.await() },
            newSong = NewSongRepository { newSongPending.await() },
            today = TodayRepository { todayPending.await() },
        )

        owner.ensureLoaded()
        runCurrent()
        assertEquals(DiscoverLandingProviderState.Loading, owner.state)

        albumPending.complete(RemoteDataResult.Success(listOf(album("album-a"), album("album-b"))))
        newSongPending.complete(RemoteDataResult.Success(listOf(newSong("song-a"), newSong("song-b"))))
        todayPending.complete(RemoteDataResult.Success(listOf(song("today-a"), song("today-b"))))
        advanceUntilIdle()

        val content = owner.state as DiscoverLandingProviderState.Content
        assertEquals("album-a", content.value.albumHero.id)
        assertEquals("song-a", content.value.newSongHero.song.id)
        assertEquals(listOf("today-a", "today-b"), content.value.todaySongs.map { it.id })
    }

    @Test
    fun anyRequiredFeedEmpty_becomesDeterministicEmptyWithoutPartialContent() = runTest {
        val owner = owner(
            album = AlbumRepository { RemoteDataResult.Success(listOf(album("a"))) },
            newSong = NewSongRepository { RemoteDataResult.Success(emptyList()) },
            today = TodayRepository { RemoteDataResult.Success(emptyList()) },
        )
        owner.ensureLoaded()
        advanceUntilIdle()

        assertEquals(
            DiscoverLandingProviderState.Empty(
                setOf(DiscoverLandingProviderSource.NewSong, DiscoverLandingProviderSource.Today),
            ),
            owner.state,
        )
    }

    @Test
    fun concurrentFailures_useFixedSourcePriority_notCompletionOrder() = runTest {
        val albumPending = CompletableDeferred<RemoteDataResult<List<DiscoverAlbumProviderItem>>>()
        val todayPending = CompletableDeferred<RemoteDataResult<List<Song>>>()
        val owner = owner(
            album = AlbumRepository { albumPending.await() },
            newSong = NewSongRepository { RemoteDataResult.Success(listOf(newSong("n"))) },
            today = TodayRepository { todayPending.await() },
        )
        owner.ensureLoaded()
        runCurrent()
        assertEquals(RemoteDataResult.Success(listOf(newSong("n"))), owner.newSongFeed)
        todayPending.complete(RemoteDataResult.Failure(RemoteDataError.Timeout))
        albumPending.complete(RemoteDataResult.Failure(RemoteDataError.Network))
        advanceUntilIdle()

        assertEquals(
            DiscoverLandingProviderState.Error(DiscoverLandingProviderSource.Album, RemoteDataError.Network),
            owner.state,
        )
        assertEquals(RemoteDataResult.Success(listOf(newSong("n"))), owner.newSongFeed)
    }

    @Test
    fun errorRetryThenRefresh_createNewAttempts() = runTest {
        var albumCalls = 0
        val owner = owner(
            album = AlbumRepository {
                albumCalls++
                if (albumCalls == 1) RemoteDataResult.Failure(RemoteDataError.Network)
                else RemoteDataResult.Success(listOf(album("a-$albumCalls")))
            },
            newSong = NewSongRepository { RemoteDataResult.Success(listOf(newSong("n"))) },
            today = TodayRepository { RemoteDataResult.Success(listOf(song("t"))) },
        )

        owner.ensureLoaded()
        advanceUntilIdle()
        assertTrue(owner.state is DiscoverLandingProviderState.Error)
        owner.retry()
        advanceUntilIdle()
        assertTrue(owner.state is DiscoverLandingProviderState.Content)
        owner.refresh()
        advanceUntilIdle()

        assertEquals(3, albumCalls)
        assertEquals("a-3", (owner.state as DiscoverLandingProviderState.Content).value.albumHero.id)
    }

    @Test
    fun staleGenerationCannotOverwriteNewerRefresh() = runTest {
        val firstAlbum = CompletableDeferred<RemoteDataResult<List<DiscoverAlbumProviderItem>>>()
        val secondAlbum = CompletableDeferred<RemoteDataResult<List<DiscoverAlbumProviderItem>>>()
        var albumCalls = 0
        val owner = owner(
            album = AlbumRepository {
                albumCalls++
                if (albumCalls == 1) firstAlbum.await() else secondAlbum.await()
            },
            newSong = NewSongRepository { RemoteDataResult.Success(listOf(newSong("n"))) },
            today = TodayRepository { RemoteDataResult.Success(listOf(song("t"))) },
        )

        owner.refresh()
        runCurrent()
        owner.refresh()
        runCurrent()
        secondAlbum.complete(RemoteDataResult.Success(listOf(album("new"))))
        runCurrent()
        firstAlbum.complete(RemoteDataResult.Success(listOf(album("old"))))
        advanceUntilIdle()

        assertEquals("new", (owner.state as DiscoverLandingProviderState.Content).value.albumHero.id)
    }

    private fun CoroutineScope.owner(
        album: DiscoverAlbumRepository,
        newSong: DiscoverNewSongRepository,
        today: DiscoverTodayRepository,
    ) = DiscoverLandingProviderStateOwner(album, newSong, today, this)

    private fun interface AlbumRepository : DiscoverAlbumRepository
    private fun interface NewSongRepository : DiscoverNewSongRepository
    private fun interface TodayRepository : DiscoverTodayRepository

    private fun album(id: String) = DiscoverAlbumProviderItem(
        id = id,
        title = id,
        artist = null,
        artistRef = null,
        artworkUrl = null,
        releaseLabel = null,
        description = null,
        songCount = null,
    )

    private fun newSong(id: String) = DiscoverNewSongProviderItem(song(id), null)

    private fun song(id: String) = Song(
        id = id,
        hash = null,
        title = id,
        artist = "artist",
        album = null,
        artworkUrl = null,
        durationMs = null,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )
}
