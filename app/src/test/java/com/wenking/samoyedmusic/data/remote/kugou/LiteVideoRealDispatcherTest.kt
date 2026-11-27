package com.wenking.samoyedmusic.data.remote.kugou

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoRealDispatcherTest {
    @Test
    fun productionOkHttpExecutorRunsActualDpsRequestsExactlyOnceAgainstLoopback() {
        ProviderLoopback(
            detail = fixture("detail_real_sanitized.json"),
            privilege = fixture("privilege_real_sanitized.json"),
            source = fixture("source_real_sanitized.json"),
        ).use { server ->
            val observed = Collections.synchronizedList(mutableListOf<ObservedRequest>())
            val client = defaultLiteVideoProviderClient().newBuilder()
                .addInterceptor { chain ->
                    val original = chain.request()
                    observed += observe(original)
                    val local = original.url.newBuilder()
                        .scheme("http")
                        .host("127.0.0.1")
                        .port(server.port)
                        .build()
                    chain.proceed(original.newBuilder().url(local).build())
                }
                .build()
            assertFalse(client.retryOnConnectionFailure)
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)

            val authority = authority()
            val owner = LiteVideoMvSessionOwner(
                LiteVideoRealDispatcher(
                    authorityProvider = LiteVideoRealPlaybackAuthorityProvider { authority },
                    http = OkHttpLiteVideoProviderHttpExecutor(client),
                    clockSeconds = { 1_790_000_000L },
                    executor = Executor { it.run() },
                ),
            )

            owner.select(selection(authority))

            val candidate = owner.snapshot() as LiteVideoMvOwnerState.Candidate
            assertEquals(
                LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER,
                candidate.rightsDecision,
            )
            assertEquals("9DC24F0A2633F6E451389549B9C5EE87", candidate.evidence.renditionHash.value)
            assertEquals(1, server.detailCount.get())
            assertEquals(1, server.privilegeCount.get())
            assertEquals(1, server.sourceCount.get())
            assertEquals(3, observed.size)
            assertEquals(
                listOf("/v1/video", "/v1/get_video_privilege", "/v2/interface/index"),
                observed.map { it.path },
            )
            assertEquals(
                listOf("kmr.service.kugou.com", "media.store.kugou.com", "trackermv.kugou.com"),
                observed.map { it.router },
            )
            assertTrue(observed.none { it.credentialsForwarded })
            assertTrue(observed.all { it.signature.isNotBlank() })
            assertTrue(observed[0].body.contains("\"video_id\":\"117613\""))
            assertTrue(observed[1].body.contains("9DC24F0A2633F6E451389549B9C5EE87"))
            assertEquals("9DC24F0A2633F6E451389549B9C5EE87", observed[2].hash)
        }
    }

    @Test
    fun anonymous529DispatcherUsesOriginalThreePhaseWireAndRightsConsumer() {
        ProviderLoopback(
            detail = fixture("detail_real_sanitized.json"),
            privilege = fixture("privilege_real_sanitized.json"),
            source = fixture("source_original_529_anonymous_sanitized.json"),
        ).use { server ->
            val observed = Collections.synchronizedList(mutableListOf<ObservedRequest>())
            val client = defaultLiteVideoProviderClient().newBuilder()
                .addInterceptor { chain ->
                    val original = chain.request()
                    observed += observe(original)
                    val local = original.url.newBuilder()
                        .scheme("http")
                        .host("127.0.0.1")
                        .port(server.port)
                        .build()
                    chain.proceed(original.newBuilder().url(local).build())
                }
                .build()
            val authority = anonymousAuthority()
            val owner = LiteVideoMvSessionOwner(
                LiteVideoRealDispatcher(
                    authorityProvider = LiteVideoRealPlaybackAuthorityProvider { authority },
                    http = OkHttpLiteVideoProviderHttpExecutor(client),
                    clockSeconds = { 1_790_000_000L },
                    executor = Executor { it.run() },
                ),
            )

            owner.select(selection(authority))

            val candidate = owner.snapshot() as LiteVideoMvOwnerState.Candidate
            assertEquals(
                LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER,
                candidate.rightsDecision,
            )
            assertEquals(
                LiteVideoSourceCandidateKind.OriginalLite529AnonymousForeground,
                candidate.evidence.kind,
            )
            assertEquals(null, candidate.evidence.rawProviderPrivilege)
            assertEquals(1, server.detailCount.get())
            assertEquals(1, server.privilegeCount.get())
            assertEquals(1, server.sourceCount.get())
            assertEquals(
                listOf("/v1/video", "/goodsmstore/v1/get_video_privilege", "/interface/index"),
                observed.map { it.path },
            )
            assertEquals(listOf("http", "https", "http"), observed.map { it.scheme })
            assertEquals(
                listOf("kmr.service.kugou.com", "gateway.kugou.com", "trackermv.kugou.com"),
                observed.map { it.host },
            )
            assertTrue(observed.none { it.credentialsForwarded })
            assertTrue(observed.none { it.signature.isNotBlank() })
            assertEquals(null, observed[0].router)
            assertEquals(null, observed[1].router)
            assertEquals(null, observed[2].router)
            assertTrue(observed[0].body.contains("\"dfid\":\"-\""))
            assertFalse(observed[1].body.contains("\"dfid\""))
            assertFalse(observed[1].body.contains("\"mid\""))
            assertEquals("9DC24F0A2633F6E451389549B9C5EE87", observed[2].hash)
        }
    }

    @Test
    fun providerExecutorRejectsUnlistedGatewayPathBeforeNetwork() {
        val executor = OkHttpLiteVideoProviderHttpExecutor()
        val request = Request.Builder()
            .url("https://gateway.kugou.com/not-video1")
            .build()

        assertThrows(IllegalArgumentException::class.java) {
            executor.execute(request)
        }
    }

    @Test
    fun missingCurrentRealAuthorityFailsClosedBeforeAnyHttpExecution() {
        val executions = AtomicInteger()
        val authority = authority()
        val owner = LiteVideoMvSessionOwner(
            LiteVideoRealDispatcher(
                authorityProvider = LiteVideoRealPlaybackAuthorityProvider { null },
                http = LiteVideoProviderHttpExecutor {
                    executions.incrementAndGet()
                    LiteVideoProviderHttpResponse(200, "{}")
                },
                clockSeconds = { 1_790_000_000L },
                executor = Executor { it.run() },
            ),
        )

        owner.select(selection(authority))

        val failed = owner.snapshot() as LiteVideoMvOwnerState.Failed
        assertEquals(com.wenking.samoyedmusic.core.remote.RemoteDataError.AuthRequired, failed.reason)
        assertEquals(0, executions.get())
    }

    private data class ObservedRequest(
        val scheme: String,
        val host: String,
        val path: String,
        val router: String?,
        val signature: String,
        val hash: String?,
        val body: String,
        val credentialsForwarded: Boolean,
    )

    private fun observe(request: Request): ObservedRequest {
        val body = request.body?.let { requestBody ->
            Buffer().also(requestBody::writeTo).readUtf8()
        }.orEmpty()
        return ObservedRequest(
            scheme = request.url.scheme,
            host = request.url.host,
            path = request.url.encodedPath,
            router = request.header("x-router"),
            signature = request.url.queryParameter("signature").orEmpty(),
            hash = request.url.queryParameter("hash"),
            body = body,
            credentialsForwarded = request.header("Authorization") != null ||
                request.header("Cookie") != null ||
                request.header("Proxy-Authorization") != null,
        )
    }

    private fun authority() = LiteVideoRealPlaybackAuthority(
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

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("kugou/lite-mv/$name")).readText()

    private class ProviderLoopback(
        private val detail: String,
        private val privilege: String,
        private val source: String,
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val detailCount = AtomicInteger()
        val privilegeCount = AtomicInteger()
        val sourceCount = AtomicInteger()
        private val acceptor = thread(isDaemon = true, name = "video1-r6-jvm-provider-loopback") {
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
            while (true) {
                val line = reader.readLine() ?: return
                if (line.isEmpty()) break
            }
            val path = requestLine.split(' ').getOrNull(1)?.substringBefore('?') ?: return
            val payload = when (path) {
                "/v1/video" -> detail.also { detailCount.incrementAndGet() }
                "/v1/get_video_privilege",
                "/goodsmstore/v1/get_video_privilege" -> privilege.also { privilegeCount.incrementAndGet() }
                "/v2/interface/index",
                "/interface/index" -> source.also { sourceCount.incrementAndGet() }
                else -> "{}"
            }.toByteArray(Charsets.UTF_8)
            val code = if (path in setOf(
                    "/v1/video",
                    "/v1/get_video_privilege",
                    "/goodsmstore/v1/get_video_privilege",
                    "/v2/interface/index",
                    "/interface/index",
                )
            ) 200 else 404
            val reason = if (code == 200) "OK" else "Not Found"
            val header = buildString {
                append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
                append("Connection: close\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ").append(payload.size).append("\r\n\r\n")
            }.toByteArray(Charsets.ISO_8859_1)
            socket.getOutputStream().apply {
                write(header)
                write(payload)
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
