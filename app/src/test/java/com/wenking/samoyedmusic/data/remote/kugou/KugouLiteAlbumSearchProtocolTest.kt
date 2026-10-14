package com.wenking.samoyedmusic.data.remote.kugou

import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KugouLiteAlbumSearchProtocolTest {
    @Test
    fun midDerivation_matchesFrozenMakcReGuidThenMd5ThenDecimalRule() {
        assertEquals(
            "150330140572226157714874292511398898608",
            kugouLiteAlbumSearchMidFromGuid("550e8400-e29b-41d4-a716-446655440000"),
        )
    }

    @Test
    fun request_matchesFrozenAlbumFieldsHeadersOrderAndSignedWireParity() {
        var signed: Map<String, String>? = null
        val factory = KugouLiteAlbumSearchRequestFactory(
            context = KugouAnonymousContext(mid = "12345678901234567890"),
            clockSeconds = { 1_760_000_000L },
            signParameters = { parameters ->
                signed = parameters.toMap()
                "fixture-signature"
            },
        )

        val request = factory.create("周杰伦 & albums")

        assertEquals("GET", request.method)
        assertNull(request.body)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v1/search/album", request.url.encodedPath)
        assertEquals(
            listOf(
                "dfid", "mid", "uuid", "appid", "clientver", "clienttime",
                "keyword", "page", "pagesize", "platform", "iscorrection",
                "category", "sorttype", "searchsong", "signature",
            ),
            request.url.encodedQuery.orEmpty().split('&').map { it.substringBefore('=') },
        )
        val unsignedWire = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { key -> requireNotNull(request.url.queryParameter(key)) }
        assertEquals(signed, unsignedWire)
        assertEquals("fixture-signature", request.url.queryParameter("signature"))
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("201", request.url.queryParameter("clientver"))
        assertEquals("1", request.url.queryParameter("page"))
        assertEquals("20", request.url.queryParameter("pagesize"))
        assertEquals("AndroidFilter", request.url.queryParameter("platform"))
        assertEquals("1", request.url.queryParameter("iscorrection"))
        assertEquals("1", request.url.queryParameter("category"))
        assertEquals("0", request.url.queryParameter("sorttype"))
        assertEquals("0", request.url.queryParameter("searchsong"))
        assertNull(request.url.queryParameter("topicfull"))
        assertNull(request.url.queryParameter("albumhide"))
        assertNull(request.url.queryParameter("nocollect"))
        assertNull(request.url.queryParameter("token"))
        assertNull(request.url.queryParameter("userid"))

        assertEquals("complexsearch.kugou.com", request.header("x-router"))
        assertEquals(KugouLiteAlbumSearchProfile.USER_AGENT, request.header("User-Agent"))
        assertEquals("-", request.header("dfid"))
        assertEquals("1760000000", request.header("clienttime"))
        assertEquals("12345678901234567890", request.header("mid"))
        assertEquals("1", request.header("kg-rc"))
        assertEquals("1", request.header("kg-rec"))
        assertEquals("B9EDA08A64250DEFFBCADDEE00F8F25F", request.header("kg-rf"))
        assertEquals("5d816a0", request.header("kg-thash"))
    }

    @Test
    fun defaultSigner_isLiteAndroidNotStandardAndroid() {
        val request = KugouLiteAlbumSearchRequestFactory(
            context = KugouAnonymousContext(mid = "12345678901234567890"),
            clockSeconds = { 1_760_000_000L },
        ).create("周杰伦")
        val unsigned = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { key -> requireNotNull(request.url.queryParameter(key)) }

        assertEquals(
            KugouSigningProfile.LITE_ANDROID.sign(unsigned),
            request.url.queryParameter("signature"),
        )
        assertNotEquals(
            KugouSigningProfile.STANDARD_ANDROID.sign(unsigned),
            request.url.queryParameter("signature"),
        )
    }

    @Test
    fun directChineseAlbumKeyword_isEncodedOnceAndSignedAsDecodedKeyword() {
        var signed: Map<String, String>? = null
        val request = KugouLiteAlbumSearchRequestFactory(
            context = KugouAnonymousContext(mid = "12345678901234567890"),
            clockSeconds = { 1_760_000_000L },
            signParameters = { parameters ->
                signed = parameters.toMap()
                "offline-signature"
            },
        ).create("魔杰座")

        assertEquals("魔杰座", request.url.queryParameter("keyword"))
        assertTrue(request.url.encodedQuery.orEmpty().contains("keyword=%E9%AD%94%E6%9D%B0%E5%BA%A7"))
        assertEquals("魔杰座", signed?.get("keyword"))
        assertEquals("offline-signature", request.url.queryParameter("signature"))
        assertEquals("1", request.url.queryParameter("category"))
        assertEquals("0", request.url.queryParameter("sorttype"))
        assertEquals("0", request.url.queryParameter("searchsong"))
    }

    @Test
    fun anonymousAndSyntheticDeviceBoundary_failsClosed() {
        fun rejects(context: KugouAnonymousContext): Boolean = runCatching {
            KugouLiteAlbumSearchRequestFactory(context = context)
        }.isFailure

        assertTrue(rejects(KugouAnonymousContext(mid = "12345678901234567890", userId = "42")))
        assertTrue(rejects(KugouAnonymousContext(mid = "12345678901234567890", uuid = "registered")))
        assertTrue(rejects(KugouAnonymousContext(mid = "12345678901234567890", dfid = "registered")))
        assertTrue(rejects(KugouAnonymousContext(mid = "not-decimal")))
        assertFalse(rejects(KugouAnonymousContext(mid = "12345678901234567890")))
    }

    @Test
    fun categoryLocalHttpClient_disablesExternalFollowUps() {
        val client = newKugouLiteAlbumSearchHttpClient()
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertFalse(client.retryOnConnectionFailure)
        assertEquals(Proxy.NO_PROXY, client.proxy)
    }
}
