package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAlbumProtocolTest {
    private val context = KugouAnonymousContext(mid = "123456789")
    private val clock = { 1_760_000_000L }

    @Test
    fun detailRequest_isFrozenAnonymousSignedPostProtocol() {
        val request = KugouAlbumDetailRequestFactory(context, clock).create("194920827")

        assertEquals("POST", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/kmr/v2/albums", request.url.encodedPath)
        assertEquals("openapi.kugou.com", request.header("x-router"))
        assertEquals("255", request.header("kg-tid"))
        val rawBody = requestBody(request)
        val body = JsonParser.parseString(rawBody).asJsonObject
        assertEquals("194920827", body.getAsJsonArray("data")[0].asJsonObject.get("album_id").asString)
        assertEquals(0, body.get("is_buy").asInt)
        val fields = body.get("fields").asString
        listOf("album_id", "album_name", "publish_date", "sizable_cover", "authors", "quality", "trans_param")
            .forEach { assertTrue(fields.contains(it)) }
        assertEquals(KugouRequestSigner.sign(unsignedQuery(request), rawBody), request.url.queryParameter("signature"))
    }

    @Test
    fun songsRequest_isFrozenPagedAnonymousSignedPostProtocol() {
        val request = KugouAlbumSongsRequestFactory(context, clock).create("194920827", page = 3)

        assertEquals("POST", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v1/album_audio/lite", request.url.encodedPath)
        assertEquals("openapi.kugou.com", request.header("x-router"))
        assertEquals("255", request.header("kg-tid"))
        val rawBody = requestBody(request)
        val body = JsonParser.parseString(rawBody).asJsonObject
        assertEquals("194920827", body.get("album_id").asString)
        assertEquals("", body.get("is_buy").asString)
        assertEquals(3, body.get("page").asInt)
        assertEquals(KUGOU_ALBUM_SONGS_PAGE_SIZE, body.get("pagesize").asInt)
        assertEquals(KugouRequestSigner.sign(unsignedQuery(request), rawBody), request.url.queryParameter("signature"))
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
