package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class KugouLitePlaylistMembershipProtocolTest {
    private val context = LitePlaylistMembershipWireContext("MID_R5_TEST", "DFID_R5_TEST", "KG_DEVID_R5_TEST")

    @Test fun acceptedR5M1M2SignaturesOrderingAndHeaderMap() {
        for ((offset, sig) in listOf(
            0 to "366cc0f1fdba05472c86ca0389f45cb4",
            100 to "484711d1470b57b0436b9c6725497e4e",
        )) {
            val request = KugouLitePlaylistMembershipRequestFactory(clockMillis = { 1700000000123L })
                .create(LitePlaylistDetailTarget(6409645), offset, context)
            assertEquals("GET", request.method)
            assertEquals("/pubsongs/v2/get_other_list_file_nofilt", request.url.encodedPath)
            assertEquals("gateway.kugou.com", request.url.host)
            assertEquals(sig, request.url.queryParameter("signature"))
            assertEquals(
                listOf("specialid", "need_sort", "module", "signature", "clientver",
                    "pagesize", "need_rd", "userid", "mode", "type", "area_code", "begin_idx", "appid"),
                request.url.queryParameterNames.toList(),
            )
            assertEquals(offset.toString(), request.url.queryParameter("begin_idx"))
            assertEquals("0", request.url.queryParameter("type"))
            assertEquals("1000", request.url.queryParameter("appid"))
            assertEquals("5290", request.url.queryParameter("clientver"))
            assertEquals("DFID_R5_TEST", request.header("dfid"))
            assertEquals("KG_DEVID_R5_TEST", request.header("KG-DEVID"))
            assertEquals("MID_R5_TEST", request.header("mid"))
            assertEquals("1700000000", request.header("clienttime"))
            assertEquals("1700000000123", request.header("KG-CLIENTTIMEMS"))
            assertNull(request.url.queryParameter("global_collection_id"))
            assertNull(request.url.queryParameter("listid"))
            assertNull(request.url.queryParameter("plat"))
        }
    }

    @Test fun invalidIdentityOffsetsAndEndpointsRejectBeforeDispatch() {
        assertTrue(runCatching { LitePlaylistMembershipWireContext("", "-", "device") }.isFailure)
        assertTrue(runCatching { LitePlaylistMembershipWireContext("mid", "-", "") }.isFailure)
        val factory = KugouLitePlaylistMembershipRequestFactory(clockMillis = { 1700000000123L })
        for (offset in listOf(-1, 1, 99, 101, 10100)) {
            assertTrue(runCatching { factory.create(LitePlaylistDetailTarget(6409645), offset, context) }.isFailure)
        }
        assertTrue(runCatching {
            KugouLitePlaylistMembershipRequestFactory("https://example.com/pubsongs/v2/get_other_list_file_nofilt".toHttpUrl())
        }.isFailure)
    }
}
