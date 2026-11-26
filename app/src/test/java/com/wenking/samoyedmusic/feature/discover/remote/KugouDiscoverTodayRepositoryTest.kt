package com.wenking.samoyedmusic.feature.discover.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouDiscoverTodayRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouDiscoverTodayRepositoryTest {
    private val parser = KugouDiscoverTodayResponseParser()

    @Test
    fun parser_acceptsCapturedLiveSongList() {
        val body = javaClass.getResource("/discover/remote/live_today.json")!!.readText()
        val result = parser.parse(body) as RemoteDataResult.Success
        assertEquals(30, result.value.size)
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "948430973").canonicalId(),
            result.value.first().id,
        )
    }

    @Test
    fun request_usesAcceptedProviderEndpointRouterAndAnonymousPlatform() {
        val request = KugouDiscoverTodayRequestFactory(
            context = KugouAnonymousContext(mid = "mid-t"),
            clockSeconds = { 1_700_000_000L },
        ).create()

        assertEquals("POST", request.method)
        assertEquals("/everyday_song_recommend", request.url.encodedPath)
        assertEquals("ios", request.url.queryParameter("platform"))
        assertEquals("everydayrec.service.kugou.com", request.header("x-router"))
        assertTrue(request.url.queryParameter("signature").orEmpty().isNotBlank())
    }

    @Test
    fun parser_matchingIdentityFamily_mapsCanonicalSongArtistAndSecondsToMilliseconds() {
        val result = parser.parse(envelope(row())) as RemoteDataResult.Success
        val song = result.value.single()

        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "100").canonicalId(),
            song.id,
        )
        assertEquals("Today Song", song.title)
        assertEquals("Today Artist", song.artist)
        assertEquals("Today Album", song.album)
        assertEquals("HASH-T", song.hash)
        assertEquals("100", song.providerAlbumAudioId)
        assertEquals(180_000L, song.durationMs)
        assertEquals(AudioQuality.Unknown, song.quality)
        assertEquals("https://imge.kugou.com/stdmusic/400/today.jpg", song.artworkUrl)
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "artist-t").canonicalId(),
            song.artistRef?.id,
        )
    }

    @Test
    fun parser_acceptsEitherIdentityWhenOnlyOneIsPresent() {
        val mixOnly = parser.parse(envelope(row(albumAudioId = null))) as RemoteDataResult.Success
        val albumAudioOnly = parser.parse(envelope(row(mixSongId = null))) as RemoteDataResult.Success
        val expected = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "100").canonicalId()

        assertEquals(expected, mixOnly.value.single().id)
        assertEquals(expected, albumAudioOnly.value.single().id)
        assertEquals(null, mixOnly.value.single().providerAlbumAudioId)
        assertEquals("100", albumAudioOnly.value.single().providerAlbumAudioId)
    }

    @Test
    fun parser_conflictingIdentityFamilyIsInvalidResponse() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse(envelope(row(albumAudioId = "different"))),
        )
    }

    @Test
    fun parser_emptyMalformedAndProviderErrorStayDistinct() {
        val empty = parser.parse(envelope()) as RemoteDataResult.Success
        assertTrue(empty.value.isEmpty())
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse(envelope(row(title = ""))),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(88, "provider")),
            parser.parse("""{"status":0,"error_code":88,"error_msg":"provider"}"""),
        )
    }

    @Test
    fun repository_preservesHttpFailure() = runBlocking {
        val repository = KugouDiscoverTodayRepository(
            requestFactory = KugouDiscoverTodayRequestFactory(
                context = KugouAnonymousContext(mid = "mid-t"),
                clockSeconds = { 1_700_000_000L },
            ),
            executeRequest = { RemoteDataResult.Success(KugouHttpResponse(401, "")) },
        )
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AuthRequired), repository.loadTodaySongs())
    }

    private fun envelope(row: String? = null): String =
        """{"status":1,"error_code":0,"data":{"song_list":[${row.orEmpty()}]}}"""

    private fun row(
        mixSongId: String? = "100",
        albumAudioId: String? = "100",
        title: String = "Today Song",
    ): String = buildString {
        append('{')
        mixSongId?.let { append("\"mixsongid\":\"").append(it).append("\",") }
        albumAudioId?.let { append("\"album_audio_id\":\"").append(it).append("\",") }
        append("\"songname\":\"").append(title).append("\",")
        append("\"author_name\":\"Today Artist\",")
        append("\"singerinfo\":[{\"id\":\"artist-t\",\"name\":\"Today Artist\"}],")
        append("\"album_name\":\"Today Album\",\"hash\":\"HASH-T\",")
        append("\"sizable_cover\":\"http://imge.kugou.com/stdmusic/{size}/today.jpg\",\"time_length\":180")
        append('}')
    }
}
