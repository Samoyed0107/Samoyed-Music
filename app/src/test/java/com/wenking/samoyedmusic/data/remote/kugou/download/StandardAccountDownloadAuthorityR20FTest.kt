package com.wenking.samoyedmusic.data.remote.kugou.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestSigner
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.download.*
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadOption
import com.wenking.samoyedmusic.feature.playlist.verifyStandardDownloadAdmissions
import kotlinx.coroutines.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class StandardAccountDownloadAuthorityR20FTest {
    private val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "179952251")
    private val query = DownloadCapabilityQuery(ref, HASH)

    private class Session {
        var current = true
        var namespace = KugouSessionNamespace.STANDARD
        var generation = 1L
        var account = AccountIdentity(AccountProvider.KUGOU, "42")
        var onDispatch: suspend (AuthenticatedRequest) -> Unit = {}
        var profile = """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":6}}"""
        var privilege = privilegeBody()
        var status = 200
        var invalidations = 0
        val calls = mutableListOf<AuthenticatedRequest>()
        val context get() = AuthenticatedRequestContext(
            account, SessionGeneration(generation, namespace), AccountProvider.KUGOU,
            AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            AuthenticatedRequestExecutor { request ->
                calls += request
                onDispatch(request)
                when (request.endpoint) {
                    "/kmr/v2/audio" -> AuthenticatedResponse(200,
                        """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$HASH"}}]}""")
                    "/v3/get_my_info" -> AuthenticatedResponse(200, profile)
                    STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT -> AuthenticatedResponse(status, privilege)
                    else -> error("Unexpected authenticated request")
                }
            }, sessionNamespace = namespace,
        )
        fun authority() = KugouStandardDownloadPrivilegeAuthority({ context }, { current && it.sessionNamespace == namespace && it.sessionGeneration.value == generation && it.accountIdentity == account }, { invalidations++ })
    }

    @Test fun anonymousFalseDenialIsNotCurrentAccountDenial() = runBlocking {
        assertTrue(mapDownloadAccess(0, 8, 4, 3) is DownloadAccess.Unavailable)
        val session = Session()
        val result = KugouStandardDownloadQualityCapabilityRepository(session.authority()).query(query) as DownloadCapabilityResult.Success
        assertEquals(DownloadAccess.VipRequired, result.capabilities.single().access)
        assertEquals(listOf("/kmr/v2/audio", "/v3/get_my_info", STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT), session.calls.map { it.endpoint })
        assertTrue(session.calls.all { it.backend == KugouBackend.STANDARD })
        assertEquals("6", session.calls.last().query["vip"])
        assertEquals("222", session.calls.last().query["album_audio_id"])
    }

    @Test fun actualSourceRepositoryBypassesAnonymousDenialAndUsesExactAccountTier() = runBlocking {
        val session = Session()
        var sourceCalls = 0
        val repository = sourceRepository(session.authority()) { hash, quality ->
            sourceCalls++
            assertEquals(HASH, hash)
            assertEquals(AudioQuality.Standard, quality)
            source()
        }
        val result = repository.resolve(request()) as DownloadSourceResult.Success
        assertEquals(1, sourceCalls)
        assertEquals(DownloadSourceAuthorityScope.CurrentAccountSession, result.descriptor.authorityScope)
        assertEquals(HASH, result.descriptor.providerRenditionHash)
        assertEquals(456L, result.descriptor.expectedFileSize)
    }

    @Test fun pickerOperationScopeReusesOneIdentityProfilePrivilegeSnapshotForExactSource() = runBlocking {
        val session = Session().apply { privilege = privilegeBody("0,99,4,3") }
        val authority = session.authority()
        var sourceCalls = 0
        val sources = sourceRepository(authority) { hash, quality ->
            sourceCalls++
            assertEquals(HASH, hash)
            assertEquals(AudioQuality.Standard, quality)
            source()
        }
        val admissions = DownloadSourceStandardAdmissionRepository(sources)
        val capabilities = KugouStandardDownloadQualityCapabilityRepository(authority)
        val song = Song(
            ref.canonicalId(), HASH, "Fixture", "Fixture", null, null, 1000,
            AudioQuality.Standard, PlaybackAccess.Free,
        )

        admissions.withVerificationContext(song, operationGeneration = 77L) {
            val advertised = capabilities.query(DownloadCapabilityQuery.fromSong(song)!!)
            assertTrue(advertised is DownloadCapabilityResult.Success)
            val exact = admissions.verify(song, AudioQuality.Standard)
            assertTrue(exact is StandardDownloadQualityAdmission.Authorized)
        }

        assertEquals(1, session.calls.count { it.endpoint == "/kmr/v2/audio" })
        assertEquals(1, session.calls.count { it.endpoint == "/v3/get_my_info" })
        assertEquals(1, session.calls.count { it.endpoint == STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT })
        assertEquals(1, sourceCalls)
    }

    @Test fun currentAccountPurchaseOnlyStillNeverCallsSourceWithoutPurchasedEvidence() = runBlocking {
        val session = Session().apply { privilege = privilegeBody("0,2,4,1") }
        val result = sourceRepository(session.authority()) { _, _ ->
            error("Purchase-only source must not run without Purchased evidence")
        }.resolve(request())
        assertTrue((result as DownloadSourceResult.Failure).failure is DownloadSourceFailure.AccessRestricted)
    }

    @Test fun currentAccountUnknownTupleIsUnresolvedAndProviderSourceRemainsAuthority() = runBlocking {
        val session = Session().apply { privilege = privilegeBody("0,99,4,3") }
        val snapshot = (session.authority().fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.Unresolved,
            snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )
        var sourceCalls = 0
        val success = sourceRepository(session.authority()) { hash, quality ->
            sourceCalls++
            assertEquals(HASH, hash)
            assertEquals(AudioQuality.Standard, quality)
            source()
        }.resolve(request())
        assertTrue(success is DownloadSourceResult.Success)
        assertEquals(1, sourceCalls)

        val denied = sourceRepository(session.authority()) { _, _ ->
            source(status = 2, fail = listOf("pkg"))
        }.resolve(request())
        assertTrue(denied is DownloadSourceResult.Failure)
    }

    @Test fun currentAccountUnknownTupleSurvivesSupportedProductionConfirmationGuard() = runBlocking {
        val session = Session().apply { privilege = privilegeBody("0,99,4,3") }
        val preparationAuthority = VipPreparationAuthority("a".repeat(64), "b".repeat(64))
        var sourceCalls = 0
        val exactSources = sourceRepository(session.authority()) { hash, quality ->
            sourceCalls++
            assertEquals(HASH, hash)
            assertEquals(AudioQuality.Standard, quality)
            source()
        }
        var preparationCalls = 0
        val graph = StandardVipProductionAssembly(
            privilege = session.authority(),
            sources = exactSources,
            ledger = object : VipPreparationLedger {
                override fun read(key: String): VipPreparationRecord? = null
                override fun reserve(key: String, sessionFence: String): VipPreparationReservation =
                    error("Unresolved exact-source success must not reserve preparation")
                override fun finish(key: String, sessionFence: String, state: VipPreparationState) =
                    error("Unresolved exact-source success must not finish preparation")
            },
            authority = { preparationAuthority },
            port = object : StandardVipPreparationPort {
                override val supported = true
                override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                    preparationCalls++
                    error("Unresolved exact-source success must not prepare")
                }
            },
        )
        val song = Song(
            id = ref.canonicalId(),
            hash = HASH,
            title = "Fixture",
            artist = "Fixture",
            album = null,
            artworkUrl = null,
            durationMs = 1000,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Free,
            providerAlbumAudioId = "222",
            providerAlbumId = "444",
        )
        val generation = StandardDownloadAuthorityGeneration(
            KugouBackend.STANDARD,
            SessionGeneration(session.generation, KugouSessionNamespace.STANDARD),
        )
        val result = graph.confirmation.confirm(
            songs = listOf(song),
            quality = AudioQuality.Standard,
            authorityGeneration = generation,
            isAuthorityCurrent = { candidate -> candidate == generation && session.current },
        ) { songs, quality ->
            assertEquals(AudioQuality.Standard, quality)
            ManagedDownloadBatchResult(songs.size, songs.size, 0, 0, 0, 0)
        }

        val diagnostic = "result=$result sourceCalls=$sourceCalls preparationCalls=$preparationCalls"
        assertEquals(diagnostic, 1, result.newlyAdmittedCount)
        assertEquals(diagnostic, 0, result.admissionFailedCount)
        assertEquals(0, preparationCalls)
        assertEquals("confirmation must collapse equivalent pre-source checks into one exact Provider Source read", 1, sourceCalls)
    }

    @Test fun r20hAuthenticatedR20GTupleContinuesToExactSourceButIsNotAuthorizedOnDenial() = runBlocking {
        val session = Session().apply { privilege = privilegeBody("0,8,4,3") }
        assertTrue(mapDownloadAccess(0, 8, 4, 3) is DownloadAccess.Unavailable)
        val snapshot = (session.authority().fetch(query) as RemoteDataResult.Success).value
        assertEquals(KugouDownloadProviderPrivilege(0, 8, 4, 3),
            snapshot.evidence.renditions.getValue(AudioQuality.Standard).providerPrivilege)
        assertEquals(DownloadAccess.VipRequired, snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access)
        var sourceCalls = 0
        val denied = sourceRepository(session.authority()) { _, _ -> sourceCalls++; source(status = 2) }.resolve(request())
        assertTrue(denied is DownloadSourceResult.Failure)
        assertEquals(1, sourceCalls)
        val success = sourceRepository(session.authority()) { hash, quality ->
            assertEquals(HASH, hash)
            assertEquals(AudioQuality.Standard, quality)
            source()
        }.resolve(request())
        assertTrue(success is DownloadSourceResult.Success)
    }

    @Test fun r41VipCandidateSourceProbeIsReadOnlyAndExact() = runBlocking {
        assertTrue(mapDownloadAccess(2, 10, 0, 0) is DownloadAccess.Unavailable)
        val vip = Session().apply { privilege = privilegeBody("2,10,0,0") }
        val snapshot = (vip.authority().fetch(query) as RemoteDataResult.Success).value
        assertEquals(KugouDownloadProviderPrivilege(2, 10, 0, 0),
            snapshot.evidence.renditions.getValue(AudioQuality.Standard).providerPrivilege)
        assertEquals(DownloadAccess.ExactSourceCandidate,
            snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access)
        var calls = 0
        val denied = sourceRepository(vip.authority()) { _, _ -> calls++; source(status = 2) }.resolve(request())
        assertTrue(denied is DownloadSourceResult.Failure)
        assertEquals(1, calls)
        for (invalid in listOf(source(status = 2, fail = listOf("buy")),
            source(status = 2, fail = listOf("pkg")), source(hash = HQ), source(urls = emptyList()),
            source().copy(qualityMarker = "320"))) {
            assertTrue(sourceRepository(vip.authority()) { _, _ -> invalid }.resolve(request()) is DownloadSourceResult.Failure)
        }
        assertTrue(sourceRepository(vip.authority()) { _, _ -> source().copy(isHashBackup = 1) }.resolve(request()) is DownloadSourceResult.Success)
        val verified = sourceRepository(vip.authority()) { hash, quality ->
            assertEquals(HASH, hash)
            assertEquals(AudioQuality.Standard, quality)
            source()
        }.resolve(request()) as DownloadSourceResult.Success
        assertEquals(DownloadSourceAuthorityScope.CurrentAccountSession, verified.descriptor.authorityScope)
        val free = Session().apply {
            profile = """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":0}}"""
            privilege = privilegeBody("2,10,0,0").replace("\"vip_type\":6", "\"vip_type\":0")
        }
        val freeSnapshot = (free.authority().fetch(query) as RemoteDataResult.Success).value
        assertTrue(freeSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access is DownloadAccess.Unavailable)
        val profileAndPrivilegeVipDiffer = Session().apply { privilege = privilegeBody("2,10,0,0").replace("\"vip_type\":6", "\"vip_type\":0") }
        assertTrue(profileAndPrivilegeVipDiffer.authority().fetch(query) is RemoteDataResult.Success)
        val switched = Session().apply { privilege = privilegeBody("2,10,0,0") }
        val before = (switched.authority().fetch(query) as RemoteDataResult.Success).value
        switched.generation++
        assertFalse(switched.authority().isCurrent(before))
    }

    @Test fun r42NeutralZeroQualityMarkerDoesNotOverrideExactCandidateSource() = runBlocking {
        val vip = Session().apply { privilege = privilegeBody("2,10,0,0") }
        val neutral = sourceRepository(vip.authority()) { _, _ -> source(q = "0") }.resolve(request())
        assertTrue(neutral is DownloadSourceResult.Success)

        for (conflicting in listOf("320", "garbage")) {
            val rejected = sourceRepository(vip.authority()) { _, _ -> source(q = conflicting) }.resolve(request())
            assertTrue(rejected is DownloadSourceResult.Failure)
        }
    }

    @Test fun r20hPickerCandidateActuallyInvokesExistingAdmissionAndSource() = runBlocking {
        val session = Session().apply { privilege = privilegeBody("0,8,4,3") }
        val capability = (KugouStandardDownloadQualityCapabilityRepository(session.authority()).query(query)
            as DownloadCapabilityResult.Success).capabilities.single()
        var sources = 0
        val repository = DownloadSourceStandardAdmissionRepository(sourceRepository(session.authority()) { _, _ ->
            sources++
            source()
        })
        val song = Song(ref.canonicalId(), HASH, "Fixture", "Fixture", null, null, 1000,
            AudioQuality.Standard, PlaybackAccess.Free)
        val batch = verifyStandardDownloadAdmissions(
            song,
            listOf(PlaylistDownloadOption(AudioQuality.Standard, "Standard", null, true,
                downloadAccess = capability.access)),
            repository,
            StandardDownloadAuthorityGeneration(KugouBackend.STANDARD, SessionGeneration(1)),
            { true },
        )
        assertEquals(1, sources)
        assertTrue(batch.admissions.getValue(AudioQuality.Standard) is StandardDownloadQualityAdmission.Authorized)
    }

    @Test fun r20hNonVipAndMismatchedVipCannotPromoteTuple() = runBlocking {
        val nonVip = Session().apply {
            profile = """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":0}}"""
            privilege = privilegeBody("0,8,4,3").replace("\"vip_type\":6", "\"vip_type\":0")
        }
        val evidence = (nonVip.authority().fetch(query) as RemoteDataResult.Success).value.evidence
        assertTrue(evidence.capabilities.getValue(AudioQuality.Standard).access is DownloadAccess.Unavailable)
        val profileAndPrivilegeVipDiffer = Session().apply { privilege = privilegeBody("0,8,4,3").replace("\"vip_type\":6", "\"vip_type\":0") }
        assertTrue(profileAndPrivilegeVipDiffer.authority().fetch(query) is RemoteDataResult.Success)
    }

    @Test fun standardPermissionCannotAuthorizeAbsentHigherTiers() = runBlocking {
        val session = Session()
        val repository = sourceRepository(session.authority()) { _, _ -> error("Absent tier must not dispatch") }
        for (quality in listOf(AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes)) {
            val result = repository.resolve(request(quality)) as DownloadSourceResult.Failure
            assertTrue(result.failure is DownloadSourceFailure.InvalidSource)
        }
    }

    @Test fun everyAdvertisedTierUsesItsOwnHashAndAccess() = runBlocking {
        val session = Session().apply { privilege = privilegeBody().replace("\"relate_goods\":[]",
            """"relate_goods":[{"quality":"320","hash":"$HQ","status":0,"privilege":10,"fail_process":4,"pay_type":3}]""") }
        val result = sourceRepository(session.authority()) { hash, quality ->
            assertEquals(HQ, hash)
            assertEquals(AudioQuality.HighQuality, quality)
            source(hash = HQ, q = "320")
        }.resolve(request(AudioQuality.HighQuality)) as DownloadSourceResult.Success
        assertEquals(AudioQuality.HighQuality, result.descriptor.resolvedQuality)
    }

    @Test fun accountAllowedButFinalSourceDenialAndMalformedSourceStillFail() = runBlocking {
        val failures = listOf(source(status = 2), source(status = 2, fail = listOf("buy")), source(urls = emptyList()), source(hash = HQ))
        for (response in failures) {
            val result = sourceRepository(Session().authority()) { _, _ -> response }.resolve(request())
            assertTrue(result is DownloadSourceResult.Failure)
        }
    }

    @Test fun downstreamDenialCannotSubmitManagedDownload() = runBlocking {
        val repository = DownloadSourceStandardAdmissionRepository(sourceRepository(Session().authority()) { _, _ -> source(status = 2) })
        val song = Song(ref.canonicalId(), HASH, "Fixture", "Fixture", null, null, 1000, AudioQuality.Standard, PlaybackAccess.Free)
        var submitted = 0
        val result = admitVerifiedStandardDownloads(listOf(song), AudioQuality.Standard, repository,
            StandardDownloadAuthorityGeneration(KugouBackend.STANDARD, SessionGeneration(1)), { true }) { _, _ ->
            submitted++
            error("Rejected final source must not submit")
        }
        assertEquals(0, submitted)
        assertEquals(1, result.admissionFailedCount)
    }

    @Test fun sessionChangeAtEveryAsyncBoundaryRejectsOldCapability() = runBlocking {
        for (endpoint in listOf("/kmr/v2/audio", "/v3/get_my_info", STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT)) {
            val session = Session()
            session.onDispatch = { if (it.endpoint == endpoint) { session.generation++; session.account = AccountIdentity(AccountProvider.KUGOU, "99") } }
            assertTrue(KugouStandardDownloadQualityCapabilityRepository(session.authority()).query(query) is DownloadCapabilityResult.Failure)
            assertEquals(endpoint, session.calls.last().endpoint)
        }
    }

    @Test fun sourceCompletionAfterAccountChangeCannotPublishAuthorized() = runBlocking {
        val session = Session()
        val result = sourceRepository(session.authority()) { _, _ -> session.generation++; source() }.resolve(request())
        assertEquals(DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)), result)
    }

    @Test fun deferredOldAccountCompletionCannotReplaceNewAccountCapability() = runBlocking {
        val session = Session()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        session.onDispatch = { if (it.endpoint == STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT) {
            started.complete(Unit)
            withContext(NonCancellable) { release.await() }
        } }
        val pending = async { KugouStandardDownloadQualityCapabilityRepository(session.authority()).query(query) }
        started.await()
        session.generation++
        session.account = AccountIdentity(AccountProvider.KUGOU, "99")
        release.complete(Unit)
        assertEquals(DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired), pending.await())
    }

    @Test fun freeAccountAuthorityCannotOutliveSessionDuringPublicSourceResolution() = runBlocking {
        val session = Session().apply { privilege = privilegeBody("1,0,0,0") }
        val result = KugouDownloadSourceRepository(
            standardPrivilegeAuthority = session.authority(),
            privilegeDataSource = KugouDownloadPrivilegeDataSource { error("Standard cannot use anonymous privilege") },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ -> session.generation++; RemoteDataResult.Success(source()) },
        ).resolve(request())
        assertEquals(DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)), result)
    }

    @Test fun loggedOutAndLiteContextsNeverDispatchStandardAuthority() = runBlocking {
        val loggedOut = KugouStandardDownloadPrivilegeAuthority({ null }, { true })
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AuthRequired), loggedOut.fetch(query))
        val session = Session().apply { namespace = KugouSessionNamespace.LITE }
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AuthRequired), session.authority().fetch(query))
        assertTrue(session.calls.isEmpty())
    }

    @Test fun liteNeverBorrowsStandardAuthorityAndRetainsAnonymousTupleSemantics() = runBlocking {
        var anonymous = 0
        val repository = KugouDownloadSourceRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource { anonymous++; KugouDownloadPrivilegeResponseParser().parse(privilegeBody("0,8,4,3")) },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ -> error("Denied Lite source") },
            standardPrivilegeAuthority = object : StandardDownloadPrivilegeAuthority {
                override suspend fun fetch(query: DownloadCapabilityQuery): RemoteDataResult<StandardDownloadPrivilegeSnapshot> = error("Lite must not borrow Standard")
                override fun isCurrent(snapshot: StandardDownloadPrivilegeSnapshot) = error("Lite must not check Standard")
            },
        )
        assertTrue(repository.resolve(request(lite = true)) is DownloadSourceResult.Failure)
        assertEquals(1, anonymous)
    }

    @Test fun malformedIdentityConflictingTierAndMalformedProfileFailClosed() = runBlocking {
        val badBodies = listOf("{}", "[]", privilegeBody().replace("\"album_audio_id\":222", "\"album_audio_id\":999"),
            privilegeBody().replace("\"privilege\":10", "\"privilege\":10.5"),
            privilegeBody().replace("\"status\":1", "\"status\":1,\"status\":1"),
            privilegeBody().replace("\"relate_goods\":[]", """"relate_goods":[{"quality":"128","hash":"$HQ","status":0,"privilege":10,"fail_process":4,"pay_type":3}]"""))
        for (body in badBodies) {
            val session = Session().apply { privilege = body }
            assertTrue(session.authority().fetch(query) is RemoteDataResult.Failure)
        }
        for (profile in listOf("{}", """{"status":1,"data":{"vip_type":6.5}}""", """{"status":1,"data":{"userid":99,"vip_type":6}}""")) {
            val session = Session().apply { this.profile = profile }
            assertTrue(session.authority().fetch(query) is RemoteDataResult.Failure)
            assertFalse(session.calls.any { it.endpoint == STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT })
        }
    }

    @Test fun currentUnauthorizedResponseInvalidatesAndNeverReturnsCapability() = runBlocking {
        val session = Session().apply { status = 401 }
        assertTrue(session.authority().fetch(query) is RemoteDataResult.Failure)
        assertEquals(1, session.invalidations)
    }

    @Test fun cancelledIgnoringTransportCannotPublishOldCapability() = runBlocking {
        val session = Session()
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        session.onDispatch = { if (it.endpoint == STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT) {
            started.complete(Unit); withContext(NonCancellable) { response.await() }
        } }
        var published = false
        val job = launch { session.authority().fetch(query); published = true }
        started.await(); job.cancel(); response.complete(Unit); job.join()
        assertFalse(published)
    }

    @Test fun policyUsesCapturedV1ContractAndCanonicalCredentialsAndSignature() {
        val policy = productionAuthenticatedRequestPolicies().getValue(STANDARD_DOWNLOAD_PRIVILEGE_PURPOSE)
        val logical = standardDownloadPrivilegeRequest(HASH, "444", "222", 6)
        val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "synthetic-token", credentialVersion = 1)
        val device = InstallDeviceIdentity("install", "seed", "mid", "uuid", "device", "dfid")
        val request = policy.prepare(logical, credential, device).request
        assertEquals("POST", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals(STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT, request.url.encodedPath)
        assertEquals("goodsmstore.kugou.com", request.header("x-router"))
        assertEquals("42", request.url.queryParameter("userid"))
        assertEquals("synthetic-token", request.url.queryParameter("token"))
        val buffer = Buffer(); request.body!!.writeTo(buffer); val body = buffer.readUtf8()
        val json = JsonParser.parseString(body).asJsonObject
        assertEquals("download", json.get("behavior").asString)
        assertEquals(6, json.get("vip").asInt)
        assertEquals(1, json.get("need_userinfo").asInt)
        assertEquals("synthetic-token", json.get("token").asString)
        assertEquals("222", json.getAsJsonArray("resource").single().asJsonObject.get("album_audio_id").asString)
        val unsigned = request.url.queryParameterNames.filterNot { it == "signature" }.associateWith { request.url.queryParameter(it)!! }
        assertEquals(KugouRequestSigner.sign(unsigned, body), request.url.queryParameter("signature"))
        for (bad in listOf(logical.copy(backend = KugouBackend.LITE), logical.copy(endpoint = "/v2/get_res_privilege/lite"),
            logical.copy(method = "GET"), logical.copy(query = logical.query + ("token" to "caller-token")), logical.copy(body = "{}"))) {
            assertThrows(UnacceptedAuthProviderWireException::class.java) { policy.prepare(bad, credential, device) }
        }
    }

    private fun request(quality: AudioQuality = AudioQuality.Standard, lite: Boolean = false) = DownloadRequestIdentity(ref, quality, HASH,
        backendProvenance = KugouBackendProvenance.Known(if (lite) KugouBackend.LITE else KugouBackend.STANDARD))

    private fun sourceRepository(authority: StandardDownloadPrivilegeAuthority, response: (String, AudioQuality) -> KugouDownloadSourceEvidence) =
        KugouDownloadSourceRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource { KugouDownloadPrivilegeResponseParser().parse(privilegeBody("0,8,4,3")) },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ -> error("VIP source must use authenticated dispatch") },
            standardPrivilegeAuthority = authority,
            authenticatedSourceDataSource = object : KugouAuthenticatedDownloadSourceDataSource {
                override suspend fun fetch(albumAudioId: String, fileHash: String, requestedQuality: AudioQuality): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> = error("Must hydrate identity")
                override suspend fun fetchWithIdentity(fileHash: String, requestedQuality: AudioQuality, identityLookup: KugouAudioIdentityLookup) =
                    KugouAuthenticatedTrackerDataResult.Success(response(fileHash, requestedQuality))
            },
        )

    private fun source(status: Int = 1, hash: String = HASH, q: String = "128", fail: List<String> = emptyList(), urls: List<String> = listOf("https://fsandroid.kugou.com/fixture.mp3")) =
        KugouDownloadSourceEvidence(status, null, null, null, urls, emptyList(), "mp3", 1000, 128000, 456, hash, null, q, fail, 0)

    companion object {
        private const val HASH = "bb3a52a28c6c0c00b25b1908c52f30f0"
        private const val HQ = "43df44a29889ace7a53fab2b5c4e1182"
        private fun privilegeBody(tuple: String = "0,10,4,3"): String {
            val t = tuple.split(',')
            return """{"status":1,"error_code":0,"userinfo":{"vip_type":6},"data":[{"quality":"128","hash":"$HASH","album_id":"444","album_audio_id":222,"status":${t[0]},"privilege":${t[1]},"fail_process":${t[2]},"pay_type":${t[3]},"relate_goods":[]}]}"""
        }
    }
}
