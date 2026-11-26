package com.wenking.samoyedmusic.feature.discover.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouDiscoverNewSongRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouDiscoverNewSongRepositoryTest {
    private val parser = KugouDiscoverNewSongResponseParser()

    @Test
    fun parser_acceptsCapturedLiveArrayAndKeepsAlbumAudioIdentity() {
        val body = javaClass.getResource("/discover/remote/live_newsong.json")!!.readText()
        val root = JsonParser.parseString(body).asJsonObject
        assertEquals(1, root.get("status").asInt)
        assertEquals(0, root.get("error_code").asInt)
        assertEquals(100, root.get("total").asInt)
        assertTrue(root.get("data").isJsonArray)
        assertEquals(30, root.getAsJsonArray("data").size())

        val result = parser.parse(body) as RemoteDataResult.Success
        assertEquals(30, result.value.size)
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "965230849").canonicalId(),
            result.value.first().song.id,
        )
        assertTrue(result.value.first().song.id !=
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "1108489696").canonicalId())
    }

    @Test
    fun parser_rejectsMalformedLiveArray() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("""{"status":1,"error_code":0,"total":0,"data":[${row()}]}"""),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("""{"status":1,"error_code":0,"total":100,"data":"bad"}"""),
        )
    }

    @Test
    fun request_usesAcceptedProviderEndpointAndBody() {
        val request = KugouDiscoverNewSongRequestFactory(
            context = KugouAnonymousContext(mid = "mid-n"),
            clockSeconds = { 1_700_000_000L },
        ).create()
        val buffer = Buffer().also { request.body!!.writeTo(it) }

        assertEquals("POST", request.method)
        assertEquals("/musicadservice/container/v1/newsong_publish", request.url.encodedPath)
        assertTrue(request.url.queryParameter("signature").orEmpty().isNotBlank())
        assertEquals(
            "{\"rank_id\":21608,\"userid\":0,\"page\":1,\"pagesize\":30,\"tags\":[]}",
            buffer.readUtf8(),
        )
    }

    @Test
    fun parser_usesAlbumAudioIdAsCanonicalSongIdentity_notAudioId() {
        val result = parser.parse(envelope(row())) as RemoteDataResult.Success
        val item = result.value.single()

        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "100").canonicalId(),
            item.song.id,
        )
        assertEquals("Song A", item.song.title)
        assertEquals("Artist A", item.song.artist)
        assertEquals("Album A", item.song.album)
        assertEquals("HASH-A", item.song.hash)
        assertEquals("100", item.song.providerAlbumAudioId)
        assertEquals(213_000L, item.song.durationMs)
        assertEquals(AudioQuality.Unknown, item.song.quality)
        assertEquals("https://imge.kugou.com/stdmusic/400/cover.jpg", item.song.artworkUrl)
        assertEquals("2026-09-24", item.releaseLabel)
    }

    @Test
    fun parser_doesNotTreatZeroOrOpaqueAlbumAudioIdAsLyricsEvidence() {
        for (albumAudioId in listOf("0", "opaque-id")) {
            val result = parser.parse(envelope(row(albumAudioId = albumAudioId))) as RemoteDataResult.Success
            assertEquals(null, result.value.single().song.providerAlbumAudioId)
        }
    }

    @Test
    fun parser_mapsStructuredSingleArtist() {
        val result = parser.parse(envelope(row())) as RemoteDataResult.Success
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "artist-7").canonicalId(),
            result.value.single().song.artistRef?.id,
        )
    }

    @Test
    fun parser_malformedOrEmptyAndProviderErrorStayDistinct() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse(envelope(row(albumAudioId = ""))),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse(envelope(row(title = ""))),
        )
        val empty = parser.parse(envelope()) as RemoteDataResult.Success
        assertTrue(empty.value.isEmpty())
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(9, "provider")),
            parser.parse("""{"status":0,"error_code":9,"error_msg":"provider"}"""),
        )
    }

    @Test
    fun repository_preservesTransportFailure() = runBlocking {
        val repository = KugouDiscoverNewSongRepository(
            requestFactory = KugouDiscoverNewSongRequestFactory(
                context = KugouAnonymousContext(mid = "mid-n"),
                clockSeconds = { 1_700_000_000L },
            ),
            executeRequest = { RemoteDataResult.Failure(RemoteDataError.Timeout) },
        )
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Timeout), repository.loadNewSongs())
    }

    private fun envelope(row: String? = null): String =
        """{"status":1,"error_code":0,"data":{"total":${if (row == null) 0 else 1},"info":[${row.orEmpty()}]}}"""

    private fun row(
        albumAudioId: String = "100",
        title: String = "Song A",
    ): String = """{"album_audio_id":"$albumAudioId","audio_id":"low-level-999","songname":"$title","author_name":"Artist A","authors":[{"author_id":"artist-7","author_name":"Artist A"}],"album_id":"album-3","album_name":"Album A","album_sizable_cover":"http://imge.kugou.com/stdmusic/{size}/cover.jpg","timelength_128":213000,"hash":"HASH-A","publish_date":"2026-09-24"}"""
}
