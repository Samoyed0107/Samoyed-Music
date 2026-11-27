package com.wenking.samoyedmusic.data.remote.kugou.video

import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import com.wenking.samoyedmusic.feature.video.StandardMvAuthorizedSourceRepository
import com.wenking.samoyedmusic.feature.video.StandardMvSessionSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.download.*
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouStandardDownloadQualityCapabilityRepository

class StandardMvPrivilegeClientTest {
    private val hash = "0123456789abcdef0123456789abcdef"
    private val grant = """{"status":1,"error_code":0,"data":[{"id":123,"hash":"0123456789abcdef0123456789abcdef","level":2,"status":1,"privilege":0,"pay_type":0,"fail_process":0,"sale_mode":0}]}"""

    @Test fun sharedRuntimeGenerationReplacementAndLogoutInvalidateAudioAndBothMvAuthorities() = runTest {
        val runtime = runtime(this) { request ->
            AuthenticatedResponse(200, when (request.endpoint) {
                "/kmr/v2/audio" -> """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$hash"}}]}"""
                "/v3/get_my_info" -> """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":6}}"""
                "/v1/get_res_privilege/lite" -> """{"status":1,"error_code":0,"userinfo":{"vip_type":6},"data":[{"quality":"128","hash":"$hash","album_id":"444","album_audio_id":222,"status":2,"privilege":10,"fail_process":0,"pay_type":0,"relate_goods":[]}]}"""
                else -> grant
            })
        }
        advanceUntilIdle()
        val audio = com.wenking.samoyedmusic.data.remote.kugou.download.KugouStandardDownloadPrivilegeAuthority(runtime)
        val query = com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123"), hash,
        )
        val snapshot = (audio.fetch(query) as RemoteDataResult.Success).value
        val mv = StandardMvPrivilegeClient(runtime)
        val grants = StandardMvBehavior.entries.map { mv.check("123", 2, hash, it) }
        assertTrue(audio.isCurrent(snapshot))
        assertTrue(grants.all { it.decision == StandardMvDecision.GRANTED && mv.isCurrent(it) })
        assertEquals(DownloadAccess.ExactSourceCandidate, snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access)
        val request = DownloadRequestIdentity(query.songRef, AudioQuality.Standard, hash)
        val exactSource = DownloadSourceDescriptor(request, AudioQuality.Standard, AudioQuality.Standard,
            hash, DownloadContainerFamily.Mp3, "mp3", 128000, 1234, null,
            listOf("https://fixture.invalid/audio"), false, DownloadSourceAuthorityScope.CurrentAccountSession)
        val currentAuthority = {
            runtime.authenticatedRequestContext?.takeIf {
                runtime.isCurrent(it) && runtime.isCurrentSessionGeneration(it.sessionGeneration)
            }?.let(VipPreparationAuthority::from)
        }
        val guarded = PreparedStandardTransferSource(
            DownloadSourceRepository { DownloadSourceResult.Success(exactSource) },
            KugouStandardDownloadQualityCapabilityRepository(audio), currentAuthority,
        )
        assertTrue(guarded.resolve(request) is DownloadSourceResult.Failure)
        assertTrue(guarded.authorizeExisting(request, currentAuthority()))
        assertTrue(guarded.resolve(request) is DownloadSourceResult.Success)

        // Replacement advances the canonical generation before StateFlow publication.
        runtime.generationAuthority.advance()
        assertFalse(audio.isCurrent(snapshot))
        assertTrue(grants.none(mv::isCurrent))
        assertTrue(audio.fetch(query) is RemoteDataResult.Failure)
        assertTrue(guarded.resolve(request) is DownloadSourceResult.Failure)
        assertEquals(StandardMvDecision.STALE_SESSION, mv.check("123", 2, hash, StandardMvBehavior.DOWNLOAD).decision)
        runtime.logout()
        assertFalse(audio.isCurrent(snapshot))
        assertTrue(grants.none(mv::isCurrent))
        assertTrue(audio.fetch(query) is RemoteDataResult.Failure)
        assertEquals(StandardMvDecision.AUTH_REQUIRED, mv.check("123", 2, hash, StandardMvBehavior.PLAY).decision)
    }

    @Test fun sourceUsesValidatedSessionContextRatherThanAnonymousContext() = runTest {
        val runtime = runtime(this) { AuthenticatedResponse(200, grant) }
        advanceUntilIdle()
        var captured: okhttp3.Request? = null
        val source = StandardMvSessionSourceRepository(runtime) {
            captured = it
            RemoteDataResult.Success(KugouHttpResponse(200, sourceBody()))
        }
        assertTrue(source.resolve(sourceRendition()) is VideoSourceResolutionResult.Success)
        assertEquals("42", captured!!.url.queryParameter("userid"))
        assertEquals("mid", captured!!.url.queryParameter("mid"))
        assertEquals("uuid", captured!!.url.queryParameter("uuid"))
        assertEquals("dfid", captured!!.url.queryParameter("dfid"))
        assertNull(captured!!.header("Authorization"))
    }

    @Test fun loggedOutSourceDoesNotDispatch() = runTest {
        val runtime = runtime(this) { AuthenticatedResponse(200, grant) }
        advanceUntilIdle(); runtime.logout()
        var calls = 0
        val source = StandardMvSessionSourceRepository(runtime) {
            calls++
            RemoteDataResult.Success(KugouHttpResponse(200, sourceBody()))
        }
        assertTrue(source.resolve(sourceRendition()) is VideoSourceResolutionResult.Failure)
        assertEquals(0, calls)
    }

    @Test fun sourceAlreadyAcceptsPlaceholderWithCurrentStandardSession() = runTest {
        // Isolate the source policy from the separate login/restore registration contract.
        val runtime = runtime(this, dfid = "-", registrationPolicy = AuthDeviceRegistrationPolicy { use, credential ->
            use == AuthDeviceRegistrationUse.RestoreValidation && credential != null
        }) { AuthenticatedResponse(200, grant) }
        advanceUntilIdle()
        assertNotNull(runtime.authenticatedRequestContext)
        var captured: okhttp3.Request? = null
        val source = StandardMvSessionSourceRepository(runtime) {
            captured = it
            RemoteDataResult.Success(KugouHttpResponse(200, sourceBody()))
        }
        assertTrue(source.resolve(sourceRendition()) is VideoSourceResolutionResult.Success)
        assertEquals("-", captured!!.url.queryParameter("dfid"))
        assertEquals("42", captured!!.url.queryParameter("userid"))
        assertEquals("GET", captured!!.method)
        assertEquals("/v2/interface/index", captured!!.url.encodedPath)
    }

    @Test fun generationReplacementDuringSourceResponseRejectsSource() = runTest {
        val runtime = runtime(this) { AuthenticatedResponse(200, grant) }
        advanceUntilIdle()
        val source = StandardMvSessionSourceRepository(runtime) {
            runtime.generationAuthority.advance()
            RemoteDataResult.Success(KugouHttpResponse(200, sourceBody()))
        }
        assertTrue(source.resolve(sourceRendition()) is VideoSourceResolutionResult.Failure)
    }

    private fun sourceBody() = """{"status":1,"data":{"$hash":{"downurl":"https://example.invalid/video.mp4","filesize":"8"}}}"""
    private fun sourceRendition() = VideoRendition(
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "123"),
        RemoteCatalogProvider.Kugou, "AVC_H264", "sd", providerHash = hash, containerFamily = "mp4",
    )

    @Test fun realRuntimeOwnsIndependentPlayAndDownloadRequests() = runTest {
        val requests = mutableListOf<AuthenticatedRequest>()
        val runtime = runtime(this) { request -> requests += request; AuthenticatedResponse(200, grant) }
        advanceUntilIdle()
        val client = StandardMvPrivilegeClient(runtime)
        for (behavior in StandardMvBehavior.entries) {
            assertEquals(StandardMvDecision.GRANTED, client.check("123", 2, hash, behavior).decision)
        }
        assertEquals(listOf("standard-mv-privilege-play", "standard-mv-privilege-download"), requests.map { it.purpose.value })
    }

    @Test fun lateGrantedResponseAfterLogoutIsSuppressedByRealRuntime() = runTest {
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<AuthenticatedResponse>()
        val runtime = runtime(this) { started.complete(Unit); response.await() }
        advanceUntilIdle()
        val pending = async { StandardMvPrivilegeClient(runtime).check("123", 2, hash, StandardMvBehavior.PLAY) }
        started.await()
        runtime.logout()
        response.complete(AuthenticatedResponse(200, grant))
        assertEquals(StandardMvDecision.STALE_SESSION, pending.await().decision)
    }

    @Test fun generationAdvanceBeforePublicationSuppressesLateRights() = runTest {
        lateinit var runtime: ProductionAuthRuntime
        runtime = runtime(this) {
            runtime.generationAuthority.advance() // canonical generation can advance before StateFlow publication.
            AuthenticatedResponse(200, grant)
        }
        advanceUntilIdle()
        assertEquals(StandardMvDecision.STALE_SESSION, StandardMvPrivilegeClient(runtime).check("123", 2, hash, StandardMvBehavior.DOWNLOAD).decision)
    }

    @Test fun transportRejectionUnknownAndMalformedRemainDistinct() = runTest {
        var response = AuthenticatedResponse(599, "sensitive arbitrary transport detail")
        val runtime = runtime(this) { response }
        advanceUntilIdle()
        val client = StandardMvPrivilegeClient(runtime)
        for ((next, expected) in listOf(
            AuthenticatedResponse(599, "detail") to StandardMvDecision.TRANSPORT_ERROR,
            AuthenticatedResponse(403, "detail") to StandardMvDecision.PROVIDER_REJECTED,
            AuthenticatedResponse(429, "detail") to StandardMvDecision.TRANSPORT_ERROR,
            AuthenticatedResponse(200, """{"status":0,"error_code":0}""") to StandardMvDecision.UNKNOWN,
            AuthenticatedResponse(200, "not-json") to StandardMvDecision.INVALID_RESPONSE,
            AuthenticatedResponse(200, grant.replace("\"status\":1,\"privilege\"", "\"status\":0,\"privilege\"")) to StandardMvDecision.DENIED,
        )) {
            response = next
            val actual = client.check("123", 2, hash, StandardMvBehavior.PLAY)
            assertEquals(expected, actual.decision)
            assertFalse(actual.sanitizedSummary().contains("detail"))
        }
    }

    @Test fun loggedOutRuntimeDoesNotDispatch() = runTest {
        var calls = 0
        val runtime = runtime(this) { calls++; AuthenticatedResponse(200, grant) }
        advanceUntilIdle(); runtime.logout()
        assertEquals(StandardMvDecision.AUTH_REQUIRED, StandardMvPrivilegeClient(runtime).check("123", 2, hash, StandardMvBehavior.PLAY).decision)
        assertEquals(0, calls)
    }

    @Test fun relateGoodsZeroIdGrantsBothBehaviorsAndResolvesAuthorizedSource() = runTest {
        val zeroIdRelatedGrant = """{"status":1,"error_code":0,"data":[{"id":123,"hash":"$hash","level":2,"status":1,"privilege":0,"pay_type":0,"fail_process":0,"sale_mode":0,"relate_goods":[{"id":0,"hash":"$hash","level":2,"status":1,"privilege":0,"pay_type":0,"fail_process":0,"sale_mode":0}]}]}"""
        val runtime = runtime(this) { AuthenticatedResponse(200, zeroIdRelatedGrant) }
        advanceUntilIdle()
        val client = StandardMvPrivilegeClient(runtime)
        val rendition = sourceRendition()
        val authorizedRepos = StandardMvBehavior.entries.map { behavior ->
            val result = client.check("123", 2, hash, behavior)
            assertEquals(StandardMvDecision.GRANTED, result.decision)
            assertTrue(result.fromRelateGoods)
            assertTrue(client.isCurrent(result))

            val authorized = StandardMvAuthorizedSourceRepository(
                privileges = client,
                behavior = behavior,
                delegate = StandardMvSessionSourceRepository(runtime) {
                    RemoteDataResult.Success(KugouHttpResponse(200, sourceBody()))
                },
            )
            val resolved = authorized.resolve(rendition)
            assertTrue(resolved is VideoSourceResolutionResult.Success)
            assertTrue(authorized.isCurrentSourceAuthority(rendition))
            authorized
        }

        runtime.generationAuthority.advance()
        assertTrue(authorizedRepos.none { it.isCurrentSourceAuthority(rendition) })
    }

    @Test fun relateGoodsZeroIdConflictRejectsClientAndSuppressesSourceDispatch() = runTest {
        val conflictingZeroIdGrant = """{"status":1,"error_code":0,"data":[{"id":123,"hash":"$hash","level":2,"status":1,"privilege":0,"pay_type":0,"fail_process":0,"sale_mode":0,"relate_goods":[{"id":0,"hash":"$hash","level":2,"status":0,"privilege":0,"pay_type":0,"fail_process":0,"sale_mode":0}]}]}"""
        val runtime = runtime(this) { AuthenticatedResponse(200, conflictingZeroIdGrant) }
        advanceUntilIdle()
        val client = StandardMvPrivilegeClient(runtime)
        var sourceCalls = 0
        for (behavior in StandardMvBehavior.entries) {
            val result = client.check("123", 2, hash, behavior)
            assertEquals(StandardMvDecision.INVALID_RESPONSE, result.decision)
            assertEquals(StandardMvValidation.EXACT_COUNT, result.validation)

            val authorized = StandardMvAuthorizedSourceRepository(
                privileges = client,
                behavior = behavior,
                delegate = StandardMvSessionSourceRepository(runtime) {
                    sourceCalls++
                    RemoteDataResult.Success(KugouHttpResponse(200, sourceBody()))
                },
            )
            val resolution = authorized.resolve(sourceRendition())
            assertEquals(VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse), resolution)
        }
        assertEquals(0, sourceCalls)
    }

    private fun runtime(
        scope: CoroutineScope,
        dfid: String? = "dfid",
        registrationPolicy: AuthDeviceRegistrationPolicy = AuthDeviceRegistrationPolicy.RequireProviderRegistration,
        execute: suspend (AuthenticatedRequest) -> AuthenticatedResponse,
    ): ProductionAuthRuntime {
        val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "synthetic-token", credentialVersion = 1)
        val credentials = object : AccountCredentialStore {
            var value: AccountCredentialEnvelope? = credential
            override fun load() = value
            override fun replace(envelope: AccountCredentialEnvelope) { value = envelope }
            override fun clear() { value = null }
        }
        val device = object : InstallDeviceIdentityStore {
            var value = InstallDeviceIdentity("install", "seed", "mid", "uuid", "device", dfid)
            override fun load() = value
            override fun replace(identity: InstallDeviceIdentity) { value = identity }
        }
        val gateway = object : AuthProviderGateway, SecureSessionValidator {
            override val isConfiguredByEvidence = true
            override suspend fun validate(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) = AuthGatewayResult.Success(credential)
            override suspend fun registerDevice(device: InstallDeviceIdentity, credential: AccountCredentialEnvelope?) = AuthGatewayResult.Failure(AuthFailure.Network)
            override suspend fun createQrChallenge(device: InstallDeviceIdentity) = AuthGatewayResult.Failure(AuthFailure.Network)
            override suspend fun pollQrChallenge(challenge: QrLoginChallenge, device: InstallDeviceIdentity) = AuthGatewayResult.Failure(AuthFailure.Network)
            override suspend fun sendSmsCode(phone: MainlandChinaPhone, device: InstallDeviceIdentity) = AuthGatewayResult.Failure(AuthFailure.Network)
            override suspend fun loginBySms(phone: MainlandChinaPhone, verificationCode: String, device: InstallDeviceIdentity) = AuthGatewayResult.Failure(AuthFailure.Network)
            override fun authenticatedExecutor(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) = AuthenticatedRequestExecutor { execute(it) }
        }
        val controller = ProductionAuthController(
            InstallDeviceIdentityOwner(device, InstallDeviceIdentityFactory()), credentials, gateway,
            gateway, SessionGenerationAuthority(), deviceRegistrationPolicy = registrationPolicy,
        )
        return ProductionAuthRuntime(controller, scope)
    }
}
