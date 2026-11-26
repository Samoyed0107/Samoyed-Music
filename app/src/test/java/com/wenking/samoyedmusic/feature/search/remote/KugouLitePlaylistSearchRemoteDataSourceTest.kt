package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.google.gson.JsonPrimitive
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePlaylistSearchRequestFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class KugouLitePlaylistSearchRemoteDataSourceTest {
    private val parser = KugouLitePlaylistSearchResponseParser()
    private val row = """{"specialid":6409645,"specialname":"Playlist","srid":"0","gid":"collection_3_123","nickname":"Creator","suid":"123","img":"https://example.com/a.jpg","song_count":154,"total_play_count":"35534728","play_count":"225429"}"""
    private fun response(lists: String = "[$row]", total: String = "480"): String =
        """{"status":1,"error_code":0,"data":{"lists":$lists,"total":$total}}"""

    @Test fun runtimeHttpArtworkUpgradesOnlyVerifiedHostAndKeepsReadOnlyIdentity() {
        val http = "http://imge.kugou.com/soft/collection/150/20261105/20261105174305581202.jpg"
        assertArtworkAndReadOnlyIdentity(http, http.replace("http:", "https:"))
        listOf(
            "http://imge.kugou.com.evil.test/a.jpg", "http://evilkugou.com/a.jpg",
            "http://user@imge.kugou.com/a.jpg", "http://imge.kugou.com:8080/a.jpg",
            "http://imge.kugou.com/a%ZZ.jpg", "http://imge.kugou.com/a%G0.jpg", "http://imge.kugou.com/a%",
            "http://imge.kugou.com/{size}/a.jpg", "http://imge.kugou.com/a b.jpg",
        ).forEach { assertArtworkAndReadOnlyIdentity(it, null) }
    }

    @Test fun realCustomPlaylistCdnHttpArtworkUpgradesWithoutChangingIdentity() {
        val path = "/custom/150/20251228/20251228145344492162.jpg"
        assertArtworkAndReadOnlyIdentity("http://c1.kgimg.com$path", "https://c1.kgimg.com$path")
        assertArtworkAndReadOnlyIdentity("http://C1.KGIMG.COM:80$path", "https://c1.kgimg.com$path")
        listOf(
            "http://c1.kgimg.com.evil.test$path",
            "http://user@c1.kgimg.com$path",
            "http://c1.kgimg.com:8080$path",
            "http://unverified.kgimg.com$path",
        ).forEach { assertArtworkAndReadOnlyIdentity(it, null) }
    }

    @Test fun verifiedHttpArtworkAllowsDefaultPortAndHostCanonicalization() {
        val path = "/soft/collection/150/20261105/20261105174305581202.jpg"
        val expected = "https://imge.kugou.com/soft/collection/150/20261105/20261105174305581202.jpg"
        listOf(
            "http://imge.kugou.com:80$path",
            "http://IMGE.KUGOU.COM$path",
            "HTTP://IMGE.KUGOU.COM:80$path",
        ).forEach { assertArtworkAndReadOnlyIdentity(it, expected) }
        assertArtworkAndReadOnlyIdentity(
            "http://IMGE.KUGOU.COM:80/a%2fb.jpg?x=%2F&y=1",
            "https://imge.kugou.com/a%2fb.jpg?x=%2F&y=1",
        )
    }

    @Test fun httpCanonicalizationStillRejectsMalformedOrUnsafeInputs() {
        listOf(
            "http:imge.kugou.com/a.jpg", "http:/imge.kugou.com/a.jpg",
            "http:///imge.kugou.com/a.jpg", "http://imge.kugou.com\\a.jpg",
            "http://imge.kugou.com/a.jpg\n", "http://imge.kugou.com/a\u0000.jpg",
            "http://imge.kugou.com:443/a.jpg", "http://user:pass@IMGE.KUGOU.COM:80/a.jpg",
            "http://IMGE.KUGOU.COM.evil.test:80/a.jpg", "http://IMGE.KUGOU.COM:80/a%ZZ.jpg",
            "http://IMGE.KUGOU.COM:80/a.jpg?x=%G0", "http://IMGE.KUGOU.COM:80/a%",
        ).forEach { assertArtworkAndReadOnlyIdentity(it, null) }
    }

    @Test fun malformedOptionalArtworkDoesNotRejectPlaylistPageOrChangeDetailIdentity() {
        for (image in listOf("{}", "[]", "true", "17", "null", "\"\"")) {
            val body = """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":30,"total":480,"lists":[{"specialid":6409645,"specialname":"Playlist","gid":"collection_3_123","song_count":154,"img":$image}]}}"""
            val parsed = parser.parse(body, 1)
            assertTrue("optional img $image", parsed is RemoteDataResult.Success)
            val mapped = KugouLitePlaylistSearchAdapter().map((parsed as RemoteDataResult.Success).value)
            val item = mapped.playlists.single()
            assertEquals(480, mapped.totalCount)
            assertEquals("lite-public-search-specialid:6409645", item.playlist.id)
            assertEquals("collection_3_123", item.sourceGlobalId)
            assertEquals(PlaylistWriteOwnership.ReadOnly, item.playlist.writeOwnership)
            assertEquals(154, item.playlist.songCount)
            assertTrue(item.detailActionEnabled)
            assertNull(item.artworkUrl)
        }
    }

    @Test fun validFirstPageMapsScopedIdentityAndDistinctCounts() {
        val parsed = parser.parse(response()) as RemoteDataResult.Success
        val page = parsed.value
        assertEquals(480, page.total)
        assertEquals("6409645", page.rows.single().specialId)
        assertEquals("0", page.rows.single().srid)
        assertEquals("collection_3_123", page.rows.single().gid)
        assertEquals(35534728L, page.rows.single().totalPlayCount)
        assertEquals(225429L, page.rows.single().playCount)
        val model = KugouLitePlaylistSearchAdapter().map(page)
        assertEquals("lite-public-search-specialid:6409645", model.playlists.single().playlist.id)
        assertEquals("collection_3_123", model.playlists.single().sourceGlobalId)
        assertEquals(225429L, model.playlists.single().playCount)
    }

    @Test fun missingListsMustNotBecomeEmpty() {
        assertInvalid("""{"status":1,"error_code":0,"data":{"total":0}}""")
    }

    @Test fun duplicateAuthorityIsRejected() {
        assertInvalid("""{"status":1,"status":1,"error_code":0,"data":{"lists":[],"total":0}}""")
        assertInvalid(response(lists = """[{"specialid":5,"specialid":6,"specialname":"P"}]"""))
    }

    @Test fun invalidIdentityAndTitleFailClosed() {
        assertInvalid(response(lists = """[{"specialid":0,"specialname":"P"}]"""))
        assertInvalid(response(lists = """[{"specialid":5,"specialname":" "}]"""))
        assertInvalid(response(lists = """[{"srid":"0","gid":"collection","specialname":"P"}]"""))
        assertInvalid(response(lists = """[{"specialid":5,"specialname":true}]"""))
    }

    @Test fun invalidCountsAndEnvelopeAreRejected() {
        assertInvalid(response(total = "-1"))
        assertInvalid(response(lists = """[{"specialid":5,"specialname":"P","play_count":-1}]"""))
        assertInvalid(response(lists = """[{"specialid":5,"specialname":"P","song_count":1.5}]"""))
        assertInvalid("""{"status":"1","error_code":0,"data":{"lists":[],"total":0}}""")
        assertInvalid("""{"status":1,"error_code":0,"data":{"lists":null,"total":0}}""")
    }

    @Test fun provider152RemainsBusinessFailure() {
        val result = parser.parse("""{"status":0,"error_code":152,"error_msg":"blocked"}""")
        assertTrue(result is RemoteDataResult.Failure)
        assertEquals(RemoteDataError.ProviderFailure(152, "blocked"), (result as RemoteDataResult.Failure).error)
    }

    @Test fun firstPageConsistencyRejectsContradictionsBoundsWrongMetadataAndDuplicateNativeIds() {
        val invalidBodies = mutableListOf(
            """{"status":1,"error_code":0,"data":{"page":2,"lists":[],"total":0}}""",
            """{"status":1,"error_code":0,"data":{"pagesize":20,"lists":[],"total":0}}""",
            response(lists = """[{"specialid":1,"specialname":"A"}]""", total = "0"),
            response(lists = "[]", total = "2"),
            response(
                lists = """[{"specialid":7,"specialname":"A"},{"specialid":"7","specialname":"B"}]""",
                total = "2",
            ),
            """{"status":1,"error_code":0,"data":{"lists":[],"total":0,"nested":{"x":1,"x":2}}}""",
        )
        val tooManyRows = (1..31).joinToString(",") { id ->
            """{"specialid":$id,"specialname":"P$id"}"""
        }
        invalidBodies += response(lists = "[$tooManyRows]", total = "31")
        invalidBodies.forEach(::assertInvalid)
        assertTrue(parser.parse(response(lists = "[]", total = "0")) is RemoteDataResult.Success)
    }

    @Test fun repositoryPropagatesTransportHttpProviderAndMalformedFailuresWithoutFallback() = runBlocking {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.Network),
            repository { RemoteDataResult.Failure(RemoteDataError.Network) }.searchPlaylists("Q"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.AccessDenied),
            repository { RemoteDataResult.Success(KugouHttpResponse(403, "ignored")) }.searchPlaylists("Q"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.RateLimited),
            repository { RemoteDataResult.Success(KugouHttpResponse(429, "ignored")) }.searchPlaylists("Q"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(500, null)),
            repository { RemoteDataResult.Success(KugouHttpResponse(500, "ignored")) }.searchPlaylists("Q"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "blocked")),
            repository {
                RemoteDataResult.Success(
                    KugouHttpResponse(200, """{"status":0,"error_code":152,"error_msg":"blocked"}"""),
                )
            }.searchPlaylists("Q"),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            repository { RemoteDataResult.Success(KugouHttpResponse(200, "not json")) }.searchPlaylists("Q"),
        )
    }

    @Test fun onlyDirectUnmodifiedCredentialFreeHttpsArtworkSurvivesParserAndAdapter() {
        val accepted = listOf(
            "https://img.example.test/direct.jpg",
            "https://img.example.test/a/b.png?x=1&y=2",
        )
        for (candidate in accepted) {
            val mapped = mapArtwork(JsonPrimitive(candidate).toString())
            assertEquals(candidate, mapped.artworkUrl)
            assertEquals("lite-public-search-specialid:6409645", mapped.playlist.id)
            assertEquals(PlaylistWriteOwnership.ReadOnly, mapped.playlist.writeOwnership)
        }
        val rejected = listOf(
            "https://user@img.example.test/a.jpg",
            "https://img.example.test:password@img.example.test/a.jpg",
            "https://user:pass@img.example.test/a.jpg",
            "http://img.example.test/a.jpg",
            "//img.example.test/a.jpg",
            "not a url", "https://", "https://img.example.test/hello world.jpg",
            " https://img.example.test/a.jpg", "https://img.example.test/a.jpg ",
            "https://img.example.test/{size}/a.jpg",
            "https://img.example.test/{width}/a.jpg",
            "https://img.example.test/%7Bsize%7D/a.jpg",
            "https://img.example.test/unresolved{placeholder}.jpg",
            "javascript:alert(1)", "data:image/png;base64,AAA",
            "ftp://img.example.test/a.jpg",
        )
        for (candidate in rejected) {
            val mapped = mapArtwork(JsonPrimitive(candidate).toString())
            assertNull("must reject [$candidate]", mapped.artworkUrl)
            assertEquals("lite-public-search-specialid:6409645", mapped.playlist.id)
            assertEquals(PlaylistWriteOwnership.ReadOnly, mapped.playlist.writeOwnership)
        }
        assertNull(mapArtwork(null).artworkUrl)
        assertNull(mapArtwork("null").artworkUrl)
        assertNull(mapArtwork(JsonPrimitive("").toString()).artworkUrl)
    }

    @Test fun malformedPercentEscapesRemainOptionalAcrossParserAndAdapter() {
        val invalid = listOf(
            "https://img.example.test/a%.jpg",
            "https://img.example.test/a%0.jpg",
            "https://img.example.test/a%ZZ.jpg",
            "https://img.example.test/a%GG.jpg",
            "https://img.example.test/a%G0.jpg",
            "https://img.example.test/a%2g.jpg",
            "https://img.example.test/a.jpg?x=%G0",
            "https://img.example.test/a.jpg#part%ZZ",
            "https://img.example.test/a%",
            "https://img.example.test/a.jpg?x=%",
            "https://img.example.test/a.jpg#part%0",
        )
        invalid.forEach { assertArtworkAndReadOnlyIdentity(it, expectedArtwork = null) }
    }

    @Test fun validPercentEscapesSurviveExactlyAcrossParserAndAdapter() {
        val valid = listOf(
            "https://img.example.test/direct.jpg",
            "https://img.example.test/a%20b.jpg",
            "https://img.example.test/a%2Fb.jpg",
            "https://img.example.test/a%2fb.jpg",
            "https://img.example.test/a%7E.jpg",
            "https://img.example.test/a%7e.jpg",
        )
        valid.forEach { assertArtworkAndReadOnlyIdentity(it, expectedArtwork = it) }
    }

    /** Exercises production JSON parsing before the real adapter, including raw image preservation. */
    private fun assertArtworkAndReadOnlyIdentity(candidate: String, expectedArtwork: String?) {
        val jsonRow = """{"specialid":6409645,"specialname":"Still valid public list","nickname":"Creator","song_count":154,"img":${JsonPrimitive(candidate)}}"""
        val parsed = parser.parse(response(lists = "[$jsonRow]"))
        assertTrue("parser must keep valid Playlist with artwork [$candidate]", parsed is RemoteDataResult.Success)
        val page = (parsed as RemoteDataResult.Success).value
        assertEquals(candidate, page.rows.single().img)
        assertEquals("6409645", page.rows.single().specialId)
        val mapped = KugouLitePlaylistSearchAdapter().map(page)
        assertEquals(480, mapped.totalCount)
        val item = mapped.playlists.single()
        assertEquals("artwork [$candidate]", expectedArtwork, item.artworkUrl)
        assertEquals("lite-public-search-specialid:6409645", item.playlist.id)
        assertEquals("Still valid public list", item.playlist.title)
        assertEquals("Creator", item.creator)
        assertEquals(154, item.playlist.songCount)
        assertEquals(PlaylistWriteOwnership.ReadOnly, item.playlist.writeOwnership)
    }

    /** All controls enter through production JSON parser before the mapping seam. */
    private fun mapArtwork(jsonImg: String?): com.wenking.samoyedmusic.feature.search.SearchPlaylistResult {
        val img = if (jsonImg == null) "" else ""","img":$jsonImg"""
        val result = parser.parse(response(lists =
            """[{"specialid":6409645,"specialname":"Still valid public list"$img}]"""
        ))
        assertTrue(result is RemoteDataResult.Success)
        return KugouLitePlaylistSearchAdapter().map((result as RemoteDataResult.Success).value)
            .playlists.single()
    }

    private fun assertInvalid(json: String) {
        val result = parser.parse(json)
        assertTrue("expected fail closed: $json", result is RemoteDataResult.Failure)
        assertEquals(RemoteDataError.InvalidResponse, (result as RemoteDataResult.Failure).error)
    }

    private fun repository(
        execute: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    ) = KugouLitePlaylistSearchRemoteDataSource(
        requestFactory = KugouLitePlaylistSearchRequestFactory(
            context = KugouAnonymousContext(mid = "12345678901234567890"),
            clockSeconds = { 1_760_000_000L },
        ),
        executeRequest = execute,
    )
}
