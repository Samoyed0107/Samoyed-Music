package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerClient
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.BackendBoundAudioSourceRepository
import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

/** Synthetic provider responses, real source/auth/identity owners. No live account or network. */
@OptIn(ExperimentalCoroutinesApi::class)
class StandardPlaybackMatrixR2Test {
    @Test fun m01_standardFreeStandard() = primary(AudioQuality.Standard, false, STD, "128", "mp3", 128000)
    @Test fun m02_standardFreeHq() = primary(AudioQuality.HighQuality, false, HQ, "320", "mp3", 320000)
    @Test fun m03_standardFreeSq() = primary(AudioQuality.SuperQuality, false, SQ, "flac", "flac", 900000)
    @Test fun m04_standardFreeHiRes() = primary(AudioQuality.HiRes, false, HI, "high", "flac", 1500000)
    @Test fun m05_standardVipStandard() = primary(AudioQuality.Standard, true, STD, "128", "mp3", 128000)
    @Test fun m06_standardVipHq() = primary(AudioQuality.HighQuality, true, HQ, "320", "mp3", 320000)
    @Test fun m07_standardVipSq() = primary(AudioQuality.SuperQuality, true, SQ, "flac", "flac", 900000)
    @Test fun m08_standardVipHiRes() = primary(AudioQuality.HiRes, true, HI, "high", "flac", 1500000)

    private fun primary(quality: AudioQuality, vip: Boolean, hash: String, wireQuality: String, ext: String, bitrate: Int) = runTest {
        val h = Harness(this, vip) { AuthenticatedResponse(200, media(hash, ext, bitrate)) }
        advanceUntilIdle()
        val result = h.bound.resolve(request(quality, vip, RemotePlaybackQualityIntent.EXACT_MANUAL))
        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        val source = (result as RemotePlaybackSourceResult.Success).source
        assertEquals(quality, source.resolvedQuality)
        assertEquals("https://fsandroid.kugou.com/$hash.$ext", source.uri)
        assertEquals(RemoteFavoriteWriteMetadata(hash, 210000L, 123456L, bitrate), source.favoriteWriteMetadata)
        assertEquals(listOf(STD), h.privilegeHashes)
        if (vip) {
            assertTrue(h.anonymous.isEmpty())
            assertEquals(listOf("/kmr/v2/audio", "/v1/user_verify", "/v1/authorization", "/v5/url"), h.calls.map { it.endpoint })
            val lookup = JsonParser.parseString(h.calls.first().body).asJsonObject
            assertEquals("9001", lookup.getAsJsonArray("data").single().asJsonObject.get("entity_id").asString)
            val final = h.calls.last()
            assertEquals("222", final.query["album_audio_id"])
            assertEquals("444", final.query["album_id"])
            assertEquals(hash, final.query["hash"])
            assertEquals(wireQuality, final.query["quality"])
        } else {
            assertEquals(listOf(hash to quality), h.anonymous)
            assertTrue("Free rendition must not enter authenticated route", h.calls.isEmpty())
        }
    }

    @Test fun preferenceFinalMediaMissingFallsToSqAndActualSourceOwnsFavorite() = runTest {
        val h = Harness(this, true) { wire ->
            if (wire.query["quality"] == "high") AuthenticatedResponse(200, """{"status":0,"error_code":35104,"url":[]}""")
            else AuthenticatedResponse(200, media(SQ, "flac", 900000))
        }
        advanceUntilIdle()
        val result = h.bound.resolve(request(AudioQuality.HiRes, true, RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK))
            as RemotePlaybackSourceResult.Success
        assertEquals(listOf("high", "flac"), h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] })
        assertEquals(AudioQuality.SuperQuality, result.source.resolvedQuality)
        assertEquals(RemoteFavoriteWriteMetadata(SQ, 210000L, 123456L, 900000), result.source.favoriteWriteMetadata)
        assertEquals("https://fsandroid.kugou.com/$SQ.flac", result.source.uri)
        assertNotEquals(HI, result.source.favoriteWriteMetadata?.providerHash)
        assertNotEquals(STD, result.source.favoriteWriteMetadata?.providerHash)
        assertTrue(h.anonymous.isEmpty())
    }

    @Test fun exactFinalMediaMissingNeverTriesSq() = runTest {
        val h = Harness(this, true) { AuthenticatedResponse(200, """{"status":0,"error_code":35104,"url":[]}""") }
        advanceUntilIdle()
        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            h.bound.resolve(request(AudioQuality.HiRes, true, RemotePlaybackQualityIntent.EXACT_MANUAL)),
        )
        assertEquals(listOf("high"), h.calls.filter { it.endpoint == "/v5/url" }.map { it.query["quality"] })
    }

    @Test fun freeTransportNetworkTimeoutAndRateLimitNeverAdvanceQuality() = runTest {
        for (error in listOf(RemoteDataError.Network, RemoteDataError.Timeout, RemoteDataError.RateLimited)) {
            val calls = mutableListOf<AudioQuality?>()
            val repository = KugouRemotePlaybackSourceRepository(
                privilegeDataSource = KugouPrivilegeDataSource { KugouPrivilegeResponseParser().parse(privilege(false)) },
                sourceDataSource = KugouSourceDataSource { _, quality ->
                    calls += quality
                    RemoteDataResult.Failure(error)
                },
                authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, _, _ -> error("Free must stay free") },
            )
            assertEquals(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.Transport(error)),
                repository.resolve(request(AudioQuality.HiRes, false, RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK)),
            )
            assertEquals(listOf(AudioQuality.HiRes), calls)
        }
    }

    private class Harness(scope: CoroutineScope, vip: Boolean, mediaResponse: (AuthenticatedRequest) -> AuthenticatedResponse) {
        val calls = mutableListOf<AuthenticatedRequest>()
        val anonymous = mutableListOf<Pair<String, AudioQuality?>>()
        val privilegeHashes = mutableListOf<String>()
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
            override suspend fun loginBySms(phone: MainlandChinaPhone, verificationCode: String, device: InstallDeviceIdentity): AuthGatewayResult<AccountCredentialEnvelope> = error("unused")
            override fun authenticatedExecutor(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) = AuthenticatedRequestExecutor { wire ->
                calls += wire
                when (wire.endpoint) {
                    "/kmr/v2/audio" -> AuthenticatedResponse(200, IDENTITY)
                    "/v1/user_verify" -> AuthenticatedResponse(200, """{"status":1,"data":{"auth":"fixture-user-auth"}}""")
                    "/v1/authorization" -> AuthenticatedResponse(200, """{"status":1,"data":{"auth":"fixture-track-auth","open_time":"1"}}""")
                    "/v5/url" -> mediaResponse(wire)
                    else -> error("Unexpected Standard dispatch ${wire.endpoint}")
                }
            }
        }
        private val runtime = ProductionAuthRuntime(ProductionAuthController(
            InstallDeviceIdentityOwner(object : InstallDeviceIdentityStore {
                override fun load() = device
                override fun replace(identity: InstallDeviceIdentity) = error("unused")
            }, InstallDeviceIdentityFactory()), store, gateway,
            secureSessionValidator = object : SecureSessionValidator {
                override val isConfiguredByEvidence = true
                override suspend fun validate(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) = AuthGatewayResult.Success(credential)
            },
        ), scope)
        private val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { hash ->
                privilegeHashes += hash
                KugouPrivilegeResponseParser().parse(privilege(vip))
            },
            sourceDataSource = KugouSourceDataSource { hash, quality ->
                anonymous += hash to quality
                val ext = if (quality in listOf(AudioQuality.SuperQuality, AudioQuality.HiRes)) "flac" else "mp3"
                val bitrate = when (quality) {
                    AudioQuality.HiRes -> 1500000
                    AudioQuality.SuperQuality -> 900000
                    AudioQuality.HighQuality -> 320000
                    else -> 128000
                }
                KugouSourceResponseParser().parse(media(hash, ext, bitrate))
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceRemoteDataSource(KugouAuthenticatedTrackerClient(runtime)),
        )
        val bound = BackendBoundAudioSourceRepository(repository, RemotePlaybackSourceRepository { error("Standard must not call Lite") })
    }

    companion object {
        private const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        private const val HQ = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        private const val SQ = "cccccccccccccccccccccccccccccccc"
        private const val HI = "dddddddddddddddddddddddddddddddd"
        private const val IDENTITY = """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"audio_id":333,"album_id":444},"audio_info":{"hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","hash_320":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","hash_flac":"cccccccccccccccccccccccccccccccc","hash_high":"dddddddddddddddddddddddddddddddd"}}]}"""
        private fun request(quality: AudioQuality, vip: Boolean, intent: RemotePlaybackQualityIntent) = RemotePlaybackSourceRequest(
            identity = RemotePlaybackSourceIdentity.CanonicalCatalog(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001"), null, "444"),
            fileHash = STD,
            playbackAccess = if (vip) PlaybackAccess.VipRequired else PlaybackAccess.Free,
            requestedQuality = quality,
            remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(KugouBackend.STANDARD), KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "9001")),
            qualityIntent = intent,
        )
        private fun privilege(vip: Boolean): String {
            val rights = if (vip) "\"status\":0,\"privilege\":10,\"fail_process\":12,\"pay_type\":3" else "\"status\":1,\"privilege\":0,\"fail_process\":0,\"pay_type\":0"
            return """{"status":1,"error_code":0,"data":[{"quality":"128","hash":"$STD",$rights,"relate_goods":[{"quality":"320","hash":"$HQ",$rights},{"quality":"flac","hash":"$SQ",$rights},{"quality":"high","hash":"$HI",$rights}]}]}"""
        }
        private fun media(hash: String, ext: String, bitrate: Int) = """{"status":1,"error_code":0,"url":["https://fsandroid.kugou.com/$hash.$ext"],"hash":"$hash","extName":"$ext","bitRate":$bitrate,"timeLength":210000,"fileSize":123456}"""
    }
}
