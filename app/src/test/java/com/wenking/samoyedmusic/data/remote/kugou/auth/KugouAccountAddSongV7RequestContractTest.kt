package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.write.AccountWriteFailure
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.remote.AccountWriteDestinationContext
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAddSongV7WireDecoder
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRequestFactory
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteResponseParser
import com.wenking.samoyedmusic.feature.account.write.remote.KugouWriteResponseResult
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAccountAddSongV7RequestContractTest {
    private val factory = KugouAccountWriteRequestFactory()
    private val policy = KugouAccountAddSongsAuthenticatedPolicy { 1_700_000_000L }
    private val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "fixture-token", credentialVersion = 7)
    private val device = InstallDeviceIdentity("install", "seed", "fixture-mid", "fixture-uuid", "android", "fixture-dfid")

    @Test
    fun v7UsesStandard20809ProfileAndOnlyTheProvenQueryFields() {
        val provider = prepare()
        assertEquals("POST", provider.method)
        assertEquals("https://gateway.kugou.com/cloudlist.service/v7/add_song", provider.url.toString().substringBefore('?'))
        assertEquals(setOf("appid", "clientver", "clienttime", "mid", "uuid", "dfid", "signature"), provider.url.queryParameterNames)
        assertEquals("1005", provider.url.queryParameter("appid"))
        assertEquals("20809", provider.url.queryParameter("clientver"))
        assertEquals("1700000000", provider.url.queryParameter("clienttime"))
        assertEquals("fixture-mid", provider.url.queryParameter("mid"))
        assertEquals("fixture-uuid", provider.url.queryParameter("uuid"))
        assertEquals("fixture-dfid", provider.url.queryParameter("dfid"))
        listOf("last_area", "last_time", "userid", "token", "accesskey", "key").forEach {
            assertNull(provider.url.queryParameter(it))
        }
    }

    @Test
    fun listIdIsAnIntJsonNumberIncludingItsExactRangeBoundaries() {
        listOf("3003" to 3003, "2147483647" to Int.MAX_VALUE, "-2147483648" to Int.MIN_VALUE).forEach { (id, expected) ->
            val body = json(factory.addSong(destination(id), song(), -1.0).body!!)
            assertTrue(body["listid"].asJsonPrimitive.isNumber)
            assertEquals(expected, body["listid"].asInt)
        }
    }

    @Test
    fun invalidListIdsFailBeforeProducingALogicalNetworkRequest() {
        listOf("", " ", "not-a-provider-number", "2147483648", "-2147483649").forEach { id ->
            assertIllegalArgument(id) { factory.addSong(destination(id), song(), -1.0) }
        }
    }

    @Test
    fun mixSongIdIsAPositiveLongJsonNumberWithoutNarrowing() {
        listOf("123" to 123L, "2147483648" to 2_147_483_648L, "9223372036854775807" to Long.MAX_VALUE).forEach { (id, expected) ->
            val item = json(factory.addSong(destination(), song(id), -1.0).body!!)["data"].asJsonArray.single().asJsonObject
            assertTrue(item["mixsongid"].asJsonPrimitive.isNumber)
            assertEquals(expected, item["mixsongid"].asLong)
        }
    }

    @Test
    fun invalidCanonicalMixSongIdsFailWithoutAnyFallbackIdentity() {
        listOf("", " ", "not-a-provider-number", "9223372036854775808", "-9223372036854775809", "0", "-1").forEach { id ->
            assertIllegalArgument(id) { factory.addSong(destination(), song(id), -1.0) }
        }
    }

    @Test
    fun authenticatedBodyHasOfficialTopLevelOrderScalarTypesUnitsAndOmissions() {
        val body = json(prepare().bodyText())
        assertEquals(listOf("userid", "token", "listid", "list_ver", "type", "scene", "mode", "slow_upload", "data"), body.keySet().toList())
        mapOf("userid" to 42L, "listid" to 3003L, "list_ver" to 7L, "type" to 1L, "mode" to 1L, "slow_upload" to 1L).forEach { (key, value) ->
            assertTrue("$key must be a JSON number", body[key].asJsonPrimitive.isNumber)
            assertEquals(value, body[key].asLong)
        }
        assertTrue(body["token"].asJsonPrimitive.isString)
        assertEquals("fixture-token", body["token"].asString)
        assertTrue(body["scene"].asJsonPrimitive.isString)
        assertEquals("false;null", body["scene"].asString)
        assertTrue(body["data"].isJsonArray)
        val item = body["data"].asJsonArray.single().asJsonObject
        assertEquals(setOf("name", "mixsongid", "hash", "size", "fsort", "timelen", "bitrate"), item.keySet())
        assertTrue(item["name"].asJsonPrimitive.isString)
        assertEquals("Example", item["name"].asString)
        assertTrue(item["hash"].asJsonPrimitive.isString)
        assertEquals("abcdef0123", item["hash"].asString)
        mapOf("mixsongid" to 123L, "size" to 4567890L, "timelen" to 180000L, "bitrate" to 320L).forEach { (key, value) ->
            assertTrue("$key must be a JSON number", item[key].asJsonPrimitive.isNumber)
            assertEquals(value, item[key].asLong)
        }
        assertTrue(item["fsort"].asJsonPrimitive.isNumber)
        assertEquals(-1.0, item["fsort"].asDouble, 0.0)
        listOf("album_id", "mcloud", "star", "extid", "from_userid", "last_area", "last_time", "accesskey", "key", "p").forEach {
            assertFalse(body.has(it))
            assertFalse(item.has(it))
        }
    }

    @Test
    fun signatureUsesExactFinalAuthenticatedUtf8BodyWithBothNumericIdentities() {
        val provider = prepare()
        val wire = provider.bodyText()
        val unsigned = provider.url.queryParameterNames.filterNot { it == "signature" }
            .associateWith { provider.url.queryParameter(it)!! }
        val signature = provider.url.queryParameter("signature")
        assertEquals(standardAndroidSignature(unsigned, wire), signature)
        assertNotEquals(standardAndroidSignature(unsigned, wire.replace("\"listid\":3003", "\"listid\":\"3003\"")), signature)
        assertNotEquals(standardAndroidSignature(unsigned, wire.replace("\"mixsongid\":123", "\"mixsongid\":\"123\"")), signature)
        assertNotEquals(standardAndroidSignature(unsigned, wire.replace("\"userid\":42,\"token\":\"fixture-token\",", "")), signature)
        assertNotEquals(standardAndroidSignature(unsigned + ("clientver" to "20489"), wire), signature)
        val bytes = Buffer().also { provider.body!!.writeTo(it) }.readByteArray()
        assertArrayEquals(wire.toByteArray(Charsets.UTF_8), bytes)
    }

    @Test
    fun signatureMatchesIndependentStandardMd5FixtureAndPreservesSuppliedItemOrder() {
        // Item order is deliberately different from the factory; HashMap order is not a contract.
        val semanticBody = """{"listid":3003,"list_ver":7,"type":1,"scene":"false;null","mode":1,"slow_upload":1,"data":[{"bitrate":320,"timelen":180000,"fsort":-1.0,"size":4567890,"hash":"abcdef0123","mixsongid":123,"name":"Example"}]}"""
        val logical = factory.addSong(destination(), song(), -1.0).copy(body = semanticBody)
        val provider = policy.prepare(logical, credential, device).request
        val expectedBody = """{"userid":42,"token":"fixture-token","listid":3003,"list_ver":7,"type":1,"scene":"false;null","mode":1,"slow_upload":1,"data":[{"bitrate":320,"timelen":180000,"fsort":-1.0,"size":4567890,"hash":"abcdef0123","mixsongid":123,"name":"Example"}]}"""
        assertEquals(expectedBody, provider.bodyText())
        assertEquals("d4eea704ba1bd0818c5bd3b809a8cd5d", provider.url.queryParameter("signature"))
    }

    @Test
    fun hashLowercaseIsV7AddScopedAndDoesNotMutateTheSourceSong() {
        val input = song().copy(providerHash = "ABCDEF0123")
        val item = json(factory.addSong(destination(), input, -1.0).body!!)["data"].asJsonArray.single().asJsonObject
        assertEquals("abcdef0123", item["hash"].asString)
        assertEquals("ABCDEF0123", input.providerHash)
    }

    @Test
    fun hashM4aNormalizationUsesOnlyTheExactOfficialHashCondition() {
        listOf("ABCDEF.M4A" to "abcdef", "ABC.M4A.DEF.M4A" to "abc.def", "ABC.M4A.DEF" to "abc.m4a.def").forEach { (hash, expected) ->
            val input = song().copy(providerHash = hash)
            val item = json(factory.addSong(destination(), input, -1.0).body!!)["data"].asJsonArray.single().asJsonObject
            assertEquals(expected, item["hash"].asString)
            assertEquals(hash, input.providerHash)
        }
    }

    @Test
    fun policyRejectsNonNumericOrOutOfRangeLogicalIdsBeforeWirePreparation() {
        val logical = factory.addSong(destination(), song(), -1.0)
        listOf(
            "\"listid\":3003" to "\"listid\":\"3003\"",
            "\"listid\":3003" to "\"listid\":2147483648",
            "\"mixsongid\":123" to "\"mixsongid\":\"123\"",
            "\"mixsongid\":123" to "\"mixsongid\":9223372036854775808",
            "\"mixsongid\":123" to "\"mixsongid\":0",
        ).forEach { (from, to) ->
            // Use a literal numeric fixture so this test exercises policy validation even in RED.
            val numericBody = logical.body!!.replace("\"listid\":\"3003\"", "\"listid\":3003")
                .replace("\"mixsongid\":\"123\"", "\"mixsongid\":123")
            assertTrue("fixture mutation must change the body", numericBody != numericBody.replace(from, to))
            val error = runCatching { policy.prepare(logical.copy(body = numericBody.replace(from, to)), credential, device) }.exceptionOrNull()
            assertTrue("$to must fail before wire preparation", error is UnacceptedAuthProviderWireException)
        }
    }

    @Test
    fun http200ProtobufStatusZeroError20010RemainsRejected() {
        // field 1 status=0; field 2 error_code=20010 (varint aa 9c 01).
        val response = AuthenticatedResponse(200, "binary", byteArrayOf(0x08, 0x00, 0x10, 0xaa.toByte(), 0x9c.toByte(), 0x01))
        val decoded = KugouAddSongV7WireDecoder.decode(response.bodyBytes!!)
        assertEquals(0L, decoded.status)
        assertEquals(20010L, decoded.errorCode)
        assertEquals(KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure), KugouAccountWriteResponseParser().parseAddSongV7(response))
    }

    private fun prepare(): Request = policy.prepare(factory.addSong(destination(), song(), -1.0), credential, device).request
    private fun destination(id: String = "3003") = AccountWriteDestinationContext(id, 7, 1)
    private fun song(id: String = "123") = AccountWriteSong(
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id),
        "ABCDEF0123", "Example", 180000L, 4567890L, 320000,
    )
    private fun json(body: String) = JsonParser.parseString(body).asJsonObject
    private fun Request.bodyText() = Buffer().also { body!!.writeTo(it) }.readUtf8()
    private fun assertIllegalArgument(input: String, action: () -> Unit) {
        assertTrue("invalid native id '$input' must fail closed", runCatching(action).exceptionOrNull() is IllegalArgumentException)
    }
}
