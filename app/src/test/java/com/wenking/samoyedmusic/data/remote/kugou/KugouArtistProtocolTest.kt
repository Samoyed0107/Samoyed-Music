package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouArtistProtocolTest {
    private val context = KugouAnonymousContext(mid = "123456789")
    private val clock = { 1_760_000_000L }

    @Test
    fun detailRequest_isFrozenSignedPostProtocol() {
        val request = KugouArtistDetailRequestFactory(context, clock).create("6539")

        assertEquals("POST", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/kmr/v3/author", request.url.encodedPath)
        assertEquals("openapi.kugou.com", request.header("x-router"))
        assertEquals("36", request.header("kg-tid"))
        val body = requestBody(request)
        assertEquals("6539", JsonParser.parseString(body).asJsonObject.get("author_id").asString)
        assertEquals(KugouRequestSigner.sign(unsignedQuery(request), body), request.url.queryParameter("signature"))
    }

    @Test
    fun songsRequest_isFrozenGetWithoutRouterAndUsesMaximumProvenPageSize() {
        val request = KugouArtistSongsRequestFactory(context, clock).create("6539", page = 2)

        assertEquals("GET", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/openapi/kmr/v2/audio_group/author", request.url.encodedPath)
        assertNull(request.header("x-router"))
        assertEquals("36", request.header("kg-tid"))
        mapOf(
            "author_id" to "6539",
            "area_code" to "all",
            "sort" to "1",
            "page" to "2",
            "pagesize" to "100",
            "replace_api_version" to "1",
            "mvdata_need" to "1",
            "show_audio_honor" to "1",
            "show_audio_tag" to "1",
            "replace_need" to "1",
        ).forEach { (key, value) -> assertEquals(value, request.url.queryParameter(key)) }
        assertEquals(KugouRequestSigner.sign(unsignedQuery(request)), request.url.queryParameter("signature"))
    }

    @Test
    fun albumsRequest_isFrozenSignedPostProtocol() {
        val request = KugouArtistAlbumsRequestFactory(context, clock).create("6539", page = 3)

        assertEquals("POST", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/kmr/v1/author/albums", request.url.encodedPath)
        assertEquals("openapi.kugou.com", request.header("x-router"))
        assertEquals("36", request.header("kg-tid"))
        val body = JsonParser.parseString(requestBody(request)).asJsonObject
        assertEquals("6539", body.get("author_id").asString)
        assertEquals(30, body.get("pagesize").asInt)
        assertEquals(3, body.get("page").asInt)
        assertEquals(3, body.get("sort").asInt)
        assertEquals(1, body.get("category").asInt)
        assertEquals("all", body.get("area_code").asString)
        val rawBody = requestBody(request)
        assertEquals(KugouRequestSigner.sign(unsignedQuery(request), rawBody), request.url.queryParameter("signature"))
        assertTrue(request.header("User-Agent").orEmpty().isNotBlank())
    }

    private fun requestBody(request: okhttp3.Request): String {
        val buffer = Buffer()
        requireNotNull(request.body).writeTo(buffer)
        return buffer.readUtf8()
    }

    private fun unsignedQuery(request: okhttp3.Request): Map<String, String> =
        request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { key -> requireNotNull(request.url.queryParameter(key)) }
}
