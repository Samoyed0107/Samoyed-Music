package com.wenking.samoyedmusic.feature.video

import java.io.File
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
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
    fun networkSecurityConfigAllowsCleartextOnlyForAcceptedLiteVideoHosts() {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/xml/network_security_config.xml"))
        val base = document.getElementsByTagName("base-config").item(0) as Element
        assertEquals("false", base.getAttribute("cleartextTrafficPermitted"))
        val domainConfig = document.getElementsByTagName("domain-config").item(0) as Element
        assertEquals("true", domainConfig.getAttribute("cleartextTrafficPermitted"))
        val domains = document.getElementsByTagName("domain")
        val actual = (0 until domains.length).associate { index ->
            val domain = domains.item(index) as Element
            domain.textContent.trim() to domain.getAttribute("includeSubdomains")
        }
        assertEquals(
            mapOf(
                "kmr.service.kugou.com" to "false",
                "trackermv.kugou.com" to "false",
                "fsmvandroid.kugou.com" to "false",
                "fsmvandroid.tx.kugou.com" to "false",
                "fsmvpc.kugou.com" to "false",
                "fsmvpc.tx.kugou.com" to "false",
                "fs.youthandroid2.kugou.com" to "false",
                "fs.youthandroid.kugou.com" to "false",
                "fsandroid.kugou.com" to "false",
                "fsandroid.tx.kugou.com" to "false",
                "fsmobile.kugou.com" to "false",
                "fsmobile.tx.kugou.com" to "false",
            ),
            actual,
        )

        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))
        assertFalse(File("src").walkTopDown().filter { it.isFile && it.name == "AndroidManifest.xml" }
            .any { it.readText().contains("usesCleartextTraffic") })
        val owner = File("src/main/java/com/wenking/samoyedmusic/feature/video/VideoPlaybackSessionOwner.kt").readText()
        assertTrue(owner.contains("setAllowCrossProtocolRedirects(false)"))
    }

    @Test
    fun debugNetworkSecurityAddsOnlyLoopbackAndExactShortPathAudioHost() {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/debug/res/xml/network_security_config.xml"))
        val domains = document.getElementsByTagName("domain")
        val actual = (0 until domains.length).associate { index ->
            val domain = domains.item(index) as Element
            domain.textContent.trim() to domain.getAttribute("includeSubdomains")
        }
        assertEquals("false", actual["127.0.0.1"])
        assertEquals("false", actual["fsandroid.kugou.com"])
        assertFalse(actual.containsKey("kugou.com"))
        assertFalse(actual.values.contains("true"))
    }
}
