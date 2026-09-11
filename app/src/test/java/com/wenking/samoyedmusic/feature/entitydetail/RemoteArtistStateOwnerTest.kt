package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistAlbumsResponseParser
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistSongsResponseParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteArtistStateOwnerTest {
    @Test
    fun idleContentAndSameIdIdempotence() = runBlocking {
        val repository = FakeRepository()
        val owner = owner(repository)
        assertEquals(RemoteArtistState.Idle, owner.state)

        owner.ensureArtist("A")
        yield()
        owner.ensureArtist("A")
        yield()

        assertEquals(listOf("A"), repository.initialIds)
        assertTrue(owner.state is RemoteArtistState.Content)
    }

    @Test
    fun emptyErrorAndExplicitRetry_areTruthful() = runBlocking {
        val empty = owner(FakeRepository(initial = { RemoteDataResult.Success(RemoteArtistInitialLoad.Empty) }))
        empty.ensureArtist("E")
        yield()
        assertEquals(RemoteArtistState.Empty("E"), empty.state)

        var attempt = 0
        val retryRepository = FakeRepository(initial = { id ->
            attempt++
            if (attempt == 1) RemoteDataResult.Failure(RemoteDataError.Network) else RemoteDataResult.Success(initialContent(id))
        })
        val retryOwner = owner(retryRepository)
        retryOwner.ensureArtist("R")
        yield()
        assertEquals(RemoteArtistState.Error("R", RemoteDataError.Network), retryOwner.state)
        retryOwner.ensureArtist("R")
        yield()
        assertEquals(1, attempt)
        retryOwner.retry("R")
        yield()
        assertEquals(2, attempt)
        assertTrue(retryOwner.state is RemoteArtistState.Content)
    }

    @Test
    fun lateArtistA_cannotOverwriteNewerArtistB() = runBlocking {
        val a = CompletableDeferred<RemoteDataResult<RemoteArtistInitialLoad>>()
        val b = CompletableDeferred<RemoteDataResult<RemoteArtistInitialLoad>>()
        val owner = owner(FakeRepository(initial = { id -> if (id == "A") a.await() else b.await() }))

        owner.ensureArtist("A")
        yield()
        owner.ensureArtist("B")
        yield()
        b.complete(RemoteDataResult.Success(initialContent("B")))
        yield()
        a.complete(RemoteDataResult.Success(initialContent("A")))
        yield()

        assertEquals("B", (owner.state as RemoteArtistState.Content).canonicalArtistId)
    }

    @Test
    fun songAndAlbumLoadMore_preserveContentAndProviderOrder() = runBlocking {
        val repository = FakeRepository(
            songs = { _, page -> RemoteDataResult.Success(songPage(page, total = 4, titles = listOf("S3", "S4"))) },
            albums = { _, page -> RemoteDataResult.Success(albumPage(page, total = 4, titles = listOf("A3", "A4"))) },
        )
        val owner = owner(repository)
        owner.ensureArtist("A")
        yield()

        owner.loadMoreSongs("A")
        owner.loadMoreAlbums("A")
        repeat(3) { yield() }

        val content = owner.state as RemoteArtistState.Content
        assertEquals(listOf("S1", "S2", "S3", "S4"), content.artist.songs.map(Song::title))
        assertEquals(listOf("A1", "A2", "A3", "A4"), content.artist.albums.map(ArtistAlbumSummary::title))
        assertEquals(false, content.songsHasMore)
        assertEquals(false, content.albumsHasMore)
    }

    @Test
    fun duplicateSongLoadMore_isSuppressedAndFailureKeepsExistingContent() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<RemoteArtistSongPage>>()
        val repository = FakeRepository(songs = { _, _ -> pending.await() })
        val owner = owner(repository)
        owner.ensureArtist("A")
        yield()

        owner.loadMoreSongs("A")
        owner.loadMoreSongs("A")
        yield()
        assertEquals(listOf(2), repository.songPages)
        val before = (owner.state as RemoteArtistState.Content).artist.songs

        pending.complete(RemoteDataResult.Failure(RemoteDataError.Timeout))
        yield()
        val after = owner.state as RemoteArtistState.Content
        assertEquals(before, after.artist.songs)
        assertEquals(RemoteDataError.Timeout, after.songLoadMoreError)
        assertTrue(after.songsHasMore)
    }

    @Test
    fun duplicateAlbumLoadMore_isSuppressedAndFailureKeepsExistingContent() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<RemoteArtistAlbumPage>>()
        val repository = FakeRepository(albums = { _, _ -> pending.await() })
        val owner = owner(repository)
        owner.ensureArtist("A")
        yield()

        owner.loadMoreAlbums("A")
        owner.loadMoreAlbums("A")
        yield()
        assertEquals(listOf(2), repository.albumPages)
        val before = (owner.state as RemoteArtistState.Content).artist.albums

        pending.complete(RemoteDataResult.Failure(RemoteDataError.Network))
        yield()
        val after = owner.state as RemoteArtistState.Content
        assertEquals(before, after.artist.albums)
        assertEquals(RemoteDataError.Network, after.albumLoadMoreError)
        assertTrue(after.albumsHasMore)
    }

    @Test
    fun repeatedSongPage_sameMembershipWithChangedMetadata_isRejectedWithoutProgressAndRetryCanResume() = runBlocking {
        val initialFingerprint = productionSongFingerprint(
            total = 4,
            rows = """{"album_audio_id":"S1","audio_name":"Original 1","author_name":"Artist A","audio_info":{"timelength":1000}},{"album_audio_id":"S2","audio_name":"Original 2","author_name":"Artist A","audio_info":{"timelength":2000}}""",
        )
        val repeatedFingerprint = productionSongFingerprint(
            total = 4,
            rows = """{"album_audio_id":"S1","audio_name":"Renamed 1","author_name":"Artist B","audio_info":{"timelength":9000}},{"album_audio_id":"S2","audio_name":"Renamed 2","author_name":"Artist B","audio_info":{"timelength":8000}}""",
        )
        val nextFingerprint = productionSongFingerprint(
            total = 4,
            rows = """{"album_audio_id":"S3","audio_name":"S3"},{"album_audio_id":"S4","audio_name":"S4"}""",
        )
        assertEquals(initialFingerprint, repeatedFingerprint)
        var attempt = 0
        val repository = FakeRepository(
            initial = { id ->
                RemoteDataResult.Success(
                    initialContent(id, songRawPageFingerprint = initialFingerprint),
                )
            },
            songs = { _, page ->
                attempt++
                if (attempt == 1) {
                    RemoteDataResult.Success(
                        songPage(page, 4, listOf("Renamed 1", "Renamed 2"), repeatedFingerprint),
                    )
                } else {
                    RemoteDataResult.Success(songPage(page, 4, listOf("S3", "S4"), nextFingerprint))
                }
            },
        )
        val owner = owner(repository)
        owner.ensureArtist("A")
        yield()

        owner.loadMoreSongs("A")
        yield()
        val rejected = owner.state as RemoteArtistState.Content
        assertEquals(RemoteDataError.InvalidResponse, rejected.songLoadMoreError)
        assertEquals(listOf("S1", "S2"), rejected.artist.songs.map(Song::title))
        assertEquals(2, rejected.songRawLoaded)
        assertEquals(2, rejected.songNextPage)

        owner.loadMoreSongs("A")
        yield()
        val accepted = owner.state as RemoteArtistState.Content
        assertNull(accepted.songLoadMoreError)
        assertEquals(listOf("S1", "S2", "S3", "S4"), accepted.artist.songs.map(Song::title))
        assertEquals(4, accepted.songRawLoaded)
        assertEquals(3, accepted.songNextPage)
    }

    @Test
    fun repeatedAlbumPage_sameMembershipWithChangedMetadata_isRejectedWithoutProgressAndRetryCanResume() = runBlocking {
        val initialFingerprint = productionAlbumFingerprint(
            total = 4,
            rows = """{"album_id":"A1","album_name":"Original 1","publish_date":"2026-01-01","intro":"Old"},{"album_id":"A2","album_name":"Original 2","publish_date":"2026-02-01","intro":"Old"}""",
        )
        val repeatedFingerprint = productionAlbumFingerprint(
            total = 4,
            rows = """{"album_id":"A1","album_name":"Renamed 1","publish_date":"2030-01-01","intro":"New"},{"album_id":"A2","album_name":"Renamed 2","publish_date":"2030-02-01","intro":"New"}""",
        )
        val nextFingerprint = productionAlbumFingerprint(
            total = 4,
            rows = """{"album_id":"A3","album_name":"A3"},{"album_id":"A4","album_name":"A4"}""",
        )
        assertEquals(initialFingerprint, repeatedFingerprint)
        var attempt = 0
        val repository = FakeRepository(
            initial = { id ->
                RemoteDataResult.Success(
                    initialContent(id, albumRawPageFingerprint = initialFingerprint),
                )
            },
            albums = { _, page ->
                attempt++
                if (attempt == 1) {
                    RemoteDataResult.Success(
                        albumPage(page, 4, listOf("Renamed 1", "Renamed 2"), repeatedFingerprint),
                    )
                } else {
                    RemoteDataResult.Success(albumPage(page, 4, listOf("A3", "A4"), nextFingerprint))
                }
            },
        )
        val owner = owner(repository)
        owner.ensureArtist("A")
        yield()

        owner.loadMoreAlbums("A")
        yield()
        val rejected = owner.state as RemoteArtistState.Content
        assertEquals(RemoteDataError.InvalidResponse, rejected.albumLoadMoreError)
        assertEquals(listOf("A1", "A2"), rejected.artist.albums.map(ArtistAlbumSummary::title))
        assertEquals(2, rejected.albumRawLoaded)
        assertEquals(2, rejected.albumNextPage)

        owner.loadMoreAlbums("A")
        yield()
        val accepted = owner.state as RemoteArtistState.Content
        assertNull(accepted.albumLoadMoreError)
        assertEquals(listOf("A1", "A2", "A3", "A4"), accepted.artist.albums.map(ArtistAlbumSummary::title))
        assertEquals(4, accepted.albumRawLoaded)
        assertEquals(3, accepted.albumNextPage)
    }

    @Test
    fun lateOldLoadMore_isFencedAfterArtistSwitch() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<RemoteArtistSongPage>>()
        val repository = FakeRepository(
            songs = { id, page -> if (id == "A") pending.await() else RemoteDataResult.Success(songPage(page, 2, emptyList())) },
        )
        val owner = owner(repository)
        owner.ensureArtist("A")
        yield()
        owner.loadMoreSongs("A")
        yield()
        owner.ensureArtist("B")
        yield()
        pending.complete(RemoteDataResult.Success(songPage(2, 4, listOf("OLD"))))
        yield()

        assertEquals("B", (owner.state as RemoteArtistState.Content).canonicalArtistId)
    }

    @Test
    fun playAllCompleteSet_isImmediatelyReady() = runBlocking {
        val owner = owner(FakeRepository(initial = { id -> RemoteDataResult.Success(initialContent(id, totalSongs = 2)) }))
        owner.ensureArtist("A")
        yield()

        owner.requestPlayAll("A")

        assertEquals(listOf("S1", "S2"), requireNotNull(owner.playAllReady).songs.map(Song::title))
        assertEquals(ArtistPlayAllStatus.Idle, owner.playAllStatus)
    }

    @Test
    fun playAllPartialSet_waitsForEveryRemainingPageBeforeReady() = runBlocking {
        val page3 = CompletableDeferred<RemoteDataResult<RemoteArtistSongPage>>()
        val repository = FakeRepository(songs = { _, page ->
            when (page) {
                2 -> RemoteDataResult.Success(songPage(2, 6, listOf("S3", "S4")))
                3 -> page3.await()
                else -> error("unexpected page $page")
            }
        })
        val owner = owner(repository, totalSongs = 6)

        owner.ensureArtist("A")
        yield()
        owner.requestPlayAll("A")
        repeat(3) { yield() }
        assertEquals(ArtistPlayAllStatus.Preparing, owner.playAllStatus)
        assertNull(owner.playAllReady)

        page3.complete(RemoteDataResult.Success(songPage(3, 6, listOf("S5", "S6"))))
        repeat(3) { yield() }
        assertEquals(listOf("S1", "S2", "S3", "S4", "S5", "S6"), requireNotNull(owner.playAllReady).songs.map(Song::title))
        val content = owner.state as RemoteArtistState.Content
        assertEquals(6, content.artist.songs.size)
        assertEquals(false, content.songsHasMore)
    }

    @Test
    fun playAllFailure_preservesContentNeverPublishesPartialAndDuplicateTapHasOneAuthority() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<RemoteArtistSongPage>>()
        val repository = FakeRepository(songs = { _, _ -> pending.await() })
        val owner = owner(repository, totalSongs = 4)
        owner.ensureArtist("A")
        yield()
        val before = (owner.state as RemoteArtistState.Content).artist.songs

        owner.requestPlayAll("A")
        owner.requestPlayAll("A")
        yield()
        assertEquals(listOf(2), repository.songPages)

        pending.complete(RemoteDataResult.Failure(RemoteDataError.Network))
        yield()
        assertNull(owner.playAllReady)
        assertEquals(before, (owner.state as RemoteArtistState.Content).artist.songs)
        assertEquals(ArtistPlayAllStatus.Error(RemoteDataError.Network), owner.playAllStatus)
    }

    @Test
    fun playAllRepeatedMembershipWithChangedMetadata_failsClosedWithoutReadyOrContentMutation() = runBlocking {
        val initialFingerprint = productionSongFingerprint(
            total = 4,
            rows = """{"album_audio_id":"S1","audio_name":"Original 1","author_name":"Artist A"},{"album_audio_id":"S2","audio_name":"Original 2","author_name":"Artist A"}""",
        )
        val repeatedFingerprint = productionSongFingerprint(
            total = 4,
            rows = """{"album_audio_id":"S1","audio_name":"Renamed 1","author_name":"Artist B"},{"album_audio_id":"S2","audio_name":"Renamed 2","author_name":"Artist B"}""",
        )
        assertEquals(initialFingerprint, repeatedFingerprint)
        val repository = FakeRepository(
            initial = { id ->
                RemoteDataResult.Success(
                    initialContent(id, songRawPageFingerprint = initialFingerprint),
                )
            },
            songs = { _, page ->
                RemoteDataResult.Success(
                    songPage(page, 4, listOf("Renamed 1", "Renamed 2"), repeatedFingerprint),
                )
            },
        )
        val owner = owner(repository)
        owner.ensureArtist("A")
        yield()
        val before = owner.state as RemoteArtistState.Content

        owner.requestPlayAll("A")
        yield()

        assertEquals(ArtistPlayAllStatus.Error(RemoteDataError.InvalidResponse), owner.playAllStatus)
        assertNull(owner.playAllReady)
        val after = owner.state as RemoteArtistState.Content
        assertEquals(before.artist.songs, after.artist.songs)
        assertEquals(before.songRawLoaded, after.songRawLoaded)
        assertEquals(before.songNextPage, after.songNextPage)
    }

    @Test
    fun playAllReady_consumeIsOneShot() = runBlocking {
        val owner = owner(FakeRepository(), totalSongs = 2)
        owner.ensureArtist("A")
        yield()
        owner.requestPlayAll("A")
        val token = requireNotNull(owner.playAllReady).token

        owner.consumePlayAllReady(token)
        assertNull(owner.playAllReady)
        owner.consumePlayAllReady(token)
        assertNull(owner.playAllReady)
    }

    @Test
    fun presentationExitWhilePreparing_cancelsAttemptAndLateCompletionCannotPublishReady() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<RemoteArtistSongPage>>()
        val repository = FakeRepository(songs = { _, _ ->
            withContext(NonCancellable) { pending.await() }
        })
        val owner = owner(repository)
        owner.ensureArtist("A")
        yield()
        val before = (owner.state as RemoteArtistState.Content).artist.songs

        owner.requestPlayAll("A")
        yield()
        assertEquals(ArtistPlayAllStatus.Preparing, owner.playAllStatus)
        owner.cancelPlayAllForPresentationExit()
        assertEquals(ArtistPlayAllStatus.Idle, owner.playAllStatus)
        assertNull(owner.playAllReady)

        pending.complete(RemoteDataResult.Success(songPage(2, 4, listOf("S3", "S4"))))
        repeat(3) { yield() }
        assertNull(owner.playAllReady)
        assertEquals(ArtistPlayAllStatus.Idle, owner.playAllStatus)
        assertEquals(before, (owner.state as RemoteArtistState.Content).artist.songs)
    }

    @Test
    fun presentationExitWithUnconsumedReady_clearsReady() = runBlocking {
        val owner = owner(FakeRepository(), totalSongs = 2)
        owner.ensureArtist("A")
        yield()
        owner.requestPlayAll("A")
        assertTrue(owner.playAllReady != null)

        owner.cancelPlayAllForPresentationExit()

        assertNull(owner.playAllReady)
        assertEquals(ArtistPlayAllStatus.Idle, owner.playAllStatus)
    }

    @Test
    fun artistSwitchDuringPlayAll_lateArtistACannotAffectArtistB() = runBlocking {
        val pendingA = CompletableDeferred<RemoteDataResult<RemoteArtistSongPage>>()
        val repository = FakeRepository(
            initial = { id -> RemoteDataResult.Success(initialContent(id)) },
            songs = { id, page ->
                if (id == "A") withContext(NonCancellable) { pendingA.await() }
                else RemoteDataResult.Success(songPage(page, 4, listOf("B3", "B4")))
            },
        )
        val owner = owner(repository)
        owner.ensureArtist("A")
        yield()
        owner.requestPlayAll("A")
        yield()

        owner.ensureArtist("B")
        yield()
        assertEquals("B", (owner.state as RemoteArtistState.Content).canonicalArtistId)
        pendingA.complete(RemoteDataResult.Success(songPage(2, 4, listOf("A3", "A4"))))
        repeat(3) { yield() }

        val state = owner.state as RemoteArtistState.Content
        assertEquals("B", state.canonicalArtistId)
        assertEquals(listOf("S1", "S2"), state.artist.songs.map(Song::title))
        assertNull(owner.playAllReady)
        assertEquals(ArtistPlayAllStatus.Idle, owner.playAllStatus)
    }

    private fun CoroutineScope.owner(repository: FakeRepository, totalSongs: Int = 4): RemoteArtistStateOwner {
        repository.defaultTotalSongs = totalSongs
        return RemoteArtistStateOwner(repository, this)
    }

    private class FakeRepository(
        val initial: (suspend (String) -> RemoteDataResult<RemoteArtistInitialLoad>)? = null,
        val songs: suspend (String, Int) -> RemoteDataResult<RemoteArtistSongPage> = { _, page -> RemoteDataResult.Success(songPage(page, 4, listOf("S3", "S4"))) },
        val albums: suspend (String, Int) -> RemoteDataResult<RemoteArtistAlbumPage> = { _, page -> RemoteDataResult.Success(albumPage(page, 4, listOf("A3", "A4"))) },
    ) : RemoteArtistRepository {
        val initialIds = mutableListOf<String>()
        val songPages = mutableListOf<Int>()
        val albumPages = mutableListOf<Int>()
        var defaultTotalSongs: Int = 4

        override suspend fun loadInitialArtist(canonicalArtistId: String): RemoteDataResult<RemoteArtistInitialLoad> {
            initialIds += canonicalArtistId
            return initial?.invoke(canonicalArtistId)
                ?: RemoteDataResult.Success(initialContent(canonicalArtistId, defaultTotalSongs))
        }

        override suspend fun loadSongsPage(canonicalArtistId: String, page: Int): RemoteDataResult<RemoteArtistSongPage> {
            songPages += page
            return songs(canonicalArtistId, page)
        }

        override suspend fun loadAlbumsPage(canonicalArtistId: String, page: Int): RemoteDataResult<RemoteArtistAlbumPage> {
            albumPages += page
            return albums(canonicalArtistId, page)
        }
    }

    companion object {
        private fun initialContent(
            id: String,
            totalSongs: Int = 4,
            songRawPageFingerprint: String = songFingerprint(listOf("S1", "S2")),
            albumRawPageFingerprint: String = albumFingerprint(listOf("A1", "A2")),
        ) = RemoteArtistInitialLoad.Content(
            artist = ArtistDetail(
                id = id,
                name = id,
                followerLabel = null,
                descriptor = null,
                songs = listOf(song("S1"), song("S2")),
                albums = listOf(album("A1"), album("A2")),
                videos = emptyList(),
                introduction = null,
                videosDeferred = true,
            ),
            songTotal = totalSongs,
            songRawLoaded = 2,
            songRawPageFingerprint = songRawPageFingerprint,
            albumTotal = 4,
            albumRawLoaded = 2,
            albumRawPageFingerprint = albumRawPageFingerprint,
        )

        private fun songPage(
            page: Int,
            total: Int,
            titles: List<String>,
            fingerprint: String = songFingerprint(titles),
        ) = RemoteArtistSongPage(
            page = page,
            totalCount = total,
            rawRowCount = titles.size,
            rawPageFingerprint = fingerprint,
            songs = titles.map(::song),
        )

        private fun albumPage(
            page: Int,
            total: Int,
            titles: List<String>,
            fingerprint: String = albumFingerprint(titles),
        ) = RemoteArtistAlbumPage(
            page = page,
            totalCount = total,
            rawRowCount = titles.size,
            rawPageFingerprint = fingerprint,
            albums = titles.map(::album),
        )

        private fun songFingerprint(titles: List<String>) = "song-raw:${titles.joinToString("|")}"

        private fun albumFingerprint(titles: List<String>) = "album-raw:${titles.joinToString("|")}"

        private fun productionSongFingerprint(total: Int, rows: String): String =
            (KugouArtistSongsResponseParser().parse(
                """{"status":1,"error_code":0,"data":{"total":$total,"songs":[$rows]}}""",
                pageSize = 100,
            ) as RemoteDataResult.Success).value.rawPageFingerprint

        private fun productionAlbumFingerprint(total: Int, rows: String): String =
            (KugouArtistAlbumsResponseParser().parse(
                """{"status":1,"error_code":0,"total":$total,"data":[$rows]}""",
                pageSize = 30,
            ) as RemoteDataResult.Success).value.rawPageFingerprint

        private fun song(title: String) = Song(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "id-$title").canonicalId(),
            hash = "hash-$title",
            title = title,
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = 1_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        )

        private fun album(title: String) = ArtistAlbumSummary(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "id-$title").canonicalId(),
            title = title,
            year = null,
        )
    }
}
