package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test

class KugouSearchPlaylistProtocolTest {
    @Test
    fun playlistSearchRequest_matchesFrozenAnonymousAndroidProtocol() {
        val request = KugouSearchPlaylistRequestFactory(
            context = KugouAnonymousContext(mid = "123456789"),
            clockSeconds = { 1_760_000_000L },
        ).create(query = "周杰伦 & playlists", page = 1, pageSize = 30)

        assertEquals("GET", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v1/search/special", request.url.encodedPath)
        assertEquals("complexsearch.kugou.com", request.header("x-router"))
        mapOf(
            "keyword" to "周杰伦 & playlists",
            "page" to "1",
            "pagesize" to "30",
            "albumhide" to "0",
            "iscorrection" to "1",
            "nocollect" to "0",
            "platform" to "AndroidFilter",
            "appid" to KUGOU_APP_ID,
            "clientver" to KUGOU_CLIENT_VERSION,
            "mid" to "123456789",
            "dfid" to "-",
            "uuid" to "-",
            "userid" to "0",
            "clienttime" to "1760000000",
        ).forEach { (key, value) -> assertEquals(value, request.url.queryParameter(key)) }
        assertEquals(
            KugouRequestSigner.sign(unsignedQuery(request)),
            request.url.queryParameter("signature"),
        )
    }

    private fun unsignedQuery(request: Request): Map<String, String> = request.url.queryParameterNames
        .filterNot { it == "signature" }
        .associateWith { key -> requireNotNull(request.url.queryParameter(key)) }
}
