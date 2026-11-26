package com.wenking.samoyedmusic.feature.account.write.remote

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSongProvenance
import com.wenking.samoyedmusic.feature.account.write.AccountWriteFailure
import com.wenking.samoyedmusic.feature.account.write.CreatePlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.CollectAlbumCommand
import com.wenking.samoyedmusic.feature.account.write.SavePlaylistCommand
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAccountWriteProtocolTest {
    @Test fun albumUncollectCannotIgnoreConflictingProviderError() {
        assertTrue(KugouAccountWriteResponseParser().parseAlbumUncollect(AuthenticatedResponse(200,
            """{"status":1,"code":0,"error_code":9}""")) is KugouWriteResponseResult.Rejected)
    }

    @Test fun albumAckIgnoresOptionalCountersButHonorsResourceRejects() {
        val parser = KugouAccountWriteResponseParser()
        assertEquals(KugouWriteResponseResult.Accepted(), parser.parseAlbumCollect(AuthenticatedResponse(200,
            """{"status":1,"data":{"info":{"code":1}}}""")))
        assertTrue(parser.parseAlbumCollect(AuthenticatedResponse(200,
            """{"status":1,"data":{"info":{"code":0,"listid":9001}}}""")) is KugouWriteResponseResult.Rejected)
        assertTrue(parser.parseAlbumUncollect(AuthenticatedResponse(200,
            """{"status":1,"code":0,"data":{"info":[{"listid":9001,"code":0}]}}""")) is KugouWriteResponseResult.Rejected)
        assertEquals(KugouWriteResponseResult.Accepted(), parser.parseAlbumUncollect(AuthenticatedResponse(200,
            """{"status":1,"code":0}""")))
    }

    @Test fun playlistSaveCannotIgnoreMalformedOrConflictingTopLevelCodes() {
        val parser = KugouAccountWriteResponseParser()
        for (fields in listOf("\"code\":\"bad\"", "\"code\":0,\"error_code\":42")) {
            assertTrue(parser.parsePlaylistSave(AuthenticatedResponse(200,
                """{"status":1,$fields,"data":{"info":{"code":1,"listid":9001}}}"""))
                !is KugouWriteResponseResult.Accepted)
        }
    }

    @Test fun playlistNativeSuccessDoesNotRequireOptionalTopLevelCode() {
        val parser = KugouAccountWriteResponseParser()
        assertEquals(KugouWriteResponseResult.Accepted("9001"), parser.parsePlaylistSave(
            AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1,"listid":9001}}}""")))
        assertTrue(parser.parsePlaylistSave(AuthenticatedResponse(200,
            """{"status":1,"code":42,"data":{"info":{"code":1,"listid":9001}}}"""))
            is KugouWriteResponseResult.Rejected)
    }

    @Test fun playlistSaveAckCanOmitAssignedIdButCannotInventOneOrAcceptMalformedSuccess() {
        val parser = KugouAccountWriteResponseParser()
        assertEquals(KugouWriteResponseResult.Accepted(),
            parser.parsePlaylistSave(AuthenticatedResponse(200, """{"status":1,"code":0}""")))
        assertEquals(KugouWriteResponseResult.Accepted(),
            parser.parsePlaylistSave(AuthenticatedResponse(200, """{"status":1,"code":0,"data":{"listid":9001}}""")))
        assertEquals(KugouWriteResponseResult.Accepted("9001"),
            parser.parsePlaylistSave(AuthenticatedResponse(200,
                """{"status":1,"code":0,"data":{"info":{"code":1,"listid":9001}}}""")))
        assertEquals(KugouWriteResponseResult.UnknownAcknowledgement,
            parser.parsePlaylistSave(AuthenticatedResponse(200, """{"status":1,"code":0,"listid":0}""")))
        assertTrue(parser.parsePlaylistSave(AuthenticatedResponse(200,
            """{"status":0,"code":42}""")) is KugouWriteResponseResult.Rejected)
        assertTrue(parser.parsePlaylistSave(AuthenticatedResponse(200,
            """{"status":1}""")) !is KugouWriteResponseResult.Accepted)
        assertTrue(parser.parsePlaylistSave(AuthenticatedResponse(200,
            """{"status":1.5,"code":0}""")) !is KugouWriteResponseResult.Accepted)
        assertTrue(parser.parsePlaylistSave(AuthenticatedResponse(200,
            """{"status":1,"code":0,"data":{"info":{"code":0,"listid":9001}}}""")) is KugouWriteResponseResult.Rejected)
        assertEquals(KugouWriteResponseResult.UnknownAcknowledgement,
            parser.parsePlaylistSave(AuthenticatedResponse(200,
                """{"status":1,"code":0,"listid":9001,"data":{"info":{"code":1,"listid":9002}}}""")))
    }

    @Test fun standardPlaylistSaveCarriesStructuredSourceOwnerAndListId() {
        val request = KugouAccountWriteRequestFactory().savePlaylist(SavePlaylistCommand(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist,
                "collection_3_99_1234_0"), "Public", 0))
        val payload = JsonParser.parseString(request.body).asJsonObject
        assertEquals(99L, payload["list_create_userid"].asLong)
        assertEquals(1234L, payload["list_create_listid"].asLong)
        assertEquals("collection_3_99_1234_0", payload["list_create_gid"].asString)
    }

    @Test
    fun logicalRequests_useFourNarrowPurposesExactStandardEndpointsAndNoCredentials() {
        val factory = KugouAccountWriteRequestFactory()
        val create = factory.createPlaylist(CreatePlaylistCommand("Road", providerPrivateFlag = 1))
        val save = factory.savePlaylist(SavePlaylistCommand(playlist("global-9"), "Public List", providerPrivateFlag = 0))
        val delete = factory.deletePlaylist(AccountWriteDeleteContext(3003L, totalVersion = 43L, providerType = 0))
        val unsave = factory.unsavePlaylist(AccountWriteDeleteContext(8008L, totalVersion = 44L, providerType = 1))
        val destination = AccountWriteDestinationContext("3003", providerListVersion = 17, providerType = 3)
        val add = factory.addSong(destination, song("123", "hash-1"), providerFsort = 12.5)
        val remove = factory.deleteSongs(destination, listOf("123"))

        assertEquals("account-write-cloudlist-add-list", create.purpose.value)
        assertEquals(create.purpose, save.purpose)
        assertEquals("/cloudlist.service/v5/add_list", create.endpoint)
        assertEquals("/cloudlist.service/v5/add_list", save.endpoint)

        assertEquals("account-write-cloudlist-delete-list", delete.purpose.value)
        assertEquals(delete.purpose, unsave.purpose)
        assertEquals("https://gateway.kugou.com/v2/delete_list", delete.endpoint)
        assertEquals("https://gateway.kugou.com/v2/delete_list", unsave.endpoint)

        assertEquals("account-write-cloudlist-add-songs", add.purpose.value)
        assertEquals("/cloudlist.service/v7/add_song", add.endpoint)
        assertEquals("account-write-cloudlist-delete-songs", remove.purpose.value)
        assertEquals("/cloudlist.service/v5/delete_songs", remove.endpoint)

        listOf(create, save, delete, unsave, add, remove).forEach { request ->
            assertEquals("POST", request.method)
            val requestBody = requireNotNull(request.body)
            listOf("token", "userid", "mid", "uuid", "dfid").forEach { secret ->
                assertFalse(
                    "logical ACCOUNT-W query leaked $secret",
                    request.query.keys.any { it.equals(secret, ignoreCase = true) },
                )
                assertFalse(
                    "logical ACCOUNT-W body leaked $secret",
                    requestBody.contains("\"$secret\"", ignoreCase = true),
                )
            }
        }
    }

    @Test
    fun standardCooperationAlbumV5OmitsUnknownCreatorWithoutChangingSourceIdentity() {
        val album = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "220042")
        val request = KugouAccountWriteRequestFactory().collectAlbum(CollectAlbumCommand(album, "合作专辑", null))
        val body = json(request.body)
        assertEquals("/cloudlist.service/v5/add_list", request.endpoint)
        assertEquals(2, body["source"].asInt)
        assertEquals(1, body["type"].asInt)
        assertEquals(220042L, body["list_create_listid"].asLong)
        assertFalse(body.has("list_create_userid"))
    }

    @Test
    fun albumCollectIsSeparateSourceTwoV5RequestNotPlaylistSave() {
        val albumRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Album,
            "220042",
        )
        val command = CollectAlbumCommand(
            canonicalAlbum = albumRef,
            albumName = "第二天堂",
            artistProviderId = 1574L,
        )
        val request = KugouAccountWriteRequestFactory().collectAlbum(command)
        assertEquals("/cloudlist.service/v5/add_list", request.endpoint)
        assertEquals("POST", request.method)
        val body = json(request.body)
        assertEquals(1, body["type"].asInt)
        assertEquals(2, body["source"].asInt)
        assertEquals(220042L, body["list_create_listid"].asLong)
        assertEquals(1574L, body["list_create_userid"].asLong)
        assertEquals("", body["list_create_gid"].asString)
        assertEquals("第二天堂", body["name"].asString)
        assertEquals(0L, body["total_ver"].asLong)
        assertFalse(body.has("listid"))
    }

    @Test
    fun requestBodies_preserveIdentityVersionAndOneItemWireCaps() {
        val factory = KugouAccountWriteRequestFactory()

        val create = json(factory.createPlaylist(CreatePlaylistCommand("Road", 1)).body)
        assertEquals(setOf("total_ver", "name", "type", "source", "is_pri", "list_create_userid", "list_create_listid", "list_create_gid", "from_shupinmv"), create.keySet())
        assertEquals(0L, create["total_ver"].asLong)
        assertEquals(0, create["type"].asInt)
        assertEquals(1, create["source"].asInt)
        assertEquals(1, create["is_pri"].asInt)
        assertEquals("", create["list_create_gid"].asString)

        val save = json(factory.savePlaylist(SavePlaylistCommand(playlist("global-9"), "Public List", 0)).body)
        assertEquals(1, save["type"].asInt)
        assertEquals(0L, save["total_ver"].asLong)
        assertEquals("global-9", save["list_create_gid"].asString)
        assertEquals(0L, save["list_create_listid"].asLong)

        val delete = json(factory.deletePlaylist(AccountWriteDeleteContext(3003L, totalVersion = 43L, providerType = 7)).body)
        assertEquals(3003L, delete["listid"].asLong)
        assertTrue(delete["listid"].asJsonPrimitive.isNumber)
        assertEquals(43L, delete["total_ver"].asLong)
        assertEquals(7, delete["type"].asInt)
        val unsave = json(factory.unsavePlaylist(AccountWriteDeleteContext(8008L, totalVersion = 44L, providerType = 9)).body)
        assertEquals(8008L, unsave["listid"].asLong)
        assertEquals(44L, unsave["total_ver"].asLong)
        assertEquals(9, unsave["type"].asInt)

        val destination = AccountWriteDestinationContext("3003", providerListVersion = 17, providerType = 3)
        val add = json(factory.addSong(destination, song("123", "hash-1"), providerFsort = 12.5).body)
        assertEquals(17, add["list_ver"].asInt)
        assertEquals(3, add["type"].asInt)
        assertEquals(1, add["mode"].asInt)
        assertEquals(1, add["slow_upload"].asInt)
        assertEquals("false;null", add["scene"].asString)
        assertEquals(1, add["data"].asJsonArray.size())
        val addItem = add["data"].asJsonArray[0].asJsonObject
        assertEquals(setOf("name", "hash", "mixsongid", "timelen", "size", "fsort", "bitrate"), addItem.keySet())
        assertTrue(add["listid"].asJsonPrimitive.isNumber)
        assertEquals(3003, add["listid"].asInt)
        assertTrue(addItem["mixsongid"].asJsonPrimitive.isNumber)
        assertEquals(123L, addItem["mixsongid"].asLong)
        assertEquals("hash-1", addItem["hash"].asString)
        assertEquals(210000L, addItem["timelen"].asLong)
        assertEquals(123456L, addItem["size"].asLong)
        assertEquals(12.5, addItem["fsort"].asDouble, 0.0)
        assertEquals(320, addItem["bitrate"].asInt)

        val remove = json(factory.deleteSongs(destination, listOf("123")).body)
        assertEquals(17, remove["list_ver"].asInt)
        assertEquals(3, remove["type"].asInt)
        assertEquals("false,2", remove["scene"].asString)
        assertTrue(remove["listid"].asJsonPrimitive.isNumber)
        assertEquals(3003, remove["listid"].asInt)
        assertEquals(1, remove["data"].asJsonArray.size())
        assertEquals(setOf("fileid"), remove["data"].asJsonArray[0].asJsonObject.keySet())
        assertTrue(remove["data"].asJsonArray[0].asJsonObject["fileid"].asJsonPrimitive.isNumber)
        assertEquals(123, remove["data"].asJsonArray[0].asJsonObject["fileid"].asInt)
    }

    @Test
    fun deleteSongsV5Request_emitsOfficialNumericIdentitySceneAndExactOrder() {
        val request = KugouAccountWriteRequestFactory().deleteSongs(
            AccountWriteDestinationContext("3003", providerListVersion = 7, providerType = 0),
            listOf("123"),
        )

        assertEquals(
            "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":123}]}",
            request.body,
        )
        val body = json(request.body)
        assertEquals(listOf("listid", "list_ver", "type", "scene", "data"), body.keySet().toList())
        assertTrue(body["listid"].asJsonPrimitive.isNumber)
        assertTrue(body["list_ver"].asJsonPrimitive.isNumber)
        assertTrue(body["type"].asJsonPrimitive.isNumber)
        assertTrue(body["scene"].asJsonPrimitive.isString)
        assertTrue(body["data"].isJsonArray)
        assertTrue(body["data"].asJsonArray.single().asJsonObject["fileid"].asJsonPrimitive.isNumber)
    }

    @Test
    fun deleteSongsV5Request_rejectsInvalidListAndFileIdsBeforeWireCreation() {
        listOf("", "opaque-list", "0", "2147483648", "-2147483649").forEach { listId ->
            assertTrue(
                "invalid V5 delete listid=$listId must fail closed",
                runCatching {
                    KugouAccountWriteRequestFactory().deleteSongs(
                        AccountWriteDestinationContext(listId, providerListVersion = 7, providerType = 0),
                        listOf("123"),
                    )
                }.exceptionOrNull() is IllegalArgumentException,
            )
        }
        listOf("", "opaque", "0", "-1", "2147483648").forEach { fileId ->
            assertTrue(
                "invalid V5 delete fileid=$fileId must fail closed",
                runCatching {
                    KugouAccountWriteRequestFactory().deleteSongs(
                        AccountWriteDestinationContext("3003", providerListVersion = 7, providerType = 0),
                        listOf(fileId),
                    )
                }.exceptionOrNull() is IllegalArgumentException,
            )
        }
    }

    @Test
    fun bitrateNormalization_andSceneDerivation_followAcceptedProviderRules() {
        assertEquals(320, normalizeAccountAddBitrate(320_000))
        assertEquals(32_000, normalizeAccountAddBitrate(32_000))
        assertEquals(128, normalizeAccountAddBitrate(40_000_000))
        assertEquals(128, normalizeAccountAddBitrate(-1))
        assertEquals("false;null", deriveAccountAddScene(null))
        assertEquals(
            "false;global-7",
            deriveAccountAddScene(AccountWriteSongProvenance(globalCollectionId = "global-7")),
        )
        assertEquals(
            "false;source-x",
            deriveAccountAddScene(AccountWriteSongProvenance(source = "source-x")),
        )
    }

    @Test
    fun addSongs_emitsOneV7BatchWithCurrentRevisionTypeAndPerOccurrenceFsort() {
        val factory = KugouAccountWriteRequestFactory()
        val destination = AccountWriteDestinationContext("3003", providerListVersion = 23, providerType = 0)

        val request = factory.addSongs(
            destination,
            listOf(
                AccountWriteAddOccurrence(song("124", "hash-b"), providerFsort = -4.75),
                AccountWriteAddOccurrence(song("125", "hash-c"), providerFsort = -3.75),
            ),
        )

        val body = json(request.body)
        assertEquals("/cloudlist.service/v7/add_song", request.endpoint)
        assertEquals(23, body["list_ver"].asInt)
        assertEquals(0, body["type"].asInt)
        assertEquals(1, body["mode"].asInt)
        assertEquals(1, body["slow_upload"].asInt)
        assertEquals("false;null", body["scene"].asString)
        val data = body["data"].asJsonArray
        assertEquals(2, data.size())
        assertTrue(data[0].asJsonObject["mixsongid"].asJsonPrimitive.isNumber)
        assertEquals(124L, data[0].asJsonObject["mixsongid"].asLong)
        assertEquals(-4.75, data[0].asJsonObject["fsort"].asDouble, 0.0)
        assertTrue(data[1].asJsonObject["mixsongid"].asJsonPrimitive.isNumber)
        assertEquals(125L, data[1].asJsonObject["mixsongid"].asLong)
        assertEquals(-3.75, data[1].asJsonObject["fsort"].asDouble, 0.0)
    }

    @Test
    fun addSong_serializesAllocatedMinusOneFsort() {
        val request = KugouAccountWriteRequestFactory().addSong(
            destination = AccountWriteDestinationContext("3003", providerListVersion = 9, providerType = 1),
            song = song("126", "target-hash"),
            providerFsort = -1.0,
        )

        val item = json(request.body)["data"].asJsonArray.single().asJsonObject
        assertEquals(-1.0, item["fsort"].asDouble, 0.0)
    }

    @Test
    fun responseParser_requiresProviderSuccessEnvelope_andNewListIdForCreateOrSave() {
        val parser = KugouAccountWriteResponseParser()

        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
            parser.parse(AuthenticatedResponse(200, "{}"), requireProviderListId = false),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parse(AuthenticatedResponse(200, "{\"status\":0,\"code\":42}"), requireProviderListId = false),
        )
        assertEquals(
            KugouWriteResponseResult.UnknownAcknowledgement,
            parser.parse(AuthenticatedResponse(200, "{\"status\":1,\"code\":0}"), requireProviderListId = true),
        )
        assertEquals(
            KugouWriteResponseResult.UnknownAcknowledgement,
            parser.parse(AuthenticatedResponse(200, "{\"status\":1,\"code\":0,\"listid\":\"0\"}"), requireProviderListId = true),
        )
        assertEquals(
            KugouWriteResponseResult.UnknownAcknowledgement,
            parser.parse(AuthenticatedResponse(200, "{\"status\":1,\"code\":0,\"listid\":\"00\"}"), requireProviderListId = true),
        )
        assertEquals(
            KugouWriteResponseResult.Accepted("provider-row-9"),
            parser.parse(
                AuthenticatedResponse(200, "{\"status\":1,\"code\":0,\"data\":{\"list_id\":\"provider-row-9\"}}"),
                requireProviderListId = true,
            ),
        )
    }

    @Test
    fun createResponseParser_distinguishesNativeRejectFromUndecidableAcknowledgement() {
        val parser = KugouAccountWriteResponseParser()

        assertEquals(
            KugouWriteResponseResult.Accepted("123"),
            parser.parseCreate(AuthenticatedResponse(200, """{"status":1,"code":0,"listid":"123"}""")),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseCreate(AuthenticatedResponse(200, """{"status":0,"code":42}""")),
        )
        listOf(
            """{"status":1}""",
            "not-json",
            """{"code":0,"listid":"123"}""",
            """{"status":1,"code":0}""",
            """{"status":1.5,"code":0,"listid":"123"}""",
            """{"status":1,"code":0.5,"listid":"123"}""",
            """{"status":"1","code":0,"listid":"123"}""",
        ).forEach { body ->
            assertEquals(
                body,
                KugouWriteResponseResult.UnknownAcknowledgement,
                parser.parseCreate(AuthenticatedResponse(200, body)),
            )
        }
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseCreate(AuthenticatedResponse(503, """{"status":1,"code":0,"listid":"123"}""")),
        )
    }

    @Test
    fun addSongV7ResponseParser_usesOfficialProtobufStatusContract() {
        val parser = KugouAccountWriteResponseParser()

        assertEquals(KugouWriteResponseResult.Accepted(), parser.parseAddSongV7(v7Response(byteArrayOf(0x08, 0x01))))
        assertEquals(KugouWriteResponseResult.Accepted(), parser.parseAddSongV7(v7Response(byteArrayOf(0x08, 0x01, 0x1A, 0x00))))
        assertEquals(KugouWriteResponseResult.Accepted(), parser.parseAddSongV7(v7Response(byteArrayOf(0x08, 0x01, 0x10, 0x2A))))
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseAddSongV7(v7Response(byteArrayOf(0x08, 0x00, 0x10, 0x2A))),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseAddSongV7(v7Response(byteArrayOf(0x10, 0x2A))),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseAddSongV7(v7Response(byteArrayOf())),
        )
    }

    @Test
    fun addSongV7WireDecoder_validatesFieldNumberBeforeIntNarrowing() {
        val parser = KugouAccountWriteResponseParser()
        val maxLegalPacket = byteArrayOf(0x08, 0x01) + protobufVarintField(536870911L) + byteArrayOf(0x00)

        assertEquals(
            AddSongV7Rsp(status = 1L, errorCode = 0L, data = null),
            KugouAddSongV7WireDecoder.decode(maxLegalPacket),
        )
        assertEquals(KugouWriteResponseResult.Accepted(), parser.parseAddSongV7(v7Response(maxLegalPacket)))

        listOf(536870912L, 4294967297L).forEach { illegalFieldNumber ->
            val packet = byteArrayOf(0x08, 0x01) + protobufVarintField(illegalFieldNumber) + byteArrayOf(0x00)
            assertTrue(
                "illegal protobuf field #$illegalFieldNumber must fail before Int narrowing",
                runCatching { KugouAddSongV7WireDecoder.decode(packet) }.exceptionOrNull() is IllegalArgumentException,
            )
            assertEquals(
                KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
                parser.parseAddSongV7(v7Response(packet)),
            )
        }

        val zeroFieldPacket = byteArrayOf(0x00)
        assertTrue(
            runCatching { KugouAddSongV7WireDecoder.decode(zeroFieldPacket) }.exceptionOrNull() is IllegalArgumentException,
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
            parser.parseAddSongV7(v7Response(zeroFieldPacket)),
        )
    }

    @Test
    fun addSongV7ResponseParser_rejectsMalformedJsonAndMissingRawBytes_andPreservesHttpFailure() {
        val parser = KugouAccountWriteResponseParser()
        val json = "{\"status\":1,\"code\":0}"

        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
            parser.parseAddSongV7(v7Response(byteArrayOf(0x1A, 0x02, 0x08))),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
            parser.parseAddSongV7(AuthenticatedResponse(200, json, bodyBytes = json.toByteArray())),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
            parser.parseAddSongV7(AuthenticatedResponse(200, json, bodyBytes = null)),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseAddSongV7(v7Response(byteArrayOf(0x08, 0x01), statusCode = 503)),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession),
            parser.parseAddSongV7(v7Response(byteArrayOf(0x08, 0x01), statusCode = 409)),
        )
    }

    @Test
    fun addSongV7WireDecoder_exposesProto3ScalarDefaultsAndFailureNumbers() {
        assertEquals(
            AddSongV7Rsp(status = 0L, errorCode = 42L, data = null),
            KugouAddSongV7WireDecoder.decode(byteArrayOf(0x10, 0x2A)),
        )
        assertEquals(
            AddSongV7Rsp(status = 0L, errorCode = 0L, data = null),
            KugouAddSongV7WireDecoder.decode(byteArrayOf()),
        )
        assertEquals(
            AddSongV7Rsp(status = 1L, errorCode = 0L, data = AddSongV7Data),
            KugouAddSongV7WireDecoder.decode(byteArrayOf(0x08, 0x01, 0x1A, 0x00)),
        )
    }

    @Test
    fun deleteSongsV5ResponseParser_usesOfficialProtobufStatusContract() {
        val parser = KugouAccountWriteResponseParser()

        assertEquals(KugouWriteResponseResult.Accepted(), parser.parseDeleteSongsV5(v5DeleteResponse(byteArrayOf(0x08, 0x01))))
        assertEquals(
            KugouWriteResponseResult.Accepted(),
            parser.parseDeleteSongsV5(v5DeleteResponse(byteArrayOf(0x08, 0x01, 0x10, 0x2A))),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseDeleteSongsV5(v5DeleteResponse(byteArrayOf(0x08, 0x02, 0x10, 0x2A))),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseDeleteSongsV5(v5DeleteResponse(byteArrayOf(0x10, 0x2A))),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseDeleteSongsV5(v5DeleteResponse(byteArrayOf())),
        )
    }

    @Test
    fun deleteSongsV5WireDecoder_validatesFieldNumberBeforeIntNarrowing() {
        val parser = KugouAccountWriteResponseParser()
        val maxLegalPacket = byteArrayOf(0x08, 0x01) + protobufVarintField(536870911L) + byteArrayOf(0x00)

        assertEquals(
            DeleteSongsV5Rsp(status = 1L, errorCode = 0L),
            KugouDeleteSongsV5WireDecoder.decode(maxLegalPacket),
        )
        assertEquals(KugouWriteResponseResult.Accepted(), parser.parseDeleteSongsV5(v5DeleteResponse(maxLegalPacket)))

        listOf(536870912L, 4294967297L).forEach { illegalFieldNumber ->
            val packet = byteArrayOf(0x08, 0x01) + protobufVarintField(illegalFieldNumber) + byteArrayOf(0x00)
            assertTrue(
                "illegal protobuf field #$illegalFieldNumber must fail before Int narrowing",
                runCatching { KugouDeleteSongsV5WireDecoder.decode(packet) }.exceptionOrNull() is IllegalArgumentException,
            )
            assertEquals(
                KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
                parser.parseDeleteSongsV5(v5DeleteResponse(packet)),
            )
        }

        val zeroFieldPacket = byteArrayOf(0x00)
        assertTrue(
            runCatching { KugouDeleteSongsV5WireDecoder.decode(zeroFieldPacket) }.exceptionOrNull() is IllegalArgumentException,
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
            parser.parseDeleteSongsV5(v5DeleteResponse(zeroFieldPacket)),
        )
    }

    @Test
    fun deleteSongsV5ResponseParser_rejectsMalformedAndMissingRawBytes_andPreservesHttpFailure() {
        val parser = KugouAccountWriteResponseParser()

        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
            parser.parseDeleteSongsV5(v5DeleteResponse(byteArrayOf(0x1A, 0x02, 0x08))),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse),
            parser.parseDeleteSongsV5(AuthenticatedResponse(200, "binary-v5-delete-response", bodyBytes = null)),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseDeleteSongsV5(v5DeleteResponse(byteArrayOf(0x08, 0x01), statusCode = 503)),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession),
            parser.parseDeleteSongsV5(v5DeleteResponse(byteArrayOf(0x08, 0x01), statusCode = 409)),
        )
    }

    private fun json(body: String?) = JsonParser.parseString(requireNotNull(body)).asJsonObject

    private fun v7Response(bytes: ByteArray, statusCode: Int = 200) =
        AuthenticatedResponse(statusCode, "binary-v7-response", bodyBytes = bytes)

    private fun v5DeleteResponse(bytes: ByteArray, statusCode: Int = 200) =
        AuthenticatedResponse(statusCode, "binary-v5-delete-response", bodyBytes = bytes)

    private fun protobufVarintField(fieldNumber: Long, wireType: Int = 0): ByteArray =
        protobufVarint((fieldNumber shl 3) or wireType.toLong())

    private fun protobufVarint(value: Long): ByteArray {
        var remaining = value
        val bytes = mutableListOf<Byte>()
        do {
            val payload = (remaining and 0x7f).toInt()
            remaining = remaining ushr 7
            bytes += (if (remaining == 0L) payload else payload or 0x80).toByte()
        } while (remaining != 0L)
        return bytes.toByteArray()
    }

    private fun song(id: String, hash: String) = AccountWriteSong(
        canonicalSong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id),
        providerHash = hash,
        name = "Song $id",
        timelenMs = 210000L,
        sizeBytes = 123456L,
        providerBitrate = 320_000,
    )

    private fun playlist(id: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, id)
}
