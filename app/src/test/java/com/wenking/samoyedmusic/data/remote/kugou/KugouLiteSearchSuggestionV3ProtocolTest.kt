package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class KugouLiteSearchSuggestionV3ProtocolTest {
    @Test
    fun request_usesExactPostEndpointAnonymousOwnedIdentityBodyAndR2SignatureFixture() {
        val request = fixtureFactory().create(
            query = "Secret",
            identity = KugouLiteSearchSuggestionIdentity(mid = "1234567890", dfid = "-"),
        )

        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/searchtip/v3/getSearchTip", request.url.encodedPath)
        assertEquals("POST", request.method)
        assertEquals(
            setOf("appid", "clienttime", "clientver", "dfid", "keyword", "mid", "signature", "uuid"),
            request.url.queryParameterNames,
        )
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11590", request.url.queryParameter("clientver"))
        assertEquals("1760000000", request.url.queryParameter("clienttime"))
        assertEquals("1234567890", request.url.queryParameter("mid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals("Secret", request.url.queryParameter("keyword"))
        assertEquals("d81d00266b4498251b362bbe0a081f1a", request.url.queryParameter("signature"))
        assertEquals("application/json", request.body?.contentType()?.toString())
        assertEquals("{}", requestBodyUtf8(request))
    }

    @Test
    fun request_normalizesU2006AndPreservesOwnedDfid() {
        val request = fixtureFactory().create(
            query = "Secret\u2006Base",
            identity = KugouLiteSearchSuggestionIdentity(mid = "1234567890", dfid = "samoyed-owned-dfid"),
        )

        assertEquals("Secret Base", request.url.queryParameter("keyword"))
        assertEquals("samoyed-owned-dfid", request.url.queryParameter("dfid"))
        assertEquals("-", request.url.queryParameter("uuid"))
    }

    @Test
    fun request_rejectsBlankAfterU2006Normalization() {
        assertThrows(IllegalArgumentException::class.java) {
            fixtureFactory().create(
                query = "\u2006\u2006",
                identity = KugouLiteSearchSuggestionIdentity(mid = "1234567890", dfid = "-"),
            )
        }
    }

    @Test
    fun unregisteredPhoneUsesSourceDerivedAnonymousMidWithoutRegistrationGate() {
        val registered = ownedLiteSearchSuggestionIdentity(
            mid = "1234567890",
            midProvenance = "SOURCE_VERIFIED_SAMOYED",
            dfid = "samoyed-owned-dfid",
        )
        val unregistered = ownedLiteSearchSuggestionIdentity(
            mid = "9999999999",
            midProvenance = "UNKNOWN",
            dfid = "unverified-device",
        )
        val fresh = ownedLiteSearchSuggestionIdentity(
            mid = null,
            midProvenance = null,
            dfid = null,
        )
        assertEquals("1234567890", registered?.mid)
        assertEquals("samoyed-owned-dfid", registered?.dfid)
        val expectedAnonymousMid = com.wenking.samoyedmusic.core.lite.Lite529MidDeriver.privacyDenied()
        assertEquals(expectedAnonymousMid, unregistered?.mid)
        assertEquals("-", unregistered?.dfid)
        assertEquals(expectedAnonymousMid, fresh?.mid)
        assertEquals("-", fresh?.dfid)
        assertEquals("-", fresh?.uuid)
        val dispatched = fixtureFactory().create("晴天", requireNotNull(fresh))
        assertEquals(expectedAnonymousMid, dispatched.url.queryParameter("mid"))
        assertEquals("-", dispatched.url.queryParameter("dfid"))
    }

    private fun fixtureFactory() = KugouLiteSearchSuggestionV3RequestFactory(
        clockSeconds = { 1_760_000_000L },
    )

    private fun requestBodyUtf8(request: Request): String {
        val buffer = Buffer()
        requireNotNull(request.body).writeTo(buffer)
        return buffer.readUtf8()
    }
}
