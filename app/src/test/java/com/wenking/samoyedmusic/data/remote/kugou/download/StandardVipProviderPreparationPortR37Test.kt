package com.wenking.samoyedmusic.data.remote.kugou.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.download.*
import java.io.IOException
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test
import kotlin.reflect.KClass

/** Real authority + Adapter + gateway + generation-bound transport; only external I/O is fake.
 * These fail if anonymous goods, lost overlay metadata, guessed IDs, or unbound dispatch return. */
class StandardVipProviderPreparationPortR37Test {
    private class Fixture {
        val lock = Any()
        val generations = SessionGenerationAuthority(1L)
        val coordinator = AuthenticatedDispatchCoordinator(lock, generations)
        var loggedIn = true
        var vip = 6
        var profileUser = "42"
        var privilegeUser = "42"
        var goods = higher.joinToString(",") { row(it) }
        var onRead: (AuthenticatedRequest) -> Unit = {}
        var onStage: (AuthenticatedDispatchStage) -> Unit = {}
        var onCallPrepared: () -> Unit = {}
        var completeImmediately = true
        val reads = mutableListOf<AuthenticatedRequest>()
        val calls = mutableListOf<OfflineCall>()
        val device = InstallDeviceIdentity("r37-fixture-install", "r37-fixture-seed", "fixture-mid",
            "fixture-uuid", "fixture-device", "fixture-dfid")
        var credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"),
            "offline-token", credentialVersion = 1)
        val context get() = AuthenticatedRequestContext(
            credential.accountIdentity, generations.current(), AccountProvider.KUGOU,
            device.authenticatedDeviceContext(), AuthenticatedRequestExecutor { request ->
                reads += request
                onRead(request)
                when (request.endpoint) {
                    "/kmr/v2/audio" -> AuthenticatedResponse(200,
                        """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD"}}]}""")
                    "/v3/get_my_info" -> AuthenticatedResponse(200,
                        """{"status":1,"error_code":0,"data":{"userid":"$profileUser","vip_type":$vip}}""")
                    STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT -> AuthenticatedResponse(200,
                        """{"status":1,"error_code":0,"userid":"$privilegeUser","userinfo":{"userid":"$privilegeUser","vip_type":$vip},"data":[{"quality":"128","hash":"$STD","status":0,"privilege":8,"fail_process":4,"pay_type":3,"album_id":444,"album_audio_id":222,"relate_goods":[$goods]}]}""")
                    else -> error("Unexpected read-only request")
                }
            },
        )
        fun isCurrent(value: AuthenticatedRequestContext) = loggedIn &&
            value.accountIdentity == credential.accountIdentity && generations.isCurrent(value.sessionGeneration)
        val authority = KugouStandardDownloadPrivilegeAuthority({ context.takeIf { loggedIn } }, ::isCurrent)
        val port = StandardVipProviderPreparationPort(
            { context.takeIf { loggedIn } }, ::isCurrent, authority, { credential }, { device },
            { captured -> coordinator.binding(captured.sessionGeneration, KugouBackend.STANDARD) },
            OkHttpKugouAuthTransport(Call.Factory { request ->
                OfflineCall(request) { completeImmediately }.also { calls += it; onCallPrepared() }
            }) { onStage(it) },
        )
        fun binding(q: AudioQuality = AudioQuality.HighQuality): VipPreparationBinding {
            val request = DownloadRequestIdentity(RemoteCatalogRef(RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song, "123"), q, STD)
            return VipPreparationBinding(VipPreparationTarget(request, "222", hash(q),
                "Offline Artist - Fixture", "444"), VipPreparationAuthority.from(context)!!)
        }
        fun invalidate() {
            synchronized(lock) {
                loggedIn = false
                generations.advance()
                coordinator.detachSupersededLocked()
            }
            coordinator.cancelDetached()
        }
    }

    @Test fun authenticatedOverlayGoodsDispatchEachOwnTierHashAndRealIds() = runBlocking {
        for (quality in higher) {
            val f = Fixture()
            val result = f.port.prepare(f.binding(quality))
            assertEquals(VipPreparationOperationResult.SuccessReported, result)
            val call = f.calls.single()
            assertEquals(1, call.enqueues)
            assertEquals("/v1/buy_res_vip", call.request().url.encodedPath)
            assertEquals("42", call.request().url.queryParameter("userid"))
            assertTrue(call.request().body!!.isOneShot())
            assertNotNull(call.request().tag(KugouNoAutomaticReplay::class.java))
            val buffer = Buffer()
            call.request().body!!.writeTo(buffer)
            val body = JsonParser.parseString(buffer.readUtf8()).asJsonObject
            assertEquals(6, body["vip"].asInt)
            assertEquals(42, body["userid"].asInt)
            assertEquals(1, body["num"].asInt)
            val item = body.getAsJsonArray("lists").single().asJsonObject
            assertEquals(goodsId(quality), item["id"].asLong)
            assertEquals(hash(quality), item["hash"].asString)
            assertEquals(444, item["album_id"].asInt)
            assertEquals(222, item["album_audio_id"].asInt)
            assertTrue(f.reads.all { it.backend == KugouBackend.STANDARD })
            assertEquals(0, f.coordinator.activeLeaseCount())
        }
    }

    @Test fun missingAmbiguousDeniedOrMismatchedGoodsNeverDispatch() = runBlocking {
        val valid = row(AudioQuality.HighQuality)
        for (goods in listOf("", "$valid,$valid",
            row(AudioQuality.HighQuality, hash = "e".repeat(32)),
            row(AudioQuality.HighQuality, album = 445), row(AudioQuality.HighQuality, audio = 223),
            row(AudioQuality.HighQuality, id = 0), row(AudioQuality.HighQuality, access = "0,2,4,1"))) {
            val f = Fixture().apply { this.goods = goods }
            assertEquals(goods, VipPreparationOperationResult.Unknown, f.port.prepare(f.binding()))
            assertTrue(f.calls.isEmpty())
        }
    }

    @Test fun freeAnonymousWrongProfileOrChangedAccountCannotPrepare() = runBlocking {
        val variants: List<(Fixture) -> Unit> = listOf(
            { it.vip = 0 }, { it.loggedIn = false }, { it.profileUser = "99" },
            { it.privilegeUser = "99" },
            { f -> f.onRead = { f.credential = f.credential.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "99")) } },
        )
        for (variant in variants) {
            val f = Fixture()
            val binding = f.binding()
            variant(f)
            assertEquals(VipPreparationOperationResult.Unknown, f.port.prepare(binding))
            assertTrue(f.calls.isEmpty())
        }
    }

    @Test fun wrongTargetAlbumAudioHashAndStandardQualityCannotPrepare() = runBlocking {
        val f = Fixture()
        val b = f.binding()
        for (target in listOf(b.target.copy(albumAudioId = "223"), b.target.copy(albumId = "445"),
            b.target.copy(resourceHash = "e".repeat(32)), f.binding(AudioQuality.Standard).target)) {
            assertEquals(VipPreparationOperationResult.Unknown, f.port.prepare(b.copy(target = target)))
            assertTrue(f.calls.isEmpty())
        }
    }

    @Test fun logoutDuringAuthenticatedPreflightNeverReachesOperationTransport() = runBlocking {
        val f = Fixture()
        f.onRead = { if (it.endpoint == STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT) f.invalidate() }
        assertEquals(VipPreparationOperationResult.Unknown, f.port.prepare(f.binding()))
        assertTrue(f.calls.isEmpty())
    }

    @Test fun logoutAfterFinalPreflightBeforeEnqueueRejectsOldAccount() = runBlocking {
        val f = Fixture()
        val binding = f.binding()
        f.onStage = { if (it == AuthenticatedDispatchStage.ADMISSION_ATTEMPT) f.invalidate() }
        assertEquals(VipPreparationOperationResult.Unknown, f.port.prepare(binding))
        assertEquals(0, f.calls.single().enqueues)
        assertEquals(0, f.coordinator.activeLeaseCount())
    }

    @Test fun logoutAtPreparedOperationCallCannotEnqueueOldAccount() = runBlocking {
        val f = Fixture()
        val binding = f.binding()
        f.onCallPrepared = { f.invalidate() }
        assertEquals(VipPreparationOperationResult.Unknown, f.port.prepare(binding))
        assertEquals("Logout after wire preparation must prevent enqueue", 0, f.calls.single().enqueues)
        assertEquals(0, f.coordinator.activeLeaseCount())
    }

    @Test fun invalidationAfterEnqueueCancelsLeaseAndCannotPublishSuccess() = runBlocking {
        val f = Fixture().apply { completeImmediately = false }
        val binding = f.binding()
        f.onStage = { if (it == AuthenticatedDispatchStage.ADMITTED_AND_STARTED) f.invalidate() }
        assertEquals(VipPreparationOperationResult.Unknown, f.port.prepare(binding))
        assertEquals(1, f.calls.single().enqueues)
        assertEquals(1, f.calls.single().cancellations)
        assertEquals(0, f.coordinator.activeLeaseCount())
    }

    @Test fun cancellationAfterEnqueueCancelsExactlyOnceWithoutReplay() = runBlocking {
        val f = Fixture().apply { completeImmediately = false }
        val work = async(start = CoroutineStart.UNDISPATCHED) { f.port.prepare(f.binding()) }
        assertEquals(1, f.calls.single().enqueues)
        work.cancelAndJoin()
        assertEquals(1, f.calls.single().cancellations)
        assertEquals(1, f.calls.size)
        assertEquals(0, f.coordinator.activeLeaseCount())
    }

    private class OfflineCall(private val wire: Request, private val autoComplete: () -> Boolean) : Call {
        var enqueues = 0
        var cancellations = 0
        private var callback: Callback? = null
        override fun request() = wire
        override fun execute(): Response = error("Synchronous transport forbidden")
        override fun enqueue(responseCallback: Callback) {
            enqueues++
            callback = responseCallback
            if (autoComplete()) responseCallback.onResponse(this, Response.Builder().request(wire)
                .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"status":1,"error_code":0}""".toResponseBody()).build())
        }
        override fun cancel() { cancellations++; callback?.onFailure(this, IOException("offline cancellation")) }
        override fun isExecuted() = enqueues > 0
        override fun isCanceled() = cancellations > 0
        override fun timeout() = Timeout.NONE
        override fun addEventListener(eventListener: EventListener) = Unit
        override fun <T : Any> tag(type: KClass<T>): T? = null
        override fun <T> tag(type: Class<out T>): T? = null
        override fun <T : Any> tag(type: KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        public override fun clone(): Call = OfflineCall(wire, autoComplete)
    }

    private companion object {
        val STD = "a".repeat(32)
        val higher = listOf(AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes)
        fun hash(q: AudioQuality) = when(q) {
            AudioQuality.Standard -> STD
            AudioQuality.HighQuality -> "b".repeat(32)
            AudioQuality.SuperQuality -> "c".repeat(32)
            AudioQuality.HiRes -> "d".repeat(32)
            else -> error("Unsupported fixture quality")
        }
        fun goodsId(q: AudioQuality) = when(q) {
            AudioQuality.HighQuality -> 777L
            AudioQuality.SuperQuality -> 778L
            AudioQuality.HiRes -> 779L
            else -> 0L
        }
        fun row(q: AudioQuality, hash: String = hash(q), id: Long = goodsId(q), album: Int = 444,
            audio: Int = 222, access: String = "0,10,4,3"): String {
            val marker = when(q) { AudioQuality.HighQuality -> "320"; AudioQuality.SuperQuality -> "flac"; else -> "high" }
            val tuple = access.split(',')
            return """{"quality":"$marker","hash":"$hash","id":$id,"album_id":$album,"album_audio_id":$audio,"status":${tuple[0]},"privilege":${tuple[1]},"fail_process":${tuple[2]},"pay_type":${tuple[3]}}"""
        }
    }
}
