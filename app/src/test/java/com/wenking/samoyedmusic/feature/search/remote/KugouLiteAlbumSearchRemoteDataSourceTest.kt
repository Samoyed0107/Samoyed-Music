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
    fun artworkRequiresAnExplicitCompleteSchemeBeforeSafeUpgrade() {
        for (raw in listOf("https:imge.kugou.com/a.jpg", "https:/imge.kugou.com/a.jpg", "http:imge.kugou.com/a.jpg", "https:\\imge.kugou.com/a.jpg")) {
            assertNull("must reject malformed scheme $raw", safeLiteAlbumArtwork(raw))
        }
    }

    @Test
    fun runtimeArtworkPreservesAlbumIdentityAndPaginationWithOptionalBadImages() {
        val http = "http://imge.kugou.com/stdmusic/240/20241118/20241118160622508429.jpg"
        val candidates = listOf(
            com.google.gson.JsonPrimitive(http).toString() to http.replace("http:", "https:"),
            "\"https://img.example.test/a%2fb.jpg\"" to "https://img.example.test/a%2fb.jpg",
            "\"http://imge.kugou.com.evil.test/a.jpg\"" to null,
            "\"http://evilkugou.com/a.jpg\"" to null,
            "\"http://user@imge.kugou.com/a.jpg\"" to null,
            "\"https://imge.kugou.com/a%ZZ.jpg\"" to null,
            "\"https://imge.kugou.com/a%G0.jpg\"" to null,
            "\"https://imge.kugou.com/a%\"" to null,
            "\"https://imge.kugou.com/{size}/a.jpg\"" to null,
            "\"https://imge.kugou.com/a b.jpg\"" to null,
            "\"\"" to null, "null" to null, "{}" to null, "[]" to null, "true" to null, "17" to null,
        )
        for ((image, expected) in candidates) {
            val body = """{"status":1,"error_code":0,"data":{"page":1,"pagesize":20,"from":0,"size":20,"total":21,"lists":[{"albumid":960399,"albumname":"魔杰座","singer":"周杰伦","songcount":11,"img":$image}]}}"""
            val parsed = KugouLiteAlbumSearchResponseParser().parse(body, 1)
            assertTrue("optional img $image", parsed is RemoteDataResult.Success)
            val mapped = KugouLiteAlbumSearchAdapter().map((parsed as RemoteDataResult.Success).value) as RemoteDataResult.Success
            val row = mapped.value.rows.single()
            assertEquals(21, mapped.value.total)
            assertEquals("960399", row.binding.nativeIdentity.value)
            assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), row.binding.provenance)
            assertEquals("960399", row.album.id)
            assertEquals("魔杰座", row.album.title)
            assertEquals("周杰伦", row.album.artist)
            assertEquals(11, row.album.songCount)
            assertEquals("img $image", expected, row.album.artworkUrl)
        }
        assertNull((KugouLiteAlbumSearchAdapter().map(successPage("""{"albumid":960399,"albumname":"魔杰座"}""")) as RemoteDataResult.Success).value.rows.single().album.artworkUrl)
    }

    @Test
    fun rejectionDiagnostic_reportsFirstInvalidRowWithoutExposingValues() {
        val parser = KugouLiteAlbumSearchResponseParser()
        val reports = mutableListOf<LiteAlbumRejection>()
        parser.rejectionSink = reports::add
        val body = """{"status":1,"error_code":0,"data":{"total":2,"lists":[{"albumid":1,"albumname":"valid"},{"albumid":960399,"albumname":"secret","songcount":"secret"}]}}"""
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse(body))
        assertEquals(1, reports.size)
        assertEquals("$.data.lists[1].songcount", reports.single().path)
        assertEquals(1, reports.single().rowIndex)
        assertEquals("string", reports.single().observedType)
        assertEquals("present", reports.single().presence)
        assertEquals("song_count", reports.single().invariant)
        assertTrue(!reports.single().toString().contains("secret"))
    }

    @Test
    fun rejectionDiagnostic_distinguishesMissingNullNestedAndDuplicateMembers() {
        val parser = KugouLiteAlbumSearchResponseParser()
        val reports = mutableListOf<LiteAlbumRejection>()
        parser.rejectionSink = reports::add
        fun diagnostic(body: String): LiteAlbumRejection {
            reports.clear()
            assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse(body))
            return reports.single()
        }
        val missing = diagnostic("""{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumname":"A"}]}}""")
        assertEquals("$.data.lists[0].albumid", missing.path)
        assertEquals("missing", missing.presence)
        val nullValue = diagnostic("""{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumid":1,"albumname":null}]}}""")
        assertEquals("null", nullValue.presence)
        val nested = diagnostic("""{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumid":1,"albumname":"A","singers":[true]}]}}""")
        assertEquals("$.data.lists[0].singers[0]", nested.path)
        val duplicate = diagnostic("""{"status":1,"error_code":0,"data":{"total":0,"lists":[],"unknown":{"private":1,"private":2}}}""")
        assertEquals("object_member", duplicate.duplicateKeyCategory)
        assertEquals("duplicate_member", duplicate.invariant)
        assertTrue(!duplicate.toString().contains("\"private\":1"))
    }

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
    fun blankTopLevelSinger_isAcceptedAsMissingDisplayMetadata() {
        listOf("", "   ").forEach { blankSinger ->
            val parsed = KugouLiteAlbumSearchResponseParser().parse(
                """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumid":960399,"albumname":"魔杰座","singer":"$blankSinger","songcount":11}]}}""",
            )
            assertTrue(parsed is RemoteDataResult.Success)
            val page = (parsed as RemoteDataResult.Success).value
            assertNull(page.albums.single().singer)
            val mapped = KugouLiteAlbumSearchAdapter().map(page)
            assertTrue(mapped is RemoteDataResult.Success)
            assertNull((mapped as RemoteDataResult.Success).value.rows.single().album.artist)
        }
    }

    @Test
    fun nonStringTopLevelSinger_remainsInvalid() {
        val parser = KugouLiteAlbumSearchResponseParser()
        val reports = mutableListOf<LiteAlbumRejection>()
        parser.rejectionSink = reports::add
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse(
                """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"albumid":960399,"albumname":"魔杰座","singer":7,"songcount":11}]}}""",
            ),
        )
        assertEquals("$.data.lists[0].singer", reports.single().path)
        assertEquals("number", reports.single().observedType)
        assertEquals("display_text", reports.single().invariant)
    }

    @Test
    fun completeEighteenRowPage_acceptsMixedOptionalFieldsAndPreservesNativeIdentity() {
        val parsed = KugouLiteAlbumSearchResponseParser().parse(
            fixture("lite-album-search/complete-page-18.json"),
        )
        assertTrue(parsed is RemoteDataResult.Success)
        val page = (parsed as RemoteDataResult.Success).value
        assertEquals(18, page.total)
        assertEquals(18, page.albums.size)
        assertNull(page.albums.single { it.albumId == "960400" }.singer)
        assertNull(page.albums.single { it.albumId == "960401" }.singer)
        assertNull(page.albums.single { it.albumId == "960402" }.singer)
        assertNull(page.albums.single { it.albumId == "960403" }.singer)

        val mapped = KugouLiteAlbumSearchAdapter().map(page)
        assertTrue(mapped is RemoteDataResult.Success)
        val rows = (mapped as RemoteDataResult.Success).value.rows
        assertEquals(18, rows.size)
        assertEquals(18, rows.map { it.binding.nativeIdentity.value }.distinct().size)
        rows.forEach { row ->
            assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), row.binding.provenance)
            assertEquals(KugouNativeIdentityRole.ALBUM_ID, row.binding.nativeIdentity.role)
            assertEquals(row.binding.nativeIdentity.value, row.album.id)
        }

        val target = rows.single { it.album.id == "960399" }.album
        assertEquals("魔杰座", target.title)
        assertEquals("周杰伦", target.artist)
        assertEquals(11, target.songCount)
        assertNull(target.artworkUrl)
        assertNull(rows.single { it.album.id == "960405" }.album.artworkUrl)
        assertEquals(
            "https://img.example.test/960416.jpg",
            rows.single { it.album.id == "960416" }.album.artworkUrl,
        )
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

    @Test
    fun directChineseAlbumQuery_mapsInjectedSuccessfulResponseWithoutNetwork() = runBlocking {
        var dispatchedKeyword: String? = null
        val result = repository { request ->
            dispatchedKeyword = request.url.queryParameter("keyword")
            RemoteDataResult.Success(
                KugouHttpResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"page":1,"pagesize":20,"total":1,"lists":[{"albumid":960399,"albumname":"魔杰座","singer":"周杰伦","songcount":11}]}}""",
                ),
            )
        }.searchAlbums("魔杰座")

        assertEquals("魔杰座", dispatchedKeyword)
        assertTrue(result is RemoteDataResult.Success)
        val album = (result as RemoteDataResult.Success).value.albums.single()
        assertEquals("960399", album.id)
        assertEquals("魔杰座", album.title)
        assertEquals(11, album.songCount)
    }

    private fun successPage(row: String): KugouLiteAlbumSearchPage {
        val result = KugouLiteAlbumSearchResponseParser().parse(
            """{"status":1,"error_code":0,"data":{"total":1,"lists":[$row]}}""",
        )
        return (result as RemoteDataResult.Success).value
    }

    private fun fixture(path: String): String =
        requireNotNull(javaClass.classLoader?.getResource(path)).readText()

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
