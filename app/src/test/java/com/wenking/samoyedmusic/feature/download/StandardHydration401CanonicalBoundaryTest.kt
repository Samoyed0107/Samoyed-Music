@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.data.remote.kugou.download.*
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.download.*
import com.wenking.samoyedmusic.feature.playlist.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

// Offline developer regression for canonical hydration-401 invalidation.
class StandardHydration401CanonicalBoundaryTest {
    @org.junit.Test
    fun hydration401RevokesRealRuntimeAndFencesStandardPicker() = runTest {
    val test = AuthDomainContractTest()
    val base = Class.forName("com.wenking.samoyedmusic.feature.account.auth.FakeGatewayBase")
        .getDeclaredConstructor().apply { isAccessible = true }.newInstance() as AuthProviderGateway
    var nextCredential = AccountCredentialEnvelope(
        AccountIdentity(AccountProvider.KUGOU, "offline-audit-A"),
        token = "offline-fixture-only", credentialVersion = 1,
    )
    var offlineTransport: suspend (AuthenticatedRequest) -> AuthenticatedResponse = { error("Network forbidden") }
    val gateway = object : AuthProviderGateway by base, SecureSessionValidator {
        override val isConfiguredByEvidence = true
        override suspend fun validate(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) =
            AuthGatewayResult.Success(credential)
        override suspend fun loginBySms(phone: MainlandChinaPhone, verificationCode: String,
            device: InstallDeviceIdentity) = AuthGatewayResult.Success(nextCredential)
        override fun authenticatedExecutor(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) =
            AuthenticatedRequestExecutor { offlineTransport(it) }
    }
    val store = Class.forName("com.wenking.samoyedmusic.feature.account.auth.MemoryCredentialStore")
        .getDeclaredConstructor(AccountCredentialEnvelope::class.java)
        .apply { isAccessible = true }.newInstance(nextCredential) as AccountCredentialStore
    val factory = test.javaClass.declaredMethods.single { it.name == "productionController" }
        .apply { isAccessible = true }
    val controller = factory.invoke(test, store, gateway, AuthCommitProbe.None,
        { _: AuthInvalidationStage -> }, gateway) as ProductionAuthController
    val runtime = ProductionAuthRuntime(controller, this)
    advanceUntilIdle()
    check(runtime.state.value is ProductionAuthState.LoggedIn)
    fun token() = StandardDownloadAuthorityGeneration(KugouBackend.STANDARD, runtime.currentSessionGeneration())
    val current: (StandardDownloadAuthorityGeneration) -> Boolean = {
        it.backend == KugouBackend.STANDARD && runtime.isCurrentSessionGeneration(it.sessionGeneration)
    }
    val fixture = StandardDownloadSessionGenerationTest()
    val song = fixture.javaClass.getDeclaredMethod("song").apply { isAccessible = true }.invoke(fixture)
        as com.wenking.samoyedmusic.core.model.Song
    fun option(q: AudioQuality, access: DownloadAccess) = PlaylistDownloadOption(
        q, q.name, null, access == DownloadAccess.VipRequired, false, null, access,
    )
    val options = listOf(option(AudioQuality.Standard, DownloadAccess.Free),
        option(AudioQuality.HighQuality, DownloadAccess.VipRequired),
        option(AudioQuality.SuperQuality, DownloadAccess.AuthRequired))
    fun authorized(q: AudioQuality, bytes: Long) = StandardDownloadQualityAdmission.Authorized(q, bytes,
        if (q == AudioQuality.Standard) DownloadSourceAuthorityScope.PublicSource
        else DownloadSourceAuthorityScope.CurrentAccountSession)
    fun choices(batch: StandardDownloadAdmissionBatch) = standardUpgradeOptions(options, emptySet(),
        admissions = batch.currentAdmissions(options, token(), current)).associateBy { it.quality }
    fun assertRevoked(batch: StandardDownloadAdmissionBatch) {
        val rows = choices(batch)
        for(q in listOf(AudioQuality.Standard, AudioQuality.HighQuality, AudioQuality.SuperQuality)) {
            check(!rows.getValue(q).enabled)
            check(rows.getValue(q).estimatedBytes == null)
        }
    }
    var metadataCalls = 0
    val dispatched = mutableListOf<String>()
    val standardHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    val hqHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    val sqHash = "cccccccccccccccccccccccccccccccc"
    offlineTransport = { req ->
        dispatched += req.endpoint
        when(req.endpoint) {
            "/kmr/v2/audio" -> {
                metadataCalls++
                if(metadataCalls == 1) AuthenticatedResponse(200,
                    """{"status":1,"data":[{"base":{"album_audio_id":222}}]}""")
                else AuthenticatedResponse(401, "offline expired session")
            }
            KUGOU_TRACKER_USER_VERIFY_ENDPOINT -> AuthenticatedResponse(200,
                """{"status":1,"data":{"auth":"offline-user-grant"}}""")
            KUGOU_TRACKER_AUTHORIZATION_ENDPOINT -> AuthenticatedResponse(200,
                """{"status":1,"data":{"auth":"offline-track-grant","open_time":1700000000}}""")
            KUGOU_TRACKER_SOURCE_ENDPOINT -> AuthenticatedResponse(200,
                """{"status":1,"url":["https://fsandroid.kugou.com/offline.mp3"],"hash":"$hqHash","extName":"mp3","fileSize":77,"bitRate":320000} """)
            else -> error("Unexpected offline endpoint")
        }
    }
    val privilege = KugouDownloadPrivilegeEvidence(mapOf(
        AudioQuality.Standard to KugouDownloadRenditionEvidence(
            DownloadQualityCapability(AudioQuality.Standard, standardHash, DownloadAccess.Free),
            KugouDownloadProviderPrivilege(null,null,null,null)),
        AudioQuality.HighQuality to KugouDownloadRenditionEvidence(
            DownloadQualityCapability(AudioQuality.HighQuality, hqHash, DownloadAccess.VipRequired),
            KugouDownloadProviderPrivilege(null,null,null,null)),
        AudioQuality.SuperQuality to KugouDownloadRenditionEvidence(
            DownloadQualityCapability(AudioQuality.SuperQuality, sqHash, DownloadAccess.AuthRequired),
            KugouDownloadProviderPrivilege(null,null,null,null))
    ))
    val source = KugouDownloadSourceRepository(
        standardPrivilegeAuthority = fixtureStandardAuthority(KugouDownloadPrivilegeDataSource { RemoteDataResult.Success(privilege) }),
        httpClient = KugouHttpClient(okhttp3.Call.Factory { error("HTTP network forbidden") }),
        privilegeDataSource = KugouDownloadPrivilegeDataSource { RemoteDataResult.Success(privilege) },
        sourceDataSource = KugouDownloadSourceDataSource { _, _ -> RemoteDataResult.Success(
            KugouDownloadSourceEvidence(1,null,null,null,listOf("https://fsandroid.kugou.com/free.mp3"),
                emptyList(),"mp3",null,128000,8,standardHash,null,null,emptyList(),0)) },
        authenticatedSourceDataSource = KugouAuthenticatedDownloadSourceRemoteDataSource(
            KugouAuthenticatedTrackerClient(runtime)),
    )
    val repository = DownloadSourceStandardAdmissionRepository(source)
    val generationBefore = token()
    val batch = verifyStandardDownloadAdmissions(song, options, repository, generationBefore, current)
    println("admissions="+batch.admissions)
    println("offline stages="+dispatched)
    check(metadataCalls == 2)
    check(dispatched.count { it == KUGOU_TRACKER_SOURCE_ENDPOINT } == 1)
    check(batch.admissions.getValue(AudioQuality.HighQuality) == StandardDownloadQualityAdmission.Restricted(DownloadAccess.AuthRequired))
    check(batch.admissions.getValue(AudioQuality.SuperQuality) ==
        StandardDownloadQualityAdmission.Restricted(DownloadAccess.AuthRequired))
    check(token() != generationBefore && runtime.mediaAuthAvailability() is ProductionMediaAuthAvailability.ReAuthRequired)
    val published = publishStandardDownloadAdmissionBatch(null, batch, token(), current)
    check(published == null)
    assertRevoked(batch)
    val rows = choices(batch)
    check(!rows.getValue(AudioQuality.HighQuality).enabled)
    check(rows.getValue(AudioQuality.HighQuality).estimatedBytes == null)
    val request = PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(song.id))
    val state = PlaylistDownloadQualityState.Content(request, listOf(song), rows.values.toList())
    check(standardDownloadConfirmation(request,state,AudioQuality.HighQuality,listOf(song),
        batch,token(),current) == null)
    println("FIXED_D2_HYDRATION_401: canonical generation invalidated; HQ disabled; no stale confirmation")
    var scheduled = 0
    val submission = admitVerifiedStandardDownloads(listOf(song), AudioQuality.HighQuality, repository,
        token(), current) { songs, _ ->
        scheduled += songs.size
        ManagedDownloadBatchResult(songs.size,songs.size,0,0,0,0)
    }
    check(scheduled == 0 && submission.newlyAdmittedCount == 0)
    println("CONTROL: fresh submission re-resolution fails closed; no task or transfer is claimed")
}
}
