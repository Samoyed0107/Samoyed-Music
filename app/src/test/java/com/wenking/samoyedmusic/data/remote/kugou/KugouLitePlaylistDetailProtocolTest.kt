package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

class KugouLitePlaylistDetailProtocolTest {
    private val context = LitePlaylistDetailContext(
        "MID_R5_TEST", "UUID_R5_TEST", "DFID_R5_TEST",
        "Android11-1070-0-201-0-PlaylistInfoNewProtocol", false,
    )

    @Test fun originalD1AndD2BytesSignaturesAndSlashArePreserved() {
        listOf(
            Triple(null, "32915a400ac30f6bed92454a70e991cb57836e845993caa67863e95cb8ad9085", "28b3eafbd49a932cf1b195ca1f85562d"),
            Triple("collection_3_2132029040_287_0", "d569b8719be12e5ff6306e0ab3b7d0ab063c1c55b26ce73deb20b06e79d532a3", "be714bf6e36fe6f907b2703b9a246875"),
        ).forEach { (gid, hash, signature) ->
            val request = KugouLitePlaylistDetailRequestFactory { 1700000000L }
                .create(LitePlaylistDetailTarget(6409645, gid), context)
            val bytes = Buffer().also { request.body!!.writeTo(it) }.readByteArray()
            assertEquals("POST", request.method)
            assertEquals("pubsongs.kugou.com", request.url.host)
            assertEquals("/v1/get_list_info/", request.url.encodedPath)
            assertEquals(hash, MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) })
            assertEquals(signature, request.url.queryParameter("signature"))
            assertEquals(listOf("dfid", "signature", "appid", "mid", "clientver", "clienttime", "uuid"), request.url.queryParameterNames.toList())
            assertEquals("1000", request.url.queryParameter("appid"))
            assertEquals("5290", request.url.queryParameter("clientver"))
            assertEquals("application/json;charset=utf-8", request.body!!.contentType().toString())
            assertEquals("gzip, deflate", request.header("Accept-Encoding"))
            assertEquals(context.userAgent, request.header("User-Agent"))
            assertEquals("0", request.header("KG-RFB"))
            assertNull(request.header("x-router"))
            assertNull(request.header("KG-DEVID"))
            assertNull(request.header("Cookie"))
        }
    }

    @Test fun ownedFirstInstallIdentityIsDerivedAndPrivacyDenialFailsClosed() {
        val first = LitePlaylistDetailContext.fromOwnedFirstInstall("0123456789abcdef", true, true, context.userAgent, false)!!
        assertEquals(java.math.BigInteger(1, md5Bytes(md5Hex("0123456789abcdef"))).toString(), first.mid)
        assertEquals("-", first.uuid)
        assertEquals("-", first.dfid)
        assertNull(LitePlaylistDetailContext.fromOwnedFirstInstall("0123456789abcdef", false, true, context.userAgent, false))
        assertNull(LitePlaylistDetailContext.fromOwnedFirstInstall("0123456789abcdef", true, false, context.userAgent, false))
        for (id in listOf(null, "", "9774d56d682e549c", "short", "not-an-android-id"))
            assertNull(LitePlaylistDetailContext.fromOwnedFirstInstall(id, true, true, context.userAgent, false))
        assertFalse(first.toString().contains(first.mid))
        assertFalse(context.toString().contains("MID_R5_TEST"))
    }

    @Test fun runtimeOverrideAndQueryEncodingAreAppliedToExactSentBody() {
        val ctx = LitePlaylistDetailContext("a+b /酷狗", "u+ /", "d%", context.userAgent, true, "runtime-key")
        val request = KugouLitePlaylistDetailRequestFactory { 1700000001L }.create(LitePlaylistDetailTarget(42), ctx)
        val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        val params = request.url.queryParameterNames.filter { it != "signature" }.associateWith { request.url.queryParameter(it)!! }
        val canonical = params.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        assertEquals(md5Hex("runtime-key" + canonical + body + "runtime-key"), request.url.queryParameter("signature"))
        assertTrue(request.url.encodedQuery!!.contains("mid=a%2Bb%20%2F%E9%85%B7%E7%8B%97"))
        assertEquals("1", request.header("KG-RFB"))
    }

    @Test fun invalidRolesAndNonLoopbackOverridesAreRejected() {
        for (id in listOf("0", "-1", "01", "2147483648", "srid:0", "collection_3_1_1_0"))
            assertNull(LitePlaylistDetailTarget.fromSearchId("lite-public-search-specialid:$id"))
        assertNull(LitePlaylistDetailTarget.fromSearchId("remote_kugou_playlist_NDI"))
        assertEquals(42, LitePlaylistDetailTarget.fromSearchId("lite-public-search-specialid:42")!!.specialId)
        assertTrue(runCatching { LitePlaylistDetailTarget(0) }.isFailure)
        assertTrue(runCatching { LitePlaylistDetailTarget(42, "garbage") }.isFailure)
        assertTrue(runCatching { KugouLitePlaylistDetailRequestFactory(endpoint = "https://example.com/v1/get_list_info/".toHttpUrl()) }.isFailure)
    }
}
