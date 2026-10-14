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
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoEndpointProfile
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoLeafPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvPhase
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvReply
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSelection
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSessionOwner
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvTransport
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRenditionRole
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Fully local end-to-end: actual Lite Owner parsers/rights/admission/lease/adapter,
 * shared VideoPlaybackSessionOwner, shared Media3, and the bounded Lite DataSource.
 * There is no Provider endpoint or external network access in this class.
 */
@RunWith(AndroidJUnit4::class)
class Media3LiteOwnerCompositionInstrumentedTest {
    private enum class Mode { Mp4Success, Http403, Range200, Disconnect }

    @After fun reset() = BoundedPlaybackRuntimeRegistry.reset()

    @Test fun admittedLiteOwnerReachesMeterAndDecodedFrameWithSharedFullscreenLifecycle() {
        runCase(Mode.Mp4Success)
    }

    @Test fun admittedLiteOwnerPreservesTransportFailuresWithoutTimeout() {
        runCase(Mode.Http403)
        runCase(Mode.Range200)
        runCase(Mode.Disconnect)
    }

    @Test fun wrongBackendAndEpochStopBeforeMedia3AndOwnerErrorIsTerminal() {
        for (variant in listOf("backend", "epoch")) {
            val meter = BoundedVideoTransportMeter()
            val setup = fixtureRepository()
            if (variant == "backend") {
                setup.authority.set(setup.authority.get().copy(backend = LiteVideoBackend.STANDARD))
            } else {
                setup.authority.set(setup.authority.get().copy(namespaceEpoch = 1))
            }
            BoundedPlaybackRuntimeRegistry.configure(
                dataSourceFactory = meter.createFactory(loopbackProxyPort = 1),
                sourceRepository = setup.repository,
            )
            val scenario = ActivityScenario.launch(Media3BoundedPlaybackTestActivity::class.java)
            val ref = AtomicReference<VideoPlaybackSessionOwner>()
            var outcome = "UNKNOWN"
            try {
                scenario.onActivity {
                    ref.set(it.owner)
                    it.owner.openRemote(Video(setup.videoRef, "Offline Lite fixture", null),
                        listOf(setup.rendition), autoPlay = true)
                }
                assertTrue("Owner Error was not terminal for $variant", await(4_000L) {
                    ref.get().state.phase == VideoPlaybackPhase.Error
                })
                assertEquals("LITE_AUTHORITY_REJECTED", setup.repository.terminal)
                assertEquals(0, BoundedPlaybackRuntimeRegistry.playerErrorCount.get())
                assertEquals(0, BoundedPlaybackRuntimeRegistry.firstFrameCount.get())
                outcome = "LITE_AUTHORITY_REJECTED"
            } finally {
                scenario.close()
                assertTrue(await(5_000L) { BoundedPlaybackRuntimeRegistry.engineReleaseCount.get() == 1 })
                val snapshot = meter.emitFinalSnapshotExactlyOnce(outcome, "OWNER_ERROR") {
                    Log.i("VIDEO1_R5_OFFLINE", "FINAL_METER $variant $it")
                }
                assertEquals(0L, snapshot.cdnNetworkRequests)
                assertEquals(0L, snapshot.dataSourceOpenCount)
            }
            BoundedPlaybackRuntimeRegistry.reset()
        }
    }

    @Test fun genericResolverIsRejectedBeforePlayerOrAnyNetwork() {
        val meter = BoundedVideoTransportMeter()
        val source = ResolvedVideoSource(
            videoRef = fixtureVideoRef(),
            rendition = fixtureRendition(),
            primaryUrl = "http://fsmvpc.kugou.com/never-dispatched.mp4",
            backupUrls = emptyList(),
            expectedFileSize = null,
            containerFamily = "mp4",
            // Deliberate wrong policy; it must never be able to enter bounded live config.
            remoteTransportPolicy = VideoRemoteTransportPolicy.SharedDefault,
        )
        try {
            BoundedPlaybackRuntimeRegistry.configure(
                dataSourceFactory = meter.createFactory(loopbackProxyPort = 1),
                sourceRepository = VideoSourceRepository {
                    VideoSourceResolutionResult.Success(source)
                },
            )
            fail("Generic fallback unexpectedly admitted")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("LITE_OWNER_SOURCE_REPOSITORY_REQUIRED"))
        } finally {
            val snapshot = meter.emitFinalSnapshotExactlyOnce(
                "LITE_OWNER_SOURCE_REPOSITORY_REQUIRED", "PREDISPATCH_REJECTION",
            ) { Log.i("VIDEO1_R5_OFFLINE", "FINAL_METER generic $it") }
            assertEquals(0L, snapshot.cdnNetworkRequests)
        }
    }

    private fun runCase(mode: Mode) {
        // Generate a valid H.264/MP4 on the owned Pad using the already accepted
        // shared local-runtime fixture generator. Do not trust synthetic container bytes.
        val bytes = if (mode == Mode.Mp4Success) {
            LocalH264Mp4FixtureGenerator.generate(
                context = InstrumentationRegistry.getInstrumentation().targetContext,
                name = "video1-r5-offline-first-frame",
                width = 160,
                height = 120,
                durationMs = 1_800L,
            ).readBytes()
        } else ByteArray(0)
        LocalMp4Loopback(mode, bytes).use { server ->
            val meter = BoundedVideoTransportMeter()
            val setup = fixtureRepository()
            BoundedPlaybackRuntimeRegistry.configure(
                dataSourceFactory = meter.createFactory(
                    loopbackProxyPort = server.port,
                    forceNonzeroPosition = if (mode == Mode.Range200) 17L else null,
                ),
                sourceRepository = setup.repository,
            )
            val scenario = ActivityScenario.launch(Media3BoundedPlaybackTestActivity::class.java)
            val ref = AtomicReference<VideoPlaybackSessionOwner>()
            var terminal = "UNEXPECTED_FAILURE"
            var failureClass = "HARNESS_FAILURE"
            try {
                scenario.onActivity {
                    ref.set(it.owner)
                    it.owner.openRemote(Video(setup.videoRef, "Offline Lite fixture", null),
                        listOf(setup.rendition), autoPlay = true)
                }
                assertTrue("No first frame or terminal owner Error for $mode", await(10_000L) {
                    BoundedPlaybackRuntimeRegistry.firstFrameCount.get() > 0 ||
                        ref.get().state.phase == VideoPlaybackPhase.Error
                })
                if (mode == Mode.Mp4Success) {
                    assertTrue(BoundedPlaybackRuntimeRegistry.firstFrameCount.get() > 0)
                    assertEquals(VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials,
                        (ref.get().state.preparedSource as VideoPlaybackPreparedSource.Remote)
                            .resolvedSource.remoteTransportPolicy)
                    scenario.onActivity {
                        it.owner.enterFullscreen()
                        assertEquals(VideoPresentation.Fullscreen, it.owner.state.presentation)
                        it.owner.enterSingle()
                        assertEquals(VideoPresentation.Single, it.owner.state.presentation)
                    }
                    // The current lease is rechecked against live epoch/backend, not a saved snapshot.
                    setup.authority.set(setup.authority.get().copy(credentialEpoch = 1))
                    assertFalse(setup.repository.revalidateCurrentAuthority())
                    assertEquals(1, setup.cancellations.get())
                    terminal = "R5_OFFLINE_FIRST_FRAME_AND_STALE_LEASE_CANCELLED"
                    failureClass = "SUCCESS"
                } else {
                    assertEquals(VideoPlaybackPhase.Error, ref.get().state.phase)
                    assertTrue(BoundedPlaybackRuntimeRegistry.diagnostics.isNotEmpty())
                    assertEquals(1, BoundedPlaybackRuntimeRegistry.playerErrorCount.get())
                    terminal = BoundedPlaybackRuntimeRegistry.diagnostics.last().invariant
                        ?: BoundedPlaybackRuntimeRegistry.diagnostics.last().classification
                    failureClass = "MEDIA3_ERROR"
                }
                assertEquals(1, BoundedPlaybackRuntimeRegistry.engineCreateCount.get())
            } finally {
                scenario.close()
                assertTrue(await(5_000L) { BoundedPlaybackRuntimeRegistry.engineReleaseCount.get() == 1 })
                val snapshot = meter.emitFinalSnapshotExactlyOnce(terminal, failureClass) {
                    Log.i("VIDEO1_R5_OFFLINE", "FINAL_METER $mode $it")
                }
                assertTrue("The REAL shared Media3 DataSource never reached the bounded meter",
                    snapshot.dataSourceOpenCount >= 1L && snapshot.cdnNetworkRequests >= 1L)
                assertTrue(snapshot.appReadBytes > 0L || mode != Mode.Mp4Success)
                assertEquals(0L, snapshot.credentialHeaderRejectionCount)
                assertEquals(0L, snapshot.redirectCount)
                assertTrue(server.connections.get() >= 1)
                // Primary and backup are two distinct original Lite Source candidates.
                // Bounded failover may open both; reject unexpected HTTP status, not the
                // legitimate second canonical-host attempt.
                if (mode == Mode.Http403) {
                    assertTrue(snapshot.statusCodes.isNotEmpty())
                    assertTrue(snapshot.statusCodes.all { it == 403 })
                }
                if (mode == Mode.Range200) {
                    assertTrue(snapshot.statusCodes.isNotEmpty())
                    assertTrue(snapshot.statusCodes.all { it == 200 })
                    assertTrue(snapshot.nonzeroRangeRequests >= 1L)
                }
                if (mode == Mode.Mp4Success) assertTrue(snapshot.statusCodes.contains(200))
            }
        }
        BoundedPlaybackRuntimeRegistry.reset()
    }

    private data class Setup(
        val videoRef: RemoteCatalogRef,
        val rendition: VideoRendition,
        val authority: AtomicReference<LiteVideoCurrentSessionAuthority>,
        val repository: LiteVideoForegroundSessionSourceRepository,
        val cancellations: AtomicInteger,
    )

    private fun fixtureRepository(): Setup {
        val bodies = mapOf(
            LiteVideoMvPhase.DETAIL to String(asset("detail_real_sanitized.json")),
            LiteVideoMvPhase.PRIVILEGE to String(asset("privilege_real_sanitized.json")),
            LiteVideoMvPhase.SOURCE to String(asset("source_real_sanitized.json")),
        )
        val phases = mutableListOf<LiteVideoMvPhase>()
        val owner = LiteVideoMvSessionOwner(LiteVideoMvTransport { request, callback ->
            phases.add(request.phase)
            if (phases != listOf(
                    LiteVideoMvPhase.DETAIL, LiteVideoMvPhase.PRIVILEGE,
                    LiteVideoMvPhase.SOURCE,
                ).take(phases.size)
            ) error("Wrong Lite Detail/Privilege/Source dispatch ordering")
            callback(LiteVideoMvReply(request.exchangeId, requireNotNull(bodies[request.phase])))
        })
        val selection = LiteVideoMvSelection(
            mvId = LiteSearchMvId.fromNumber(
                117613, LiteVideoBackend.LITE, LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF,
            ),
            searchMkvHash = LiteSearchMvHash(
                LiteVideoBackend.LITE, "3B1F32C55F9774501794213C09168A18",
            ),
            role = LiteVideoRenditionRole.Mp4Sd,
            endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            namespace = "offline-fixture",
            namespaceEpoch = 0,
            credentialSubject = "anonymous",
            credentialEpoch = 0,
        )
        val auth = AtomicReference(
            LiteVideoCurrentSessionAuthority(
                LiteVideoBackend.LITE, LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                "offline-fixture", 0, "anonymous", 0,
            ),
        )
        val cancellations = AtomicInteger()
        val ref = fixtureVideoRef()
        return Setup(ref, fixtureRendition(), auth,
            LiteVideoForegroundSessionSourceRepository(
                liteOwner = owner,
                selection = selection,
                authority = { auth.get() },
                cancelPreparedPlayback = { cancellations.incrementAndGet() },
            ), cancellations)
    }

    private fun asset(name: String): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open("lite-mv/$name")
            .use { it.readBytes() }

    private fun fixtureVideoRef() = RemoteCatalogRef(
        RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "117613",
    )
    private fun fixtureRendition() = VideoRendition(
        videoRef = fixtureVideoRef(),
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "sd",
        providerHash = "9DC24F0A2633F6E451389549B9C5EE87",
        containerFamily = "mp4",
    )

    private fun await(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(30)
        }
        return false
    }

    /** HTTP proxy allows only canonical fixture authority; the socket is always 127.0.0.1. */
    private class LocalMp4Loopback(private val mode: Mode, private val bytes: ByteArray) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val connections = AtomicInteger()
        private val acceptor = thread(isDaemon = true, name = "video1-r5-loopback") {
            while (!closed.get()) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                connections.incrementAndGet()
                thread(isDaemon = true) { socket.use(::respond) }
            }
        }

        private fun respond(socket: Socket) {
            socket.soTimeout = 3_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
            val line = reader.readLine() ?: return
            while (true) { if (reader.readLine()?.isNotEmpty() != true) break }
            val host = URI(line.split(' ').getOrNull(1) ?: return).host
            check(host in BoundedVideoTransportMeter.DEFAULT_ACCEPTED_HOSTS)
            if (mode == Mode.Disconnect) return
            val code = if (mode == Mode.Http403) 403 else 200
            val body = if (mode == Mode.Mp4Success) bytes else ByteArray(0)
            val header = buildString {
                append("HTTP/1.1 $code ${if (code == 403) "Forbidden" else "OK"}\r\n")
                append("Connection: close\r\n")
                append("Content-Type: video/mp4\r\n")
                append("Content-Length: ${body.size}\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(header.toByteArray(Charsets.ISO_8859_1))
                write(body)
                flush()
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { server.close() }
            acceptor.join(2_000)
        }
    }
}
