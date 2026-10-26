package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerClient
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.recent.*
import com.wenking.samoyedmusic.feature.search.remote.KugouSearchResponseParser
import com.wenking.samoyedmusic.playback.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReviewerStandardIdentityTest {
    @Test
    fun restrictedSearchHydratesOnceAndUsesReturnedAlbumAudioIdInsteadOfMixSongId() = runTest {
        val h = Harness(this)
        advanceUntilIdle()
        val song = searchSong()
        assertNull(song.providerAlbumAudioId)
        assertEquals("111", RemoteCatalogRef.parseCanonicalId(song.id)?.nativeId)
        assertEquals("444", song.providerAlbumId)
        val result = h.repository.resolve(request(song))
        assertTrue(result is RemotePlaybackSourceResult.Success)
        assertEquals(1, h.kmrCalls.size)
        val lookup = JsonParser.parseString(h.kmrCalls.single().body).asJsonObject
        assertEquals("111", lookup.getAsJsonArray("data").single().asJsonObject.get("entity_id").asString)
        assertEquals("base,audio_info,album_info", lookup.get("fields").asString)
        val tracker = h.calls.last()
        assertEquals("222", tracker.query["album_audio_id"])
        assertNotEquals("111", tracker.query["album_audio_id"])
        assertNotEquals("333", tracker.query["album_audio_id"])
        assertNotEquals("444", tracker.query["album_audio_id"])
        assertEquals("444", tracker.query["album_id"])
        assertEquals(HASH, tracker.query["hash"])
        assertEquals(0, h.anonymousCalls)
        assertNull(song.providerAlbumAudioId)
    }

    @Test
    fun legacyRecentV1RestoresWithoutSyntheticIdentityAndHydratesThroughStateMachine() = runTest {
        val key = ref.canonicalId()
        val state = PlaybackHistoryDiskCodec().decode("""{"schemaVersion":1,"lastAssignedSequence":1,
            "songsByKey":{"$key":{"key":"$key","identityKind":"REMOTE_CATALOG","hash":"$HASH",
            "title":"fixture","artist":"fixture","quality":"Standard","lastPlayedSequence":1}},
            "playlistsByKey":{},"albumsByKey":{},"videosByKey":{}}""")
        val recent = PlaybackHistorySnapshot(state).toProductionRecentPlaybackProjection().songs.single()
        assertNull(recent.song.providerAlbumAudioId)
        val entry = requireNotNull(recent.toPlaybackQueueEntryOrNull { error("Remote history must not resolve local media") })
        val h = Harness(this)
        advanceUntilIdle()
        val machine = RemotePlaybackSourceStateMachine(this, h.repository)
        machine.reconcile(listOf(entry), entry.occurrenceId)
        advanceUntilIdle()
        assertTrue(machine.stateFor(entry.occurrenceId) is RemotePlaybackSourceState.Resolved)
        assertEquals(1, h.kmrCalls.size)
        assertEquals("222", h.calls.last().query["album_audio_id"])
        assertNull(recent.song.providerAlbumAudioId)
        assertEquals(PLAYBACK_HISTORY_SCHEMA_VERSION, state.schemaVersion)
        machine.release()
    }

    @Test
    fun knownAlbumAudioIdSkipsHydrationAndKeepsAuthenticatedRoute() = runTest {
        val h = Harness(this)
        advanceUntilIdle()
        assertTrue(h.repository.resolve(request(searchSong(), albumAudioId = "555")) is RemotePlaybackSourceResult.Success)
        assertEquals(0, h.kmrCalls.size)
        assertEquals(listOf("/v1/user_verify", "/v1/authorization", "/v5/url"), h.calls.map { it.endpoint })
        assertEquals("555", h.calls.last().query["album_audio_id"])
    }

    @Test
    fun freeWithoutAlbumAudioIdKeepsAnonymousMediaSourceContract() = runTest {
        val h = Harness(this, access = PlaybackAccess.Free)
        advanceUntilIdle()
        val result = h.repository.resolve(request(searchSong())) as RemotePlaybackSourceResult.Success
        assertEquals("https://cdn.example/fixture.mp3", result.source.uri)
        assertEquals(1, h.anonymousCalls)
        assertEquals(0, h.calls.size)
    }

    @Test
    fun providerNativeRankRestrictedUsesRealAlbumAudioIdAndNeverHydratesMixIdentity() = runTest {
        val h = Harness(this)
        advanceUntilIdle()
        val request = RemotePlaybackSourceRequest(
            identity = RemotePlaybackSourceIdentity.KugouProviderNative(albumAudioId = "555", albumId = "444"),
            fileHash = HASH,
            playbackAccess = PlaybackAccess.VipRequired,
            requestedQuality = AudioQuality.Standard,
        )

        assertTrue(h.repository.resolve(request) is RemotePlaybackSourceResult.Success)
        assertEquals(0, h.kmrCalls.size)
        assertEquals("555", h.calls.last().query["album_audio_id"])
        assertEquals(HASH, h.calls.last().query["hash"])
        assertEquals(0, h.anonymousCalls)
    }

    @Test
    fun providerNativeRankFreeUsesAnonymousHashRouteAndNeverHydratesMixIdentity() = runTest {
        val h = Harness(this, access = PlaybackAccess.Free)
        advanceUntilIdle()
        val request = RemotePlaybackSourceRequest(
            identity = RemotePlaybackSourceIdentity.KugouProviderNative(albumAudioId = "555", albumId = "444"),
            fileHash = HASH,
            playbackAccess = PlaybackAccess.Unresolved,
            requestedQuality = AudioQuality.Standard,
        )

        assertTrue(h.repository.resolve(request) is RemotePlaybackSourceResult.Success)
        assertEquals(0, h.kmrCalls.size)
        assertEquals(1, h.anonymousCalls)
        assertTrue(h.calls.isEmpty())
    }

    @Test
    fun hydrationHttp401RevokesOwningProductionSession() = runTest {
        val h = Harness(this, kmrResponse = { AuthenticatedResponse(401, "{}") })
        advanceUntilIdle()
        val before = (h.runtime.mediaAuthAvailability() as ProductionMediaAuthAvailability.Available).context
        assertTrue(h.repository.resolve(request(searchSong())) is RemotePlaybackSourceResult.Failure)
        assertFalse(h.runtime.isCurrent(before))
        assertTrue(h.runtime.mediaAuthAvailability() is ProductionMediaAuthAvailability.ReAuthRequired)
        assertEquals(1, h.kmrCalls.size)
        assertEquals(0, h.calls.count { it.endpoint == "/v5/url" })
    }

    @Test
    fun supersededHydrationHttp401DoesNotRevokeNewSession() = runTest {
        val response = CompletableDeferred<AuthenticatedResponse>()
        val accountB = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "84"), token = "fixture-B-token", credentialVersion = 2,
        )
        val h = Harness(this, kmrResponse = { withContext(NonCancellable) { response.await() } }, loginCredential = accountB)
        advanceUntilIdle()
        val before = (h.runtime.mediaAuthAvailability() as ProductionMediaAuthAvailability.Available).context
        val pending = async { h.repository.resolve(request(searchSong())) }
        runCurrent()
        h.runtime.logout()
        h.runtime.loginOperations.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800000000")), "fixture")
        val replacement = (h.runtime.mediaAuthAvailability() as ProductionMediaAuthAvailability.Available).context
        assertEquals("84", replacement.accountIdentity.nativeUserId)
        response.complete(AuthenticatedResponse(401, "{}"))
        assertTrue(pending.await() is RemotePlaybackSourceResult.Failure)
        assertFalse(h.runtime.isCurrent(before))
        assertTrue(h.runtime.isCurrent(replacement))
        assertTrue(h.runtime.mediaAuthAvailability() is ProductionMediaAuthAvailability.Available)
    }

    @Test
    fun httpAndProviderFailuresDispatchNoTrackerAndFailClosed() = runTest {
        listOf(401, 403, 404, 429, 500, 599, 409).forEach { status ->
            val h = Harness(this, kmrResponse = { AuthenticatedResponse(status, "{}") })
            advanceUntilIdle()
            assertTrue(h.repository.resolve(request(searchSong())) is RemotePlaybackSourceResult.Failure)
            assertEquals(1, h.kmrCalls.size)
            assertEquals(1, h.calls.size)
            assertEquals(0, h.anonymousCalls)
            if (status == 401) {
                assertTrue(h.runtime.mediaAuthAvailability() is ProductionMediaAuthAvailability.ReAuthRequired)
            } else {
                assertTrue(h.runtime.mediaAuthAvailability() is ProductionMediaAuthAvailability.Available)
            }
        }
        listOf("""{"status":0,"error_code":0,"data":[]}""", """{"status":1,"error_code":9,"data":[]}""").forEach { body ->
            val h = Harness(this, kmrResponse = { AuthenticatedResponse(200, body) })
            advanceUntilIdle()
            assertTrue(h.repository.resolve(request(searchSong())) is RemotePlaybackSourceResult.Failure)
            assertEquals(1, h.calls.size)
        }
    }

    @Test
    fun absentInvalidOrAmbiguousAlbumAudioIdentityNeverFallsBackToOtherNamespaces() = runTest {
        listOf("null", "0", "-1", "\"bad\"", "1.5", "true").forEach { id ->
            val body = """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":$id,"audio_id":333,"album_id":444}}]}"""
            val h = Harness(this, kmrResponse = { AuthenticatedResponse(200, body) })
            advanceUntilIdle()
            assertTrue(h.repository.resolve(request(searchSong())) is RemotePlaybackSourceResult.Failure)
            assertEquals(1, h.calls.size)
        }
        listOf(
            """{"status":1,"error_code":0,"data":[{"base":{"audio_id":333,"album_id":444}}]}""",
            """{"status":1,"error_code":0,"data":[]}""",
            """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222}},{"base":{"album_audio_id":222}}]}""",
        ).forEach { body ->
            val h = Harness(this, kmrResponse = { AuthenticatedResponse(200, body) })
            advanceUntilIdle()
            assertTrue(h.repository.resolve(request(searchSong())) is RemotePlaybackSourceResult.Failure)
            assertEquals(1, h.calls.size)
        }
    }

    @Test
    fun contradictoryOriginalHashOrKnownAlbumRejectsHydration() = runTest {
        listOf(
            successBody.replace(HASH, OTHER_HASH),
            successBody.replace("\"album_id\":444", "\"album_id\":999"),
            successBody.replace("\"base\":{", "\"base\":{\"mixsongid\":999,"),
        ).forEach { body ->
            val h = Harness(this, kmrResponse = { AuthenticatedResponse(200, body) })
            advanceUntilIdle()
            assertTrue(h.repository.resolve(request(searchSong())) is RemotePlaybackSourceResult.Failure)
            assertEquals(1, h.calls.size)
        }
    }

    @Test
    fun selectedHiResHashIsForwardedWithoutComparingItToKmrBaseHash() = runTest {
        val privilege = KugouPrivilegeEvidence(PlaybackAccess.Free,
            mapOf(AudioQuality.Standard to HASH, AudioQuality.HiRes to OTHER_HASH),
            listOf(KugouQualityPlaybackAccessEvidence(AudioQuality.HiRes, PlaybackAccess.VipRequired, OTHER_HASH)))
        val h = Harness(this, privilege = privilege)
        advanceUntilIdle()
        assertTrue(h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes)) is RemotePlaybackSourceResult.Success)
        assertEquals(1, h.kmrCalls.size)
        assertEquals(OTHER_HASH, h.calls.last().query["hash"])
        assertEquals("high", h.calls.last().query["quality"])
    }

    @Test
    fun contradictorySameQualityHiResHashPreventsTrackerDispatch() = runTest {
        val privilege = KugouPrivilegeEvidence(PlaybackAccess.VipRequired,
            mapOf(AudioQuality.Standard to HASH, AudioQuality.HiRes to OTHER_HASH))
        val body = successBody.replace("\"hash\":\"$HASH\"", "\"hash\":\"$HASH\",\"hash_high\":\"cccccccccccccccccccccccccccccccc\"")
        val h = Harness(this, privilege = privilege, kmrResponse = { AuthenticatedResponse(200, body) })
        advanceUntilIdle()
        assertTrue(h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes)) is RemotePlaybackSourceResult.Failure)
        assertEquals(1, h.kmrCalls.size)
        assertEquals(1, h.calls.size)
    }

    @Test
    fun malformedLocatorNeverDispatchesKmrOrTracker() = runTest {
        val h = Harness(this)
        advanceUntilIdle()
        listOf("0", "-1", "bad", "1.5").forEach { id ->
            val req = request(searchSong(), catalogRef = ref.copy(nativeId = id))
            assertTrue(h.repository.resolve(req) is RemotePlaybackSourceResult.Failure)
        }
        assertTrue(
            runCatching {
                request(searchSong(), catalogRef = ref.copy(entityKind = RemoteCatalogEntityKind.Album))
            }.exceptionOrNull() is IllegalArgumentException,
        )
        assertEquals(0, h.calls.size)
    }

    @Test
    fun lateKmrAfterAuthGenerationReplacementCannotDispatchTracker() = runTest {
        val response = CompletableDeferred<AuthenticatedResponse>()
        val h = Harness(this, kmrResponse = { withContext(NonCancellable) { response.await() } })
        advanceUntilIdle()
        val pending = async { h.repository.resolve(request(searchSong())) }
        runCurrent()
        assertEquals(1, h.kmrCalls.size)
        h.runtime.logout()
        h.runtime.loginOperations.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800000000")), "fixture")
        response.complete(AuthenticatedResponse(200, successBody))
        assertTrue(pending.await() is RemotePlaybackSourceResult.Failure)
        assertEquals(1, h.calls.size)
    }

    @Test
    fun lateHydrationCannotResolveNewerOccurrenceAttempt() = runTest {
        val response = CompletableDeferred<AuthenticatedResponse>()
        val h = Harness(this, kmrResponse = { if (hKmrCount++ == 0) withContext(NonCancellable) { response.await() } else AuthenticatedResponse(200, successBody) })
        advanceUntilIdle()
        val machine = RemotePlaybackSourceStateMachine(this, h.repository)
        val entry = PlaybackQueueEntry(song = searchSong(), source = PlaybackQueueSource.RemoteCatalog)
        machine.reconcile(listOf(entry), entry.occurrenceId)
        runCurrent()
        assertEquals(1, h.kmrCalls.size)
        machine.reconcile(listOf(entry), null)
        machine.reconcile(listOf(entry), entry.occurrenceId)
        runCurrent()
        assertEquals(2, h.kmrCalls.size)
        assertTrue(machine.stateFor(entry.occurrenceId) is RemotePlaybackSourceState.Resolved)
        val trackerCount = h.calls.count { it.endpoint == "/v5/url" }
        response.complete(AuthenticatedResponse(200, successBody.replace("222", "999")))
        advanceUntilIdle()
        assertEquals(trackerCount, h.calls.count { it.endpoint == "/v5/url" })
        assertEquals("222", h.calls.last().query["album_audio_id"])
        machine.release()
    }

    private var hKmrCount = 0

    private fun request(
        song: Song,
        catalogRef: RemoteCatalogRef = requireNotNull(RemoteCatalogRef.parseCanonicalId(song.id)),
        albumAudioId: String? = song.providerAlbumAudioId,
        albumId: String? = song.providerAlbumId,
    ) = RemotePlaybackSourceRequest(
        catalogRef, song.hash, song.playbackAccess, AudioQuality.Standard, albumAudioId, albumId,
    )

    private fun searchSong(): Song {
        val parsed = KugouSearchResponseParser().parse("""{"status":1,"error_code":0,"data":{"total":1,"lists":[
            {"MixSongID":111,"SongID":777,"FileHash":"$HASH","OriSongName":"fixture","SingerName":"fixture","AlbumID":444}]}}""")
        return (parsed as RemoteDataResult.Success).value.songs.single().song
    }

    private class Harness(
        scope: CoroutineScope,
        access: PlaybackAccess = PlaybackAccess.VipRequired,
        privilege: KugouPrivilegeEvidence = KugouPrivilegeEvidence(access, mapOf(AudioQuality.Standard to HASH)),
        kmrResponse: suspend () -> AuthenticatedResponse = { AuthenticatedResponse(200, successBody) },
        loginCredential: AccountCredentialEnvelope? = null,
    ) {
        val calls = mutableListOf<AuthenticatedRequest>()
        val kmrCalls get() = calls.filter { it.endpoint == "/kmr/v2/audio" }
        var anonymousCalls = 0
        private val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), token = "fixture-token", credentialVersion = 1)
        private val device = InstallDeviceIdentity("install", "seed", "123", "uuid", "android-test", "fixture-dfid")
        private val store = object : AccountCredentialStore {
            var value: AccountCredentialEnvelope? = credential
            override fun load() = value
            override fun replace(envelope: AccountCredentialEnvelope) { value = envelope }
            override fun clear() { value = null }
        }
        private val gateway = object : AuthProviderGateway {
            override suspend fun registerDevice(device: InstallDeviceIdentity, credential: AccountCredentialEnvelope?) = AuthGatewayResult.Success(DeviceRegistrationResult("fixture-dfid"))
            override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> = error("unused")
            override suspend fun pollQrChallenge(challenge: QrLoginChallenge, device: InstallDeviceIdentity): AuthGatewayResult<QrPollResult> = error("unused")
            override suspend fun sendSmsCode(phone: MainlandChinaPhone, device: InstallDeviceIdentity): AuthGatewayResult<SmsSendReceipt> = error("unused")
            override suspend fun loginBySms(phone: MainlandChinaPhone, verificationCode: String, device: InstallDeviceIdentity) = AuthGatewayResult.Success(loginCredential ?: credential)
            override fun authenticatedExecutor(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) = AuthenticatedRequestExecutor { req ->
                calls += req
                when (req.endpoint) {
                    "/kmr/v2/audio" -> kmrResponse()
                    "/v1/user_verify" -> AuthenticatedResponse(200, """{"status":1,"data":{"auth":"fixture-user-auth"}}""")
                    "/v1/authorization" -> AuthenticatedResponse(200, """{"status":1,"data":{"auth":"fixture-track-auth","open_time":"1"}}""")
                    "/v5/url" -> AuthenticatedResponse(200, """{"status":1,"url":["https://cdn.example/fixture.mp3"]}""")
                    else -> error("Unexpected request")
                }
            }
        }
        val runtime = ProductionAuthRuntime(ProductionAuthController(
            InstallDeviceIdentityOwner(object : InstallDeviceIdentityStore {
                override fun load() = device
                override fun replace(identity: InstallDeviceIdentity) = error("unused")
            }, InstallDeviceIdentityFactory()), store, gateway,
            secureSessionValidator = object : SecureSessionValidator {
                override val isConfiguredByEvidence = true
                override suspend fun validate(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) = AuthGatewayResult.Success(credential)
            },
        ), scope)
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(privilege) },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                anonymousCalls++
                KugouSourceResponseParser().parse("""{"status":1,"url":["https://cdn.example/fixture.mp3"]}""")
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceRemoteDataSource(KugouAuthenticatedTrackerClient(runtime)),
        )
    }

    companion object {
        private const val HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        private const val OTHER_HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        private val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "111")
        private val successBody = """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"audio_id":333,"album_id":444},"audio_info":{"hash":"$HASH"}}]}"""
    }

    @Test fun reviewerStandardUnusedMalformedAndMismatchReachAuthenticatedSource() = runTest {
        val privilege=KugouPrivilegeEvidence(PlaybackAccess.VipRequired,
            mapOf(AudioQuality.Standard to HASH, AudioQuality.HighQuality to OTHER_HASH))
        for (extra in listOf("\"hash_flac\":\"broken\"", "\"hash_high\":\"broken\"",
            "\"hash_320\":\"cccccccccccccccccccccccccccccccc\"")) {
            val body=successBody.replace("\"hash\":\"$HASH\"", "\"hash\":\"$HASH\",$extra")
            val h=Harness(this,privilege=privilege,kmrResponse={AuthenticatedResponse(200,body)})
            advanceUntilIdle()
            assertTrue(h.repository.resolve(request(searchSong())) is RemotePlaybackSourceResult.Success)
            assertEquals(1,h.calls.count{it.endpoint=="/v5/url"})
            assertEquals(HASH,h.calls.last().query["hash"])
            assertEquals(0,h.anonymousCalls)
        }
    }
    @Test fun reviewerStandardSelectedAllHighTiersRejectMalformedAndMismatch() = runTest {
        for ((quality,field) in listOf(AudioQuality.HighQuality to "hash_320",
            AudioQuality.SuperQuality to "hash_flac",AudioQuality.HiRes to "hash_high")) {
            for (observed in listOf("broken","cccccccccccccccccccccccccccccccc")) {
                val privilege=KugouPrivilegeEvidence(PlaybackAccess.VipRequired,
                    mapOf(AudioQuality.Standard to HASH,quality to OTHER_HASH))
                val body=successBody.replace("\"hash\":\"$HASH\"","\"hash\":\"$HASH\",\"$field\":\"$observed\"")
                val h=Harness(this,privilege=privilege,kmrResponse={AuthenticatedResponse(200,body)})
                advanceUntilIdle()
                assertTrue(h.repository.resolve(request(searchSong()).copy(requestedQuality=quality)) is RemotePlaybackSourceResult.Failure)
                assertEquals(0,h.calls.count{it.endpoint=="/v5/url"})
            }
        }
    }
    @Test fun reviewerStandardSelectedMalformedMustBeDiagnosedLocally() = runTest {
        val privilege=KugouPrivilegeEvidence(PlaybackAccess.VipRequired,
            mapOf(AudioQuality.Standard to HASH,AudioQuality.HighQuality to OTHER_HASH))
        val body=successBody.replace("\"hash\":\"$HASH\"","\"hash\":\"$HASH\",\"hash_320\":\"broken\"")
        val h=Harness(this,privilege=privilege,kmrResponse={AuthenticatedResponse(200,body)})
        advanceUntilIdle()
        val lines=mutableListOf<String>()
        com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics.setObserverForTesting{lines+=it.render()}
        try {
            withContext(com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt(93001L)) {
                assertTrue(h.repository.resolve(request(searchSong()).copy(requestedQuality=AudioQuality.HighQuality)) is RemotePlaybackSourceResult.Failure)
            }
        } finally {com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics.setObserverForTesting(null)}
        println(lines.joinToString("\n"))
        assertFalse("Selected rendition must not be reported as canonical IDENTITY_REJECT",lines.any{it.contains("event=IDENTITY_REJECT")})
    }}
