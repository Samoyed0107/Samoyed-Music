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
class TwoBlockerR2StandardReviewerTest {
    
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

    
    fun knownAlbumAudioIdSkipsHydrationAndKeepsAuthenticatedRoute() = runTest {
        val h = Harness(this)
        advanceUntilIdle()
        assertTrue(h.repository.resolve(request(searchSong(), albumAudioId = "555")) is RemotePlaybackSourceResult.Success)
        assertEquals(0, h.kmrCalls.size)
        assertEquals(listOf("/v1/user_verify", "/v1/authorization", "/v5/url"), h.calls.map { it.endpoint })
        assertEquals("555", h.calls.last().query["album_audio_id"])
    }

    
    fun freeWithoutAlbumAudioIdKeepsAnonymousMediaSourceContract() = runTest {
        val h = Harness(this, access = PlaybackAccess.Free)
        advanceUntilIdle()
        val result = h.repository.resolve(request(searchSong())) as RemotePlaybackSourceResult.Success
        assertEquals("https://cdn.example/fixture.mp3", result.source.uri)
        assertEquals(1, h.anonymousCalls)
        assertEquals(0, h.calls.size)
    }

    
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
        mediaResponse: ((AuthenticatedRequest) -> AuthenticatedResponse)? = null,
        loginCredential: AccountCredentialEnvelope? = null,
        verifyResponse: (() -> AuthenticatedResponse)? = null,
        grantResponse: (() -> AuthenticatedResponse)? = null,
        privilegeHook: suspend () -> Unit = {},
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
                    "/v1/user_verify" -> verifyResponse?.invoke() ?: AuthenticatedResponse(200, """{"status":1,"data":{"auth":"fixture-user-auth"}}""")
                    "/v1/authorization" -> grantResponse?.invoke() ?: AuthenticatedResponse(200, """{"status":1,"data":{"auth":"fixture-track-auth","open_time":"1"}}""")
                    "/v5/url" -> mediaResponse?.invoke(req) ?: AuthenticatedResponse(200, """{"status":1,"url":["https://cdn.example/fixture.mp3"]}""")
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
            privilegeDataSource = KugouPrivilegeDataSource { privilegeHook(); RemoteDataResult.Success(privilege) },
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
    private fun reviewerPrivilege() = KugouPrivilegeEvidence(PlaybackAccess.VipRequired,
        mapOf(AudioQuality.Standard to HASH, AudioQuality.HiRes to OTHER_HASH,
            AudioQuality.SuperQuality to "c".repeat(32)))
    private fun reviewerIdentityBody() = successBody.replace("\"hash\":\"$HASH\"",
        "\"hash\":\"$HASH\",\"hash_high\":\"$OTHER_HASH\",\"hash_flac\":\"${"c".repeat(32)}\"")
    private fun reviewerSource(req: AuthenticatedRequest) = AuthenticatedResponse(200,
        """{"status":1,"url":["https://cdn.example/fixture.flac"],"hash":"${req.query["hash"]}","extName":"flac","bitRate":900000,"timeLength":1000,"fileSize":10000}""")

     fun reviewerHydration404MustNotFallBackToSq() = runTest {
        var hydration = 0
        val h = Harness(this, privilege = reviewerPrivilege(), kmrResponse = {
            hydration++
            if (hydration == 1) AuthenticatedResponse(404, "{}")
            else AuthenticatedResponse(200, reviewerIdentityBody())
        }, mediaResponse = ::reviewerSource)
        advanceUntilIdle()
        val result = h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes))
        val sourceQualities = h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] }
        println("C-P01 actual=$result hydrationCalls=$hydration sourceQualities=$sourceQualities")
        assertTrue("Identity hydration 404 must be terminal, observed $result, hydration=$hydration sourceQualities=$sourceQualities",
            result is RemotePlaybackSourceResult.Failure)
        assertEquals(1, hydration)
        assertTrue(sourceQualities.isEmpty())
    }

     fun reviewerMediaMissingAfterValidIdentityFallsBackToSq() = runTest {
        val h = Harness(this, privilege = reviewerPrivilege(),
            kmrResponse = { AuthenticatedResponse(200, reviewerIdentityBody()) }, mediaResponse = { req ->
                if (req.query["quality"] == "high") AuthenticatedResponse(200,
                    """{"status":0,"error_code":35104,"url":[]}""") else reviewerSource(req)
            })
        advanceUntilIdle()
        val result = h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes))
        println("C-P02 actual=$result sourceQualities=${h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] }}")
        assertTrue(result is RemotePlaybackSourceResult.Success)
        val value = (result as RemotePlaybackSourceResult.Success).source
        assertEquals(AudioQuality.SuperQuality, value.resolvedQuality)
        assertEquals("c".repeat(32), value.favoriteWriteMetadata?.providerHash)
        assertEquals(listOf("high", "flac"), h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] })
    }

     fun reviewerHydrationNetworkRemainsTerminal() = runTest {
        val h = Harness(this, privilege = reviewerPrivilege(), kmrResponse = { AuthenticatedResponse(599, "{}") })
        advanceUntilIdle()
        val result = h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes))
        assertTrue(result is RemotePlaybackSourceResult.Failure)
        assertEquals(RemotePlaybackSourceFailure.Transport(RemoteDataError.Network),
            (result as RemotePlaybackSourceResult.Failure).failure)
        assertEquals(1, h.kmrCalls.size)
        assertTrue(h.calls.none { it.endpoint == "/v5/url" })
    }
    @Test fun a02TwoActualMediaMissesReachHqWithActualMetadata() = runTest {
        val hq = "d".repeat(32)
        val privilege = reviewerPrivilege().copy(qualityHashes = reviewerPrivilege().qualityHashes + (AudioQuality.HighQuality to hq))
        val body = reviewerIdentityBody().replace("\"hash_flac\"", "\"hash_320\":\"" + hq + "\",\"hash_flac\"")
        val h = Harness(this, privilege = privilege, kmrResponse = { AuthenticatedResponse(200, body) }, mediaResponse = { wire ->
            if (wire.query["quality"] in listOf("high", "flac"))
                AuthenticatedResponse(200, """{"status":0,"error_code":35104,"url":[]}""")
            else reviewerSource(wire)
        })
        advanceUntilIdle()
        val result = h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes))
        assertTrue(result.toString(), result is RemotePlaybackSourceResult.Success)
        val source = (result as RemotePlaybackSourceResult.Success).source
        assertEquals(AudioQuality.HighQuality, source.resolvedQuality)
        assertEquals(hq, source.favoriteWriteMetadata?.providerHash)
        assertEquals(listOf("high", "flac", "320"), h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] })
    }

    @Test fun a03ToA08HydrationFailureMatrixNeverDispatchesLowerSource() = runTest {
        val responses = listOf(AuthenticatedResponse(404, "{}"), AuthenticatedResponse(599, "{}"),
            AuthenticatedResponse(429, "{}"), AuthenticatedResponse(200, "malformed"),
            AuthenticatedResponse(200, reviewerIdentityBody().replace(HASH, "f".repeat(32))), AuthenticatedResponse(401, "{}"))
        responses.forEachIndexed { index, bad ->
            var hydration = 0
            val h = Harness(this, privilege = reviewerPrivilege(), kmrResponse = {
                hydration++
                if (hydration == 1) bad else AuthenticatedResponse(200, reviewerIdentityBody())
            }, mediaResponse = ::reviewerSource)
            advanceUntilIdle()
            val result = h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes))
            assertTrue("row=" + index + " " + result, result is RemotePlaybackSourceResult.Failure)
            assertEquals("row=" + index, 1, hydration)
            assertTrue("row=" + index, h.calls.none { it.endpoint == "/v5/url" })
        }
    }

    @Test fun a09LateHydrationAfterAccountSwitchIsTerminal() = runTest {
        val late = CompletableDeferred<AuthenticatedResponse>()
        val credentialB = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "84"), token = "fixture-B-token", credentialVersion = 2)
        val h = Harness(this, privilege = reviewerPrivilege(), kmrResponse = { withContext(NonCancellable) { late.await() } },
            mediaResponse = ::reviewerSource, loginCredential = credentialB)
        advanceUntilIdle()
        val old = (h.runtime.mediaAuthAvailability() as ProductionMediaAuthAvailability.Available).context
        val pending = async { h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes)) }
        runCurrent()
        h.runtime.logout()
        h.runtime.loginOperations.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800000000")), "fixture")
        late.complete(AuthenticatedResponse(200, reviewerIdentityBody()))
        assertTrue(pending.await() is RemotePlaybackSourceResult.Failure)
        assertFalse(h.runtime.isCurrent(old))
        assertEquals(1, h.kmrCalls.size)
        assertTrue(h.calls.none { it.endpoint == "/v5/url" })
    }

    @Test fun a11ToA15ActualMediaTransportAndMalformedStayTerminal() = runTest {
        val responses = listOf(AuthenticatedResponse(599, "{}"), AuthenticatedResponse(429, "{}"),
            AuthenticatedResponse(401, "{}"), AuthenticatedResponse(200, "malformed"))
        for (bad in responses) {
            val h = Harness(this, privilege = reviewerPrivilege(), kmrResponse = { AuthenticatedResponse(200, reviewerIdentityBody()) },
                mediaResponse = { bad })
            advanceUntilIdle()
            assertTrue(h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes)) is RemotePlaybackSourceResult.Failure)
            assertEquals(listOf("high"), h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] })
            assertEquals(1, h.kmrCalls.size)
        }
    }

    @Test fun provenanceUserVerify404MustNotMasqueradeAsMediaMissing() = runTest {
        var verify = 0
        val h = Harness(this, privilege = reviewerPrivilege(), kmrResponse = { AuthenticatedResponse(200, reviewerIdentityBody()) },
            mediaResponse = ::reviewerSource, verifyResponse = {
                if (++verify == 1) AuthenticatedResponse(404, "{}")
                else AuthenticatedResponse(200, """{"status":1,"data":{"auth":"fixture-user-auth"}}""")
            })
        advanceUntilIdle()
        val result = h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes))
        val media = h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] }
        println("R2-P01 userVerify404 actual=" + result + " hydrations=" + h.kmrCalls.size + " verify=" + verify + " media=" + media)
        assertTrue("User authentication 404 must be terminal: " + result + "; media=" + media, result is RemotePlaybackSourceResult.Failure)
        assertEquals(1, verify)
        assertTrue(media.isEmpty())
    }

    @Test fun provenanceTrackAuthorization404MustNotMasqueradeAsMediaMissing() = runTest {
        var grant = 0
        val h = Harness(this, privilege = reviewerPrivilege(), kmrResponse = { AuthenticatedResponse(200, reviewerIdentityBody()) },
            mediaResponse = ::reviewerSource, grantResponse = {
                if (++grant == 1) AuthenticatedResponse(404, "{}")
                else AuthenticatedResponse(200, """{"status":1,"data":{"auth":"fixture-track-auth","open_time":"1"}}""")
            })
        advanceUntilIdle()
        val result = h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes))
        val media = h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] }
        println("R2-P02 trackAuthorization404 actual=" + result + " hydrations=" + h.kmrCalls.size + " grant=" + grant + " media=" + media)
        assertTrue("Track authorization 404 must be terminal: " + result + "; media=" + media, result is RemotePlaybackSourceResult.Failure)
        assertEquals(1, grant)
        assertTrue(media.isEmpty())
    }

    @Test fun currentnessSessionSwitchDuringFallbackPrivilegeMustNotRebindOldAttempt() = runTest {
        var privileges = 0
        val atLowerPrivilege = CompletableDeferred<Unit>()
        val resumeLowerPrivilege = CompletableDeferred<Unit>()
        val credentialB = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "84"), token = "fixture-B-token", credentialVersion = 2)
        val h = Harness(this, privilege = reviewerPrivilege(), kmrResponse = { AuthenticatedResponse(200, reviewerIdentityBody()) },
            mediaResponse = { wire -> if (wire.query["quality"] == "high")
                AuthenticatedResponse(200, """{"status":0,"error_code":35104,"url":[]}""") else reviewerSource(wire) },
            loginCredential = credentialB, privilegeHook = {
                if (++privileges == 2) { atLowerPrivilege.complete(Unit); resumeLowerPrivilege.await() }
            })
        advanceUntilIdle()
        val old = (h.runtime.mediaAuthAvailability() as ProductionMediaAuthAvailability.Available).context
        val pending = async { h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes)) }
        runCurrent()
        assertTrue(atLowerPrivilege.isCompleted)
        assertEquals(listOf("high"), h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] })
        h.runtime.logout()
        h.runtime.loginOperations.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800000000")), "fixture")
        assertFalse(h.runtime.isCurrent(old))
        assertEquals("84", (h.runtime.mediaAuthAvailability() as ProductionMediaAuthAvailability.Available).context.accountIdentity.nativeUserId)
        resumeLowerPrivilege.complete(Unit)
        val result = pending.await()
        val media = h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] }
        println("R2-C01 actual=" + result + " oldCurrent=" + h.runtime.isCurrent(old) + " currentUser=84 privileges=" + privileges + " media=" + media)
        assertTrue("Old multi-candidate resolve must terminate after account/session replacement: " + result + "; media=" + media,
            result is RemotePlaybackSourceResult.Failure)
        assertEquals(listOf("high"), media)
    }

    @Test fun cancellationDuringHydrationCannotDispatchLowerCandidate() = runTest {
        val late = CompletableDeferred<AuthenticatedResponse>()
        val h = Harness(this, privilege = reviewerPrivilege(), kmrResponse = { late.await() }, mediaResponse = ::reviewerSource)
        advanceUntilIdle()
        val pending = async { h.repository.resolve(request(searchSong()).copy(requestedQuality = AudioQuality.HiRes)) }
        runCurrent()
        pending.cancelAndJoin()
        assertTrue(pending.isCancelled)
        assertEquals(1, h.kmrCalls.size)
        assertTrue(h.calls.none { it.endpoint == "/v5/url" })
    }
}
