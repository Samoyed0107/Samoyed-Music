package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteVideoSearchRequestFactory
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteVideoSearchRemoteDataSourceTest {
    private val sample: String by lazy {
        requireNotNull(javaClass.classLoader?.getResourceAsStream("lite_video_search_first_page_sample.json"))
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private val context = KugouAnonymousContext(mid = "123456789012345678901234567890123456789")
    private val factory = KugouLiteVideoSearchRequestFactory(context) { 1_760_000_000L }

    @Test
    fun frozenRequestHasExactVideoKeysHeadersAndSourceSignature() {
        val request = factory.create("周杰伦")
        val url = request.url
        assertEquals("GET", request.method)
        assertEquals("https", url.scheme)
        assertEquals("gateway.kugou.com", url.host)
        assertEquals("/v1/search/mv", url.encodedPath)
        assertEquals("complexsearch.kugou.com", request.header("x-router"))
        assertEquals("3116", url.queryParameter("appid"))
        assertEquals("11440", url.queryParameter("clientver"))
        assertEquals("1", url.queryParameter("page"))
        assertEquals("30", url.queryParameter("pagesize"))
        assertEquals("周杰伦", url.queryParameter("keyword"))
        assertEquals("AndroidFilter", url.queryParameter("platform"))
        assertEquals("-", url.queryParameter("dfid"))
        assertEquals("-", url.queryParameter("uuid"))
        assertEquals(context.mid, url.queryParameter("mid"))
        assertEquals("1760000000", request.header("clienttime"))
        for (name in listOf("User-Agent", "clienttime", "dfid", "kg-rc", "kg-rec", "kg-rf", "kg-thash", "mid", "x-router")) {
            assertFalse(request.header(name).isNullOrBlank())
        }
        val expectedKeys = setOf(
            "dfid", "mid", "uuid", "appid", "clientver", "clienttime", "albumhide",
            "iscorrection", "keyword", "nocollect", "page", "pagesize", "platform", "signature",
        )
        assertEquals(expectedKeys, url.queryParameterNames)
        val unsigned = expectedKeys.minus("signature").associateWith { requireNotNull(url.queryParameter(it)) }
        val canonical = unsigned.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val expected = MessageDigest.getInstance("MD5")
            .digest("$salt$canonical$salt".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals(expected, url.queryParameter("signature"))
        for (forbidden in listOf("userid", "token", "topicfull", "tag", "privilegefilter")) {
            assertFalse(url.queryParameterNames.contains(forbidden))
        }
    }

    @Test
    fun mapsEvidenceToScopedVideoIdentityAndSecondsWithoutInventingRelationsOrArtwork() {
        val result = parse(sample) as RemoteDataResult.Success<com.wenking.samoyedmusic.feature.search.SearchVideoResults>
        assertEquals(500, result.value.totalCount)
        assertEquals(2, result.value.videos.size)
        val first = result.value.videos[0]
        assertEquals(RemoteCatalogProvider.Kugou, first.video.remoteRef.provider)
        assertEquals(RemoteCatalogEntityKind.Video, first.video.remoteRef.entityKind)
        assertEquals("117613", first.video.providerVideoId)
        assertEquals(317_000L, first.video.durationMs)
        assertEquals("晴天", first.video.title)
        assertEquals(listOf("周杰伦"), first.video.artistDisplayNames)
        assertTrue(first.video.artistRefs.isEmpty())
        assertNull(first.relatedSongRef)
        assertNull(first.relationArtworkUrl)
        assertEquals("20200620174316264397.jpg", first.artworkToken)
        assertEquals("3B1F32C55F9774501794213C09168A18", first.searchMvHash)
        assertEquals("592096", result.value.videos[1].video.providerVideoId)
    }

    @Test
    fun statusAndProviderCodeAreBothAuthoritative() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "denied")),
            parse("""{"status":1,"error_code":152,"error_msg":"denied"}"""),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(0, null)),
            parse("""{"status":0,"error_code":0}"""),
        )
    }

    @Test
    fun malformedAndDuplicateAuthorityFieldsFailClosed() {
        val variants = listOf(
            """{"status":1,"error_code":0,"data":{} }""",
            """{"status":1,"error_code":0,"data":{"total":0}}""",
            """{"status":1,"error_code":0,"data":{"total":0,"lists":null}}""",
            """{"status":1,"error_code":0,"data":{"total":0,"lists":{}}}""",
            """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"total":1,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"MvID":1,"MvName":"a"},{"MvID":2,"MvName":"b"}]}}""",
            """{"status":1,"status":0,"error_code":0,"data":{"total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"total":0,"total":1,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"MvID":2,"MvID":3,"MvName":"test"}]}}""",
            """{"status":1,"error_code":0,"data":{"total":0,"lists":[],"nested":{"a":1,"a":2}}}""",
            """{"status":"1","error_code":0,"data":{"total":0,"lists":[]}}""",
            """{"status":1,"error_code":"0","data":{"total":0,"lists":[]}}""",
            """{"status":true,"error_code":0,"data":{"total":0,"lists":[]}}""",
            """{"status":1,"error_code":0,"data":{"total":0,"lists":[]}} trailing""",
            """{"status":1,"error_code":0,"data":{"total":0,"lists":[],}}""",
            """{status:1,"error_code":0,"data":{"total":0,"lists":[]}}""",
        )
        variants.forEachIndexed { i, body ->
            assertEquals("variant $i", invalid(), parse(body))
        }
        assertTrue(parse("""{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"total":0,"lists":[]}}""") is RemoteDataResult.Success)
    }

    @Test
    fun missingWrongOrRepeatedNativeIdentityFailsClosed() {
        val variants = listOf(
            """{"MvName":"name"}""",
            """{"MvID":null,"MvName":"name"}""",
            """{"MvID":0,"MvName":"name"}""",
            """{"MvID":-1,"MvName":"name"}""",
            """{"MvID":1.5,"MvName":"name"}""",
            """{"MvID":"001","MvName":"name"}""",
            """{"MvID":true,"MvName":"name"}""",
            """{"MvID":12,"MvName":3}""",
            """{"MvID":12,"MvName":"   "}""",
            """{"MvID":12,"MvName":"name","Duration":"317"}""",
            """{"MvID":12,"MvName":"name","Pic":42}""",
        )
        variants.forEachIndexed { i, row ->
            assertEquals("row variant $i", invalid(), parse("""{"status":1,"error_code":0,"data":{"total":1,"lists":[$row]}}"""))
        }
        assertEquals(invalid(), parse("""{"status":1,"error_code":0,"data":{"total":2,"lists":[{"MvID":12,"MvName":"a"},{"MvID":"12","MvName":"b"}]}}"""))
    }

    @Test
    fun missingDurationIsUnknownAndRelativeArtworkNeverBecomesUrl() {
        val row = """{"MvID":23,"MvName":"Music","Pic":"../../unsafe.jpg"}"""
        val result = parse("""{"status":1,"error_code":0,"data":{"total":1,"lists":[$row]}}""") as RemoteDataResult.Success<com.wenking.samoyedmusic.feature.search.SearchVideoResults>
        val video = result.value.videos.single()
        assertNull(video.video.durationMs)
        assertNull(video.artworkToken)
        assertNull(video.relationArtworkUrl)
    }

    @Test
    fun httpFailuresDoNotFallThroughToSuccessOrFakeEmpty() = runBlocking {
        val providerError = repo(200, """{"status":1,"error_code":152,"error_msg":"denied"}""").searchVideos("test")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "denied")), providerError)
        assertEquals(invalid(), repo(200, """{"status":1,"error_code":0,"data":{"total":0}}""").searchVideos("test"))
        assertEquals(
            invalid(),
            repo(
                200,
                """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"total":1,"lists":[]}}""",
            ).searchVideos("test"),
        )
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AccessDenied), repo(403, sample).searchVideos("test"))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP 302")), repo(302, sample).searchVideos("test"))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.RateLimited), repo(429, sample).searchVideos("test"))
    }

    @Test
    fun explicitPageOneKeepsVerifiedLegacyFirstPageCompatibility() = runBlocking {
        val result = repo(200, sample).searchVideos("周杰伦", page = 1)
        assertTrue(result is RemoteDataResult.Success)
        val success = result as RemoteDataResult.Success
        assertEquals(500, success.value.totalCount)
        assertEquals(listOf("117613", "592096"), success.value.videos.map { it.video.providerVideoId })
    }

    @Test
    fun anonymousContextRejectsRegisteredIdentity() {
        val bad = runCatching {
            KugouLiteVideoSearchRequestFactory(context.copy(dfid = "registered"))
        }
        assertTrue(bad.isFailure)
    }

    private fun parse(body: String): RemoteDataResult<com.wenking.samoyedmusic.feature.search.SearchVideoResults> {
        val parsed = KugouLiteVideoSearchResponseParser().parse(body)
        return when (parsed) {
            is RemoteDataResult.Failure -> parsed
            is RemoteDataResult.Success -> KugouLiteVideoSearchAdapter().map(parsed.value)
        }
    }

    private fun repo(status: Int, body: String) = KugouLiteVideoSearchRemoteDataSource(
        requestFactory = factory,
        executeRequest = { RemoteDataResult.Success(KugouHttpResponse(status, body)) },
    )

    private fun invalid() = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
}
