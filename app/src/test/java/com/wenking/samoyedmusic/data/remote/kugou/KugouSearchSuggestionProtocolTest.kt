package com.wenking.samoyedmusic.data.remote.kugou

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouSearchSuggestionProtocolTest {
    @Test
    fun suggestionRequest_containsGatewayRoutingCountsAnonymousContextAndDeterministicSignature() {
        val request = fixtureFactory().create("A&B / C? #")

        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v2/getSearchTip", request.url.encodedPath)
        assertEquals("GET", request.method)
        assertEquals("searchtip.kugou.com", request.header("x-router"))
        assertEquals("A&B / C? #", request.url.queryParameter("keyword"))
        assertEquals("10", request.url.queryParameter("AlbumTipCount"))
        assertEquals("10", request.url.queryParameter("CorrectTipCount"))
        assertEquals("10", request.url.queryParameter("MVTipCount"))
        assertEquals("10", request.url.queryParameter("MusicTipCount"))
        assertEquals("1", request.url.queryParameter("radiotip"))
        assertEquals("1005", request.url.queryParameter("appid"))
        assertEquals("20489", request.url.queryParameter("clientver"))
        assertEquals("1760000000", request.url.queryParameter("clienttime"))
        assertEquals("123456789", request.url.queryParameter("mid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals("-", request.header("dfid"))
        assertEquals("123456789", request.header("mid"))
        assertEquals("4295570e2326eff0694cc741303dd855", request.url.queryParameter("signature"))
        assertTrue(request.url.encodedQuery.orEmpty().contains("A%26B"))
    }

    @Test
    fun suggestionRequest_rejectsBlankBeforeConstruction() {
        assertThrows(IllegalArgumentException::class.java) {
            fixtureFactory().create("   \t")
        }
    }

    private fun fixtureFactory() = KugouSearchSuggestionRequestFactory(
        context = KugouAnonymousContext(mid = "123456789"),
        clockSeconds = { 1_760_000_000L },
    )
}
