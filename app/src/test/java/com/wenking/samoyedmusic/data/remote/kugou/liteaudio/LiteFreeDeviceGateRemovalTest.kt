package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import android.content.Context
import com.wenking.samoyedmusic.core.lite.Lite529MidDeriver
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.playback.isAutomaticCloudFallbackEligibleR1
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LiteFreeDeviceGateRemovalTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("samoyed_lite_registration_v1", Context.MODE_PRIVATE)
    private val hash = "abcdef0123456789abcdef0123456789"
    private val uri = "https://fs.youthandroid2.kugou.com/audio/$hash.mp3"
    private val requests = mutableListOf<Request>()

    @Before fun reset() { assertTrue(prefs.edit().clear().commit()); requests.clear() }

    @Test fun coldAnonymousFreeSendsSignedPlaceholderWithoutPersistingOrRegistering() = runBlocking {
        var registrations = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = free { playable() },
            vip = { error("Anonymous Standard must not request VIP") },
            authenticatedAttempt = { false },
            prepareLiteDevice = { registrations++ },
        )
        val result = repository.resolve(request()) as RemotePlaybackSourceResult.Success
        assertEquals(uri, result.source.uri)
        assertEquals(AudioQuality.Standard, result.source.resolvedQuality)
        assertTrue(result.source.guard!!.isCurrent())
        assertEquals(0, registrations)
        assertEquals(1, requests.size)
        val wire = requests.single()
        assertEquals("/v5/url", wire.url.encodedPath)
        assertEquals("3116", wire.url.queryParameter("appid"))
        assertEquals("11430", wire.url.queryParameter("clientver"))
        assertEquals("-", wire.url.queryParameter("dfid"))
        assertEquals("-", wire.header("dfid"))
        assertEquals("281949768489412648962353822266799178366", wire.url.queryParameter("mid"))
        assertEquals("128", wire.url.queryParameter("quality"))
        assertNull(wire.url.queryParameter("token"))
        assertNull(wire.url.queryParameter("userid"))
        assertNull(wire.header("Authorization"))
        assertNull(wire.header("Cookie"))
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val canonical = wire.url.queryParameterNames.filter { it != "signature" }.sorted()
            .joinToString("") { it + "=" + wire.url.queryParameter(it) }
        val signature = java.security.MessageDigest.getInstance("MD5").digest((salt + canonical + salt).toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals(signature, wire.url.queryParameter("signature"))
        assertFalse(requireNotNull(readExistingLiteAudioRegistrationCredentials(context)).snapshot.dfidPresent)
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun registeredPairIsPreferredAndRegistrationChangeRetiresFreeLease() = runBlocking {
        register()
        val before = prefs.all.toMap()
        val result = free { playable() }.resolve(request()) as RemotePlaybackSourceResult.Success
        assertEquals("123456789012345", requests.single().url.queryParameter("mid"))
        assertEquals("provider-issued-dfid", requests.single().url.queryParameter("dfid"))
        assertEquals(before, prefs.all)
        assertTrue(result.source.guard!!.isCurrent())
        assertTrue(prefs.edit().putLong("credential_epoch", 2L).commit())
        assertFalse(result.source.guard!!.isCurrent())
        assertTrue(prefs.edit().putLong("credential_epoch", 1L).commit())
        assertFalse(result.source.guard!!.isCurrent())
    }

    @Test fun absentDfidKeepsExistingMidAndInvalidMidNeverBorrowsRegisteredDfid() = runBlocking {
        assertTrue(prefs.edit().putString("install_uuid", "own-install").putString("mid", "123456789012345").commit())
        assertTrue(free { playable() }.resolve(request()) is RemotePlaybackSourceResult.Success)
        assertEquals("123456789012345", requests.last().url.queryParameter("mid"))
        assertEquals("-", requests.last().url.queryParameter("dfid"))
        assertTrue(prefs.edit().putString("mid", "invalid").putString("dfid", "old-pair-dfid").commit())
        assertTrue(free { playable() }.resolve(request()) is RemotePlaybackSourceResult.Success)
        assertEquals(Lite529MidDeriver.privacyDenied(), requests.last().url.queryParameter("mid"))
        assertEquals("-", requests.last().url.queryParameter("dfid"))
    }

    @Test fun actualProviderChallengeAloneTriggersOneBoundedRegistrationAndRetry() = runBlocking {
        var preparations = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = free { """{"status":0,"errcode":20028}""" },
            vip = { error("Unexpected VIP") }, authenticatedAttempt = { false },
            prepareLiteDevice = { preparations++; register() },
        )
        assertEquals(RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.DeviceValidationRequired),
            repository.resolve(request()))
        assertEquals(1, preparations)
        assertEquals(listOf("-", "provider-issued-dfid"), requests.map { it.url.queryParameter("dfid") })
        assertFalse(RemotePlaybackSourceFailure.DeviceValidationRequired.isAutomaticCloudFallbackEligibleR1())
    }

    @Test fun providerChallengeCanRecoverAndSubsequentClickIsIndependent() = runBlocking {
        var preparations = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = free { if (requests.size == 1) """{"status":0,"errcode":20028}""" else playable() },
            vip = { error("Unexpected VIP") }, authenticatedAttempt = { false },
            prepareLiteDevice = { preparations++; register() },
        )
        assertTrue(repository.resolve(request()) is RemotePlaybackSourceResult.Success)
        assertTrue(repository.resolve(request()) is RemotePlaybackSourceResult.Success)
        assertEquals(1, preparations)
        assertEquals(3, requests.size)
    }

    @Test fun localMissingContextIsSourceMissingAndHighRestrictionRemainsCloudEligible() = runBlocking {
        val localMissing = KugouLitePlaybackSourceRepository(credentials = { null }).resolve(request())
        assertEquals(RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing), localMissing)
        var preparations = 0
        val repository = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = free { playable(urls = "") },
            vip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.MissingContentAuthorization) },
            shortVip = { LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable) },
            prepareLiteDevice = { preparations++ },
        )
        val result = repository.resolve(request().copy(requestedQuality = AudioQuality.HiRes)) as RemotePlaybackSourceResult.Failure
        assertEquals(RemotePlaybackSourceFailure.CatalogRestricted, result.failure)
        assertTrue(result.failure.isAutomaticCloudFallbackEligibleR1())
        assertEquals(0, preparations)
        assertEquals(1, requests.size)
    }

    private fun register() {
        assertTrue(prefs.edit().putString("install_uuid", "own-install")
            .putString("mid", "123456789012345").putString("dfid", "provider-issued-dfid")
            .putString("mid_provenance", "SOURCE_VERIFIED_SAMOYED").putLong("credential_epoch", 1L).commit())
    }

    private fun free(response: () -> String) = KugouLitePlaybackSourceRepository(
        credentials = { readExistingLiteAudioRegistrationCredentials(context) }, elapsedMs = { 100L },
        provider = KugouLiteProductionAudioSourceProvider(
            exchange = LiteAudioSourceExchange { wire ->
                requests += wire
                LiteAudioSourceExchangeResult.Response(200, response().toByteArray())
            }, elapsedMs = { 100L }, clockSeconds = { 1_700_000_000L },
        ),
    )

    private fun request() = RemotePlaybackSourceRequest(
        identity = RemotePlaybackSourceIdentity.KugouProviderNative("222", "444"), fileHash = hash,
        playbackAccess = PlaybackAccess.Unresolved, requestedQuality = AudioQuality.Standard,
        remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(KugouBackend.LITE),
            KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "222")),
    )

    private fun playable(urls: String = "\"$uri\"") =
        """{"status":1,"errcode":0,"priv_status":1,"bitRate":128000,"timeLength":402,"fileSize":6446384,"hash":"$hash","std_hash":"$hash","extName":"mp3","auth_through":[],"url":[$urls]}"""
}
