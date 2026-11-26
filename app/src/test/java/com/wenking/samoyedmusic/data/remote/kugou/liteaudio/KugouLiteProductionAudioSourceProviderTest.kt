package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecord
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteProductionAudioSourceProviderTest {
    private val hash = "abcdef0123456789abcdef0123456789"

    @After fun cleanup() = PlaybackVipRankDiagnostics.setObserverForTesting(null)

    @Test fun realOkHttpAdapterPreservesNon2xxStatusBeforeOversizedErrorBody() = runBlocking {
        for (status in listOf(400, 401, 403, 429)) {
            val oversized = ByteArray(KugouLiteAudioSourceAdmission.RESPONSE_CAP_BYTES + 1) { 0x41 }
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(status)
                        .message("fixture")
                        .body(oversized.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
            try {
                val result = OkHttpLiteAudioSourceExchange(client).execute(
                    Request.Builder().url("https://example.invalid/lite-audio").build(),
                )
                val response = result as LiteAudioSourceExchangeResult.Response
                assertEquals(status, response.httpStatus)
                assertTrue(response.body.isEmpty())
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
    }

    @Test fun realOkHttpAdapterPreservesAuthStatusWhenErrorBodyReadWouldThrow() = runBlocking {
        val explodingBody = object : ResponseBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): BufferedSource = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long =
                    throw IOException("fixture read failure")
                override fun timeout(): Timeout = Timeout.NONE
                override fun close() = Unit
            }.buffer()
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("fixture")
                    .body(explodingBody)
                    .build()
            }
            .build()
        try {
            val response = OkHttpLiteAudioSourceExchange(client).execute(
                Request.Builder().url("https://example.invalid/lite-audio").build(),
            ) as LiteAudioSourceExchangeResult.Response
            assertEquals(401, response.httpStatus)
            assertTrue(response.body.isEmpty())
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    @Test fun paywallAndInvalidResponsesEmitClosedAdmissionDiagnosticsWithoutChangingTypedFailures() {
        val records = mutableListOf<PlaybackDiagnosticRecord>()
        PlaybackVipRankDiagnostics.setObserverForTesting { records += it }
        val paywallProvider = provider("""{"status":2,"errcode":0,"fail_process":["pkg","buy"],"url":[]}""")
        val paywall = runBlocking(PlaybackDiagnosticAttempt(71L)) {
            paywallProvider.resolve(request(), credentials())
        }
        assertEquals(
            LiteQualifiedAudioSourceProviderResult.Failure(RemotePlaybackSourceFailure.VipRequired),
            paywall,
        )
        if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
            val rendered = records.map(PlaybackDiagnosticRecord::render)
            assertTrue(rendered.any {
                it.contains("stage=FREE_FAIL_PROCESS_CATEGORY") &&
                    it.contains("category=FAIL_PROCESS_PKG_BUY")
            })
            assertTrue(rendered.any {
                it.contains("stage=FREE_RESOURCE_RIGHTS_CATEGORY") &&
                    it.contains("category=RIGHTS_VIP")
            })
            assertTrue(rendered.any {
                it.contains("stage=FREE_FINAL_ADMISSION_REASON") &&
                    it.contains("category=FINAL_PAYWALL")
            })
        }

        records.clear()
        val malformed = runBlocking(PlaybackDiagnosticAttempt(72L)) {
            provider("not-json").resolve(request(), credentials())
        }
        assertEquals(
            LiteQualifiedAudioSourceProviderResult.Failure(RemotePlaybackSourceFailure.InvalidResponse),
            malformed,
        )
        if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
            val rendered = records.map(PlaybackDiagnosticRecord::render)
            assertTrue(rendered.any {
                it.contains("stage=FREE_JSON_ROOT_VALIDITY") &&
                    it.contains("category=JSON_ROOT_INVALID")
            })
            assertTrue(rendered.any {
                it.contains("stage=FREE_FINAL_ADMISSION_REASON") &&
                    it.contains("category=FINAL_JSON_INVALID")
            })
        }
    }

    @Test fun canonicalFavoriteRequestEmitsOnlyClosedHashEqualityRelations() {
        LiteHashIdentityCorrelationDiagnostics.clearForTesting()
        LiteHashIdentityCorrelationDiagnostics.registerFavorite(
            mixSongId = "9001",
            topLevelHash = "11111111111111111111111111111111",
            level2Hash = hash,
            selectedHash = hash,
        )
        LiteHashIdentityCorrelationDiagnostics.registerSearch(
            "9001",
            "11111111111111111111111111111111",
        )
        val records = mutableListOf<PlaybackDiagnosticRecord>()
        PlaybackVipRankDiagnostics.setObserverForTesting { records += it }
        val body =
            """{"status":1,"priv_status":1,"bitRate":128000,"timeLength":402,"fileSize":6446384,"hash":"22222222222222222222222222222222","std_hash":"11111111111111111111111111111111","extName":"mp3","auth_through":[],"url":["https://fsandroid.kugou.com/fixture.mp3"]}"""

        val result = runBlocking(PlaybackDiagnosticAttempt(73L)) {
            provider(body).resolve(canonicalRequest(), credentials())
        }

        assertEquals(
            LiteQualifiedAudioSourceProviderResult.Failure(RemotePlaybackSourceFailure.InvalidResponse),
            result,
        )
        if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
            val rendered = records.map(PlaybackDiagnosticRecord::render)
            assertTrue(rendered.any {
                it.contains("stage=FREE_HASH_IDENTITY_RELATION") &&
                    it.contains("category=REQUEST_EQ_FAVORITE_LEVEL2")
            })
            assertTrue(rendered.any {
                it.contains("stage=FREE_HASH_IDENTITY_RELATION") &&
                    it.contains("category=RETURNED_STD_HASH_EQ_FAVORITE_TOP")
            })
            assertTrue(rendered.any {
                it.contains("stage=FREE_HASH_IDENTITY_RELATION") &&
                    it.contains("category=RETURNED_STD_HASH_EQ_SEARCH")
            })
            assertTrue(rendered.none {
                it.contains(hash, ignoreCase = true) ||
                    it.contains("11111111111111111111111111111111") ||
                    it.contains("22222222222222222222222222222222") ||
                    it.contains("9001")
            })
        }
    }

    @Test fun exactCanonicalMixSongIdRedirectMapsToRecoverableFailureWhileProviderNativeStaysInvalid() {
        val redirected = "33333333333333333333333333333333"
        val body =
            """{"status":1,"errcode":0,"priv_status":1,"bitRate":128000,"timeLength":402,"fileSize":6446384,"hash":"$redirected","std_hash":"$redirected","extName":"mp3","auth_through":[],"url":["https://fsandroid.kugou.com/redirect.mp3"]}"""

        assertEquals(
            LiteQualifiedAudioSourceProviderResult.Failure(RemotePlaybackSourceFailure.ResourceRedirect),
            runBlocking { provider(body).resolve(canonicalRequest(), credentials()) },
        )
        assertEquals(
            LiteQualifiedAudioSourceProviderResult.Failure(RemotePlaybackSourceFailure.InvalidResponse),
            runBlocking { provider(body).resolve(request(), credentials()) },
        )
    }

    @Test fun statusThreeMapsOnlyCanonicalSongToAuthenticatedFreeListenSignal() {
        val body = """{"status":3,"errcode":0,"error_code":0,"url":[]}"""
        assertEquals(
            LiteQualifiedAudioSourceProviderResult.Failure(
                RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
            ),
            runBlocking { provider(body).resolve(canonicalRequest(), credentials()) },
        )
        assertEquals(
            LiteQualifiedAudioSourceProviderResult.Failure(RemotePlaybackSourceFailure.InvalidResponse),
            runBlocking { provider(body).resolve(request(), credentials()) },
        )
    }

    private fun provider(body: String) = KugouLiteProductionAudioSourceProvider(
        exchange = LiteAudioSourceExchange {
            LiteAudioSourceExchangeResult.Response(200, body.toByteArray(Charsets.UTF_8))
        },
        elapsedMs = { 100L },
        clockSeconds = { 1_700_000_000L },
    )

    private fun request() = RemotePlaybackSourceRequest(
        identity = RemotePlaybackSourceIdentity.KugouProviderNative("222", "444"),
        fileHash = hash,
        playbackAccess = PlaybackAccess.Unresolved,
        requestedQuality = AudioQuality.Standard,
        remoteBinding = KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.LITE),
            KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "222"),
        ),
    )

    private fun canonicalRequest() = RemotePlaybackSourceRequest(
        identity = RemotePlaybackSourceIdentity.CanonicalCatalog(
            RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                "9001",
            ),
        ),
        fileHash = hash,
        playbackAccess = PlaybackAccess.Unresolved,
        requestedQuality = AudioQuality.Standard,
        remoteBinding = KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.LITE),
            KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "9001"),
        ),
    )

    private fun credentials() = LiteAudioRegistrationCredentials(
        snapshot = LiteAudioRegistrationSnapshot(
            installKey = "fixture-install",
            credentialEpoch = 1L,
            generation = 1L,
            dfidPresent = true,
            sourceVerifiedMid = true,
            credentialBindingSha256 = "fixture-binding",
        ),
        namespace = OwnKugouLiteAudioNamespaceBinding(
            mid = "123456789012345",
            dfid = "fixture-dfid",
        ),
    )
}
