package com.wenking.samoyedmusic.data.remote.kugou

import java.math.BigInteger
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

/** Derivation and canonical signature checked through the actual default context path. */
class KugouLitePlaylistSearchMidContractTest {
    private val guid = "550e8400-e29b-41d4-a716-446655440000"
    private val twoStage = "150330140572226157714874292511398898608"
    private val oneStage = "308741372901437977228425563242293240765"

    @Test fun sourceExactMidVectorDistinguishesOneStage() {
        assertEquals(twoStage, kugouLitePlaylistSearchMidFromGuid(guid))
        assertEquals(oneStage, BigInteger(1, digest(guid)).toString())
        assertNotEquals(oneStage, twoStage)
        assertThrows(IllegalArgumentException::class.java) {
            kugouLitePlaylistSearchMidFromGuid("")
        }
    }

    @Test fun actualDefaultInitializerProducesRequestAndIndependentWireSignature() {
        var invocationCount = 0
        val factory = KugouLitePlaylistSearchRequestFactory(
            clockSeconds = { 1_760_000_000L },
            guidSource = { invocationCount++; guid },
        )
        assertEquals(1, invocationCount)
        val keyword = "周杰伦 &+=/? 🎵"
        val request = factory.create(keyword)
        val url = request.url
        assertEquals(1, invocationCount)
        assertEquals("GET", request.method)
        assertEquals("https", url.scheme)
        assertEquals("gateway.kugou.com", url.host)
        assertEquals("/v1/search/special", url.encodedPath)
        assertEquals(twoStage, url.queryParameter("mid"))
        assertEquals(twoStage, request.header("mid"))
        assertNotEquals(oneStage, request.header("mid"))
        assertEquals("-", url.queryParameter("dfid"))
        assertEquals("-", url.queryParameter("uuid"))
        assertEquals("-", request.header("dfid"))
        assertEquals("1760000000", request.header("clienttime"))
        assertEquals("1760000000", url.queryParameter("clienttime"))
        assertEquals(keyword, url.queryParameter("keyword"))
        for (encoded in listOf("%26", "%2B", "%3D", "%2F", "%3F")) {
            assertTrue("$encoded absent", url.encodedQuery!!.contains(encoded))
        }
        val fields = setOf(
            "dfid", "mid", "uuid", "appid", "clientver", "clienttime",
            "albumhide", "iscorrection", "keyword", "nocollect",
            "page", "pagesize", "platform",
        )
        assertEquals(fields + "signature", url.queryParameterNames)
        val sent = fields.associateWith { requireNotNull(url.queryParameter(it)) }
        val canonical = sent.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val expectedSignature = digestHex("$salt$canonical$salt")
        assertEquals(expectedSignature, url.queryParameter("signature"))
        assertEquals("3116", sent["appid"])
        assertEquals("11440", sent["clientver"])
        assertEquals("1", sent["page"])
        assertEquals("30", sent["pagesize"])
        assertNull(request.header("Cookie"))
        assertNull(request.header("Authorization"))
        for (forbidden in listOf("userid", "token", "topicfull", "sorttype")) {
            assertFalse(url.queryParameterNames.contains(forbidden))
        }
    }

    @Test fun freshNoArgDefaultAndCredentialGuard() {
        val first = KugouLitePlaylistSearchRequestFactory().create("a")
        val second = KugouLitePlaylistSearchRequestFactory().create("a")
        val mid = requireNotNull(first.url.queryParameter("mid"))
        assertTrue(mid.matches(Regex("[0-9]{15,42}")))
        assertEquals(mid, first.header("mid"))
        assertNotEquals(mid, second.url.queryParameter("mid"))
        val safe = KugouAnonymousContext(mid = twoStage)
        for (bad in listOf(
            safe.copy(userId = "99"), safe.copy(uuid = "registered"), safe.copy(dfid = "registered"),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                KugouLitePlaylistSearchRequestFactory(context = bad)
            }
        }
    }

    private fun digest(input: String) =
        MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
    private fun digestHex(input: String) =
        digest(input).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
