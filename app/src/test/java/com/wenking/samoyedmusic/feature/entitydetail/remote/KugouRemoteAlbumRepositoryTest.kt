package com.wenking.samoyedmusic.feature.entitydetail.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_ALBUM_SONGS_PAGE_SIZE
import com.wenking.samoyedmusic.feature.entitydetail.RemoteAlbumLoad
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouRemoteAlbumRepositoryTest {
    @Test fun exactEnclosingAlbumCoverFillsMissingSongCoverWithoutReplacingOwnCover() = runBlocking {
        val own = "https://imge.kugou.com/own.jpg"
        val repo = repository { _, _, _ -> RemoteDataResult.Success(
            page(2, 2, "art", listOf("A", "B")).let { page ->
                page.copy(songs = page.songs.mapIndexed { i, row ->
                    if (i == 1) row.copy(song = row.song.copy(artworkUrl = own)) else row
                })
            }
        ) }
        val album = ((repo.loadAlbum(canonicalAlbumId()) as RemoteDataResult.Success).value as RemoteAlbumLoad.Content).album
        assertEquals(detail().artworkUrl, album.songs.first().artworkUrl)
        assertEquals(own, album.songs.last().artworkUrl)
        assertEquals(listOf(NATIVE_ALBUM_ID, NATIVE_ALBUM_ID), album.songs.map { it.providerAlbumId })
    }

    @Test
    fun fullLoad_accumulatesAllRawPagesInProviderOrder_beforeContent() = runBlocking {
        val requested = mutableListOf<Int>()
        val repository = repository(songs = { nativeId, page, pageSize ->
            assertEquals(NATIVE_ALBUM_ID, nativeId)
            assertEquals(KUGOU_ALBUM_SONGS_PAGE_SIZE, pageSize)
            requested += page
            when (page) {
                1 -> RemoteDataResult.Success(page(total = 5, raw = 3, fingerprint = "p1", titles = listOf("S1", "S2")))
                2 -> RemoteDataResult.Success(page(total = 5, raw = 2, fingerprint = "p2", titles = listOf("S3", "S4")))
                else -> error("unexpected page")
            }
        })

        val content = (repository.loadAlbum(canonicalAlbumId()) as RemoteDataResult.Success).value as RemoteAlbumLoad.Content
        assertEquals(listOf(1, 2), requested)
        assertEquals(listOf("S1", "S2", "S3", "S4"), content.album.songs.map(Song::title))
        assertEquals(5, content.album.providerSongTotal)
        assertNull(content.album.genre)
        assertEquals(2, content.album.artistRefs.size)
        assertNull(content.album.artistRef)
        assertEquals("https://imge.kugou.com/stdmusic/400/a.jpg", content.album.artworkUrl)
    }

    @Test
    fun rawProgress_notMappedCount_controlsPagination() = runBlocking {
        val requested = mutableListOf<Int>()
        val repository = repository(songs = { _, page, _ ->
            requested += page
            when (page) {
                1 -> RemoteDataResult.Success(page(4, raw = 3, fingerprint = "raw-1", titles = listOf("usable-1")))
                2 -> RemoteDataResult.Success(page(4, raw = 1, fingerprint = "raw-2", titles = listOf("usable-2")))
                else -> error("unexpected")
            }
        })
        val content = (repository.loadAlbum(canonicalAlbumId()) as RemoteDataResult.Success).value as RemoteAlbumLoad.Content
        assertEquals(listOf(1, 2), requested)
        assertEquals(listOf("usable-1", "usable-2"), content.album.songs.map(Song::title))
        assertEquals(4, content.album.providerSongTotal)
    }

    @Test
    fun repeatedPage_zeroProgress_andContradictoryTotal_failClosed() = runBlocking {
        val repeated = repository(songs = { _, page, _ ->
            RemoteDataResult.Success(page(4, 2, "same", listOf("P$page")))
        })
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), repeated.loadAlbum(canonicalAlbumId()))

        val zero = repository(songs = { _, _, _ -> RemoteDataResult.Success(page(2, 0, "empty", emptyList())) })
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), zero.loadAlbum(canonicalAlbumId()))

        val totalShift = repository(songs = { _, page, _ ->
            if (page == 1) RemoteDataResult.Success(page(3, 2, "p1", listOf("A")))
            else RemoteDataResult.Success(page(4, 1, "p2", listOf("B")))
        })
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), totalShift.loadAlbum(canonicalAlbumId()))
    }

    @Test
    fun cumulativeRawOverflow_withStableDeclaredTotal_failsClosed() = runBlocking {
        val overflow = repository(songs = { _, page, _ ->
            if (page == 1) RemoteDataResult.Success(page(3, 2, "p1", listOf("A")))
            else RemoteDataResult.Success(page(3, 2, "p2", listOf("B")))
        })

        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), overflow.loadAlbum(canonicalAlbumId()))
    }

    @Test
    fun successfulEmptyDetailOrZeroSongSet_isEmpty_notFakeContent() = runBlocking {
        val detailEmpty = KugouRemoteAlbumRepository(
            detailDataSource = KugouAlbumDetailDataSource { RemoteDataResult.Success(null) },
            songsDataSource = KugouAlbumSongsDataSource { _, _, _ -> error("songs must not run") },
        )
        assertEquals(RemoteDataResult.Success(RemoteAlbumLoad.Empty), detailEmpty.loadAlbum(canonicalAlbumId()))

        val songsEmpty = repository(songs = { _, _, _ -> RemoteDataResult.Success(page(0, 0, "empty", emptyList())) })
        assertEquals(RemoteDataResult.Success(RemoteAlbumLoad.Empty), songsEmpty.loadAlbum(canonicalAlbumId()))
    }

    @Test
    fun wrongCanonicalIdentityAndProviderFailure_neverFallbackToFake() = runBlocking {
        var detailRequests = 0
        val invalidIdentity = KugouRemoteAlbumRepository(
            detailDataSource = KugouAlbumDetailDataSource {
                detailRequests++
                RemoteDataResult.Success(detail())
            },
            songsDataSource = KugouAlbumSongsDataSource { _, _, _ -> error("unreachable") },
        )
        val wrongKind = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, NATIVE_ALBUM_ID).canonicalId()
        listOf(wrongKind, "remote_kugou_album_not-valid***", "remote_other_album_MQ").forEach { id ->
            assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), invalidIdentity.loadAlbum(id))
        }
        assertEquals(0, detailRequests)

        val failure = KugouRemoteAlbumRepository(
            detailDataSource = KugouAlbumDetailDataSource {
                RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20011, "provider"))
            },
            songsDataSource = KugouAlbumSongsDataSource { _, _, _ -> error("unreachable") },
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20011, "provider")),
            failure.loadAlbum(canonicalAlbumId()),
        )
        assertFalse(failure.loadAlbum(canonicalAlbumId()) is RemoteDataResult.Success)
    }

    private fun repository(
        songs: suspend (String, Int, Int) -> RemoteDataResult<KugouAlbumSongPageEvidence>,
    ) = KugouRemoteAlbumRepository(
        detailDataSource = KugouAlbumDetailDataSource { nativeId ->
            assertEquals(NATIVE_ALBUM_ID, nativeId)
            RemoteDataResult.Success(detail())
        },
        songsDataSource = KugouAlbumSongsDataSource(songs),
    )

    private fun detail() = KugouAlbumDetailEvidence(
        nativeId = NATIVE_ALBUM_ID,
        title = "Provider Album",
        publishDate = "2026-06-11",
        artistDisplay = "甲、乙",
        artistRefs = listOf(
            com.wenking.samoyedmusic.core.model.ArtistRef(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "11").canonicalId(),
                "甲",
            ),
            com.wenking.samoyedmusic.core.model.ArtistRef(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "22").canonicalId(),
                "乙",
            ),
        ),
        artworkUrl = "https://imge.kugou.com/stdmusic/400/a.jpg",
        introduction = null,
        language = "国语",
    )

    private fun page(total: Int, raw: Int, fingerprint: String, titles: List<String>) = KugouAlbumSongPageEvidence(
        totalCount = total,
        rawRowCount = raw,
        rawPageFingerprint = fingerprint,
        songs = titles.map { title -> KugouAlbumSongEvidence(song(title), emptyList()) },
    )

    private fun song(title: String) = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "id-$title").canonicalId(),
        hash = "hash-$title",
        title = title,
        artist = "Artist",
        album = "Provider Album",
        artworkUrl = null,
        durationMs = 1_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )

    private fun canonicalAlbumId() = RemoteCatalogRef(
        RemoteCatalogProvider.Kugou,
        RemoteCatalogEntityKind.Album,
        NATIVE_ALBUM_ID,
    ).canonicalId()

    private companion object {
        const val NATIVE_ALBUM_ID = "194920827"
    }
}
