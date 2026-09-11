package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouPlaylistProtocolTest {
    private val context = KugouAnonymousContext(mid = "123456789")
    private val clock = { 1_760_000_000L }

    @Test
    fun detailRequest_isFrozenPostProtocolWithOpaqueNativeIdAndBodySignature() {
        val request = KugouPlaylistDetailRequestFactory(context, clock).create("opaque/id+值")

        assertEquals("POST", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v3/get_list_info", request.url.encodedPath)
        assertEquals("pubsongs.kugou.com", request.header("x-router"))
        assertEquals("0", request.url.queryParameter("userid"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("123456789", request.url.queryParameter("mid"))

        val body = requestBody(request)
        val json = JsonParser.parseString(body).asJsonObject
        assertEquals(0, json.get("userid").asInt)
        assertEquals("", json.get("token").asString)
        assertEquals("opaque/id+值", json.getAsJsonArray("data")[0].asJsonObject.get("global_collection_id").asString)
        assertEquals(
            KugouRequestSigner.sign(unsignedQuery(request), body),
            request.url.queryParameter("signature"),
        )
    }

    @Test
    fun tracksRequest_isFrozenGetProtocolWithoutEndpointRouter() {
        val request = KugouPlaylistTracksRequestFactory(context, clock).create(
            globalCollectionId = "opaque-list-id",
            beginIndex = 30,
        )

        assertEquals("GET", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/pubsongs/v2/get_other_list_file_nofilt", request.url.encodedPath)
        assertNull(request.header("x-router"))
        mapOf(
            "global_collection_id" to "opaque-list-id",
            "begin_idx" to "30",
            "pagesize" to "30",
            "area_code" to "1",
            "plat" to "1",
            "type" to "1",
            "mode" to "1",
            "personal_switch" to "1",
            "extend_fields" to "abtags,hot_cmt,popularization",
            "userid" to "0",
            "appid" to KUGOU_APP_ID,
            "clientver" to KUGOU_CLIENT_VERSION,
        ).forEach { (key, value) -> assertEquals(value, request.url.queryParameter(key)) }
        assertEquals(
            KugouRequestSigner.sign(unsignedQuery(request)),
            request.url.queryParameter("signature"),
        )
        assertTrue(request.url.encodedQuery.orEmpty().contains("opaque-list-id"))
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
