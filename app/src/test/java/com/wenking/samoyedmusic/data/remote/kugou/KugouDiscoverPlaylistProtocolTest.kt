package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class KugouDiscoverPlaylistProtocolTest {
    private val context = KugouAnonymousContext(mid = "123456789")

    @Test
    fun endpointKey_matchesFrozenAndroidGoldenVector() {
        assertEquals(
            "a1f65b6a8fe7e191521406ce8661ae02",
            kugouDiscoverPlaylistKey("1700000000"),
        )
    }

    @Test
    fun request_isFrozenPostProtocolWithSingleClientTimeAndIndependentOuterSignature() {
        val request = KugouDiscoverPlaylistRequestFactory(
            context = context,
            clockSeconds = { 1_700_000_000L },
        ).create()

        assertEquals("POST", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v2/special_recommend", request.url.encodedPath)
        assertEquals("specialrec.service.kugou.com", request.header("x-router"))
        assertEquals("123456789", request.url.queryParameter("mid"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("0", request.url.queryParameter("userid"))

        val body = requestBody(request)
        val json = JsonParser.parseString(body).asJsonObject
        assertEquals(1005, json.get("appid").asInt)
        assertEquals("123456789", json.get("mid").asString)
        assertEquals(20489, json.get("clientver").asInt)
        assertEquals("android", json.get("platform").asString)
        assertEquals("1700000000", json.get("clienttime").asString)
        assertEquals(request.url.queryParameter("clienttime"), json.get("clienttime").asString)
        assertEquals(0, json.get("userid").asInt)
        assertEquals(1, json.get("module_id").asInt)
        assertEquals(1, json.get("page").asInt)
        assertEquals(KUGOU_DISCOVER_PLAYLIST_PAGE_SIZE, json.get("pagesize").asInt)
        assertEquals("a1f65b6a8fe7e191521406ce8661ae02", json.get("key").asString)
        assertSpecialRecommend(json.getAsJsonObject("special_recommend"))
        assertEquals(1, json.get("req_multi").asInt)
        assertEquals(5, json.get("retrun_min").asInt)
        assertEquals(1, json.get("return_special_falg").asInt)

        val outerSignature = request.url.queryParameter("signature")
        assertNotNull(outerSignature)
        assertEquals(KugouRequestSigner.sign(unsignedQuery(request), body), outerSignature)
        assertNotEquals(json.get("key").asString, outerSignature)
    }

    @Test
    fun changingClientTime_changesEndpointKeyAndBodyUsesThatExactTime() {
        val first = KugouDiscoverPlaylistRequestFactory(
            context = context,
            clockSeconds = { 1_700_000_000L },
        ).create()
        val second = KugouDiscoverPlaylistRequestFactory(
            context = context,
            clockSeconds = { 1_700_000_001L },
        ).create()
        val firstJson = JsonParser.parseString(requestBody(first)).asJsonObject
        val secondJson = JsonParser.parseString(requestBody(second)).asJsonObject

        assertNotEquals(firstJson.get("key").asString, secondJson.get("key").asString)
        assertEquals(kugouDiscoverPlaylistKey(firstJson.get("clienttime").asString), firstJson.get("key").asString)
        assertEquals(kugouDiscoverPlaylistKey(secondJson.get("clienttime").asString), secondJson.get("key").asString)
    }

    private fun assertSpecialRecommend(json: JsonObject) {
        assertEquals(1, json.get("withtag").asInt)
        assertEquals(1, json.get("withsong").asInt)
        assertEquals(1, json.get("sort").asInt)
        assertEquals(1, json.get("ugc").asInt)
        assertEquals(0, json.get("is_selected").asInt)
        assertEquals(1, json.get("withrecommend").asInt)
        assertEquals(1, json.get("area_code").asInt)
        assertEquals(0, json.get("categoryid").asInt)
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
