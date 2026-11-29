package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.auth.OkHttpKugouAuthTransport
import com.wenking.samoyedmusic.feature.update.OkHttpAppUpdateRemoteDataSource
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class VideoTransportPolicyTest {
    @Test
    fun httpCleartextRequiresExactCanonicalKugouVideoHosts() {
        assertTrue(VideoTransportPolicy.isApproved("http://fsmvpc.kugou.com/a.mp4"))
        assertTrue(VideoTransportPolicy.isApproved("http://fsmvpc.tx.kugou.com/a.mp4"))
        assertTrue(VideoTransportPolicy.isApproved("http://fsmvandroid.kugou.com/a.mp4"))
        assertTrue(VideoTransportPolicy.isApproved("http://fsmvandroid.tx.kugou.com/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("http://evil.fsmvpc.kugou.com/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("http://fsmvpc.kugou.com.evil.example/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("http://FSMVPC.KUGOU.COM/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("http://user@fsmvpc.kugou.com/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("http://127.0.0.1/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("http://localhost/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("http://localhost./a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("http://sub.localhost./a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("http://unknown.example/a.mp4"))
    }

    @Test
    fun httpsUsesStructuralSafetyInsteadOfHttpCleartextHostAllowlist() {
        assertTrue(VideoTransportPolicy.isApproved("https://fsmvpc.kugou.com/a.mp4"))
        assertTrue(VideoTransportPolicy.isApproved("https://fsmvpc.tx.kugou.com/a.mp4"))
        assertTrue(VideoTransportPolicy.isApproved("https://cdn.example-provider.test/a.mp4"))
        assertTrue(VideoTransportPolicy.isApproved("https://CDN.EXAMPLE-PROVIDER.TEST/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("https://user@cdn.example-provider.test/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("https://127.0.0.1/a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("https://localhost./a.mp4"))
        assertFalse(VideoTransportPolicy.isApproved("https://localhost/a.mp4"))
    }

    @Test
    fun malformedAndUnsupportedProviderMediaUrlsAreRejectedWithoutThrowing() {
        listOf(
            "",
            "not-a-url",
            "/relative/a.mp4",
            "https:a.mp4",
            "https:///missing-host.mp4",
            "http://[bad-authority/a.mp4",
            "ftp://fsmvpc.kugou.com/a.mp4",
            "file:///tmp/a.mp4",
            "content://media/external/video/1",
            "data:video/mp4;base64,AAAA",
            "javascript:alert(1)",
            "ws://fsmvpc.kugou.com/a.mp4",
            "custom://fsmvpc.kugou.com/a.mp4",
        ).forEach { candidate ->
            assertFalse(candidate, VideoTransportPolicy.isApproved(candidate))
        }
    }

    @Test
    fun onlyIoTransportFailuresAreEligibleForBackupRotation() {
        assertTrue(VideoTransportPolicy.shouldAttemptBackup(IOException("network")))
        assertFalse(VideoTransportPolicy.shouldAttemptBackup(IllegalStateException("decoder")))
    }

    @Test
    fun approvedSourceOrderKeepsPrimaryThenEligibleBackupsAndSeparatesHttpFromHttpsPolicy() {
        val videoRef = com.wenking.samoyedmusic.core.model.RemoteCatalogRef(
            com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou,
            com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Video,
            "17737761",
        )
        val rendition = com.wenking.samoyedmusic.core.model.VideoRendition(
            videoRef = videoRef,
            providerFamily = com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerHash = "ABCDEF0123456789ABCDEF0123456789",
        )
        val source = ResolvedVideoSource(
            videoRef = videoRef,
            rendition = rendition,
            primaryUrl = "http://fsmvpc.tx.kugou.com/primary.mp4",
            backupUrls = listOf(
                "http://evil.example/rejected-cleartext.mp4",
                "https://cdn.example-provider.test/eligible-tls.mp4",
                "http://fsmvpc.kugou.com/backup.mp4",
            ),
            expectedFileSize = null,
            containerFamily = "mp4",
        )

        assertEquals(
            listOf(
                "http://fsmvpc.tx.kugou.com/primary.mp4",
                "https://cdn.example-provider.test/eligible-tls.mp4",
                "http://fsmvpc.kugou.com/backup.mp4",
            ),
            VideoTransportPolicy.approvedUrls(source),
        )
    }

    @Test
    fun networkSecurityConfigAllowsPublicCleartextMediaWhileAuthTransportLocksTls() {
        for (xmlPath in listOf(
            "src/main/res/xml/network_security_config.xml",
            "src/debug/res/xml/network_security_config.xml",
        )) {
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(xmlPath))
            val base = document.getElementsByTagName("base-config").item(0) as Element
            assertEquals("true", base.getAttribute("cleartextTrafficPermitted"))
            assertEquals(0, document.getElementsByTagName("domain-config").length)
        }

        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))
        assertFalse(File("src").walkTopDown().filter { it.isFile && it.name == "AndroidManifest.xml" }
            .any { it.readText().contains("usesCleartextTraffic") })
        val owner = File("src/main/java/com/wenking/samoyedmusic/feature/video/VideoPlaybackSessionOwner.kt").readText()
        assertTrue(owner.contains("setAllowCrossProtocolRedirects(false)"))

        assertFalse(OkHttpAppUpdateRemoteDataSource.defaultClient().followSslRedirects)
        val acceptedCount = AtomicInteger(0)
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val acceptThread = thread(start = true, isDaemon = true) {
            while (!server.isClosed) {
                runCatching { server.accept() }.getOrNull()?.use { acceptedCount.incrementAndGet() }
            }
        }
        try {
            val authResult = runBlocking {
                OkHttpKugouAuthTransport().execute(
                    Request.Builder().url("http://127.0.0.1:${server.localPort}/auth").build(),
                )
            }
            val apiResult = runBlocking {
                KugouHttpClient().execute(
                    Request.Builder().url("http://127.0.0.1:${server.localPort}/api").build(),
                )
            }
            val updateResult = runBlocking {
                OkHttpAppUpdateRemoteDataSource("http://127.0.0.1:${server.localPort}/version.json")
                    .fetchLatestVersion()
            }
            assertTrue(authResult is com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult.Failure)
            assertTrue(apiResult is com.wenking.samoyedmusic.core.remote.RemoteDataResult.Failure)
            assertTrue(updateResult is com.wenking.samoyedmusic.feature.update.AppUpdateFetchResult.Failure)
            assertEquals(0, acceptedCount.get())
        } finally {
            runCatching { server.close() }
            acceptThread.join(1_000)
        }
    }
}
