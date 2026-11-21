package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.search.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class KugouSearchArtistTest {
    private val profiles get() = listOf(
        KugouRequestProfiles.STANDARD_SEARCH_ARTISTS_1005_20489,
        KugouRequestProfiles.LITE_SEARCH_ARTISTS_3116_11440,
    )

    @Test fun bothProfilesBuildAnonymousRequestsWithTheirOwnSignature() {
        profiles.forEachIndexed { index, profile ->
            val factory = KugouSearchArtistRequestFactory(profile, mid = "123456789", clockSeconds = { 123L })
            val request = factory.create("周", page = 2)
            assertEquals("GET", request.method)
            assertNull(request.body)
            assertEquals("gateway.kugou.com", request.url.host)
            assertEquals("/v1/search/author", request.url.encodedPath)
            assertEquals("complexsearch.kugou.com", request.header("x-router"))
            val params = request.url.queryParameterNames.associateWith { request.url.queryParameter(it)!! }
            assertEquals(if (index == 0) "1005" else "3116", params["appid"])
            assertEquals(if (index == 0) "20489" else "11440", params["clientver"])
            assertEquals("周", params["keyword"])
            assertEquals("2", params["page"])
            assertEquals("30", params["pagesize"])
            assertEquals("AndroidFilter", params["platform"])
            assertEquals("0", params["albumhide"])
            assertEquals("1", params["iscorrection"])
            assertEquals("0", params["nocollect"])
            assertEquals("-", params["dfid"])
            assertEquals("-", params["uuid"])
            assertEquals("123456789", request.header("mid"))
            assertEquals("-", request.header("dfid"))
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            assertFalse(params.containsKey("token"))
            assertFalse(params.containsKey("userid"))
            val signing = if (index == 0) KugouSigningProfile.STANDARD_ANDROID else KugouSigningProfile.LITE_ANDROID
            assertEquals(signing.sign(params - "signature"), params["signature"])
            val other = if (index == 0) KugouSigningProfile.LITE_ANDROID else KugouSigningProfile.STANDARD_ANDROID
            assertNotEquals(other.sign(params - "signature"), params["signature"])
        }
    }

    @Test fun anonymousMidIsDecimalAndStableForFactoryLifetime() {
        val factory = KugouSearchArtistRequestFactory(profiles[1])
        val first = factory.create("Q").url.queryParameter("mid")!!
        assertTrue(first.matches(Regex("[0-9]+")))
        assertEquals(first, factory.create("R").url.queryParameter("mid"))
        assertNotEquals(first, KugouSearchArtistRequestFactory(profiles[1]).create("Q").url.queryParameter("mid"))
    }

    @Test fun allEightPreProjectionsKeepRealIdentityAndPageMetadata() {
        val source = javaClass.getResource("/search/artist-pre-projections.json")!!.readText()
        val observations = JsonParser.parseString(source).asJsonObject.getAsJsonArray("observations")
        assertEquals(8, observations.size())
        observations.forEach { element ->
            val row = element.asJsonObject
            val body = """{"status":${row["status"]},"error_code":${row["error_code"]},"data":{
                "page":${row["page"]},"pagesize":${row["pagesize"]},"total":${row["total"]},
                "from":${row["fromValue"]},"size":${row["size"]},"lists":${row["rows"]}}}"""
            val value = (KugouSearchArtistResponseParser().parse(body, (row["pageRequested"] ?: row["page"]).asInt) as RemoteDataResult.Success).value
            assertEquals(row["total"].asInt, value.totalCount)
            assertEquals(row["page"].asInt, value.page)
            // PRE intentionally stores only projected rows for size=30, not the complete raw page.
            assertEquals(row.getAsJsonArray("rows").size(), value.rawRowCount)
            value.artists.firstOrNull { it.artist.name == "周杰伦" }?.let {
                assertEquals("remote_kugou_artist_MzUyMA", it.artist.id)
                assertEquals(25968270L, it.followerCount)
                assertTrue(it.artworkUrl!!.startsWith("https://singerimg.kugou.com/"))
            }
        }
    }

    @Test fun mixedRowsKeepValidIdentityDespiteAllAuxiliaryFaultsAndDeduplicateStably() {
        val result = parseRows("""
            {"AuthorId":3520,"AuthorName":"周杰伦","UserId":0,"IsSettledAuthor":0,"IsReal":0,"Avatar":{},"FansNum":[]},
            {"AuthorId":"3520","AuthorName":"duplicate"},
            {"AuthorId":900719925474099312345,"AuthorName":"同名","FansNum":0},
            {"AuthorId":"123","AuthorName":"同名","FansNum":-1},
            {"AuthorId":0,"AuthorName":"invalid"},null,{},
            {"AuthorId":456,"AuthorName":"ok","Avatar":"http://unknown.invalid/a"}
        """)
        val value = (result as RemoteDataResult.Success).value
        assertEquals(8, value.rawRowCount)
        assertEquals(listOf("周杰伦", "同名", "同名", "ok"), value.artists.map { it.artist.name })
        assertEquals("remote_kugou_artist_MzUyMA", value.artists.first().artist.id)
        assertNull(value.artists.first().artworkUrl)
        assertNull(value.artists.first().followerCount)
        assertEquals(0L, value.artists[1].followerCount)
        assertNull(value.artists[2].followerCount)
        assertNull(value.artists.last().artworkUrl)
        assertEquals("900719925474099312345", com.wenking.samoyedmusic.core.model.RemoteCatalogRef.parseCanonicalId(value.artists[1].artist.id)!!.nativeId)
    }

    @Test fun emptyInvalidCoreRowsAndProviderFailuresStayDistinct() {
        assertTrue(parseRows("") is RemoteDataResult.Success)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parseRows("""{"AuthorId":0,"AuthorName":"bad"}"""))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parseRows("""{"AuthorId":1.5,"AuthorName":"bad"}"""))
        val parser = KugouSearchArtistResponseParser()
        assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(77, "failed")), parser.parse("""{"status":0,"error_code":77,"error_msg":"failed"}"""))
        assertTrue(parser.parse("""{"status":0,"error_code":0}""") is RemoteDataResult.Failure)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse("broken"))
    }

    @Test fun transportAndHttpFailuresAreNotEmptyResults() = runBlocking {
        for (profile in profiles) {
            for (error in listOf(RemoteDataError.Network, RemoteDataError.Timeout)) {
                val repository = KugouSearchArtistRemoteDataSource(KugouSearchArtistRequestFactory(profile), { RemoteDataResult.Failure(error) })
                assertEquals(RemoteDataResult.Failure(error), repository.searchArtists("Q", 1))
            }
            val repository = KugouSearchArtistRemoteDataSource(KugouSearchArtistRequestFactory(profile), { RemoteDataResult.Success(KugouHttpResponse(429, "")) })
            assertEquals(RemoteDataResult.Failure(RemoteDataError.RateLimited), repository.searchArtists("Q", 1))
        }
    }

    @Test fun bothRoutedAdaptersKeepProfileOriginAndCanonicalDetailIdentity() = runBlocking {
        val requests = mutableListOf<okhttp3.Request>()
        fun repository(profile: KugouRequestProfile) = KugouSearchArtistRemoteDataSource(
            KugouSearchArtistRequestFactory(profile),
            { request ->
                requests += request
                RemoteDataResult.Success(KugouHttpResponse(200, """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"total":1,"from":0,"size":1,"lists":[{"AuthorId":3520,"AuthorName":"周杰伦","UserId":0,"IsSettledAuthor":0}]}}"""))
            },
        )
        val registry = KugouRepositoryRegistry(
            standardArtistSearchRepository = repository(profiles[0]),
            liteArtistSearchRepository = repository(profiles[1]),
        )
        val port = SearchArtistsPort(registry)
        profiles.forEach { profile ->
            val response = port.search("周", profile.backend) as SearchCategoryPortResult.Routed
            assertEquals(profile.id, response.binding.profileId)
            val results = (response.result as RemoteDataResult.Success).value
            val routed = qualifySearchArtistResults(results, response.binding).single()
            assertEquals("remote_kugou_artist_MzUyMA", routed.result.artist.id)
            assertEquals(profile.backend, routed.remoteBinding.provenance.backendOrNull)
            assertEquals("3520", routed.remoteBinding.nativeIdentity.value)
            assertEquals(KugouNativeIdentityRole.ARTIST_ID, routed.remoteBinding.nativeIdentity.role)
            assertEquals(KugouAuthenticationRequirement.ANONYMOUS, registry.descriptor(KugouCapability.SEARCH_ARTISTS, profile.backend)!!.authenticationRequirement)
        }
        assertEquals(listOf("1005", "3116"), requests.map { it.url.queryParameter("appid") })
        assertEquals(listOf("20489", "11440"), requests.map { it.url.queryParameter("clientver") })
    }

    private fun parseRows(rows: String) = KugouSearchArtistResponseParser().parse(
        """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":8,"total":8,"lists":[$rows]}}""",
    )
}
