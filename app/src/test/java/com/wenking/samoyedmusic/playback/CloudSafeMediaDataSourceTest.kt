package com.wenking.samoyedmusic.playback

import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.ForwardingMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.source.TimelineWithUpdatedMediaItem
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.transfer.SafeMediaRedirectSupport
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudSafeMediaDataSourceTest {
    @Test
    fun initialRequestValidationRejectsUnsafeUrisMethodsBodiesAndCallerHeadersBeforeDispatch() {
        val dispatchAttempts = AtomicInteger(0)
        val noDispatchClient = OkHttpClient.Builder()
            .addInterceptor {
                dispatchAttempts.incrementAndGet()
                throw AssertionError("Network dispatch must not happen for rejected request")
            }
            .build()
        val factory = CloudSafeMediaDataSourceFactory(client = noDispatchClient)
        val defaultFactory = CloudSafeMediaDataSourceFactory()

        val rejectedUris = listOf(
            "http://localhost/a.mp3",
            "https://localhost/a.mp3",
            "http://localhost./a.mp3",
            "https://localhost./a.mp3",
            "http://sub.localhost./a.mp3",
            "http://127.0.0.1/a.mp3",
            "https://127.0.0.1/a.mp3",
            "https://[::1]/a.mp3",
            "http://printer.local/a.mp3",
            "https://printer.local/a.mp3",
            "http://meta.internal/a.mp3",
            "https://meta.internal/a.mp3",
            "http://evil.invalid/a.mp3",
            "http://cdn.example.test:8080/a.mp3",
            "http://cdn.example.test:443/a.mp3",
            "https://cdn.example.test:80/a.mp3",
            "https://cdn.example.test:8443/a.mp3",
            "http://user:pass@cdn.example.test/a.mp3",
            "https://user@cdn.example.test/a.mp3",
            "http://cdn.example.test/a.mp3#frag",
            "https://cdn.example.test/a.mp3#frag",
            "http://cdn.example.test/a\nb.mp3",
            "file:///tmp/a.mp3",
            "ftp://cdn.example.test/a.mp3",
        )
        for (uri in rejectedUris) {
            assertRejectedBeforeDispatch(factory, DataSpec(Uri.parse(uri)), dispatchAttempts)
        }
        assertRejectedBeforeDispatch(defaultFactory, DataSpec(Uri.parse("http://127.0.0.1/a.mp3")), dispatchAttempts)

        // Any public standard-port HTTP/HTTPS host passes initial validation (checked via no-dispatch error coming from interceptor, not URI policy).
        for (allowedUrl in listOf(
            "http://webfs.cloud.kugou.com/legacy.mp3",
            "http://thirdparty-cdn.example.test/legacy.mp3",
            "http://thirdparty-cdn.example.test:80/legacy.mp3",
            "https://cdn.example.test/audio.mp3",
        )) {
            assertTrue(SafeMediaRedirectSupport.isApprovedCloudMediaUri(URI(allowedUrl)))
        }

        val safeUri = Uri.parse("https://cdn.example.test/audio.mp3")
        for (method in listOf(DataSpec.HTTP_METHOD_POST, DataSpec.HTTP_METHOD_HEAD)) {
            assertRejectedBeforeDispatch(
                factory,
                DataSpec.Builder().setUri(safeUri).setHttpMethod(method).build(),
                dispatchAttempts,
            )
        }
        assertRejectedBeforeDispatch(
            factory,
            DataSpec.Builder().setUri(safeUri).setHttpBody(byteArrayOf(1, 2, 3)).build(),
            dispatchAttempts,
        )

        val rejectedHeadersList = listOf(
            mapOf("Cookie" to "session=secret"),
            mapOf("Authorization" to "Bearer secret"),
            mapOf("Proxy-Authorization" to "Basic secret"),
            mapOf("X-Caller-Header" to "disallowed"),
            mapOf("Icy-MetaData" to "0"),
            mapOf("Icy-MetaData" to "1", "Cookie" to "session=secret"),
        )
        for (headers in rejectedHeadersList) {
            assertRejectedBeforeDispatch(
                factory,
                DataSpec.Builder().setUri(safeUri).setHttpRequestHeaders(headers).build(),
                dispatchAttempts,
            )
        }
        assertRejectedBeforeDispatch(
            defaultFactory,
            DataSpec.Builder().setUri(safeUri).setHttpRequestHeaders(mapOf("Cookie" to "secret")).build(),
            dispatchAttempts,
        )
    }

    @Test
    fun fullRead200AllowsIcyMetadataWithoutForwardingOrSendingCredentials() {
        val payload = "0123456789abcdef0123456789abcdef".encodeToByteArray()
        LoopbackHttpServer { _ ->
            HttpReply(
                statusLine = "200 OK",
                headers = listOf("Content-Length: ${payload.size}"),
                body = payload,
            )
        }.use { server ->
            val factory = loopbackFactory(server.port)
            for (headerName in listOf("Icy-MetaData", "icy-metadata")) {
                val source = factory.createDataSource()
                val targetUrl = server.url("/legacy.mp3?Key=Abc%2B1")
                val spec = DataSpec.Builder()
                    .setUri(Uri.parse(targetUrl))
                    .setHttpRequestHeaders(mapOf(headerName to "1"))
                    .build()
                try {
                    val length = source.open(spec)
                    assertEquals(payload.size.toLong(), length)
                    assertEquals(targetUrl, source.uri.toString())
                    assertTrue(source.responseHeaders.isNotEmpty())
                    val readBytes = readAll(source, chunkSize = 7)
                    assertArrayEquals(payload, readBytes)
                } finally {
                    source.close()
                }
            }
            assertEquals(2, server.requests.size)
            for (req in server.requests) {
                assertEquals("GET", req.method)
                assertEquals("/legacy.mp3?Key=Abc%2B1", req.target)
                assertEquals("identity", req.header("accept-encoding"))
                assertNull(req.header("range"))
                assertNoCredentialOrIcyHeaders(req)
            }
        }
    }

    @Test
    fun byteRange206SeekSucceedsWhile200OnSeekAndInvalidContentRangeFail() {
        val fullPayload = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".encodeToByteArray()
        var mode = "valid-bounded"
        LoopbackHttpServer { _ ->
            when (mode) {
                "valid-bounded" -> {
                    val slice = fullPayload.copyOfRange(10, 20)
                    HttpReply(
                        statusLine = "206 Partial Content",
                        headers = listOf(
                            "Content-Range: bytes 10-19/${fullPayload.size}",
                            "Content-Length: ${slice.size}",
                        ),
                        body = slice,
                    )
                }
                "valid-open-end" -> {
                    val slice = fullPayload.copyOfRange(20, fullPayload.size)
                    HttpReply(
                        statusLine = "206 Partial Content",
                        headers = listOf(
                            "Content-Range: bytes 20-${fullPayload.size - 1}/${fullPayload.size}",
                            "Content-Length: ${slice.size}",
                        ),
                        body = slice,
                    )
                }
                "ignored-200" -> HttpReply(
                    statusLine = "200 OK",
                    headers = listOf("Content-Length: ${fullPayload.size}"),
                    body = fullPayload,
                )
                else -> {
                    val (contentRange, contentLength) = when (mode) {
                        "missing-range" -> null to 10
                        "malformed-range" -> "bytes bad-range" to 10
                        "wrong-start" -> "bytes 0-9/${fullPayload.size}" to 10
                        "reversed-range" -> "bytes 10-5/${fullPayload.size}" to 10
                        "total-too-small" -> "bytes 10-19/19" to 10
                        "length-mismatch" -> "bytes 10-19/${fullPayload.size}" to 5
                        "exceeds-requested" -> "bytes 10-19/${fullPayload.size}" to 10
                        else -> error("Unknown mode: $mode")
                    }
                    val headers = buildList {
                        contentRange?.let { add("Content-Range: $it") }
                        add("Content-Length: $contentLength")
                    }
                    HttpReply(
                        statusLine = "206 Partial Content",
                        headers = headers,
                        body = ByteArray(contentLength) { 'x'.code.toByte() },
                    )
                }
            }
        }.use { server ->
            val factory = loopbackFactory(server.port)

            mode = "valid-bounded"
            val bounded = factory.createDataSource()
            try {
                val len = bounded.open(
                    DataSpec.Builder()
                        .setUri(Uri.parse(server.url("/audio.mp3")))
                        .setPosition(10L)
                        .setLength(10L)
                        .build(),
                )
                assertEquals(10L, len)
                assertEquals("ABCDEFGHIJ", readAll(bounded).decodeToString())
                assertEquals("bytes=10-19", server.requests.last().header("range"))
            } finally {
                bounded.close()
            }

            mode = "valid-open-end"
            val openEnd = factory.createDataSource()
            try {
                val len = openEnd.open(
                    DataSpec.Builder()
                        .setUri(Uri.parse(server.url("/audio.mp3")))
                        .setPosition(20L)
                        .build(),
                )
                assertEquals(16L, len)
                assertEquals("KLMNOPQRSTUVWXYZ", readAll(openEnd).decodeToString())
                assertEquals("bytes=20-", server.requests.last().header("range"))
            } finally {
                openEnd.close()
            }

            mode = "ignored-200"
            val ignored200 = factory.createDataSource()
            val ignoredError = runCatching {
                ignored200.open(
                    DataSpec.Builder()
                        .setUri(Uri.parse(server.url("/audio.mp3")))
                        .setPosition(10L)
                        .build(),
                )
            }.exceptionOrNull()
            runCatching { ignored200.close() }
            assertTrue(ignoredError is IOException && ignoredError !is RemoteMediaHttpException)

            for (badMode in listOf(
                "missing-range",
                "malformed-range",
                "wrong-start",
                "reversed-range",
                "total-too-small",
                "length-mismatch",
                "exceeds-requested",
            )) {
                mode = badMode
                val reqLength = if (badMode == "exceeds-requested") 5L else 10L
                val source = factory.createDataSource()
                val error = runCatching {
                    source.open(
                        DataSpec.Builder()
                            .setUri(Uri.parse(server.url("/audio.mp3")))
                            .setPosition(10L)
                            .setLength(reqLength)
                            .build(),
                    )
                }.exceptionOrNull()
                runCatching { source.close() }
                assertTrue("Expected IOException for $badMode, got $error", error is IOException)
            }
        }
    }

    @Test
    fun truncatedHttpBodyThrowsRemoteMediaLoadExceptionWithNetworkFailure() {
        val partialBytes = "partial-payload!".encodeToByteArray()
        LoopbackHttpServer { req ->
            if (req.target == "/truncated-200") {
                HttpReply(
                    statusLine = "200 OK",
                    headers = listOf("Content-Length: 100"),
                    body = partialBytes,
                )
            } else {
                HttpReply(
                    statusLine = "206 Partial Content",
                    headers = listOf(
                        "Content-Range: bytes 10-109/200",
                        "Content-Length: 100",
                    ),
                    body = partialBytes,
                )
            }
        }.use { server ->
            val factory = loopbackFactory(server.port)
            for (spec in listOf(
                DataSpec(Uri.parse(server.url("/truncated-200"))),
                DataSpec.Builder().setUri(Uri.parse(server.url("/truncated-206"))).setPosition(10L).build(),
            )) {
                val source = factory.createDataSource()
                val error = try {
                    assertEquals(100L, source.open(spec))
                    runCatching { readAll(source, chunkSize = 8) }.exceptionOrNull()
                } finally {
                    source.close()
                }
                assertTrue("Expected RemoteMediaLoadException, got $error", error is RemoteMediaLoadException)
                assertEquals(RemoteMediaLoadFailure.Network, (error as RemoteMediaLoadException).failure)
                assertEquals(RemoteMediaLoadFailure.Network, classifyRemoteMediaLoadFailure(error))
            }
        }
    }

    @Test
    fun safeRedirectWithinThreeHopsSucceedsAndStripsCredentialHeaders() {
        val expectedBody = "redirect-audio".encodeToByteArray()
        lateinit var targetServer: LoopbackHttpServer
        targetServer = LoopbackHttpServer { req ->
            when (req.target) {
                "/hop2" -> HttpReply(
                    statusLine = "301 Moved Permanently",
                    headers = listOf(
                        "Location: /delivered?sig=KeepExact",
                        "Set-Cookie: hop2=secret; Path=/",
                        "Content-Length: 0",
                    ),
                    body = ByteArray(0),
                )
                "/delivered?sig=KeepExact" -> HttpReply(
                    statusLine = "200 OK",
                    headers = listOf("Content-Length: ${expectedBody.size}"),
                    body = expectedBody,
                )
                else -> HttpReply("404 Not Found", listOf("Content-Length: 0"), ByteArray(0))
            }
        }
        val originServer = LoopbackHttpServer { req ->
            when (req.target) {
                "/hop0" -> HttpReply(
                    statusLine = "302 Found",
                    headers = listOf(
                        "Location: /hop1",
                        "Set-Cookie: hop0=secret; Path=/",
                        "WWW-Authenticate: Bearer realm=\"cloud\"",
                        "Content-Length: 0",
                    ),
                    body = ByteArray(0),
                )
                "/hop1" -> HttpReply(
                    statusLine = "307 Temporary Redirect",
                    headers = listOf(
                        "Location: ${targetServer.url("/hop2")}",
                        "Set-Cookie: hop1=secret; Path=/",
                        "Proxy-Authenticate: Basic realm=\"proxy\"",
                        "Content-Length: 0",
                    ),
                    body = ByteArray(0),
                )
                else -> HttpReply("404 Not Found", listOf("Content-Length: 0"), ByteArray(0))
            }
        }

        originServer.use { origin ->
            targetServer.use { target ->
                val factory = loopbackFactory(origin.port, target.port)
                val source = factory.createDataSource()
                val spec = DataSpec.Builder()
                    .setUri(Uri.parse(origin.url("/hop0")))
                    .setHttpRequestHeaders(mapOf("Icy-MetaData" to "1"))
                    .build()
                try {
                    val len = source.open(spec)
                    assertEquals(expectedBody.size.toLong(), len)
                    assertEquals(target.url("/delivered?sig=KeepExact"), source.uri.toString())
                    assertArrayEquals(expectedBody, readAll(source))
                } finally {
                    source.close()
                }
                assertEquals(listOf("/hop0", "/hop1"), origin.requests.map { it.target })
                assertEquals(listOf("/hop2", "/delivered?sig=KeepExact"), target.requests.map { it.target })
                for (req in origin.requests + target.requests) {
                    assertNoCredentialOrIcyHeaders(req)
                }
            }
        }
    }

    @Test
    fun unsafeRedirectsAreRejectedWithRemoteMediaHttpException() {
        LoopbackHttpServer {
            HttpReply("200 OK", listOf("Content-Length: 2"), "ok".encodeToByteArray())
        }.use { target ->
            var redirectLocation = ""
            var redirectStatus = "302 Found"
            LoopbackHttpServer { req ->
                when (req.target) {
                    "/start" -> HttpReply(
                        statusLine = redirectStatus,
                        headers = listOf("Location: $redirectLocation", "Content-Length: 0"),
                        body = ByteArray(0),
                    )
                    "/loop0" -> HttpReply("302 Found", listOf("Location: /loop1", "Content-Length: 0"), ByteArray(0))
                    "/loop1" -> HttpReply("302 Found", listOf("Location: /loop2", "Content-Length: 0"), ByteArray(0))
                    "/loop2" -> HttpReply("302 Found", listOf("Location: /loop3", "Content-Length: 0"), ByteArray(0))
                    "/loop3" -> HttpReply("302 Found", listOf("Location: /loop4", "Content-Length: 0"), ByteArray(0))
                    "/loop4" -> HttpReply("200 OK", listOf("Content-Length: 2"), "ok".encodeToByteArray())
                    else -> HttpReply("404 Not Found", listOf("Content-Length: 0"), ByteArray(0))
                }
            }.use { origin ->
                val productionRedirectFactory = CloudSafeMediaDataSourceFactory(
                    client = CloudSafeMediaDataSourceFactory.DEFAULT_CLIENT.newBuilder().dns(Dns.SYSTEM).build(),
                    isAllowedInitialUri = { uri -> uri.host == "127.0.0.1" && uri.port == origin.port },
                    isAllowedRedirectUri = SafeMediaRedirectSupport::isApprovedCloudMediaUri,
                )
                val unsafeTargets = listOf(
                    "307 Temporary Redirect" to "http://localhost:${target.port}/audio.mp3" to 307,
                    "307 Temporary Redirect" to "http://localhost.:${target.port}/audio.mp3" to 307,
                    "307 Temporary Redirect" to "http://127.0.0.1:${target.port}/audio.mp3" to 307,
                    "307 Temporary Redirect" to "https://127.0.0.1:${target.port}/audio.mp3" to 307,
                    "302 Found" to "http://evil.invalid/audio.mp3" to 302,
                    "302 Found" to "http://service.internal/audio.mp3" to 302,
                    "302 Found" to "https://user:pass@cdn.example.test/audio.mp3" to 302,
                    "301 Moved Permanently" to "http://cdn.example.test:8080/audio.mp3" to 301,
                    "301 Moved Permanently" to "https://cdn.example.test:8443/audio.mp3" to 301,
                )
                for ((statusAndTarget, expectedCode) in unsafeTargets) {
                    redirectStatus = statusAndTarget.first
                    redirectLocation = statusAndTarget.second
                    val source = productionRedirectFactory.createDataSource()
                    val error = runCatching {
                        source.open(DataSpec(Uri.parse(origin.url("/start"))))
                    }.exceptionOrNull()
                    runCatching { source.close() }
                    assertTrue("Expected RemoteMediaHttpException for $redirectLocation, got $error", error is RemoteMediaHttpException)
                    assertEquals(expectedCode, (error as RemoteMediaHttpException).status)
                    assertEquals(expectedCode, error.remoteMediaHttpStatus())
                }
                assertEquals(0, target.requests.size)

                val loopFactory = loopbackFactory(origin.port, target.port)
                val loopSource = loopFactory.createDataSource()
                val loopError = runCatching {
                    loopSource.open(DataSpec(Uri.parse(origin.url("/loop0"))))
                }.exceptionOrNull()
                runCatching { loopSource.close() }
                assertTrue(loopError is RemoteMediaHttpException)
                assertEquals(302, (loopError as RemoteMediaHttpException).status)
                assertFalse(origin.requests.any { it.target == "/loop4" })

                redirectStatus = "300 Multiple Choices"
                redirectLocation = target.url("/should-not-follow")
                val nonRedirectSource = loopFactory.createDataSource()
                val nonRedirectError = runCatching {
                    nonRedirectSource.open(DataSpec(Uri.parse(origin.url("/start"))))
                }.exceptionOrNull()
                runCatching { nonRedirectSource.close() }
                assertTrue(nonRedirectError is RemoteMediaHttpException)
                assertEquals(300, (nonRedirectError as RemoteMediaHttpException).status)
                assertEquals(300, nonRedirectError.remoteMediaHttpStatus())
                assertEquals(0, target.requests.size)
            }
        }
    }

    @Test
    fun http403And404ThrowRemoteMediaHttpExceptionRecognizedByRemoteMediaHttpStatus() {
        var nextStatus = "403 Forbidden"
        LoopbackHttpServer {
            HttpReply(nextStatus, listOf("Content-Length: 0"), ByteArray(0))
        }.use { server ->
            val factory = loopbackFactory(server.port)
            for ((statusLine, expectedCode) in listOf("403 Forbidden" to 403, "404 Not Found" to 404)) {
                nextStatus = statusLine
                val source = factory.createDataSource()
                val error = runCatching {
                    source.open(DataSpec(Uri.parse(server.url("/missing"))))
                }.exceptionOrNull()
                runCatching { source.close() }
                assertTrue("Expected RemoteMediaHttpException for $expectedCode, got $error", error is RemoteMediaHttpException)
                assertEquals(expectedCode, (error as RemoteMediaHttpException).status)
                assertEquals(expectedCode, error.remoteMediaHttpStatus())
                assertEquals(expectedCode, IOException("wrapped", error).remoteMediaHttpStatus())
            }
        }
    }

    @Test
    fun deferredFactoryRoutesUnguardedCatalogAndCloudToDistinctChildFactories() {
        val delegateFactory = RecordingMediaSourceFactory()
        val catalogChildFactory = RecordingMediaSourceFactory()
        val cloudChildFactory = RecordingMediaSourceFactory()
        val registry = DeferredRemoteMediaSourceRegistry()
        val factory = DeferredRemoteMediaSourceFactory(
            delegate = delegateFactory,
            registry = registry,
            catalogChildFactory = catalogChildFactory,
            cloudChildFactory = cloudChildFactory,
        )

        val catalogEntry = PlaybackQueueEntry(
            song = FakeMusicData.songs.first(),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        val cloudEntry = cloudTestEntry()
        registry.reconcile(listOf(catalogEntry, cloudEntry))
        val catalogGen = requireNotNull(registry.generationFor(catalogEntry.occurrenceId))
        val cloudGen = requireNotNull(registry.generationFor(cloudEntry.occurrenceId))

        val catalogItem = MediaItem.Builder()
            .setMediaId(catalogEntry.occurrenceId.value)
            .markAsDeferredRemote(catalogGen)
            .build()
        val cloudItem = MediaItem.Builder()
            .setMediaId(cloudEntry.occurrenceId.value)
            .markAsDeferredRemote(cloudGen)
            .build()

        val catalogSource = factory.createMediaSource(catalogItem) as DeferredRemoteMediaSource
        val cloudSource = factory.createMediaSource(cloudItem) as DeferredRemoteMediaSource
        val caller = MediaSource.MediaSourceCaller { _, _ -> }

        try {
            catalogSource.prepareSource(caller, null, PlayerId.UNSET)
            cloudSource.prepareSource(caller, null, PlayerId.UNSET)

            assertTrue(
                registry.materialize(
                    occurrenceId = catalogEntry.occurrenceId,
                    generation = catalogGen,
                    sourceAttemptId = 1L,
                    source = RemotePlayableSource("https://catalog.test/track.mp3", null),
                    catalogTransport = true,
                ),
            )
            assertTrue(
                registry.materialize(
                    occurrenceId = cloudEntry.occurrenceId,
                    generation = cloudGen,
                    sourceAttemptId = 2L,
                    source = RemotePlayableSource("http://webfs.cloud.kugou.com/cloud.mp3", null),
                    catalogTransport = false,
                ),
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertEquals(
                listOf("https://catalog.test/track.mp3"),
                catalogChildFactory.items.map { it.localConfiguration?.uri.toString() },
            )
            assertEquals(
                listOf("http://webfs.cloud.kugou.com/cloud.mp3"),
                cloudChildFactory.items.map { it.localConfiguration?.uri.toString() },
            )
            assertTrue(delegateFactory.items.isEmpty())
        } finally {
            runCatching { catalogSource.releaseSource(caller) }
            runCatching { cloudSource.releaseSource(caller) }
            registry.release()
        }
    }

    @Test
    fun concurrentCloseCancelsBlockedReadAndOpenWithoutMisclassificationOrListenerImbalance() {
        val readEntered = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(start = true, isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(start = true, isDaemon = true) {
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.US_ASCII))
                        val line = reader.readLine().orEmpty()
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                        }
                        val out = s.getOutputStream()
                        if (line.startsWith("GET /stalled-read")) {
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\nConnection: close\r\n\r\n1234".toByteArray())
                            out.flush()
                            readEntered.countDown()
                            releaseServer.await(2, TimeUnit.SECONDS)
                        } else if (line.startsWith("GET /stalled-open")) {
                            readEntered.countDown()
                            releaseServer.await(2, TimeUnit.SECONDS)
                        }
                    }
                }
            }
        }
        try {
            val factory = loopbackFactory(server.localPort)
            val listener = RecordingTransferListener()
            val source = factory.createDataSource().apply { addTransferListener(listener) }
            val readError = AtomicReference<Throwable?>()
            val readerThread = thread(start = true) {
                runCatching {
                    source.open(DataSpec(Uri.parse("http://127.0.0.1:${server.localPort}/stalled-read")))
                    val buf = ByteArray(16)
                    while (source.read(buf, 0, buf.size) != C.RESULT_END_OF_INPUT) {
                        // wait until close cancels socket
                    }
                }.onFailure(readError::set)
            }
            assertTrue(readEntered.await(2, TimeUnit.SECONDS))
            Thread.sleep(50)
            source.close()
            source.close()
            readerThread.join(2_000)
            assertFalse(readerThread.isAlive)
            val err = readError.get()
            assertTrue("Expected IOException on canceled read, got $err", err is IOException)
            assertFalse("Canceled read must not misclassify as RemoteMediaLoadException: $err", err is RemoteMediaLoadException)
            assertEquals(1, listener.initializingCount.get())
            assertEquals(1, listener.startedCount.get())
            assertEquals(1, listener.endedCount.get())
        } finally {
            releaseServer.countDown()
            runCatching { server.close() }
            serverThread.join(2_000)
        }

        val openEntered = CountDownLatch(1)
        val releaseOpenServer = CountDownLatch(1)
        val openServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val openServerThread = thread(start = true, isDaemon = true) {
            val socket = runCatching { openServer.accept() }.getOrNull() ?: return@thread
            socket.use { s ->
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.US_ASCII))
                while (true) {
                    val h = reader.readLine() ?: break
                    if (h.isEmpty()) break
                }
                openEntered.countDown()
                releaseOpenServer.await(2, TimeUnit.SECONDS)
            }
        }
        try {
            val factory = loopbackFactory(openServer.localPort)
            val listener = RecordingTransferListener()
            val source = factory.createDataSource().apply { addTransferListener(listener) }
            val openError = AtomicReference<Throwable?>()
            val openerThread = thread(start = true) {
                runCatching {
                    source.open(DataSpec(Uri.parse("http://127.0.0.1:${openServer.localPort}/stalled-open")))
                }.onFailure(openError::set)
            }
            assertTrue(openEntered.await(2, TimeUnit.SECONDS))
            Thread.sleep(50)
            source.close()
            openerThread.join(2_000)
            assertFalse(openerThread.isAlive)
            assertTrue("Expected IOException on canceled open, got ${openError.get()}", openError.get() is IOException)
            assertEquals(1, listener.initializingCount.get())
            assertEquals(0, listener.startedCount.get())
            assertEquals(0, listener.endedCount.get())
        } finally {
            releaseOpenServer.countDown()
            runCatching { openServer.close() }
            openServerThread.join(2_000)
        }
    }

    @Test
    fun singleInstanceSequentialReuseAndUnknownLengthBoundedReadWorkCleanly() {
        val payload = "abcdefghijklmnopqrstuvwxyz".encodeToByteArray()
        LoopbackHttpServer { req ->
            when (req.target) {
                "/unknown-len" -> HttpReply(
                    statusLine = "200 OK",
                    headers = emptyList(),
                    body = payload,
                )
                else -> {
                    val range = req.header("range")
                    if (range == "bytes=5-") {
                        val slice = payload.copyOfRange(5, payload.size)
                        HttpReply(
                            statusLine = "206 Partial Content",
                            headers = listOf(
                                "Content-Range: bytes 5-${payload.lastIndex}/${payload.size}",
                                "Content-Length: ${slice.size}",
                            ),
                            body = slice,
                        )
                    } else {
                        HttpReply(
                            statusLine = "200 OK",
                            headers = listOf("Content-Length: ${payload.size}"),
                            body = payload,
                        )
                    }
                }
            }
        }.use { server ->
            val factory = loopbackFactory(server.port)
            val listener = RecordingTransferListener()
            val source = factory.createDataSource().apply { addTransferListener(listener) }

            try {
                assertEquals(payload.size.toLong(), source.open(DataSpec(Uri.parse(server.url("/reusable.mp3")))))
                assertArrayEquals(payload, readAll(source))
            } finally {
                source.close()
            }
            try {
                assertEquals(
                    (payload.size - 5).toLong(),
                    source.open(DataSpec.Builder().setUri(Uri.parse(server.url("/reusable.mp3"))).setPosition(5L).build()),
                )
                assertEquals("fghijklmnopqrstuvwxyz", readAll(source).decodeToString())
            } finally {
                source.close()
            }
            assertEquals(2, listener.initializingCount.get())
            assertEquals(2, listener.startedCount.get())
            assertEquals(2, listener.endedCount.get())

            val boundedUnknownSource = factory.createDataSource()
            try {
                val len = boundedUnknownSource.open(
                    DataSpec.Builder()
                        .setUri(Uri.parse(server.url("/unknown-len")))
                        .setLength(100L)
                        .build(),
                )
                assertEquals(100L, len)
                assertArrayEquals(payload, readAll(boundedUnknownSource))
            } finally {
                boundedUnknownSource.close()
            }
        }
    }

    private class RecordingTransferListener : TransferListener {
        val initializingCount = AtomicInteger(0)
        val startedCount = AtomicInteger(0)
        val endedCount = AtomicInteger(0)

        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            initializingCount.incrementAndGet()
        }

        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            startedCount.incrementAndGet()
        }

        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) = Unit

        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            endedCount.incrementAndGet()
        }
    }

    private fun loopbackFactory(vararg ports: Int): CloudSafeMediaDataSourceFactory {
        val allowedPorts = ports.toSet()
        val predicate: (URI) -> Boolean = { uri ->
            uri.scheme in setOf("http", "https") &&
                uri.host == "127.0.0.1" &&
                uri.port in allowedPorts
        }
        return CloudSafeMediaDataSourceFactory(
            client = CloudSafeMediaDataSourceFactory.DEFAULT_CLIENT.newBuilder().dns(Dns.SYSTEM).build(),
            isAllowedInitialUri = predicate,
            isAllowedRedirectUri = predicate,
        )
    }

    private fun assertRejectedBeforeDispatch(
        factory: CloudSafeMediaDataSourceFactory,
        spec: DataSpec,
        dispatchAttempts: AtomicInteger,
    ) {
        val before = dispatchAttempts.get()
        val source = factory.createDataSource()
        val error = runCatching { source.open(spec) }.exceptionOrNull()
        runCatching { source.close() }
        assertTrue("Expected IOException for ${spec.uri} (method=${spec.httpMethod}, headers=${spec.httpRequestHeaders}), got $error", error is IOException)
        assertEquals(before, dispatchAttempts.get())
    }

    private fun assertNoCredentialOrIcyHeaders(req: RecordedHttpRequest) {
        assertNull("Unexpected Cookie header: ${req.header("cookie")}", req.header("cookie"))
        assertNull("Unexpected Authorization header: ${req.header("authorization")}", req.header("authorization"))
        assertNull("Unexpected Proxy-Authorization header: ${req.header("proxy-authorization")}", req.header("proxy-authorization"))
        assertNull("Unexpected Icy-MetaData header: ${req.header("icy-metadata")}", req.header("icy-metadata"))
    }

    private fun readAll(source: DataSource, chunkSize: Int = 64): ByteArray {
        val buffer = ByteArray(chunkSize)
        val out = ByteArrayOutputStream()
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count == C.RESULT_END_OF_INPUT) break
            assertTrue(count > 0)
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private data class RecordedHttpRequest(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
    ) {
        fun header(lowercaseName: String): String? = headers[lowercaseName.lowercase()]
    }

    private data class HttpReply(
        val statusLine: String,
        val headers: List<String>,
        val body: ByteArray,
    )

    private class LoopbackHttpServer(
        private val handler: (RecordedHttpRequest) -> HttpReply,
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val requests = CopyOnWriteArrayList<RecordedHttpRequest>()

        private val worker = thread(
            start = true,
            isDaemon = true,
            name = "cloud-safe-media-test-server",
        ) {
            while (!closed.get()) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                socket.use(::handleConnection)
            }
        }

        fun url(pathAndQuery: String): String = "http://127.0.0.1:$port$pathAndQuery"

        private fun handleConnection(socket: Socket) {
            socket.soTimeout = 2_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0).orEmpty()
            val target = parts.getOrNull(1).orEmpty()
            val headers = linkedMapOf<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[name] = value
                }
            }
            val recorded = RecordedHttpRequest(method, target, headers)
            requests += recorded
            val reply = handler(recorded)
            writeReply(socket.getOutputStream(), reply)
        }

        private fun writeReply(output: OutputStream, reply: HttpReply) {
            val headerBlock = buildString {
                append("HTTP/1.1 ").append(reply.statusLine).append("\r\n")
                for (header in reply.headers) {
                    append(header).append("\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            output.write(headerBlock.toByteArray(Charsets.US_ASCII))
            if (reply.body.isNotEmpty()) {
                output.write(reply.body)
            }
            output.flush()
        }

        override fun close() {
            closed.set(true)
            runCatching { server.close() }
            worker.join(2_000)
        }
    }

    private class RecordingMediaSourceFactory : ForwardingMediaSourceFactory(SilenceDelegate) {
        val items = mutableListOf<MediaItem>()

        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            items += mediaItem
            return object : WrappingMediaSource(SilenceMediaSource(1_000_000L)) {
                override fun getMediaItem(): MediaItem = mediaItem

                override fun onChildSourceInfoRefreshed(timeline: Timeline) {
                    refreshSourceInfo(TimelineWithUpdatedMediaItem.create(timeline, mediaItem))
                }
            }
        }
    }

    private object SilenceDelegate : MediaSource.Factory {
        override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun createMediaSource(mediaItem: MediaItem): MediaSource = SilenceMediaSource(1_000_000L)
        override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory = this
        override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory = this
    }
}
