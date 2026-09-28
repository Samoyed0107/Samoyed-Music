package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAccountMembershipV5RequestContractTest {
    @Test
    fun membership_uses20829SignatureAndRawResponseBytes() {
        val request = AuthenticatedRequest(
            purpose = AuthenticatedRequestPurpose("account-read"),
            endpoint = "/cloudlist.service/v5/get_list_all_file",
            method = "POST",
            body = "{\"listid\":\"list\",\"type\":1,\"page\":1,\"pagesize\":300,\"area_code\":1}",
        )
        val prepared = KugouAccountReadAuthenticatedPolicy { 1_700_000_000L }.prepare(
            request,
            AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "token", credentialVersion = 1),
            InstallDeviceIdentity("install", "seed", "mid", "uuid", "android", "dfid"),
        )
        val url = prepared.request.url
        assertEquals("https", url.scheme)
        assertEquals("gateway.kugou.com", url.host)
        assertEquals("/cloudlist.service/v5/get_list_all_file", url.encodedPath)
        assertEquals("1005", url.queryParameter("appid"))
        assertEquals("20829", url.queryParameter("clientver"))
        assertEquals("1700000000", url.queryParameter("clienttime"))
        assertEquals("mid", url.queryParameter("mid"))
        assertEquals("uuid", url.queryParameter("uuid"))
        assertEquals("dfid", url.queryParameter("dfid"))
        assertFalse(url.queryParameterNames.contains("plat"))
        assertEquals("2263abb332909d74cb96c0bd6b726072", url.queryParameter("signature"))
        val body = JsonParser.parseString(prepared.request.body!!.let { buffer ->
            okio.Buffer().also { buffer.writeTo(it) }.readUtf8()
        }).asJsonObject
        assertEquals("42", body["userid"].asString)
        assertEquals("token", body["token"].asString)
        assertEquals(1, body["type"].asInt)
        assertEquals(300, body["pagesize"].asInt)
        assertFalse(body.has("ppage_id"))
        val raw = byteArrayOf(0x08, 0x01)
        assertTrue(prepared.responseBodyBytesTransformer(KugouAuthHttpResponse(200, "not-json", raw)).contentEquals(raw))
        assertNull(prepared.responseBodyBytesTransformer(KugouAuthHttpResponse(200, "{\"status\":1}")))
    }
}
