package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteAlbumSearchRequestFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteAlbumSearchRemoteDataSourceTest {
    @Test
    fun parserAndAdapter_preserveLiteAlbumIdentityAndSafeMetadataOnly() {
        val parsed = KugouLiteAlbumSearchResponseParser().parse(
            """{"status":1,"error_code":0,"error_msg":"","data":{"total":500,"lists":[{"albumid":960399,"albumname":"魔杰座","singer":"周杰伦","singers":[{"id":645,"name":"周杰伦"}],"singerid":"0","img":"https://img.example.test/album.jpg","publish_time":"2008-10-15","songcount":11}]}}""",
        )
        assertTrue(parsed is RemoteDataResult.Success)
        val page = (parsed as RemoteDataResult.Success).value
        val mapped = KugouLiteAlbumSearchAdapter().map(page)
        assertTrue(mapped is RemoteDataResult.Success)
        val row = (mapped as RemoteDataResult.Success).value.rows.single()

        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), row.binding.provenance)
        assertEquals(KugouNativeIdentityRole.ALBUM_ID, row.binding.nativeIdentity.role)
        assertEquals("960399", row.binding.nativeIdentity.value)
        assertEquals("960399", row.album.id)
        assertEquals("魔杰座", row.album.title)
        assertEquals("周杰伦", row.album.artist)
        assertNull(row.album.artistRef)
        assertEquals("https://img.example.test/album.jpg", row.album.artworkUrl)
        assertEquals("2008-10-15", row.album.releaseLabel)
        assertEquals(11, row.album.songCount)
    }

    @Test
    fun singerIdentifiers_neverBecomeArtistAuthority() {
        val parsed = successPage(
            """{"albumid":"960399","albumname":"Album","singer":"Singer","singerid":"645","singers":[{"id":"645","name":"Singer"}]}""",
        )
        val mapped = KugouLiteAlbumSearchAdapter().map(parsed)
        val row = (mapped as RemoteDataResult.Success).value.rows.single()
        assertNull(row.album.artistRef)
    }

    @Test
    fun parser_distinguishesEmptySuccessProvider152AndInvalidResponses() {
        assertEquals(
            RemoteDataResult.Success(KugouLiteAlbumSearchPage(total = 0, albums = emptyList())),
            KugouLiteAlbumSearchResponseParser().parse(
                """{"status":1,"error_code":0,"data":{"total":0,"lists":[]}}""",
            ),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "denied")),
            KugouLiteAlbumSearchResponseParser().parse(
                """{"status":0,"error_code":152,"error_msg":"denied"}""",
            ),
        )
        val invalidBodies = listOf(
            """{"status":1,"error_code":0,"data":{"total":0}}""",
            """{"status":1,"status":1,"error_code":0,"data":{"total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"total":1,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumid":true,"albumname":"A"}]}}""",
            """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumid":1,"albumname":true}]}}""",
            """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumid":1,"albumname":"A","songcount":-1}]}}""",
            """not json""",
        )
        invalidBodies.forEach { body ->
            assertEquals(
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                KugouLiteAlbumSearchResponseParser().parse(body),
            )
        }
    }

    @Test
    fun firstPageConsistencyRejectsContradictionsBoundsWrongMetadataAndDuplicateNativeIds() {
        val parser = KugouLiteAlbumSearchResponseParser()
        val invalidBodies = mutableListOf(
            """{"status":1,"error_code":0,"data":{"page":2,"total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"pagesize":30,"total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"page":"2","total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"pagesize":true,"total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"page":1.5,"total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"page":2147483648,"total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"page":-1,"total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"total":0,"lists":[{"albumid":1,"albumname":"A"}]}}""",
            """{"status":1,"error_code":0,"data":{"total":2,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"total":2,"lists":[{"albumid":7,"albumname":"A"},{"albumid":"7","albumname":"B"}]}}""",
            """{"status":1,"error_code":0,"data":{"total":0,"lists":[],"nested":{"x":1,"x":2}}}""",
        )
        val tooManyRows = (1..21).joinToString(",") { id ->
            """{"albumid":$id,"albumname":"A$id"}"""
        }
        invalidBodies += """{"status":1,"error_code":0,"data":{"total":21,"lists":[$tooManyRows]}}"""

        invalidBodies.forEach { body ->
            assertEquals(
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                parser.parse(body),
            )
        }
        assertTrue(
            parser.parse(
                """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumid":8,"albumname":"A"}]}}""",
            ) is RemoteDataResult.Success,
        )
        assertTrue(
            parser.parse(
                """{"status":1,"error_code":0,"data":{"page":null,"pagesize":null,"total":0,"lists":[]}}""",
            ) is RemoteDataResult.Success,
        )
    }

    @Test
    fun artworkRule_preservesOnlyIndependentHttpsUrls() {
        assertEquals("https://img.example.test/a.jpg", safeLiteAlbumArtwork(" https://img.example.test/a.jpg "))
        assertNull(safeLiteAlbumArtwork("http://img.example.test/a.jpg"))
        assertNull(safeLiteAlbumArtwork("//img.example.test/a.jpg"))
        assertNull(safeLiteAlbumArtwork("not a url"))
        assertNull(safeLiteAlbumArtwork("https://user:pass@img.example.test/a.jpg"))
        assertNull(safeLiteAlbumArtwork("https://img.example.test/{size}/a.jpg"))
        assertNull(safeLiteAlbumArtwork("https://img.example.test/a b.jpg"))
    }

    @Test
    fun repository_buildsOnlyFirstPageAndMapsHttpFailuresWithoutProviderTraffic() = runBlocking {
        var captured: Request? = null
        val repository = repository { request ->
            captured = request
            RemoteDataResult.Success(
                KugouHttpResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumid":958909,"albumname":"十一月的萧邦","singer":"周杰伦","singerid":"0","songcount":12}]}}""",
                ),
            )
        }
        val result = repository.searchAlbums("周杰伦")
        assertTrue(result is RemoteDataResult.Success)
        assertEquals("1", captured?.url?.queryParameter("page"))
        assertEquals("20", captured?.url?.queryParameter("pagesize"))
        assertEquals("958909", (result as RemoteDataResult.Success).value.albums.single().id)

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.Network),
            repository { RemoteDataResult.Failure(RemoteDataError.Network) }.searchAlbums("Q"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(302, "Unexpected redirect")),
            repository { RemoteDataResult.Success(KugouHttpResponse(302, "ignored")) }.searchAlbums("Q"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            repository {
                RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"page":"2","pagesize":true,"total":0,"lists":[]}}""",
                    ),
                )
            }.searchAlbums("Q"),
        )
    }

    private fun successPage(row: String): KugouLiteAlbumSearchPage {
        val result = KugouLiteAlbumSearchResponseParser().parse(
            """{"status":1,"error_code":0,"data":{"total":1,"lists":[$row]}}""",
        )
        return (result as RemoteDataResult.Success).value
    }

    private fun repository(
        execute: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    ) = KugouLiteAlbumSearchRemoteDataSource(
        requestFactory = KugouLiteAlbumSearchRequestFactory(
            context = KugouAnonymousContext(mid = "12345678901234567890"),
            clockSeconds = { 1_760_000_000L },
        ),
        executeRequest = execute,
    )
}
