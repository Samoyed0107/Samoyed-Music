package com.wenking.samoyedmusic.feature.video.download

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadProductArchitectureTest {
    @Test
    fun productionDownloadControlUsesOneGraphScopedOwnerAndAcceptedAuthorities() {
        val ownerFile = File("src/main/java/com/wenking/samoyedmusic/feature/video/download/VideoDownloadProductOwner.kt")
        assertTrue("R3 product owner must exist", ownerFile.isFile)
        val owner = ownerFile.readText()
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val screens = File("src/main/java/com/wenking/samoyedmusic/feature/video/RealVideoPlaybackScreens.kt").readText()

        assertTrue(owner.contains("class VideoDownloadProductOwner"))
        assertTrue(owner.contains("renditionCandidatesFor(videoRef)"))
        assertTrue(owner.contains("VideoDownloadRenditionOptions.project"))
        assertFalse(owner.contains("availableRenditions"))
        assertFalse(owner.contains(".renditionsFor("))
        assertTrue(owner.contains("scheduler.schedule(operationId)"))
        assertTrue(owner.contains("scheduler.scheduleResume(operationId)"))
        assertTrue(owner.contains("cancellationHost.cancel(operationId)"))
        assertFalse(owner.contains("executionController.resume"))

        assertTrue(nav.contains("VideoDownloadProductOwner"))
        assertEquals(
            2,
            Regex("val downloadOwner: VideoDownloadProductOwner = viewModel\\(\\s*viewModelStoreOwner = parentEntry")
                .findAll(nav)
                .count(),
        )
        assertTrue(nav.contains("ActivityResultContracts.RequestPermission()"))
        assertTrue(nav.contains("android.Manifest.permission.POST_NOTIFICATIONS"))
        assertTrue(nav.contains("videoDownloadNotificationPermissionAttempted by rememberSaveable"))
        assertTrue(nav.contains("tryAutoRequestVideoDownloadNotificationPermission("))
        assertTrue(screens.contains("VideoDownloadProductControls"))
        assertFalse(screens.contains("Redownload"))
        assertFalse(screens.contains("Delete Download"))
        assertFalse(screens.contains("Play offline"))
    }
}
