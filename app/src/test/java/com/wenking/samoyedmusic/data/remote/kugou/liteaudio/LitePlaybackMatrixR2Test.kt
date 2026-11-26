package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Real backend/unified/free/charged/short owners; only remote exchange and session are synthetic. */
class LitePlaybackMatrixR2Test {
    @Test fun m09_liteFreeStandard() = standard(false)
    @Test fun m10_liteFreeHq() = high(AudioQuality.HighQuality, false, HQ, "320", "mp3", 320000, "hq-auth", "4")
    @Test fun m11_liteFreeSq() = high(AudioQuality.SuperQuality, false, SQ, "flac", "flac", 900000, "sq-auth", "5")
    @Test fun m12_liteFreeHiRes() = high(AudioQuality.HiRes, false, HI, "high", "flac", 1500000, "hi-auth", "6")
    @Test fun m13_liteVipStandardShortPath() = standard(true)
    @Test fun m14_liteVipHqChargedHttp() = high(AudioQuality.HighQuality, true, HQ, "320", "mp3", 320000, "hq-auth", "4")
    @Test fun m15_liteVipSq() = high(AudioQuality.SuperQuality, true, SQ, "flac", "flac", 900000, "sq-auth", "5")
    @Test fun m16_liteVipHiRes() = high(AudioQuality.HiRes, true, HI, "high", "flac", 1500000, "hi-auth", "6")

    private fun standard(vip: Boolean) = runBlocking {
        val h = Harness(vip)
        val result = h.bound.resolve(request(AudioQuality.Standard, vip, RemotePlaybackQualityIntent.EXACT_MANUAL))
        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        val source = (result as RemotePlaybackSourceResult.Success).source
        assertEquals(AudioQuality.Standard, source.resolvedQuality)
        assertEquals("https://fsandroid.kugou.com/$STD.mp3", source.uri)
        assertTrue(requireNotNull(source.guard).isCurrent())
        assertEquals(1, h.freeCalls)
        assertEquals(0, h.highCalls)
        assertEquals(if (vip) 1 else 0, h.shortCalls)
        if (vip) {
            assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_SHORT_IDENTITY_PURPOSE,
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE, LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE), h.calls.map { it.purpose })
            val final = h.calls.last()
            assertEquals(STD, final.query["hash"])
            assertEquals("128", final.query["quality"])
            assertEquals("222", final.query["album_audio_id"])
            assertEquals("auth", final.query["grant_kind"])
            assertEquals("std-auth", final.query["grant_auth"])
            assertEquals("51", final.query["grant_module_id"])
            assertEquals(RemoteFavoriteWriteMetadata(STD, 210000L, 123456L, 128000), source.favoriteWriteMetadata)
        } else {
            assertTrue("Free Standard needs no privilege, entitlement or authenticated source", h.calls.isEmpty())
        }
    }

    private fun high(quality: AudioQuality, vip: Boolean, hash: String, wireQuality: String,
                     ext: String, bitrate: Int, grant: String, module: String) = runBlocking {
        val h = Harness(vip)
        val result = h.bound.resolve(request(quality, vip, RemotePlaybackQualityIntent.EXACT_MANUAL))
        assertTrue("$quality / vip=$vip: $result", result is RemotePlaybackSourceResult.Success)
        val source = (result as RemotePlaybackSourceResult.Success).source
        assertEquals(quality, source.resolvedQuality)
        val scheme = if (vip && quality == AudioQuality.HighQuality) "http" else "https"
        assertEquals("$scheme://fsandroid.kugou.com/$hash.$ext", source.uri)
        assertEquals(RemoteFavoriteWriteMetadata(hash, 210000L, 123456L, bitrate), source.favoriteWriteMetadata)
        assertTrue(requireNotNull(source.guard).isCurrent())
        assertEquals(0, h.freeCalls)
        assertEquals(1, h.highCalls)
        assertEquals(0, h.shortCalls)
        val expected = mutableListOf(LITE_VIP_PRIVILEGE_PURPOSE)
        if (vip) expected += LITE_VIP_ENTITLEMENT_PURPOSE
        expected += listOf(LITE_VIP_IDENTITY_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE)
        assertEquals(expected, h.calls.map { it.purpose })
        val identity = h.calls.single { it.purpose == LITE_VIP_IDENTITY_PURPOSE }
        assertEquals("9001", JsonParser.parseString(identity.body).asJsonObject.getAsJsonArray("data").single().asJsonObject.get("entity_id").asString)
        val final = h.calls.last()
        assertEquals(hash, final.query["hash"])
        assertEquals(wireQuality, final.query["quality"])
        assertEquals("222", final.query["album_audio_id"])
        assertEquals("444", final.query["album_id"])
        assertEquals(if (vip) "auth" else "none", final.query["grant_kind"])
        if (vip) {
            assertEquals(grant, final.query["grant_auth"])
            assertEquals(module, final.query["grant_module_id"])
            assertEquals("170", final.query["grant_open_time"])
        } else {
            assertFalse(final.query.containsKey("grant_auth"))
            assertEquals(0, h.calls.count { it.purpose == LITE_VIP_ENTITLEMENT_PURPOSE })
        }
    }

    @Test fun preferenceHiResDenialFallsToSqWithActualSqFavoriteAndFreshGrant() = runBlocking {
        val h = Harness(true, denyHiRes = true)
        val result = h.bound.resolve(request(AudioQuality.HiRes, true, RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK))
            as RemotePlaybackSourceResult.Success
        val charged = h.calls.filter { it.purpose == LITE_VIP_CHARGED_SOURCE_PURPOSE }
        assertEquals(listOf(HI, SQ), charged.map { it.query["hash"] })
        assertEquals(listOf("hi-auth", "sq-auth"), charged.map { it.query["grant_auth"] })
        assertEquals(listOf("high", "flac"), charged.map { it.query["quality"] })
        assertEquals(AudioQuality.SuperQuality, result.source.resolvedQuality)
        assertEquals("https://fsandroid.kugou.com/$SQ.flac", result.source.uri)
        assertEquals(RemoteFavoriteWriteMetadata(SQ, 210000L, 123456L, 900000), result.source.favoriteWriteMetadata)
        assertEquals(0, h.freeCalls)
        assertEquals(0, h.shortCalls)
    }

    @Test fun exactHiResDenialCannotUseSqOrStandard() = runBlocking {
        val h = Harness(true, denyHiRes = true)
        assertEquals(RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            h.bound.resolve(request(AudioQuality.HiRes, true, RemotePlaybackQualityIntent.EXACT_MANUAL)))
        assertEquals(listOf(HI), h.calls.filter { it.purpose == LITE_VIP_CHARGED_SOURCE_PURPOSE }.map { it.query["hash"] })
        assertEquals(0, h.freeCalls)
        assertEquals(0, h.shortCalls)
    }

    @Test fun privilegeTransportFailureDoesNotGateIndependentStandardWhileEntitlementIsAdvisory() = runBlocking {
        val failures = listOf(
            AuthenticatedResponse(599, "Network") to RemoteDataError.Network,
            AuthenticatedResponse(599, "Timeout") to RemoteDataError.Timeout,
            AuthenticatedResponse(429, "rate") to RemoteDataError.RateLimited,
        )
        for (phase in listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE)) {
            for ((response, error) in failures) {
                val h = Harness(true, failurePhase = phase, failureResponse = response)
                val result = h.bound.resolve(request(
                    AudioQuality.HiRes, true, RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK,
                ))
                if (phase == LITE_VIP_PRIVILEGE_PURPOSE) {
                    // A failed high-tier privilege transport does not disqualify
                    // a separately signed, accepted Standard Short rendition.
                    assertEquals("phase=$phase error=$error",
                        AudioQuality.Standard,
                        (result as RemotePlaybackSourceResult.Success).source.resolvedQuality)
                } else {
                    // This fixture rejects the same charged endpoint on the
                    // independent Short attempt, which must still fail truthfully.
                    assertEquals("phase=$phase error=$error",
                        RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.Transport(error)),
                        result)
                }
                assertEquals(1, h.highCalls)
                assertEquals(1, h.freeCalls)
                assertEquals(1, h.shortCalls)
            }
        }
        for ((response, _) in failures) {
            val h = Harness(
                true,
                failurePhase = LITE_VIP_ENTITLEMENT_PURPOSE,
                failureResponse = response,
            )
            val result = h.bound.resolve(
                request(AudioQuality.HiRes, true, RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK),
            )
            assertTrue("$response -> $result", result is RemotePlaybackSourceResult.Success)
            assertEquals(1, h.calls.count { it.purpose == LITE_VIP_ENTITLEMENT_PURPOSE })
            assertEquals(
                listOf(HI),
                h.calls.filter { it.purpose == LITE_VIP_CHARGED_SOURCE_PURPOSE }.map { it.query["hash"] },
            )
            assertEquals(0, h.freeCalls)
            assertEquals(0, h.shortCalls)
        }
    }

    @Test fun lateEntitlementOrSourceAfterSessionReplacementCannotPublishOrFallback() = runBlocking {
        for (phase in listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE)) {
            val h = Harness(true, retirePhase = phase)
            assertEquals("phase=$phase",
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired),
                h.bound.resolve(request(AudioQuality.HiRes, true, RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK)))
            assertEquals(phase, h.calls.last().purpose)
            assertEquals(1, h.calls.count { it.purpose == phase })
            assertEquals(1, h.freeCalls)
            assertEquals(0, h.shortCalls)
        }
    }

    private class Harness(
        private val vip: Boolean,
        private val denyHiRes: Boolean = false,
        private val failurePhase: AuthenticatedRequestPurpose? = null,
        private val failureResponse: AuthenticatedResponse? = null,
        private val retirePhase: AuthenticatedRequestPurpose? = null,
    ) {
        val calls = mutableListOf<AuthenticatedRequest>()
        var freeCalls = 0
        var highCalls = 0
        var shortCalls = 0
        private var current = true
        private val context = AuthenticatedRequestContext(
            AccountIdentity(AccountProvider.KUGOU, "42"), SessionGeneration(7, KugouSessionNamespace.LITE),
            AccountProvider.KUGOU, AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            AuthenticatedRequestExecutor executor@{ wire ->
                calls += wire
                if (wire.purpose == retirePhase) current = false
                if (wire.purpose == failurePhase) return@executor requireNotNull(failureResponse)
                when (wire.purpose) {
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(vip))
                    LITE_VIP_ENTITLEMENT_PURPOSE -> {
                        check(vip) { "Free access must never query entitlement" }
                        AuthenticatedResponse(200, ENTITLEMENT)
                    }
                    LITE_VIP_IDENTITY_PURPOSE, LITE_VIP_SHORT_IDENTITY_PURPOSE -> AuthenticatedResponse(200, IDENTITY)
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE -> AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE -> {
                        assertEquals(STD, wire.query["hash"])
                        assertEquals("222", wire.query["album_audio_id"])
                        assertEquals("user-auth", wire.query["authorization"])
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":42,"album_audio_id":222,"hash":"$STD","auth":"std-auth","open_time":170,"module_id":51}}""")
                    }
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        val hash = requireNotNull(wire.query["hash"])
                        if (denyHiRes && hash == HI) AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                        else {
                            val (ext, rate) = when (hash) {
                                HI -> "flac" to 1500000
                                SQ -> "flac" to 900000
                                HQ -> "mp3" to 320000
                                STD -> "mp3" to 128000
                                else -> error("Unknown fixture rendition hash")
                            }
                            AuthenticatedResponse(200, media(hash, ext, rate, if (vip && hash == HQ) "http" else "https"))
                        }
                    }
                    else -> error("Unexpected Lite purpose ${wire.purpose}")
                }
            }, KugouSessionNamespace.LITE,
        )
        private val runtime = object : LiteVipAuthRuntime {
            override fun availability() = ProductionMediaAuthAvailability.Available(context)
            override fun isCurrent(context: AuthenticatedRequestContext) = current && context == this@Harness.context
        }
        private val credentials = LiteAudioRegistrationCredentials(
            LiteAudioRegistrationSnapshot("fixture-install", 1L, 1L, true, true, "fixture-binding"),
            OwnKugouLiteAudioNamespaceBinding("123456789012345", "fixture-dfid"),
        )
        private val free = KugouLitePlaybackSourceRepository(
            credentials = { credentials }, elapsedMs = { 100L },
            provider = KugouLiteProductionAudioSourceProvider(
                exchange = LiteAudioSourceExchange { wire ->
                    freeCalls++
                    assertEquals(STD, wire.url.queryParameter("hash"))
                    assertEquals("128", wire.url.queryParameter("quality"))
                    val body = if (vip) """{"status":2,"errcode":0,"fail_process":["pkg","buy"],"url":[]}"""
                    else """{"status":1,"errcode":0,"priv_status":1,"bitRate":128000,"timeLength":210,"fileSize":123456,"hash":"$STD","std_hash":"$STD","extName":"mp3","auth_through":[],"url":["https://fsandroid.kugou.com/$STD.mp3"]}"""
                    LiteAudioSourceExchangeResult.Response(200, body.toByteArray(Charsets.UTF_8))
                }, elapsedMs = { 100L }, clockSeconds = { 1700000000L },
            ),
        )
        private val high = KugouLiteVipSourceResolver(runtime, { 100L })
        private val short = KugouLiteVipShortPathResolver(runtime, { 100L })
        private val unified = KugouLiteUnifiedPlaybackSourceRepository(
            freeStandard = free,
            vip = { highCalls++; high.resolve(it) },
            shortVip = { shortCalls++; short.resolve(it) },
            sessionGeneration = { if (current) "fixture-session-7" else "replacement-session-8" },
        )
        val bound = BackendBoundAudioSourceRepository(RemotePlaybackSourceRepository { error("Lite must not call Standard") }, unified)
    }

    companion object {
        private const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        private const val HQ = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        private const val SQ = "cccccccccccccccccccccccccccccccc"
        private const val HI = "dddddddddddddddddddddddddddddddd"
        private const val ENTITLEMENT = """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"purchased_type":1,"userid":42,"vip_begin_time":"2026-01-01","vip_end_time":"2030-01-01","y_type":7}]}}"""
        private const val IDENTITY = """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"audio_id":333,"album_id":444},"audio_info":{"hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","hash_320":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","hash_flac":"cccccccccccccccccccccccccccccccc","hash_high":"dddddddddddddddddddddddddddddddd"}}]}"""
        private fun request(quality: AudioQuality, vip: Boolean, intent: RemotePlaybackQualityIntent) = RemotePlaybackSourceRequest(
            identity = RemotePlaybackSourceIdentity.CanonicalCatalog(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001"), null, "444"),
            fileHash = STD, playbackAccess = if (vip) PlaybackAccess.VipRequired else PlaybackAccess.Free,
            requestedQuality = quality,
            remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(KugouBackend.LITE), KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "9001")),
            qualityIntent = intent,
        )
        private fun privilege(vip: Boolean): String {
            val rights = if (vip) "\"status\":0,\"privilege\":10,\"fail_process\":12,\"pay_type\":3" else "\"status\":1,\"privilege\":0,\"fail_process\":0,\"pay_type\":0"
            fun row(quality: String, level: Int, hash: String, grant: String): String {
                val auth = if (vip) ""","tracker_info":{"auth":"$grant","module_id":$level,"open_time":"170"}""" else ""
                return """{"quality":"$quality","level":$level,"hash":"$hash",$rights,"album_audio_id":222$auth}"""
            }
            val rows = listOf(row("320", 4, HQ, "hq-auth"), row("flac", 5, SQ, "sq-auth"), row("high", 6, HI, "hi-auth")).joinToString(",")
            return """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[$rows]}]}"""
        }
        private fun media(hash: String, ext: String, bitrate: Int, scheme: String) = """{"status":1,"errcode":0,"error_code":0,"url":["$scheme://fsandroid.kugou.com/$hash.$ext"],"hash":"$hash","std_hash":"$STD","extName":"$ext","timeLength":210,"bitRate":$bitrate,"fileSize":123456}"""
    }
}
