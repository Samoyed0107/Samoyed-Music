package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_DELETE_OWNED_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_ADD_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_CREATE_OWNED_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_DELETE_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_SAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_COLLECT_ALBUM_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNCOLLECT_ALBUM_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNSAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteProviderGate
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.LitePlaylistSourceIdentity
import com.wenking.samoyedmusic.feature.account.write.remote.KugouLiteAccountCollectionWriteRequestFactory
import com.wenking.samoyedmusic.feature.account.write.remote.KugouLiteAccountV4CreateRequestFactory
import com.wenking.samoyedmusic.feature.account.write.remote.LiteV3DeleteListCommand
import com.wenking.samoyedmusic.feature.account.write.remote.LiteV4AddSongOccurrence
import com.wenking.samoyedmusic.feature.account.write.remote.LiteV4CreateOwnedCommand
import com.wenking.samoyedmusic.feature.account.write.remote.LiteV4DeleteSongMember
import com.wenking.samoyedmusic.feature.account.write.remote.LiteV4SavePlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.remote.LiteV4SongDestination
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KugouLiteAccountV4CollectionPolicyTest {
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "lite-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 7,
    )
    private val device = InstallDeviceIdentity(
        installationId = "install",
        providerSeed = "seed",
        mid = "mid",
        uuid = "uuid",
        dfid = "dfid",
        deviceCode = "android",
    )
    private val productionGate = LiteAccountCollectionWriteProviderGate.PRODUCTION
    private val createOnlyGate = LiteAccountCollectionWriteProviderGate(
        releaseAcceptedContracts = setOf(LITE_V4_CREATE_OWNED_CONTRACT),
    )

    @Test
    fun productionRegistryContainsImplementedContracts_andCustomGateNarrowsByContract() {
        val createOnlyPolicies = productionLiteAccountCollectionWriteAuthenticatedPolicies(createOnlyGate)
        assertEquals(setOf(LITE_V4_CREATE_OWNED_CONTRACT.purpose), createOnlyPolicies.keys)

        val productionPolicies = productionLiteAccountCollectionWriteAuthenticatedPolicies(productionGate)
        assertTrue(productionPolicies.keys.contains(LITE_V4_CREATE_OWNED_CONTRACT.purpose))
        assertTrue(productionPolicies.keys.contains(LITE_V4_SAVE_PLAYLIST_CONTRACT.purpose))
        assertTrue(productionPolicies.keys.contains(LITE_V4_COLLECT_ALBUM_CONTRACT.purpose))
        assertTrue(productionPolicies.keys.contains(LITE_V3_UNCOLLECT_ALBUM_CONTRACT.purpose))
        assertTrue(productionPolicies.keys.contains(LITE_V3_DELETE_OWNED_CONTRACT.purpose))
        assertTrue(productionPolicies.keys.contains(LITE_V4_ADD_SONGS_CONTRACT.purpose))
        assertTrue(productionPolicies.keys.contains(LITE_V4_DELETE_SONGS_CONTRACT.purpose))
    }

    @Test
    fun albumV4AndV3_haveDistinctSource2AndExactMembershipId() {
        val factory = KugouLiteAccountCollectionWriteRequestFactory()
        val logical = factory.collectAlbum(LiteAlbumSource2Candidate(789L, 3520L, "专辑测试"), 8)
        assertEquals(LITE_V4_COLLECT_ALBUM_CONTRACT.purpose, logical.purpose)
        expectRejected {
            KugouLiteAccountCollectionMutationAuthenticatedPolicy(
                LITE_V4_COLLECT_ALBUM_CONTRACT, createOnlyGate,
            ).prepare(logical, credential, device)
        }
        val sent = KugouLiteAccountCollectionMutationAuthenticatedPolicy(
            LITE_V4_COLLECT_ALBUM_CONTRACT, productionGate,
            clockSeconds = { 1_700_000_000L },
        ).prepare(logical, credential, device).request
        assertEquals("/cloudlist.service/v4/add_list", sent.url.encodedPath)
        assertEquals("3116", sent.url.queryParameter("appid"))
        assertEquals("11590", sent.url.queryParameter("clientver"))
        assertTrue(requireNotNull(sent.body).isOneShot())
        assertNotNull(sent.tag(KugouNoAutomaticReplay::class.java))
        val body = JsonParser.parseString(sent.bodyText()).asJsonObject
        assertEquals(42, body["userid"].asInt)
        assertEquals("lite-token", body["token"].asString)
        assertEquals(8, body["total_ver"].asInt)
        assertEquals(2, body["source"].asInt)
        assertEquals(1, body["type"].asInt)
        assertEquals(3520, body["list_create_userid"].asInt)
        assertEquals(789, body["list_create_listid"].asInt)
        assertEquals("", body["list_create_gid"].asString)
        assertEquals(0, body["is_pri"].asInt)
        assertEquals(0, body["from_shupinmv"].asInt)

        // R6 allowed absent creator in the source candidate but rejected it at
        // the authenticated adapter. V4 must serialize absence without a fake ID.
        val collaboration = factory.collectAlbum(LiteAlbumSource2Candidate(790L, null, "Duet"), 0)
        val collaborationSent = KugouLiteAccountCollectionMutationAuthenticatedPolicy(
            LITE_V4_COLLECT_ALBUM_CONTRACT, productionGate,
            clockSeconds = { 1_700_000_000L },
        ).prepare(collaboration, credential, device).request
        val collaborationBody = JsonParser.parseString(collaborationSent.bodyText()).asJsonObject
        assertFalse(collaborationBody.has("list_create_userid"))
        assertEquals(790L, collaborationBody["list_create_listid"].asLong)
        assertEquals(0, collaborationBody["total_ver"].asInt)

        val delete = factory.deleteList(LiteV3DeleteListCommand(
            "9001", 9, 1, LITE_V3_UNCOLLECT_ALBUM_CONTRACT,
        ))
        val sentDelete = KugouLiteAccountCollectionMutationAuthenticatedPolicy(
            LITE_V3_UNCOLLECT_ALBUM_CONTRACT, productionGate,
            clockSeconds = { 1_700_000_000L },
        ).prepare(delete, credential, device).request
        val deleteBody = JsonParser.parseString(sentDelete.bodyText()).asJsonObject
        assertEquals("/cloudlist.service/v3/delete_list", sentDelete.url.encodedPath)
        assertEquals(9001, deleteBody["listid"].asInt)
        assertEquals(9, deleteBody["total_ver"].asInt)
        assertEquals(1, deleteBody["type"].asInt)
        assertFalse(deleteBody.has("list_create_listid"))
        assertTrue(runCatching {
            factory.deleteList(LiteV3DeleteListCommand("9001", 9, 0, LITE_V3_UNCOLLECT_ALBUM_CONTRACT))
        }.isFailure)
        val wrong = logical.copy(body = logical.body!!.replace("\"source\":2", "\"source\":1"))
        expectRejected {
            KugouLiteAccountCollectionMutationAuthenticatedPolicy(
                LITE_V4_COLLECT_ALBUM_CONTRACT, productionGate,
            ).prepare(wrong, credential, device)
        }
    }

    @Test
    fun createV4_isExact3116_11590_oneShot_andReleaseAccepted() {
        val logical = KugouLiteAccountV4CreateRequestFactory().createOwned(
            LiteV4CreateOwnedCommand(name = "Owned", totalVersion = 3154),
        )
        val prepared = KugouLiteAccountV4CreateAuthenticatedPolicy(
            providerGate = createOnlyGate,
            clockSeconds = { 1_700_000_000L },
        ).prepare(logical, credential, device).request

        assertEquals("/cloudlist.service/v4/add_list", prepared.url.encodedPath)
        assertEquals("3116", prepared.url.queryParameter("appid"))
        assertEquals("11590", prepared.url.queryParameter("clientver"))
        assertEquals("mid", prepared.url.queryParameter("mid"))
        assertEquals("uuid", prepared.url.queryParameter("uuid"))
        assertEquals("dfid", prepared.url.queryParameter("dfid"))
        assertEquals("1700000000", prepared.url.queryParameter("clienttime"))
        assertTrue(requireNotNull(prepared.body).isOneShot())
        assertNotNull(prepared.tag(KugouNoAutomaticReplay::class.java))

        val body = JsonParser.parseString(prepared.bodyText()).asJsonObject
        assertEquals(42L, body["userid"].asLong)
        assertEquals("lite-token", body["token"].asString)
        assertEquals(3154L, body["total_ver"].asLong)
        assertEquals(0, body["type"].asInt)
        assertEquals(1, body["source"].asInt)
        assertEquals(0, body["list_create_userid"].asInt)
        assertEquals(0, body["list_create_listid"].asInt)
    }

    @Test
    fun nonAcceptedSave_isReleaseClosed_butDebugPolicyUsesCurrentV4SourceSemantics() {
        val source = LitePlaylistSourceIdentity("99", "1234")
        val logical = KugouLiteAccountCollectionWriteRequestFactory().savePlaylist(
            LiteV4SavePlaylistCommand("Remote", 8, source),
        )
        expectRejected {
            KugouLiteAccountCollectionMutationAuthenticatedPolicy(
                LITE_V4_SAVE_PLAYLIST_CONTRACT,
                createOnlyGate,
                clockSeconds = { 1_700_000_000L },
            ).prepare(logical, credential, device)
        }

        val provider = KugouLiteAccountCollectionMutationAuthenticatedPolicy(
            LITE_V4_SAVE_PLAYLIST_CONTRACT,
            productionGate,
            clockSeconds = { 1_700_000_000L },
        ).prepare(logical, credential, device).request
        val body = JsonParser.parseString(provider.bodyText()).asJsonObject
        assertEquals("/cloudlist.service/v4/add_list", provider.url.encodedPath)
        assertEquals(1, body["type"].asInt)
        assertEquals(1, body["source"].asInt)
        assertEquals(99L, body["list_create_userid"].asLong)
        assertEquals(1234L, body["list_create_listid"].asLong)
        assertFalse(body.has("list_create_gid"))
    }

    @Test
    fun saveWithGid_usesOfficialConceptGidBackedZeroSourceListId() {
        val source = LitePlaylistSourceIdentity("99", "1234", "collection_3_99_1234_0")
        val logical = KugouLiteAccountCollectionWriteRequestFactory().savePlaylist(
            LiteV4SavePlaylistCommand("Remote", 8, source),
        )
        val provider = KugouLiteAccountCollectionMutationAuthenticatedPolicy(
            LITE_V4_SAVE_PLAYLIST_CONTRACT,
            productionGate,
            clockSeconds = { 1_700_000_000L },
        ).prepare(logical, credential, device).request
        val body = JsonParser.parseString(provider.bodyText()).asJsonObject
        assertEquals("collection_3_99_1234_0", body["list_create_gid"].asString)
        assertEquals(0, body["list_create_listid"].asInt)
        assertEquals(8L, body["total_ver"].asLong)
        assertFalse(body.has("is_pri"))
        assertFalse(body.has("from_shupinmv"))
    }

    @Test
    fun deleteOwnedV3_keepsMembershipListIdAndTypeZero() {
        val logical = KugouLiteAccountCollectionWriteRequestFactory().deleteList(
            LiteV3DeleteListCommand(
                providerListId = "43",
                totalVersion = 3155,
                providerType = 0,
                contract = LITE_V3_DELETE_OWNED_CONTRACT,
            ),
        )
        val provider = KugouLiteAccountCollectionMutationAuthenticatedPolicy(
            LITE_V3_DELETE_OWNED_CONTRACT,
            productionGate,
            clockSeconds = { 1_700_000_000L },
        ).prepare(logical, credential, device).request
        val body = JsonParser.parseString(provider.bodyText()).asJsonObject
        assertEquals("/cloudlist.service/v3/delete_list", provider.url.encodedPath)
        assertEquals(43, body["listid"].asInt)
        assertEquals(3155, body["total_ver"].asInt)
        assertEquals(0, body["type"].asInt)
    }

    @Test
    fun addAndDeleteSongs_useConceptV4Fields_andDeleteOnlyMemberFileId() {
        val song = AccountWriteSong(
            canonicalSong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "5566"),
            providerHash = "ABCDEF0123456789ABCDEF0123456789",
            name = "Track",
            timelenMs = 0,
            sizeBytes = 0,
            providerBitrate = 0,
            providerAlbumId = "77",
        )
        val destination = LiteV4SongDestination("43", providerListVersion = 9, providerType = 0)
        val factory = KugouLiteAccountCollectionWriteRequestFactory()
        val addLogical = factory.addSongs(destination, listOf(LiteV4AddSongOccurrence(song, sort = 4)))
        val add = KugouLiteAccountCollectionMutationAuthenticatedPolicy(
            LITE_V4_ADD_SONGS_CONTRACT,
            productionGate,
            clockSeconds = { 1_700_000_000L },
        ).prepare(addLogical, credential, device).request
        val addBody = JsonParser.parseString(add.bodyText()).asJsonObject
        val row = addBody["data"].asJsonArray.single().asJsonObject
        assertEquals("/cloudlist.service/v4/add_song", add.url.encodedPath)
        assertEquals("abcdef0123456789abcdef0123456789", row["hash"].asString)
        assertEquals("Track|mp3", row["name"].asString)
        assertEquals(4, row["sort"].asInt)
        assertEquals(0, row["size"].asInt)
        assertEquals(0, row["timelen"].asInt)
        assertEquals(0, row["bitrate"].asInt)
        assertEquals("77", row["album_id"].asString)
        assertEquals(5566L, row["mixsongid"].asLong)
        assertFalse(row.has("fsort"))

        val deleteLogical = factory.deleteSongs(
            destination,
            listOf(LiteV4DeleteSongMember(providerFileId = "9123")),
        )
        val delete = KugouLiteAccountCollectionMutationAuthenticatedPolicy(
            LITE_V4_DELETE_SONGS_CONTRACT,
            productionGate,
            clockSeconds = { 1_700_000_000L },
        ).prepare(deleteLogical, credential, device).request
        val deleteBody = JsonParser.parseString(delete.bodyText()).asJsonObject
        val deleteRow = deleteBody["data"].asJsonArray.single().asJsonObject
        assertEquals("/cloudlist.service/v4/delete_songs", delete.url.encodedPath)
        assertEquals(9123, deleteRow["fileid"].asInt)
        assertFalse(deleteRow.has("hash"))
        assertFalse(deleteRow.has("mixsongid"))
    }

    @Test
    fun collectionContractsSignMissingPlaceholderAndRealDfidWithoutRegistration() {
        val factory = KugouLiteAccountCollectionWriteRequestFactory()
        val destination = LiteV4SongDestination("43", providerListVersion = 9, providerType = 0)
        val song = AccountWriteSong(
            canonicalSong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "5566"),
            providerHash = "abcdef0123456789abcdef0123456789",
            name = "Track", timelenMs = 0, sizeBytes = 0, providerBitrate = 0,
        )
        val deleteSongs = factory.deleteSongs(
            destination,
            listOf(LiteV4DeleteSongMember(providerFileId = "9123")),
        )
        val unsave = factory.deleteList(
            LiteV3DeleteListCommand("43", 10, 1, LITE_V3_UNSAVE_PLAYLIST_CONTRACT),
        )
        val uncollectAlbum = factory.deleteList(
            LiteV3DeleteListCommand("9001", 10, 1, LITE_V3_UNCOLLECT_ALBUM_CONTRACT),
        )
        val deleteOwned = factory.deleteList(
            LiteV3DeleteListCommand("43", 10, 0, LITE_V3_DELETE_OWNED_CONTRACT),
        )
        for ((dfid, expectedDfid) in listOf(null to "-", "-" to "-", "real-dfid" to "real-dfid")) {
            val currentDevice = device.copy(dfid = dfid)
            listOf(
                LITE_V4_SAVE_PLAYLIST_CONTRACT to factory.savePlaylist(
                    LiteV4SavePlaylistCommand("Remote", 8, LitePlaylistSourceIdentity("99", "1234")),
                ),
                LITE_V4_COLLECT_ALBUM_CONTRACT to factory.collectAlbum(LiteAlbumSource2Candidate(789L, 3520L, "Album"), 8),
                LITE_V4_ADD_SONGS_CONTRACT to factory.addSongs(destination, listOf(LiteV4AddSongOccurrence(song, 4))),
                LITE_V4_DELETE_SONGS_CONTRACT to deleteSongs,
                LITE_V3_DELETE_OWNED_CONTRACT to deleteOwned,
                LITE_V3_UNSAVE_PLAYLIST_CONTRACT to unsave,
                LITE_V3_UNCOLLECT_ALBUM_CONTRACT to uncollectAlbum,
            ).forEach { (contract, logical) ->
                val prepared = KugouLiteAccountCollectionMutationAuthenticatedPolicy(
                    contract,
                    productionGate,
                    clockSeconds = { 1_700_000_000L },
                ).prepare(logical, credential, currentDevice).request
                assertSignedDevice(prepared, expectedDfid)
                assertEquals(contract.endpoint, prepared.url.encodedPath)
            }
        }
    }

    @Test
    fun createSignsMissingPlaceholderAndRealDfidWithoutRegistration() {
        for ((dfid, expectedDfid) in listOf(null to "-", "-" to "-", "real-dfid" to "real-dfid")) {
            val create = KugouLiteAccountV4CreateAuthenticatedPolicy(clockSeconds = { 1_700_000_000L })
                .prepare(KugouLiteAccountV4CreateRequestFactory().createOwned(
                    LiteV4CreateOwnedCommand("Owned", 8),
                ), credential, device.copy(dfid = dfid)).request
            assertSignedDevice(create, expectedDfid)
            assertEquals("/cloudlist.service/v4/add_list", create.url.encodedPath)
        }
    }

    @Test
    fun placeholderDfidDoesNotRelaxCredentialsBackendOrExactTarget() {
        val logical = KugouLiteAccountCollectionWriteRequestFactory().deleteSongs(
            LiteV4SongDestination("43", 9, 0), listOf(LiteV4DeleteSongMember("9123")),
        )
        val policy = KugouLiteAccountCollectionMutationAuthenticatedPolicy(LITE_V4_DELETE_SONGS_CONTRACT, productionGate)
        val unregistered = device.copy(dfid = null)
        for (invalidCredential in listOf(
            credential.copy(token = "invalid\ntoken"), credential.copy(protocolProfile = "standard"),
            credential.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "0")),
        )) expectRejected { policy.prepare(logical, invalidCredential, unregistered) }
        expectRejected { policy.prepare(logical.copy(backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD), credential, unregistered) }
        expectRejected { policy.prepare(logical.copy(endpoint = "/cloudlist.service/v3/delete_list"), credential, unregistered) }
        val invalidTarget = JsonParser.parseString(logical.body).asJsonObject.apply {
            getAsJsonArray("data")[0].asJsonObject.addProperty("fileid", "0")
        }.toString()
        expectRejected { policy.prepare(logical.copy(body = invalidTarget), credential, unregistered) }
    }

    private fun assertSignedDevice(request: okhttp3.Request, expectedDfid: String) {
        assertEquals(expectedDfid, request.url.queryParameter("dfid"))
        assertEquals("mid", request.url.queryParameter("mid"))
        assertEquals("uuid", request.url.queryParameter("uuid"))
        assertTrue(requireNotNull(request.body).isOneShot())
        assertNotNull(request.tag(KugouNoAutomaticReplay::class.java))
        val bodyText = request.bodyText()
        val body = JsonParser.parseString(bodyText).asJsonObject
        assertEquals("42", body["userid"].asString)
        assertEquals("lite-token", body["token"].asString)
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val signedText = salt + request.url.queryParameterNames.filter { it != "signature" }.sorted()
            .joinToString("") { it + "=" + request.url.queryParameter(it) } + bodyText + salt
        val expectedSignature = java.security.MessageDigest.getInstance("MD5").digest(signedText.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals(expectedSignature, request.url.queryParameter("signature"))
    }

    private fun expectRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected UnacceptedAuthProviderWireException")
        } catch (_: UnacceptedAuthProviderWireException) {
            // expected
        }
    }

    private fun okhttp3.Request.bodyText(): String {
        val buffer = Buffer()
        requireNotNull(body).writeTo(buffer)
        return buffer.readUtf8()
    }
}
