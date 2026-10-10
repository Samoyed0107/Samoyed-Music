package com.wenking.samoyedmusic.data.remote.kugou

import java.math.BigInteger
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

/** Checks the actual nullable-context default path, not a preselected MID. */
class KugouLiteVideoSearchMidContractTest {
    private val guid = "550e8400-e29b-41d4-a716-446655440000"
    private val expectedMid = "150330140572226157714874292511398898608"
    private val oneStage = "308741372901437977228425563242293240765"

    @Test fun frozenGuidVectorAndNegativeSingleStageControl() {
        assertEquals(expectedMid, kugouLiteVideoSearchMidFromGuid(guid))
        assertNotEquals(oneStage, expectedMid)
        assertEquals(oneStage, BigInteger(1, md5(guid)).toString(10))
        assertThrows(IllegalArgumentException::class.java) {
            kugouLiteVideoSearchMidFromGuid("")
        }
    }

    @Test fun realDefaultConstructionUsesGuidSourceAndTransmitsTheValuesItSigns() {
        var calls = 0
        val factory = KugouLiteVideoSearchRequestFactory(
            clockSeconds = { 1_760_000_000L },
            guidSource = { calls++; guid },
        )
        assertEquals(1, calls)
        val keyword = "周杰伦 &+=/? 🎵"
        val request = factory.create(keyword)
        val url = request.url
        assertEquals(1, calls)
        assertEquals("GET", request.method)
        assertEquals("https", url.scheme)
        assertEquals("/v1/search/mv", url.encodedPath)
        assertEquals(expectedMid, url.queryParameter("mid"))
        assertEquals(expectedMid, request.header("mid"))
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
        val expectedFields = setOf(
            "dfid", "mid", "uuid", "appid", "clientver", "clienttime",
            "albumhide", "iscorrection", "keyword", "nocollect", "page",
            "pagesize", "platform",
        )
        assertEquals(expectedFields + "signature", url.queryParameterNames)
        val sent = expectedFields.associateWith { requireNotNull(url.queryParameter(it)) }
        val canonical = sent.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val independentlySigned = hex(md5("$salt$canonical$salt"))
        assertEquals(independentlySigned, url.queryParameter("signature"))
        assertEquals("3116", sent["appid"])
        assertEquals("11440", sent["clientver"])
        assertEquals("1", sent["page"])
        assertEquals("30", sent["pagesize"])
        for (forbidden in listOf("token", "userid", "cookie", "authorization")) {
            assertFalse(url.queryParameterNames.contains(forbidden))
        }
        assertNull(request.header("Cookie"))
        assertNull(request.header("Authorization"))
    }

    @Test fun realNoArgumentDefaultGeneratesFreshSyntheticMidAndRejectsBorrowedCredentials() {
        val first = KugouLiteVideoSearchRequestFactory().create("a")
        val second = KugouLiteVideoSearchRequestFactory().create("a")
        val firstMid = requireNotNull(first.url.queryParameter("mid"))
        assertTrue(firstMid.matches(Regex("[0-9]{15,42}")))
        assertNotEquals(firstMid, second.url.queryParameter("mid"))
        assertEquals(firstMid, first.header("mid"))
        val safe = KugouAnonymousContext(mid = expectedMid)
        for (bad in listOf(
            safe.copy(userId = "42"), safe.copy(dfid = "registered"),
            safe.copy(uuid = "registered"),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                KugouLiteVideoSearchRequestFactory(context = bad)
            }
        }
    }

    private fun md5(input: String): ByteArray =
        MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
