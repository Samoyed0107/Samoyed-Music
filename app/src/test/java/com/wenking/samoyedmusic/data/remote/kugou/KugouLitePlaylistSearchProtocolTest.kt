package com.wenking.samoyedmusic.data.remote.kugou

import org.junit.Assert.*
import org.junit.Test

class KugouLitePlaylistSearchProtocolTest {
    private val context = KugouAnonymousContext(mid = "12345678901234567890")
    private val factory = KugouLitePlaylistSearchRequestFactory(context) { 1791517700L }

    @Test fun acceptedFirstPageWireAndSignature() {
        val request = factory.create("周杰伦")
        val url = request.url
        assertEquals("GET", request.method)
        assertEquals("gateway.kugou.com", url.host)
        assertEquals("/v1/search/special", url.encodedPath)
        assertEquals("complexsearch.kugou.com", request.header("x-router"))
        assertEquals("11440", url.queryParameter("clientver"))
        assertEquals("3116", url.queryParameter("appid"))
        assertEquals("1", url.queryParameter("page"))
        assertEquals("30", url.queryParameter("pagesize"))
        assertEquals("周杰伦", url.queryParameter("keyword"))
        assertEquals("-", url.queryParameter("uuid"))
        assertNull(url.queryParameter("token"))
        assertNull(url.queryParameter("userid"))
        assertNull(url.queryParameter("topicfull"))
        assertNull(url.queryParameter("sorttype"))
        assertEquals("5d816a0", request.header("kg-thash"))
        assertEquals("B9EDA08A64250DEFFBCADDEE00F8F25F", request.header("kg-rf"))
        val fields = url.queryParameterNames - "signature"
        assertEquals(setOf("dfid", "mid", "uuid", "appid", "clientver", "clienttime",
            "albumhide", "iscorrection", "keyword", "nocollect", "page",
            "pagesize", "platform"), fields)
        val params = fields.associateWith { name -> requireNotNull(url.queryParameter(name)) }
        assertEquals(KugouSigningProfile.LITE_ANDROID.sign(params), url.queryParameter("signature"))
        assertNotEquals(factory.create("Different").url.queryParameter("signature"),
            url.queryParameter("signature"))
    }

    @Test fun rejectsBorrowedDeviceAndAccount() {
        assertThrows(IllegalArgumentException::class.java) {
            KugouLitePlaylistSearchRequestFactory(context.copy(userId = "1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLitePlaylistSearchRequestFactory(context.copy(dfid = "borrowed"))
        }
        assertThrows(IllegalArgumentException::class.java) { factory.create("  ") }
    }
}
