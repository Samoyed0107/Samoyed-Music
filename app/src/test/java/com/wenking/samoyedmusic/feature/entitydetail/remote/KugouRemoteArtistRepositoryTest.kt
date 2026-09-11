package com.wenking.samoyedmusic.feature.entitydetail.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_ARTIST_ALBUMS_PAGE_SIZE
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_ARTIST_SONGS_PAGE_SIZE
import com.wenking.samoyedmusic.feature.entitydetail.ArtistAlbumSummary
import com.wenking.samoyedmusic.feature.entitydetail.RemoteArtistInitialLoad
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouRemoteArtistRepositoryTest {
    @Test
    fun initialLoad_buildsRealArtistWithoutFakeDescriptorOrVideos() = runBlocking {
        val repository = repository()

        val result = repository.loadInitialArtist(canonicalArtistId()) as RemoteDataResult.Success
        val content = result.value as RemoteArtistInitialLoad.Content

        assertEquals("Provider Artist", content.artist.name)
        assertNull(content.artist.descriptor)
        assertTrue(content.artist.videos.isEmpty())
        assertTrue(content.artist.videosDeferred)
        assertEquals("https://singerimg.kugou.com/400/a.jpg", content.artist.artworkUrl)
        assertEquals("Provider introduction", content.artist.introduction)
        assertNull(content.artist.introductionDisclosure)
        assertEquals(1055, content.songTotal)
        assertEquals(100, content.songRawLoaded)
        assertEquals(123, content.albumTotal)
        assertEquals(30, content.albumRawLoaded)
        assertEquals(listOf("S0", "S1"), content.artist.songs.map(Song::title))
        assertEquals(listOf("Album A", "Album B"), content.artist.albums.map(ArtistAlbumSummary::title))
    }

    @Test
    fun successfulEmptyDetail_shortCircuitsWithoutSongOrAlbumRequests() = runBlocking {
        var songs = 0
        var albums = 0
        val repository = KugouRemoteArtistRepository(
            detailDataSource = KugouArtistDetailDataSource { RemoteDataResult.Success(null) },
            songsDataSource = KugouArtistSongsDataSource { _, _, _ ->
                songs++
                error("songs must not be requested")
            },
            albumsDataSource = KugouArtistAlbumsDataSource { _, _, _ ->
                albums++
                error("albums must not be requested")
            },
        )

        assertEquals(
            RemoteDataResult.Success(RemoteArtistInitialLoad.Empty),
            repository.loadInitialArtist(canonicalArtistId()),
        )
        assertEquals(0, songs)
        assertEquals(0, albums)
    }

    @Test
    fun initialSongPage_positiveTotalWithZeroRawRowsFailsClosed() = runBlocking {
        var albumsRequested = false
        val repository = KugouRemoteArtistRepository(
            detailDataSource = KugouArtistDetailDataSource { RemoteDataResult.Success(detail()) },
            songsDataSource = KugouArtistSongsDataSource { _, _, _ ->
                RemoteDataResult.Success(songPageEvidence(total = 3, rawRowCount = 0, fingerprint = "songs-empty"))
            },
            albumsDataSource = KugouArtistAlbumsDataSource { _, _, _ ->
                albumsRequested = true
                RemoteDataResult.Success(albumPageEvidence(total = 0, rawRowCount = 0, fingerprint = "albums-empty"))
            },
        )

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            repository.loadInitialArtist(canonicalArtistId()),
        )
        assertFalse(albumsRequested)
    }

    @Test
    fun initialAlbumPage_positiveTotalWithZeroRawRowsFailsClosed() = runBlocking {
        val repository = KugouRemoteArtistRepository(
            detailDataSource = KugouArtistDetailDataSource { RemoteDataResult.Success(detail()) },
            songsDataSource = KugouArtistSongsDataSource { _, _, _ ->
                RemoteDataResult.Success(songPageEvidence(total = 0, rawRowCount = 0, fingerprint = "songs-empty"))
            },
            albumsDataSource = KugouArtistAlbumsDataSource { _, _, _ ->
                RemoteDataResult.Success(albumPageEvidence(total = 2, rawRowCount = 0, fingerprint = "albums-empty"))
            },
        )

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            repository.loadInitialArtist(canonicalArtistId()),
        )
    }

    @Test
    fun initialZeroTotalsWithZeroRawRowsAreValidEmptySubcollections() = runBlocking {
        val repository = KugouRemoteArtistRepository(
            detailDataSource = KugouArtistDetailDataSource { RemoteDataResult.Success(detail()) },
            songsDataSource = KugouArtistSongsDataSource { _, _, _ ->
                RemoteDataResult.Success(songPageEvidence(total = 0, rawRowCount = 0, fingerprint = "songs-empty"))
            },
            albumsDataSource = KugouArtistAlbumsDataSource { _, _, _ ->
                RemoteDataResult.Success(albumPageEvidence(total = 0, rawRowCount = 0, fingerprint = "albums-empty"))
            },
        )

        val content = (repository.loadInitialArtist(canonicalArtistId()) as RemoteDataResult.Success).value as RemoteArtistInitialLoad.Content
        assertEquals(0, content.songTotal)
        assertEquals(0, content.songRawLoaded)
        assertTrue(content.artist.songs.isEmpty())
        assertEquals(0, content.albumTotal)
        assertEquals(0, content.albumRawLoaded)
        assertTrue(content.artist.albums.isEmpty())
    }

    @Test
    fun wrongKindAndMalformedRemoteIds_areRejectedBeforeProviderTransport() = runBlocking {
        var detailRequests = 0
        val repository = KugouRemoteArtistRepository(
            detailDataSource = KugouArtistDetailDataSource {
                detailRequests++
                RemoteDataResult.Success(detail())
            },
            songsDataSource = KugouArtistSongsDataSource { _, _, _ -> error("unreachable") },
            albumsDataSource = KugouArtistAlbumsDataSource { _, _, _ -> error("unreachable") },
        )
        val wrongKind = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Album,
            NATIVE_ARTIST_ID,
        ).canonicalId()

        listOf(wrongKind, "remote_kugou_artist_not-valid***", "remote_other_artist_NjUzOQ").forEach { id ->
            assertEquals(
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                repository.loadInitialArtist(id),
            )
        }
        assertEquals(0, detailRequests)
    }

    @Test
    fun providerFailure_hasNoFakeFallback() = runBlocking {
        val repository = KugouRemoteArtistRepository(
            detailDataSource = KugouArtistDetailDataSource {
                RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20011, "provider"))
            },
            songsDataSource = KugouArtistSongsDataSource { _, _, _ -> error("unreachable") },
            albumsDataSource = KugouArtistAlbumsDataSource { _, _, _ -> error("unreachable") },
        )

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20011, "provider")),
            repository.loadInitialArtist(canonicalArtistId()),
        )
    }

    @Test
    fun explicitPages_preservePageNumberTotalsAndProviderOrder() = runBlocking {
        val requestedSongPages = mutableListOf<Int>()
        val requestedAlbumPages = mutableListOf<Int>()
        val repository = repository(requestedSongPages, requestedAlbumPages)

        val songs = repository.loadSongsPage(canonicalArtistId(), 2) as RemoteDataResult.Success
        val albums = repository.loadAlbumsPage(canonicalArtistId(), 2) as RemoteDataResult.Success

        assertEquals(listOf(2), requestedSongPages)
        assertEquals(listOf(2), requestedAlbumPages)
        assertEquals(2, songs.value.page)
        assertEquals(1055, songs.value.totalCount)
        assertEquals(listOf("S2-A", "S2-B"), songs.value.songs.map(Song::title))
        assertEquals(2, albums.value.page)
        assertEquals(123, albums.value.totalCount)
        assertEquals(listOf("Album-2-A", "Album-2-B"), albums.value.albums.map(ArtistAlbumSummary::title))
    }

    private fun repository(
        requestedSongPages: MutableList<Int> = mutableListOf(),
        requestedAlbumPages: MutableList<Int> = mutableListOf(),
    ) = KugouRemoteArtistRepository(
        detailDataSource = KugouArtistDetailDataSource { nativeId ->
            assertEquals(NATIVE_ARTIST_ID, nativeId)
            RemoteDataResult.Success(detail())
        },
        songsDataSource = KugouArtistSongsDataSource { nativeId, page, pageSize ->
            assertEquals(NATIVE_ARTIST_ID, nativeId)
            assertEquals(KUGOU_ARTIST_SONGS_PAGE_SIZE, pageSize)
            requestedSongPages += page
            RemoteDataResult.Success(
                KugouArtistSongPageEvidence(
                    totalCount = 1055,
                    rawRowCount = if (page == 1) 100 else 2,
                    rawPageFingerprint = "song-page-$page",
                    songs = if (page == 1) {
                        listOf(songEvidence("S0", "mix-0"), songEvidence("S1", "mix-1"))
                    } else {
                        listOf(songEvidence("S$page-A", "mix-$page-a"), songEvidence("S$page-B", "mix-$page-b"))
                    },
                ),
            )
        },
        albumsDataSource = KugouArtistAlbumsDataSource { nativeId, page, pageSize ->
            assertEquals(NATIVE_ARTIST_ID, nativeId)
            assertEquals(KUGOU_ARTIST_ALBUMS_PAGE_SIZE, pageSize)
            requestedAlbumPages += page
            RemoteDataResult.Success(
                KugouArtistAlbumPageEvidence(
                    totalCount = 123,
                    rawRowCount = if (page == 1) 30 else 2,
                    rawPageFingerprint = "album-page-$page",
                    albums = if (page == 1) {
                        listOf(album("Album A", "album-a"), album("Album B", "album-b"))
                    } else {
                        listOf(album("Album-$page-A", "album-$page-a"), album("Album-$page-B", "album-$page-b"))
                    },
                ),
            )
        },
    )

    private fun detail() = KugouArtistDetailEvidence(
        nativeId = NATIVE_ARTIST_ID,
        name = "Provider Artist",
        artworkUrl = "https://singerimg.kugou.com/400/a.jpg",
        introduction = "Provider introduction",
        followerCount = 42L,
        songCount = 1055,
        albumCount = 123,
        mvCount = 9,
    )

    private fun songEvidence(title: String, nativeSongId: String) = KugouArtistSongEvidence(
        song = Song(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeSongId).canonicalId(),
            hash = "hash-$nativeSongId",
            title = title,
            artist = "Provider Artist",
            album = null,
            artworkUrl = null,
            durationMs = 1_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        ),
        albumCanonicalId = null,
        artistRefs = emptyList(),
    )

    private fun album(title: String, nativeAlbumId: String) = ArtistAlbumSummary(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, nativeAlbumId).canonicalId(),
        title = title,
        year = null,
    )

    private fun songPageEvidence(
        total: Int,
        rawRowCount: Int,
        fingerprint: String,
    ) = KugouArtistSongPageEvidence(
        totalCount = total,
        rawRowCount = rawRowCount,
        rawPageFingerprint = fingerprint,
        songs = emptyList(),
    )

    private fun albumPageEvidence(
        total: Int,
        rawRowCount: Int,
        fingerprint: String,
    ) = KugouArtistAlbumPageEvidence(
        totalCount = total,
        rawRowCount = rawRowCount,
        rawPageFingerprint = fingerprint,
        albums = emptyList(),
    )

    private fun canonicalArtistId() = RemoteCatalogRef(
        RemoteCatalogProvider.Kugou,
        RemoteCatalogEntityKind.Artist,
        NATIVE_ARTIST_ID,
    ).canonicalId()

    private companion object {
        const val NATIVE_ARTIST_ID = "6539"
    }
}
