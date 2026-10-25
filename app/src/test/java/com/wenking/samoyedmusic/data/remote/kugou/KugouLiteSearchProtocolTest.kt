package com.wenking.samoyedmusic.data.remote.kugou

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteSearchProtocolTest {
    @Test
    fun request_matchesFrozenAcceptedProfile_parameterOrderHeadersAndSignature() {
        val request = fixtureFactory().create("周杰伦 & A")

        assertEquals("GET", request.method)
        assertNull(request.body)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v2/search/song", request.url.encodedPath)
        assertEquals(
            listOf(
                "appid",
                "clientver",
                "clienttime",
                "dfid",
                "mid",
                "uuid",
                "token",
                "userid",
                "keyword",
                "page",
                "pagesize",
                "platform",
                "tag",
                "iscorrection",
                "privilegefilter",
                "area_code",
                "topicfull",
                "signature",
            ),
            request.url.encodedQuery.orEmpty().split('&').map { it.substringBefore('=') },
        )
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11520", request.url.queryParameter("clientver"))
        assertEquals("1760000000", request.url.queryParameter("clienttime"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals(FIXED_MID, request.url.queryParameter("mid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("", request.url.queryParameter("token"))
        assertEquals("0", request.url.queryParameter("userid"))
        assertEquals("周杰伦 & A", request.url.queryParameter("keyword"))
        assertEquals("1", request.url.queryParameter("page"))
        assertEquals("30", request.url.queryParameter("pagesize"))
        assertEquals("AndroidFilter", request.url.queryParameter("platform"))
        assertEquals("em", request.url.queryParameter("tag"))
        assertEquals("1", request.url.queryParameter("iscorrection"))
        assertEquals("0", request.url.queryParameter("privilegefilter"))
        assertEquals("1", request.url.queryParameter("area_code"))
        assertEquals("1", request.url.queryParameter("topicfull"))
        assertFalse(request.url.queryParameterNames.contains("dopicfull"))
        assertEquals("691eb919335cbc2cb4ea5c3bfe46a733", request.url.queryParameter("signature"))

        assertEquals("complexsearch.kugou.com", request.header("x-router"))
        assertEquals(
            "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi",
            request.header("User-Agent"),
        )
        assertEquals("-", request.header("dfid"))
        assertEquals("1760000000", request.header("clienttime"))
        assertEquals(FIXED_MID, request.header("mid"))
        assertEquals(
            setOf("x-router", "user-agent", "dfid", "clienttime", "mid"),
            request.headers.names().map(String::lowercase).toSet(),
        )
    }

    @Test
    fun signedParameters_areExactlyTheDecodedValuesThatAreTransmitted() {
        val request = fixtureFactory().create("A&B / C? #")
        val transmitted = request.url.queryParameterNames.associateWith { key ->
            request.url.queryParameter(key).orEmpty()
        }.toMutableMap()
        val signature = transmitted.remove("signature")

        assertEquals(
            KugouRequestProfiles.ACCEPTED_LITE_SEARCH_3116_11520.sign(transmitted),
            signature,
        )
        assertEquals("A&B / C? #", transmitted["keyword"])
        assertTrue(request.url.encodedQuery.orEmpty().contains("token="))
        assertTrue(request.url.encodedQuery.orEmpty().contains("A%26B"))
    }

    @Test
    fun diagnosticPageFactoryChangesOnlyBoundedPageAndResignsTransmittedParameters() {
        val request = fixtureFactory().createDiagnosticsPage("secret base", page = 2)
        val transmitted = request.url.queryParameterNames.associateWith { key ->
            request.url.queryParameter(key).orEmpty()
        }.toMutableMap()
        val signature = transmitted.remove("signature")

        assertEquals("2", transmitted["page"])
        assertEquals(
            KugouRequestProfiles.ACCEPTED_LITE_SEARCH_3116_11520.sign(transmitted),
            signature,
        )
        assertEquals("30", transmitted["pagesize"])
    }

    @Test
    fun diagnosticPageFactoryRejectsUnboundedPages() {
        listOf(0, 51).forEach { page ->
            var rejected = false
            try {
                fixtureFactory().createDiagnosticsPage("secret base", page)
            } catch (_: IllegalArgumentException) {
                rejected = true
            }
            assertTrue(rejected)
        }
    }

    @Test
    fun factory_rejectsCredentialOrRegisteredDeviceContext() {
        listOf(
            KugouAnonymousContext(mid = FIXED_MID, uuid = "registered", dfid = "-", userId = "0"),
            KugouAnonymousContext(mid = FIXED_MID, uuid = "-", dfid = "device", userId = "0"),
            KugouAnonymousContext(mid = FIXED_MID, uuid = "-", dfid = "-", userId = "42"),
        ).forEach { context ->
            var rejected = false
            try {
                KugouLiteSearchRequestFactory(context = context)
            } catch (_: IllegalArgumentException) {
                rejected = true
            }
            assertTrue(rejected)
        }
    }

    @Test
    fun transport_disablesRedirectsAndAutomaticRetries_andUsesFrozenTenSecondBudget() {
        val client = newKugouLiteSearchHttpClient()

        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertFalse(client.retryOnConnectionFailure)
        assertEquals(10_000, client.connectTimeoutMillis)
        assertEquals(10_000, client.readTimeoutMillis)
        assertEquals(10_000, client.writeTimeoutMillis)
        assertEquals(10_000, client.callTimeoutMillis)
    }

    private fun fixtureFactory() = KugouLiteSearchRequestFactory(
        context = KugouAnonymousContext(mid = FIXED_MID),
        clockSeconds = { 1_760_000_000L },
    )

    private companion object {
        const val FIXED_MID = "123456789012345"
    }
}
