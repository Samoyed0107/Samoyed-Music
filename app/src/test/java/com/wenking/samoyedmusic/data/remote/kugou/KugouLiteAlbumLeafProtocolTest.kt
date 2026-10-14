package com.wenking.samoyedmusic.data.remote.kugou

import java.io.IOException
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KugouLiteAlbumLeafProtocolTest {
    private val context = LiteAlbumQualifiedContext("SYNTHETIC_LITE_MID_NO_DEVICE", "SYNTHETIC_LITE_DFID_NO_REGISTRATION")
    private val factory = KugouLiteAlbumLeafRequestFactory(context, { 1789000000L })
    private val id = LiteAlbumId.of(987654321L)
    private fun Request.bodyText(): String = Buffer().also { requireNotNull(body).writeTo(it) }.readUtf8()

    @Test fun originalDetailWire() {
        val request = factory.detail(id)
        assertEquals("POST", request.method)
        assertEquals("/kmr/v2/albums", request.url.encodedPath)
        assertEquals("{\"data\":[{\"album_id\":987654321}],\"is_buy\":0,\"fields\":\"" +
            LiteAlbumLeafWire.FIELDS + "\"}", request.bodyText())
        assertEquals("34f6628ca7aafeeb04b8e1c1254c7b28", request.url.queryParameter("signature"))
        assertCommon(request)
    }

    @Test fun originalSongListWire() {
        val request = factory.songs(id)
        assertEquals("/v1/album_audio/lite", request.url.encodedPath)
        assertEquals("{\"album_id\":987654321,\"is_buy\":\"\",\"page\":1,\"pagesize\":30}", request.bodyText())
        assertEquals("5bc581b898a0eaefaf766a8e1e0392ab", request.url.queryParameter("signature"))
        assertCommon(request)
        assertTrue(factory.songs(id, 2, 31).bodyText().endsWith("\"page\":2,\"pagesize\":31}"))
    }

    @Test fun failClosedValidation() {
        rejects { LiteAlbumId.of(0L) }
        rejects { LiteAlbumId.of(-1L) }
        for (bad in listOf("", "-", "undefined", "with spaces")) {
            rejects { LiteAlbumQualifiedContext(bad, "valid") }
            rejects { LiteAlbumQualifiedContext("valid", bad) }
        }
        rejects { LiteAlbumQualifiedContext("mid", "dfid", "borrowed") }
        for (bad in listOf(-1, 0, Int.MIN_VALUE)) {
            rejects { factory.songs(id, page = bad) }
            rejects { factory.songs(id, pageSize = bad) }
        }
        rejects { factory.songs(id, pageSize = 101) }
        rejects { KugouLiteAlbumLeafRequestFactory(context, { -1L }).detail(id) }
    }

    @Test fun acceptedAnonymousRuntimeContextUsesSourceFallbackWithoutBorrowedDeviceIdentity() {
        val anonymous = newKugouLiteAlbumAnonymousContext("fixed-album-runtime-guid")
        assertTrue(anonymous.mid.matches(Regex("[0-9]+")))
        assertEquals("-", anonymous.dfid)
        assertEquals("-", anonymous.uuid)
        val request = KugouLiteAlbumLeafRequestFactory(anonymous, { 1789000000L }).detail(id)
        assertEquals(anonymous.mid, request.header("mid"))
        assertEquals("-", request.header("dfid"))
        assertEquals("-", request.url.queryParameter("uuid"))
    }

    @Test fun failClosedTransportAndUnknownProviderResponse() {
        var calls = 0
        val transport = LiteAlbumTransport {
            calls++
            LiteAlbumTransportResponse(200, "{\"status\":1,\"data\":{}}")
        }
        val request = factory.detail(id)
        assertTrue(KugouLiteAlbumLeafReader(transport).execute(request) is LiteAlbumReadState.ValidationUnavailable)
        assertEquals(0, calls)
        assertEquals(LiteAlbumReadState.ResponseSchemaUnknown,
            KugouLiteAlbumLeafReader(transport, { true }).execute(request))
        assertEquals(1, calls)
        assertEquals(LiteAlbumReadState.ProviderRejected(403),
            KugouLiteAlbumLeafReader(LiteAlbumTransport { LiteAlbumTransportResponse(403, null) }, { true })
                .execute(request))
        assertTrue(KugouLiteAlbumLeafReader(LiteAlbumTransport { throw IOException("synthetic") }, { true })
            .execute(request) is LiteAlbumReadState.TransportFailure)
    }

    private fun assertCommon(request: Request) {
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11440", request.url.queryParameter("clientver"))
        assertEquals("1789000000", request.url.queryParameter("clienttime"))
        assertEquals(context.mid, request.header("mid"))
        assertEquals(context.dfid, request.header("dfid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("openapi.kugou.com", request.header("x-router"))
        assertEquals("255", request.header("kg-tid"))
        assertEquals("application/json", request.header("Content-Type"))
        assertTrue("userid" !in request.url.queryParameterNames)
        assertTrue("token" !in request.url.queryParameterNames)
    }

    private fun rejects(action: () -> Unit) {
        try { action(); fail("Expected validation failure") } catch (_: IllegalArgumentException) {}
    }
}
