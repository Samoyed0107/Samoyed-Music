package com.wenking.samoyedmusic.feature.video

import android.security.NetworkSecurityPolicy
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
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoEndpointProfile
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoLeafPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvOwnerState
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvRightsDecision
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSelection
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSessionOwner
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProviderHttpExecutor
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealDispatcher
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthority
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthorityProvider
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRegisteredAuthorityStore
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRenditionRole
import com.wenking.samoyedmusic.data.remote.kugou.OkHttpLiteVideoProviderHttpExecutor
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val R4_BOUNDED_LOG_TAG = "VIDEO1_R4_BOUNDED"
private const val NEXT_AUTHORIZED_LIVE_TASK_ID =
    "R4-LITE-MV-VIDEO1-BOUNDED-REAL-FOREGROUND-PLAYBACK-R4"
private const val R4_TARGET_MV_ID = "117613"
private const val R4_TARGET_SEARCH_MV_HASH = "3B1F32C55F9774501794213C09168A18"
private const val R4_TARGET_SD_HASH = "9DC24F0A2633F6E451389549B9C5EE87"

@RunWith(AndroidJUnit4::class)
class Media3BoundedRealForegroundPlaybackInstrumentedTest {
    @After
    fun resetRegistry() {
        BoundedPlaybackRuntimeRegistry.reset()
    }

    @Test
    fun installedNetworkPolicyAllowsAnonymousLiteHttpHosts() {
        val policy = NetworkSecurityPolicy.getInstance()
        assertTrue(policy.isCleartextTrafficPermitted("kmr.service.kugou.com"))
        assertTrue(policy.isCleartextTrafficPermitted("trackermv.kugou.com"))
        assertTrue(policy.isCleartextTrafficPermitted("fsmvandroid.kugou.com"))
        assertTrue(policy.isCleartextTrafficPermitted("fsmvandroid.tx.kugou.com"))
        assertFalse(policy.isCleartextTrafficPermitted("example.com"))
    }

    /**
     * Durable future-live entrypoint. With ordinary instrumentation arguments this is skipped
     * before factory/repository creation, so connected suites cannot reach Provider/CDN traffic.
     */
    @Test
    fun boundedRealLiteMvForegroundPlaybackUsesAcceptedProductionChain() {
        val args = InstrumentationRegistry.getArguments()
        val authorized = args.getString("live_authorized") == "true" &&
            args.getString("occurrence_budget") == "1" &&
            args.getString("task_id") == NEXT_AUTHORIZED_LIVE_TASK_ID
        assumeTrue("LIVE_GATE_DENIED_BEFORE_PROVIDER_ACCESS", authorized)

        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val authorityProvider: LiteVideoRealPlaybackAuthorityProvider =
            LiteVideoRegisteredAuthorityStore(targetContext)
        val initialAuthority = requireNotNull(authorityProvider.current()) {
            "LITE_ANONYMOUS_AUTHORITY_UNAVAILABLE_BEFORE_PROVIDER_ACCESS"
        }
        check(initialAuthority.deviceContext.kind == LiteVideoContextKind.ANONYMOUS_LITE_529) {
            "LITE_ANONYMOUS_AUTHORITY_REQUIRED_BEFORE_PROVIDER_ACCESS"
        }
        check(initialAuthority.deviceContext.dfid == "-") {
            "LITE_ANONYMOUS_DFID_FALLBACK_REQUIRED_BEFORE_PROVIDER_ACCESS"
        }
        val selection = LiteVideoMvSelection(
            mvId = LiteSearchMvId.fromNumber(
                R4_TARGET_MV_ID.toLong(),
                LiteVideoBackend.LITE,
                LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF,
            ),
            searchMkvHash = LiteSearchMvHash(
                LiteVideoBackend.LITE,
                R4_TARGET_SEARCH_MV_HASH,
            ),
            role = LiteVideoRenditionRole.Mp4Sd,
            endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            namespace = initialAuthority.namespace,
            namespaceEpoch = initialAuthority.namespaceEpoch,
            credentialSubject = initialAuthority.credentialSubject,
            credentialEpoch = initialAuthority.credentialEpoch,
        )
        check(initialAuthority.matches(selection)) {
            "LITE_REGISTERED_AUTHORITY_SELECTION_MISMATCH_BEFORE_PROVIDER_ACCESS"
        }
        val networkPolicy = NetworkSecurityPolicy.getInstance()
        check(networkPolicy.isCleartextTrafficPermitted("kmr.service.kugou.com")) {
            "ANONYMOUS_DETAIL_CLEARTEXT_NOT_PERMITTED"
        }
        check(networkPolicy.isCleartextTrafficPermitted("trackermv.kugou.com")) {
            "ANONYMOUS_SOURCE_CLEARTEXT_NOT_PERMITTED"
        }

        val detailCount = AtomicInteger()
        val privilegeCount = AtomicInteger()
        val sourceCount = AtomicInteger()
        val productionHttp = OkHttpLiteVideoProviderHttpExecutor()
        val meteredProvider = LiteVideoProviderHttpExecutor { request ->
            when (request.url.encodedPath) {
                "/v1/video" -> check(detailCount.incrementAndGet() <= 1) {
                    "DETAIL_PROVIDER_BUDGET_EXCEEDED"
                }
                "/goodsmstore/v1/get_video_privilege" -> check(privilegeCount.incrementAndGet() <= 1) {
                    "PRIVILEGE_PROVIDER_BUDGET_EXCEEDED"
                }
                "/interface/index" -> check(sourceCount.incrementAndGet() <= 1) {
                    "SOURCE_PROVIDER_BUDGET_EXCEEDED"
                }
                else -> error("UNRELATED_PROVIDER_ENDPOINT_REJECTED")
            }
            try {
                val response = productionHttp.execute(request)
                if (request.url.encodedPath == "/interface/index") {
                    logSanitizedSourceUrls(response.body)
                }
                response
            } catch (failure: Throwable) {
                Log.e(
                    R4_BOUNDED_LOG_TAG,
                    "PROVIDER_TRANSPORT_EXCEPTION path=${request.url.encodedPath} " +
                        "type=${failure.javaClass.name} message=${failure.message.orEmpty().take(240)}",
                )
                throw failure
            }
        }
        val liteOwner = LiteVideoMvSessionOwner(
            LiteVideoRealDispatcher(
                authorityProvider = authorityProvider,
                http = meteredProvider,
            ),
        )
        val playerOwnerRef = AtomicReference<VideoPlaybackSessionOwner?>()
        val repository = LiteVideoForegroundSessionSourceRepository(
            liteOwner = liteOwner,
            selection = selection,
            authority = {
                authorityProvider.current()?.toCurrentSessionAuthority()
            },
            cancelPreparedPlayback = {
                playerOwnerRef.get()?.leaveVideoRouteFamily()
            },
            sourceWaitMs = 15_000L,
        )
        val meter = BoundedVideoTransportMeter()
        BoundedPlaybackRuntimeRegistry.configure(
            dataSourceFactory = meter.createFactory(),
            sourceRepository = repository,
        )
        val targetVideoRef = videoRef(R4_TARGET_MV_ID)
        val provisionalRendition = rendition(targetVideoRef, R4_TARGET_SEARCH_MV_HASH)
        val scenario = ActivityScenario.launch(Media3BoundedPlaybackTestActivity::class.java)
        var terminalInvariant = "UNEXPECTED_FAILURE"
        var terminalClass = "HARNESS_FAILURE"
        try {
            scenario.onActivity {
                playerOwnerRef.set(it.owner)
                it.owner.openRemote(
                    Video(targetVideoRef, "Bounded real Lite MV", null),
                    listOf(provisionalRendition),
                    autoPlay = true,
                )
            }
            waitUntil("first remote decoded/rendered frame or owner error", 30_000L) {
                BoundedPlaybackRuntimeRegistry.firstFrameCount.get() > 0 ||
                    playerOwnerRef.get()?.state?.phase == VideoPlaybackPhase.Error
            }
            val playerOwner = requireNotNull(playerOwnerRef.get())
            check(playerOwner.state.phase != VideoPlaybackPhase.Error) {
                "VIDEO1_R4_OWNER_ERROR_" + (repository.terminal ?: "UNKNOWN")
            }
            assertTrue(BoundedPlaybackRuntimeRegistry.firstFrameCount.get() > 0)
            waitUntil("position advancement", 5_000L) {
                (playerOwnerRef.get()?.state?.positionMs ?: 0L) >= 500L
            }
            scenario.onActivity {
                assertEquals(VideoPresentation.Single, it.owner.state.presentation)
                it.owner.enterFullscreen()
                assertEquals(VideoPresentation.Fullscreen, it.owner.state.presentation)
                it.owner.enterSingle()
                assertEquals(VideoPresentation.Single, it.owner.state.presentation)
            }
            assertEquals(1, detailCount.get())
            assertEquals(1, privilegeCount.get())
            assertEquals(1, sourceCount.get())
            val candidate = liteOwner.snapshot() as LiteVideoMvOwnerState.Candidate
            assertEquals(
                LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER,
                candidate.rightsDecision,
            )
            val prepared = playerOwner.state.preparedSource as VideoPlaybackPreparedSource.Remote
            assertEquals(R4_TARGET_SD_HASH, prepared.resolvedSource.rendition.providerHash)
            assertEquals(
                VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials,
                prepared.resolvedSource.remoteTransportPolicy,
            )
            assertTrue(repository.revalidateCurrentAuthority())
            terminalInvariant = "R4_REAL_FIRST_FRAME_POSITION_AND_PRESENTATION"
            terminalClass = "SUCCESS"
        } finally {
            try {
                scenario.close()
                waitUntil("single player cleanup", 5_000L) {
                    BoundedPlaybackRuntimeRegistry.engineReleaseCount.get() == 1
                }
            } finally {
                meter.emitFinalSnapshotExactlyOnce(
                    terminalInvariant = terminalInvariant,
                    terminalFailureClassification = terminalClass,
                ) {
                    Log.i(
                        R4_BOUNDED_LOG_TAG,
                        "FINAL_METER d=" + detailCount.get() +
                            " p=" + privilegeCount.get() +
                            " s=" + sourceCount.get() +
                            " " + it,
                    )
                }
            }
        }
    }
    @Test
    fun preflightReflectionInjectionWithoutNetwork() {
        runLocalPropagationCase(
            mode = LocalFailureMode.Http403,
            expectedClassification = "HTTP_STATUS",
            expectedInvariant = "LITE_HTTP_STATUS_REJECTED",
            expectedStatus = 403,
        )
    }

    @Test
    fun localMedia3PropagationPreservesHttpRangeAndDisconnectRootCauses() {
        runLocalPropagationCase(
            mode = LocalFailureMode.Http403,
            expectedClassification = "HTTP_STATUS",
            expectedInvariant = "LITE_HTTP_STATUS_REJECTED",
            expectedStatus = 403,
        )
        runLocalPropagationCase(
            mode = LocalFailureMode.RangeViolation,
            expectedClassification = "HTTP_STATUS",
            expectedInvariant = "LITE_NONZERO_RANGE_REQUIRES_206",
            expectedStatus = 200,
            forceNonzeroPosition = 17L,
        )
        runLocalPropagationCase(
            mode = LocalFailureMode.Disconnect,
            expectedClassification = "IO",
            expectedInvariant = null,
            expectedStatus = null,
        )
    }

    private fun runLocalPropagationCase(
        mode: LocalFailureMode,
        expectedClassification: String,
        expectedInvariant: String?,
        expectedStatus: Int?,
        forceNonzeroPosition: Long? = null,
    ) {
        LocalProxyServer(mode).use { server ->
            val meter = BoundedVideoTransportMeter()
            val videoRef = videoRef("r4-local-${mode.name.lowercase()}")
            val rendition = rendition(videoRef, "r4-local-hash")
            val source = ResolvedVideoSource(
                videoRef = videoRef,
                rendition = rendition,
                primaryUrl = "http://fsmvpc.kugou.com/r4-local.mp4",
                backupUrls = emptyList(),
                expectedFileSize = null,
                containerFamily = "mp4",
                remoteTransportPolicy = VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials,
            )
            BoundedPlaybackRuntimeRegistry.configure(
                dataSourceFactory = meter.createFactory(
                    loopbackProxyPort = server.port,
                    forceNonzeroPosition = forceNonzeroPosition,
                ),
                sourceRepository = VideoSourceRepository {
                    VideoSourceResolutionResult.Success(source)
                },
                transportOnly = true,
            )
            val scenario = ActivityScenario.launch(Media3BoundedPlaybackTestActivity::class.java)
            val ownerRef = AtomicReference<VideoPlaybackSessionOwner>()
            scenario.onActivity {
                ownerRef.set(it.owner)
                it.owner.openRemote(
                    Video(videoRef, "R4 local fixture", null),
                    listOf(rendition),
                    autoPlay = true,
                )
            }
            var finalSnapshot: BoundedVideoTransportSnapshot? = null
            try {
                val reachedError = waitUntilOrFalse(15_000L) {
                    BoundedPlaybackRuntimeRegistry.diagnostics.isNotEmpty() &&
                        ownerRef.get().state.phase == VideoPlaybackPhase.Error
                }
                assertTrue(
                    "local Media3 error for $mode did not propagate; " +
                        "diagnostics=${BoundedPlaybackRuntimeRegistry.diagnostics.size}, " +
                        "playerErrors=${BoundedPlaybackRuntimeRegistry.playerErrorCount.get()}, " +
                        "phase=${ownerRef.get().state.phase}",
                    reachedError,
                )
                val diagnostic = BoundedPlaybackRuntimeRegistry.diagnostics.last()
                assertEquals(expectedClassification, diagnostic.classification)
                assertEquals(expectedInvariant, diagnostic.invariant)
                assertEquals(expectedStatus, diagnostic.httpResponseCode)
                assertFalse(diagnostic.toString().contains("fsmvpc.kugou.com"))
                assertFalse(diagnostic.toString().contains("r4-local"))
                assertEquals(1, BoundedPlaybackRuntimeRegistry.engineCreateCount.get())
                assertTrue(server.connectionCount.get() >= 1)
            } finally {
                try {
                    scenario.close()
                    waitUntil("local single-player cleanup", 5_000L) {
                        BoundedPlaybackRuntimeRegistry.engineReleaseCount.get() == 1
                    }
                } finally {
                    finalSnapshot = meter.emitFinalSnapshotExactlyOnce(
                        terminalInvariant = expectedInvariant ?: expectedClassification,
                        terminalFailureClassification = "MEDIA3_ERROR",
                    ) { Log.i(R4_BOUNDED_LOG_TAG, "FINAL_METER $mode $it") }
                }
            }
            val snapshot = requireNotNull(finalSnapshot)
            assertEquals(1L, snapshot.dataSourceOpenCount)
            assertEquals(1L, snapshot.cdnNetworkRequests)
            assertEquals("MEDIA3_ERROR", snapshot.terminalFailureClassification)
            if (expectedStatus != null) assertEquals(listOf(expectedStatus), snapshot.statusCodes)
            if (forceNonzeroPosition != null) assertEquals(1L, snapshot.nonzeroRangeRequests)
        }
    }

    private fun videoRef(nativeId: String) = RemoteCatalogRef(
        RemoteCatalogProvider.Kugou,
        RemoteCatalogEntityKind.Video,
        nativeId,
    )

    private fun rendition(videoRef: RemoteCatalogRef, hash: String) = VideoRendition(
        videoRef = videoRef,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "r4-bounded",
        providerHash = hash,
        containerFamily = "mp4",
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

    private fun waitUntil(label: String, timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out waiting for $label")
    }

    private fun waitUntilOrFalse(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return false
    }

    private fun logSanitizedSourceUrls(body: String) {
        val urls = mutableListOf<URI>()
        fun walk(value: Any?) {
            when (value) {
                is JSONObject -> value.keys().forEachRemaining { key -> walk(value.opt(key)) }
                is JSONArray -> for (index in 0 until value.length()) walk(value.opt(index))
                is String -> if (value.startsWith("http://") || value.startsWith("https://")) {
                    runCatching { URI(value) }.getOrNull()?.let(urls::add)
                }
            }
        }
        runCatching { walk(JSONObject(body)) }
        val uniqueCount = urls.map(URI::toString).toSet().size
        val summary = urls.joinToString(separator = " | ") { uri ->
            val scheme = uri.scheme.orEmpty().lowercase()
            val host = uri.host.orEmpty().lowercase()
            val port = if (uri.port == -1) "default" else uri.port.toString()
            val mp4 = uri.path.orEmpty().lowercase().endsWith(".mp4")
            "scheme=$scheme host=$host port=$port mp4=$mp4 query=${uri.rawQuery != null} fragment=${uri.rawFragment != null} userInfo=${uri.rawUserInfo != null}"
        }
        val message = "SOURCE_URL_STRUCTURE count=${urls.size} unique=$uniqueCount $summary"
        Log.i(R4_BOUNDED_LOG_TAG, message)
        InstrumentationRegistry.getInstrumentation().targetContext.filesDir
            .resolve("r4_source_structure.txt")
            .writeText(message)
    }

    private enum class LocalFailureMode { Http403, RangeViolation, Disconnect }

    private class LocalProxyServer(private val mode: LocalFailureMode) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val connectionCount = AtomicInteger()
        val port: Int get() = server.localPort
        private val worker = thread(start = true, isDaemon = true, name = "video1-r4-pad-loopback") {
            while (!closed.get()) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                connectionCount.incrementAndGet()
                thread(isDaemon = true) { socket.use(::handle) }
            }
        }

        private fun handle(socket: Socket) {
            val reader = BufferedReader(
                InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1),
            )
            val requestLine = reader.readLine() ?: return
            while (true) {
                val line = reader.readLine() ?: return
                if (line.isEmpty()) break
            }
            val target = requestLine.split(' ').getOrNull(1) ?: return
            require(URI(target).host == "fsmvpc.kugou.com")
            if (mode == LocalFailureMode.Disconnect) return
            val code = if (mode == LocalFailureMode.Http403) 403 else 200
            val reason = if (code == 403) "Forbidden" else "OK"
            val body = if (code == 200) "not-media".toByteArray() else ByteArray(0)
            val headers = buildString {
                append("HTTP/1.1 $code $reason\r\n")
                append("Connection: close\r\n")
                append("Content-Length: ${body.size}\r\n\r\n")
            }.toByteArray(Charsets.ISO_8859_1)
            socket.getOutputStream().apply {
                write(headers)
                write(body)
                flush()
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { server.close() }
            worker.join(2_000)
        }
    }
}
