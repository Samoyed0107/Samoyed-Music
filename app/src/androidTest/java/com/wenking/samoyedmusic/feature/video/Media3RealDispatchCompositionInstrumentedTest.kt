package com.wenking.samoyedmusic.feature.video

import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.data.remote.kugou.LiteSearchMvHash
import com.wenking.samoyedmusic.data.remote.kugou.LiteSearchMvId
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoBackend
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoContextKind
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoDeviceContext
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoEndpointProfile
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoLeafPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvOwnerState
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvRightsDecision
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSelection
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSessionOwner
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProviderHttpExecutor
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProviderHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProductionAuthorityRegistry
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealDispatcher
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthority
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthorityProvider
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRenditionRole
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import okhttp3.Request
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R6 proof: actual production Lite D/P/S request construction + dispatcher is redirected only by
 * a test OkHttp interceptor to 127.0.0.1. The Owner, parsers, rights, admission, lease, shared
 * adapter, VideoPlaybackSessionOwner, Media3 engine and bounded Lite DataSource are production
 * components. No Provider/public-CDN socket is reachable from this class.
 */
@RunWith(AndroidJUnit4::class)
class Media3RealDispatchCompositionInstrumentedTest {
    @After
    fun reset() {
        BoundedPlaybackRuntimeRegistry.reset()
        LiteVideoProductionAuthorityRegistry.clear()
    }

    @Test
    fun actualRealDispatcherPerformsExactlyOneDpsThenDecodesAndLeaseInvalidationClearsPlayback() {
        val mp4 = LocalH264Mp4FixtureGenerator.generate(
            context = InstrumentationRegistry.getInstrumentation().targetContext,
            name = "video1-r6-real-dispatch-first-frame",
            width = 160,
            height = 120,
            durationMs = 1_800L,
        ).readBytes()
        ProviderLoopbackServer(
            detail = assetText("detail_real_sanitized.json"),
            privilege = assetText("privilege_real_sanitized.json"),
            source = assetText("source_real_sanitized.json"),
        ).use { providerServer ->
            MediaLoopbackServer(mp4).use { mediaServer ->
                val observed = Collections.synchronizedList(mutableListOf<ObservedProviderRequest>())
                val authority = realAuthority()
                val authorityRef = AtomicReference<LiteVideoRealPlaybackAuthority?>(authority)
                val authorityProvider = LiteVideoRealPlaybackAuthorityProvider { authorityRef.get() }
                val liteOwner = LiteVideoMvSessionOwner(
                    LiteVideoRealDispatcher(
                        authorityProvider = authorityProvider,
                        http = providerLoopbackExecutor(providerServer.port, observed),
                        clockSeconds = { 1_790_000_000L },
                    ),
                )
                val playbackOwner = AtomicReference<VideoPlaybackSessionOwner?>()
                val cancellations = AtomicInteger()
                val repository = LiteVideoForegroundSessionSourceRepository(
                    liteOwner = liteOwner,
                    selection = selection(authority),
                    authority = { authorityRef.get()?.toCurrentSessionAuthority() },
                    cancelPreparedPlayback = {
                        cancellations.incrementAndGet()
                        playbackOwner.get()?.leaveVideoRouteFamily()
                    },
                    sourceWaitMs = 10_000L,
                )
                val meter = BoundedVideoTransportMeter()
                BoundedPlaybackRuntimeRegistry.configure(
                    dataSourceFactory = meter.createFactory(loopbackProxyPort = mediaServer.port),
                    sourceRepository = repository,
                )

                val scenario = ActivityScenario.launch(Media3BoundedPlaybackTestActivity::class.java)
                var terminal = "UNEXPECTED_FAILURE"
                var failureClass = "HARNESS_FAILURE"
                try {
                    scenario.onActivity { activity ->
                        playbackOwner.set(activity.owner)
                        activity.owner.openRemote(
                            Video(videoRef(), "R6 real-dispatch local proof", null),
                            listOf(rendition()),
                            autoPlay = true,
                        )
                    }
                    assertTrue("R6 production chain did not reach first frame", await(12_000L) {
                        BoundedPlaybackRuntimeRegistry.firstFrameCount.get() > 0 ||
                            playbackOwner.get()?.state?.phase == VideoPlaybackPhase.Error
                    })
                    assertTrue(BoundedPlaybackRuntimeRegistry.firstFrameCount.get() > 0)
                    assertFalse(playbackOwner.get()?.state?.phase == VideoPlaybackPhase.Error)
                    assertEquals(1, providerServer.detailCount.get())
                    assertEquals(1, providerServer.privilegeCount.get())
                    assertEquals(1, providerServer.sourceCount.get())
                    assertEquals(3, observed.size)
                    assertProviderWire(observed.toList())

                    val candidate = liteOwner.snapshot() as LiteVideoMvOwnerState.Candidate
                    assertEquals(
                        LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER,
                        candidate.rightsDecision,
                    )
                    val prepared = playbackOwner.get()?.state?.preparedSource as VideoPlaybackPreparedSource.Remote
                    assertEquals(
                        VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials,
                        prepared.resolvedSource.remoteTransportPolicy,
                    )
                    assertTrue(repository.revalidateCurrentAuthority())

                    // The lease is fenced by the live authority, not an immutable saved snapshot.
                    authorityRef.set(authority.copy(credentialEpoch = authority.credentialEpoch + 1L))
                    // Media3 owner mutation is main-thread confined; production UI/lifecycle
                    // invalidation reaches this seam on the owner thread as well.
                    scenario.onActivity {
                        assertFalse(repository.revalidateCurrentAuthority())
                    }
                    assertEquals(1, cancellations.get())
                    assertTrue("stale lease did not clear actual prepared playback", await(2_000L) {
                        playbackOwner.get()?.state?.preparedSource == null &&
                            playbackOwner.get()?.state?.video == null
                    })
                    terminal = "R6_REAL_DISPATCH_FIRST_FRAME_AND_STALE_LEASE_CANCELLED"
                    failureClass = "SUCCESS"
                } finally {
                    scenario.close()
                    assertTrue(await(5_000L) {
                        BoundedPlaybackRuntimeRegistry.engineReleaseCount.get() == 1
                    })
                    val snapshot = meter.emitFinalSnapshotExactlyOnce(terminal, failureClass) {
                        Log.i("VIDEO1_R6_OFFLINE", "FINAL_METER " + it)
                    }
                    assertTrue(snapshot.dataSourceOpenCount >= 1L)
                    assertTrue(snapshot.cdnNetworkRequests >= 1L)
                    assertTrue(snapshot.appReadBytes > 0L)
                    assertTrue(snapshot.appReadBytes <= BoundedVideoTransportMeter.DEFAULT_BYTE_CAP)
                    assertEquals(0L, snapshot.redirectCount)
                    assertEquals(0L, snapshot.credentialHeaderRejectionCount)
                    assertTrue(snapshot.statusCodes.contains(200))
                    assertTrue(mediaServer.connections.get() >= 1)
                }
            }
        }
    }

    @Test
    fun anonymous529OriginalDpsReachesSharedMedia3FirstFrameWithBoundedLocalBytes() {
        val mp4 = LocalH264Mp4FixtureGenerator.generate(
            context = InstrumentationRegistry.getInstrumentation().targetContext,
            name = "video1-r8-anonymous-first-frame",
            width = 160,
            height = 120,
            durationMs = 1_800L,
        ).readBytes()
        ProviderLoopbackServer(
            detail = assetText("detail_real_sanitized.json"),
            privilege = assetText("privilege_real_sanitized.json"),
            source = assetText("source_original_529_anonymous_sanitized.json"),
        ).use { providerServer ->
            MediaLoopbackServer(mp4).use { mediaServer ->
                val observed = Collections.synchronizedList(mutableListOf<ObservedProviderRequest>())
                val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
                LiteVideoProductionAuthorityRegistry.bindRegisteredStore(targetContext)
                val authority = requireNotNull(LiteVideoProductionAuthorityRegistry.current()) {
                    "Current Samoyed Lite installation did not project VIDEO-1 authority"
                }
                assertEquals(LiteVideoContextKind.ANONYMOUS_LITE_529, authority.deviceContext.kind)
                assertEquals("-", authority.deviceContext.dfid)
                val liteOwner = LiteVideoMvSessionOwner(
                    LiteVideoRealDispatcher(
                        authorityProvider = LiteVideoProductionAuthorityRegistry,
                        http = providerLoopbackExecutor(providerServer.port, observed),
                        clockSeconds = { 1_790_000_000L },
                    ),
                )
                val playbackOwner = AtomicReference<VideoPlaybackSessionOwner?>()
                val repository = LiteVideoForegroundSessionSourceRepository(
                    liteOwner = liteOwner,
                    selection = selection(authority),
                    authority = {
                        LiteVideoProductionAuthorityRegistry.current()?.toCurrentSessionAuthority()
                    },
                    cancelPreparedPlayback = { playbackOwner.get()?.leaveVideoRouteFamily() },
                    sourceWaitMs = 10_000L,
                )
                val meter = BoundedVideoTransportMeter()
                BoundedPlaybackRuntimeRegistry.configure(
                    dataSourceFactory = meter.createFactory(loopbackProxyPort = mediaServer.port),
                    sourceRepository = repository,
                )

                val scenario = ActivityScenario.launch(Media3BoundedPlaybackTestActivity::class.java)
                var terminal = "UNEXPECTED_FAILURE"
                var failureClass = "HARNESS_FAILURE"
                try {
                    scenario.onActivity { activity ->
                        playbackOwner.set(activity.owner)
                        activity.owner.openRemote(
                            Video(videoRef(), "R8 anonymous original-DPS local proof", null),
                            listOf(rendition()),
                            autoPlay = true,
                        )
                    }
                    assertTrue("R8 anonymous production chain did not reach first frame", await(12_000L) {
                        BoundedPlaybackRuntimeRegistry.firstFrameCount.get() > 0 ||
                            playbackOwner.get()?.state?.phase == VideoPlaybackPhase.Error
                    })
                    assertTrue(BoundedPlaybackRuntimeRegistry.firstFrameCount.get() > 0)
                    assertFalse(playbackOwner.get()?.state?.phase == VideoPlaybackPhase.Error)
                    assertEquals(1, providerServer.detailCount.get())
                    assertEquals(1, providerServer.privilegeCount.get())
                    assertEquals(1, providerServer.sourceCount.get())
                    assertEquals(3, observed.size)
                    assertAnonymousProviderWire(observed.toList())
                    val candidate = liteOwner.snapshot() as LiteVideoMvOwnerState.Candidate
                    assertEquals(
                        LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER,
                        candidate.rightsDecision,
                    )
                    assertEquals(
                        com.wenking.samoyedmusic.data.remote.kugou.LiteVideoSourceCandidateKind.OriginalLite529AnonymousForeground,
                        candidate.evidence.kind,
                    )
                    assertEquals(null, candidate.evidence.rawProviderPrivilege)
                    assertTrue(repository.revalidateCurrentAuthority())
                    terminal = "R8_ANONYMOUS_ORIGINAL_DPS_FIRST_FRAME"
                    failureClass = "SUCCESS"
                } finally {
                    scenario.close()
                    assertTrue(await(5_000L) {
                        BoundedPlaybackRuntimeRegistry.engineReleaseCount.get() == 1
                    })
                    val snapshot = meter.emitFinalSnapshotExactlyOnce(terminal, failureClass) {
                        Log.i("VIDEO1_R8_OFFLINE", "FINAL_METER " + it)
                    }
                    assertTrue(snapshot.dataSourceOpenCount >= 1L)
                    assertTrue(snapshot.cdnNetworkRequests >= 1L)
                    assertTrue(snapshot.appReadBytes > 0L)
                    assertTrue(snapshot.appReadBytes <= BoundedVideoTransportMeter.DEFAULT_BYTE_CAP)
                    assertEquals(0L, snapshot.redirectCount)
                    assertEquals(0L, snapshot.credentialHeaderRejectionCount)
                    assertTrue(snapshot.statusCodes.contains(200))
                    assertTrue(mediaServer.connections.get() >= 1)
                }
            }
        }
    }

    @Test
    fun providerFailureBecomesOwnerErrorImmediatelyWithoutMedia3FallbackOrWaitTimeout() {
        ProviderLoopbackServer(
            detail = assetText("detail_real_sanitized.json"),
            privilege = assetText("privilege_real_sanitized.json"),
            source = assetText("source_real_sanitized.json"),
            failDetail = true,
        ).use { providerServer ->
            val observed = Collections.synchronizedList(mutableListOf<ObservedProviderRequest>())
            val authority = realAuthority()
            val authorityRef = AtomicReference<LiteVideoRealPlaybackAuthority?>(authority)
            val provider = LiteVideoRealPlaybackAuthorityProvider { authorityRef.get() }
            val liteOwner = LiteVideoMvSessionOwner(
                LiteVideoRealDispatcher(
                    authorityProvider = provider,
                    http = providerLoopbackExecutor(providerServer.port, observed),
                    clockSeconds = { 1_790_000_000L },
                ),
            )
            val repository = LiteVideoForegroundSessionSourceRepository(
                liteOwner = liteOwner,
                selection = selection(authority),
                authority = { authorityRef.get()?.toCurrentSessionAuthority() },
                cancelPreparedPlayback = {},
                sourceWaitMs = 10_000L,
            )
            val meter = BoundedVideoTransportMeter()
            BoundedPlaybackRuntimeRegistry.configure(
                dataSourceFactory = meter.createFactory(loopbackProxyPort = 1),
                sourceRepository = repository,
            )
            val scenario = ActivityScenario.launch(Media3BoundedPlaybackTestActivity::class.java)
            val playbackOwner = AtomicReference<VideoPlaybackSessionOwner?>()
            val started = System.nanoTime()
            try {
                scenario.onActivity { activity ->
                    playbackOwner.set(activity.owner)
                    activity.owner.openRemote(
                        Video(videoRef(), "R6 owner-error proof", null),
                        listOf(rendition()),
                        autoPlay = true,
                    )
                }
                assertTrue("Owner Error was not visible", await(5_000L) {
                    playbackOwner.get()?.state?.phase == VideoPlaybackPhase.Error
                })
                val elapsedMs = (System.nanoTime() - started) / 1_000_000L
                assertTrue("Owner Error waited for source timeout", elapsedMs < 5_000L)
                assertEquals("LITE_OWNER_ERROR", repository.terminal)
                assertEquals(1, providerServer.detailCount.get())
                assertEquals(0, providerServer.privilegeCount.get())
                assertEquals(0, providerServer.sourceCount.get())
                assertEquals(1, observed.size)
                assertEquals(0, BoundedPlaybackRuntimeRegistry.playerErrorCount.get())
                assertEquals(0, BoundedPlaybackRuntimeRegistry.firstFrameCount.get())
            } finally {
                scenario.close()
                assertTrue(await(5_000L) {
                    BoundedPlaybackRuntimeRegistry.engineReleaseCount.get() == 1
                })
                val snapshot = meter.emitFinalSnapshotExactlyOnce(
                    "LITE_OWNER_ERROR",
                    "OWNER_ERROR",
                ) { Log.i("VIDEO1_R6_OFFLINE", "FINAL_METER owner-error " + it) }
                assertEquals(0L, snapshot.dataSourceOpenCount)
                assertEquals(0L, snapshot.cdnNetworkRequests)
            }
        }
    }

    private fun providerLoopbackExecutor(
        port: Int,
        observed: MutableList<ObservedProviderRequest>,
    ): LiteVideoProviderHttpExecutor = LiteVideoProviderHttpExecutor { request ->
        observed += observe(request)
        val requestBody = request.body?.let { body ->
            Buffer().also(body::writeTo).readByteArray()
        } ?: ByteArray(0)
        Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
            socket.soTimeout = 3_000
            val target = buildString {
                append(request.url.encodedPath)
                request.url.encodedQuery?.let { append('?').append(it) }
            }
            val head = buildString {
                append(request.method).append(' ').append(target).append(" HTTP/1.1\r\n")
                append("Host: 127.0.0.1\r\n")
                append("Connection: close\r\n")
                if (requestBody.isNotEmpty()) {
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ").append(requestBody.size).append("\r\n")
                }
                append("\r\n")
            }.toByteArray(Charsets.ISO_8859_1)
            socket.getOutputStream().apply {
                write(head)
                write(requestBody)
                flush()
            }
            val reader = BufferedReader(
                InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1),
            )
            val statusLine = reader.readLine() ?: error("Local Provider server returned no status")
            val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
                ?: error("Malformed local Provider status")
            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            val chars = CharArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val count = reader.read(chars, offset, contentLength - offset)
                if (count <= 0) break
                offset += count
            }
            LiteVideoProviderHttpResponse(status, String(chars, 0, offset))
        }
    }

    private data class ObservedProviderRequest(
        val scheme: String,
        val host: String,
        val method: String,
        val path: String,
        val router: String?,
        val query: Map<String, String?>,
        val body: String,
        val credentialsForwarded: Boolean,
    )

    private fun observe(request: Request): ObservedProviderRequest {
        val accepted =
            (request.url.scheme == "https" && request.url.host == "gateway.kugou.com") ||
                (request.url.scheme == "http" && request.url.host == "kmr.service.kugou.com" &&
                    request.url.encodedPath == "/v1/video") ||
                (request.url.scheme == "http" && request.url.host == "trackermv.kugou.com" &&
                    request.url.encodedPath == "/interface/index")
        check(accepted)
        val body = request.body?.let { requestBody ->
            Buffer().also(requestBody::writeTo).readUtf8()
        }.orEmpty()
        return ObservedProviderRequest(
            scheme = request.url.scheme,
            host = request.url.host,
            method = request.method,
            path = request.url.encodedPath,
            router = request.header("x-router"),
            query = request.url.queryParameterNames.associateWith(request.url::queryParameter),
            body = body,
            credentialsForwarded = request.header("Authorization") != null ||
                request.header("Cookie") != null ||
                request.header("Proxy-Authorization") != null,
        )
    }

    private fun assertProviderWire(observed: List<ObservedProviderRequest>) {
        val detail = observed[0]
        assertEquals("POST", detail.method)
        assertEquals("/v1/video", detail.path)
        assertEquals("kmr.service.kugou.com", detail.router)
        assertTrue(detail.query["signature"].orEmpty().isNotBlank())
        assertTrue(detail.body.contains("\"video_id\":\"117613\""))

        val privilege = observed[1]
        assertEquals("POST", privilege.method)
        assertEquals("/v1/get_video_privilege", privilege.path)
        assertEquals("media.store.kugou.com", privilege.router)
        assertTrue(privilege.query["signature"].orEmpty().isNotBlank())
        assertTrue(privilege.body.contains("9DC24F0A2633F6E451389549B9C5EE87"))

        val source = observed[2]
        assertEquals("GET", source.method)
        assertEquals("/v2/interface/index", source.path)
        assertEquals("trackermv.kugou.com", source.router)
        assertEquals("9DC24F0A2633F6E451389549B9C5EE87", source.query["hash"])
        assertEquals("mp4", source.query["ext"])
        assertTrue(source.query["key"].orEmpty().isNotBlank())
        assertTrue(source.query["signature"].orEmpty().isNotBlank())
        assertTrue(observed.none(ObservedProviderRequest::credentialsForwarded))
    }

    private fun assertAnonymousProviderWire(observed: List<ObservedProviderRequest>) {
        val detail = observed[0]
        assertEquals("http", detail.scheme)
        assertEquals("kmr.service.kugou.com", detail.host)
        assertEquals("POST", detail.method)
        assertEquals("/v1/video", detail.path)
        assertEquals(null, detail.router)
        assertTrue(detail.query.isEmpty())
        assertTrue(detail.body.contains("\"dfid\":\"-\""))
        assertTrue(detail.body.contains("\"video_id\":117613"))
        assertFalse(detail.body.contains("\"uuid\""))
        assertFalse(detail.body.contains("\"token\""))

        val privilege = observed[1]
        assertEquals("https", privilege.scheme)
        assertEquals("gateway.kugou.com", privilege.host)
        assertEquals("POST", privilege.method)
        assertEquals("/goodsmstore/v1/get_video_privilege", privilege.path)
        assertEquals(null, privilege.router)
        assertTrue(privilege.query.isEmpty())
        assertTrue(privilege.body.contains("\"userid\":0"))
        assertTrue(privilege.body.contains("\"need_audio_info\":1"))
        assertFalse(privilege.body.contains("\"mid\""))
        assertFalse(privilege.body.contains("\"dfid\""))

        val source = observed[2]
        assertEquals("http", source.scheme)
        assertEquals("trackermv.kugou.com", source.host)
        assertEquals("GET", source.method)
        assertEquals("/interface/index", source.path)
        assertEquals(null, source.router)
        assertEquals("104", source.query["cmd"])
        assertEquals("2", source.query["pid"])
        assertEquals("0", source.query["jump"])
        assertEquals("9DC24F0A2633F6E451389549B9C5EE87", source.query["hash"])
        assertEquals(null, source.query["mid"])
        assertEquals(null, source.query["dfid"])
        assertEquals(null, source.query["signature"])
        assertTrue(observed.none(ObservedProviderRequest::credentialsForwarded))
    }

    private fun anonymousAuthority() = LiteVideoRealPlaybackAuthority(
        deviceContext = LiteVideoDeviceContext(
            backend = LiteVideoBackend.LITE,
            kind = LiteVideoContextKind.ANONYMOUS_LITE_529,
            endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            mid = "12345678901234567890123456789012",
            dfid = "-",
        ),
        namespace = "samoyed-lite-r8-anonymous",
        namespaceEpoch = 7L,
        credentialSubject = "samoyed-install-r8",
        credentialEpoch = 3L,
    )

    private fun realAuthority() = LiteVideoRealPlaybackAuthority(
        deviceContext = LiteVideoDeviceContext(
            backend = LiteVideoBackend.LITE,
            kind = LiteVideoContextKind.REGISTERED_LITE_529,
            endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            mid = "12345678901234567890123456789012",
            dfid = "R6_REGISTERED_DFID_000000000001",
        ),
        namespace = "samoyed-lite-r6",
        namespaceEpoch = 0L,
        credentialSubject = "anonymous-lite-registered",
        credentialEpoch = 0L,
    )

    private fun selection(authority: LiteVideoRealPlaybackAuthority) = LiteVideoMvSelection(
        mvId = LiteSearchMvId.fromNumber(
            117613,
            LiteVideoBackend.LITE,
            LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF,
        ),
        searchMkvHash = LiteSearchMvHash(
            LiteVideoBackend.LITE,
            "3B1F32C55F9774501794213C09168A18",
        ),
        role = LiteVideoRenditionRole.Mp4Sd,
        endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
        namespace = authority.namespace,
        namespaceEpoch = authority.namespaceEpoch,
        credentialSubject = authority.credentialSubject,
        credentialEpoch = authority.credentialEpoch,
    )

    private fun LiteVideoRealPlaybackAuthority.toCurrentSessionAuthority() =
        LiteVideoCurrentSessionAuthority(
            backend = deviceContext.backend,
            endpointProfile = deviceContext.endpointProfile,
            namespace = namespace,
            namespaceEpoch = namespaceEpoch,
            credentialSubject = credentialSubject,
            credentialEpoch = credentialEpoch,
        )

    private fun videoRef() = RemoteCatalogRef(
        RemoteCatalogProvider.Kugou,
        RemoteCatalogEntityKind.Video,
        "117613",
    )

    private fun rendition() = VideoRendition(
        videoRef = videoRef(),
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "sd",
        providerHash = "9DC24F0A2633F6E451389549B9C5EE87",
        containerFamily = "mp4",
    )

    private fun assetText(name: String): String =
        InstrumentationRegistry.getInstrumentation().context.assets.open("lite-mv/" + name)
            .bufferedReader()
            .use { it.readText() }

    private fun await(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(30L)
        }
        return false
    }

    private class ProviderLoopbackServer(
        private val detail: String,
        private val privilege: String,
        private val source: String,
        private val failDetail: Boolean = false,
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val detailCount = AtomicInteger()
        val privilegeCount = AtomicInteger()
        val sourceCount = AtomicInteger()
        private val acceptor = thread(isDaemon = true, name = "video1-r6-provider-loopback") {
            while (!closed.get()) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true) { socket.use(::respond) }
            }
        }

        private fun respond(socket: Socket) {
            socket.soTimeout = 3_000
            val reader = BufferedReader(
                InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1),
            )
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0).orEmpty()
            val target = parts.getOrNull(1).orEmpty()
            while (true) {
                val line = reader.readLine() ?: return
                if (line.isEmpty()) break
            }

            val path = target.substringBefore('?')
            val payload: String
            val code: Int
            when (path) {
                "/v1/video" -> {
                    check(method == "POST")
                    detailCount.incrementAndGet()
                    code = if (failDetail) 503 else 200
                    payload = if (failDetail) "{}" else detail
                }
                "/v1/get_video_privilege",
                "/goodsmstore/v1/get_video_privilege" -> {
                    check(method == "POST")
                    privilegeCount.incrementAndGet()
                    code = 200
                    payload = privilege
                }
                "/v2/interface/index",
                "/interface/index" -> {
                    check(method == "GET")
                    sourceCount.incrementAndGet()
                    code = 200
                    payload = source
                }
                else -> {
                    code = 404
                    payload = "{}"
                }
            }
            val bytes = payload.toByteArray(Charsets.UTF_8)
            val reason = if (code == 200) "OK" else if (code == 503) "Unavailable" else "Not Found"
            val header = buildString {
                append("HTTP/1.1 " + code + " " + reason + "\r\n")
                append("Connection: close\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: " + bytes.size + "\r\n\r\n")
            }.toByteArray(Charsets.ISO_8859_1)
            socket.getOutputStream().apply {
                write(header)
                write(bytes)
                flush()
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { server.close() }
            acceptor.join(2_000L)
        }
    }

    /** The DataSource preserves the canonical Kugou URL in its proxy request; socket stays local. */
    private class MediaLoopbackServer(private val bytes: ByteArray) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val connections = AtomicInteger()
        private val acceptor = thread(isDaemon = true, name = "video1-r6-media-loopback") {
            while (!closed.get()) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                connections.incrementAndGet()
                thread(isDaemon = true) { socket.use(::respond) }
            }
        }

        private fun respond(socket: Socket) {
            socket.soTimeout = 3_000
            val reader = BufferedReader(
                InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1),
            )
            val line = reader.readLine() ?: return
            var range: String? = null
            while (true) {
                val header = reader.readLine() ?: return
                if (header.isEmpty()) break
                if (header.startsWith("Range:", ignoreCase = true)) {
                    range = header.substringAfter(':').trim()
                }
            }
            val target = line.split(' ').getOrNull(1) ?: return
            check(URI(target).host in BoundedVideoTransportMeter.DEFAULT_ACCEPTED_HOSTS)
            val start = range
                ?.removePrefix("bytes=")
                ?.substringBefore('-')
                ?.toIntOrNull()
                ?.coerceIn(0, bytes.size)
                ?: 0
            val body = bytes.copyOfRange(start, bytes.size)
            val partial = range != null
            val code = if (partial) 206 else 200
            val header = buildString {
                append("HTTP/1.1 " + code + if (partial) " Partial Content\r\n" else " OK\r\n")
                append("Connection: close\r\n")
                append("Content-Type: video/mp4\r\n")
                append("Accept-Ranges: bytes\r\n")
                if (partial) {
                    append(
                        "Content-Range: bytes " + start + "-" + (bytes.size - 1) +
                            "/" + bytes.size + "\r\n",
                    )
                }
                append("Content-Length: " + body.size + "\r\n\r\n")
            }.toByteArray(Charsets.ISO_8859_1)
            socket.getOutputStream().apply {
                write(header)
                write(body)
                flush()
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { server.close() }
            acceptor.join(2_000L)
        }
    }
}
