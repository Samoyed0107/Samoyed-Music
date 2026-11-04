package com.wenking.samoyedmusic.feature.account.write

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.AccountWriteRenameContext
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRequestFactory
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteResponseParser
import com.wenking.samoyedmusic.feature.account.write.remote.KugouWriteResponseResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAccountRenameProtocolTest {
    @Test
    fun renameV4LogicalRequest_isExactFullPreservationBody_andUsesTotalVersion() {
        val request = KugouAccountWriteRequestFactory().renamePlaylist(
            AccountWriteRenameContext(
                providerListId = 3003,
                totalVersion = 43,
                providerType = 0,
                newName = "Name B",
                sort = 7,
                tags = "经典,流行",
                intro = "  keep whitespace  ",
                isPrivate = true,
                isMutual = false,
            ),
        )

        assertEquals(KugouBackend.STANDARD, request.backend)
        assertEquals(ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE, request.purpose)
        assertEquals(ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT, request.endpoint)
        assertEquals("POST", request.method)
        assertTrue(request.query.isEmpty())

        val body = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
        assertEquals(
            setOf(
                "total_ver", "listid", "type", "name", "sort",
                "is_pri", "is_mutual", "support_pub", "tags", "intro",
            ),
            body.keySet(),
        )
        assertEquals(43L, body["total_ver"].asLong)
        assertEquals(3003, body["listid"].asInt)
        assertEquals(0, body["type"].asInt)
        assertEquals("Name B", body["name"].asString)
        assertEquals(7, body["sort"].asInt)
        assertTrue(body["is_pri"].asJsonPrimitive.isBoolean)
        assertTrue(body["is_pri"].asBoolean)
        assertTrue(body["is_mutual"].asJsonPrimitive.isBoolean)
        assertFalse(body["is_mutual"].asBoolean)
        assertEquals(1, body["support_pub"].asInt)
        assertEquals("经典,流行", body["tags"].asString)
        assertEquals("  keep whitespace  ", body["intro"].asString)
        assertFalse(body.has("list_ver"))
        assertFalse(body.has("pic"))
        assertFalse(body.has("list_create_gid"))
        assertFalse(body.has("userid"))
        assertFalse(body.has("token"))
    }

    @Test
    fun renameV4Response_distinguishesAcceptedExplicitRejectAndUnknownAcknowledgement() {
        val parser = KugouAccountWriteResponseParser()

        assertTrue(
            parser.parseRenameV4(
                AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1}}}"""),
            ) is KugouWriteResponseResult.Accepted,
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseRenameV4(
                AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":0}}}"""),
            ),
        )
        listOf(
            AuthenticatedResponse(200, """{"status":1,"data":{}}"""),
            AuthenticatedResponse(200, "{}"),
            AuthenticatedResponse(200, "not-json"),
            AuthenticatedResponse(503, ""),
            AuthenticatedResponse(200, """{"status":[0]}"""),
            AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":[0]}}}"""),
            AuthenticatedResponse(200, """{"status":0.9}"""),
            AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":0.9}}}"""),
            AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":4294967296}}}"""),
            AuthenticatedResponse(503, """{"status":[0]}"""),
            AuthenticatedResponse(200, """{"status":true}"""),
            AuthenticatedResponse(200, """{"status":"0"}"""),
            AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":[]}}}"""),
            AuthenticatedResponse(200, """{"status":2147483648}"""),
            AuthenticatedResponse(200, """{"status":-2147483649}"""),
            AuthenticatedResponse(200, """{"status":null}"""),
            AuthenticatedResponse(200, """{"data":{"info":{"code":0}}}"""),
        ).forEach { response ->
            assertFalse(parser.parseRenameV4(response) is KugouWriteResponseResult.Rejected)
        }
    }
}
