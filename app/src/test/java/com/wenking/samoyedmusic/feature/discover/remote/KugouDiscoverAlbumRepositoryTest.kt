package com.wenking.samoyedmusic.feature.discover.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouDiscoverAlbumRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouDiscoverAlbumRepositoryTest {
    private val parser = KugouDiscoverAlbumResponseParser()

    @Test
    fun parser_acceptsCapturedLiveRegionalAlbums() {
        val body = javaClass.getResource("/discover/remote/live_album.json")!!.readText()
        val result = parser.parse(body) as RemoteDataResult.Success
        assertEquals(12, result.value.size)
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "209137173").canonicalId(),
            result.value.first().id,
        )
    }

    @Test
    fun request_usesAcceptedProviderEndpointAndBody() {
        val request = KugouDiscoverAlbumRequestFactory(
            context = KugouAnonymousContext(mid = "mid-a"),
            clockSeconds = { 1_700_000_000L },
        ).create()
        val buffer = Buffer().also { request.body!!.writeTo(it) }

        assertEquals("POST", request.method)
        assertEquals("/musicadservice/v1/mobile_newalbum_sp", request.url.encodedPath)
        assertTrue(request.url.queryParameter("signature").orEmpty().isNotBlank())
        assertEquals(
            "{\"apiver\":20,\"token\":\"\",\"page\":1,\"pagesize\":30,\"withpriv\":1}",
            buffer.readUtf8(),
        )
    }

    @Test
    fun parser_mapsCanonicalAlbumIdentityAndRealMetadata() {
        val result = parser.parse(
            envelope(
                """{"albumid":"12345","albumname":"Real Album","singerid":"77","singername":"Artist A","publishtime":"2026-09-24","imgurl":"http://imge.kugou.com/stdmusic/{size}/cover.jpg","intro":"intro","songcount":9}""",
            ),
        ) as RemoteDataResult.Success
        val album = result.value.single()

        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "12345").canonicalId(),
            album.id,
        )
        assertEquals("Real Album", album.title)
        assertEquals("Artist A", album.artist)
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "77").canonicalId(),
            album.artistRef?.id,
        )
        assertEquals("https://imge.kugou.com/stdmusic/400/cover.jpg", album.artworkUrl)
        assertEquals("2026-09-24", album.releaseLabel)
        assertEquals("intro", album.description)
        assertEquals(9, album.songCount)
    }

    @Test
    fun parser_malformedIdOrTitleIsInvalidResponse() {
        listOf(
            """{"albumname":"Missing ID"}""",
            """{"albumid":"123"}""",
        ).forEach { row ->
            assertEquals(
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                parser.parse(envelope(row)),
            )
        }
    }

    @Test
    fun parser_validZeroRowsIsSuccessfulEmpty() {
        val result = parser.parse(envelope()) as RemoteDataResult.Success
        assertTrue(result.value.isEmpty())
    }

    @Test
    fun parser_providerErrorIsPreserved() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "blocked")),
            parser.parse("""{"status":0,"error_code":152,"error_msg":"blocked"}"""),
        )
    }

    @Test
    fun repository_preservesTransportAndHttpErrors() = runBlocking {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.Network),
            repositoryResult { RemoteDataResult.Failure(RemoteDataError.Network) },
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.RateLimited),
            repositoryResult { RemoteDataResult.Success(KugouHttpResponse(429, "")) },
        )
    }

    private suspend fun repositoryResult(
        execute: suspend () -> RemoteDataResult<KugouHttpResponse>,
    ): RemoteDataResult<*> = KugouDiscoverAlbumRepository(
        requestFactory = KugouDiscoverAlbumRequestFactory(
            context = KugouAnonymousContext(mid = "mid-a"),
            clockSeconds = { 1_700_000_000L },
        ),
        executeRequest = { execute() },
    ).loadAlbums()

    private fun envelope(row: String? = null): String =
        """{"status":1,"error_code":0,"data":{"chn":[${row.orEmpty()}],"eur":[],"jpn":[],"kor":[]}}"""
}
