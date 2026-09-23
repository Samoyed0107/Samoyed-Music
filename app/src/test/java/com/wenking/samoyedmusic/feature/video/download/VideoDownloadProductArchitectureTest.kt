package com.wenking.samoyedmusic.feature.video.download

import java.io.File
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
        val singleRouteStart = nav.indexOf("composable(AppDestination.RemoteVideoPlayback.route) { entry ->")
        val fullscreenRouteStart = nav.indexOf("composable(AppDestination.RemoteFullscreenVideoPlayback.route) { entry ->")
        val nextGraphStart = nav.indexOf("startDestination = AppDestination.DownloadedVideoPlayback.route", fullscreenRouteStart)
        assertTrue("Remote Single and Fullscreen must be adjacent children of RemoteVideoGraph", singleRouteStart >= 0 && fullscreenRouteStart > singleRouteStart && nextGraphStart > fullscreenRouteStart)
        val singleRoute = nav.substring(singleRouteStart, fullscreenRouteStart)
        val fullscreenRoute = nav.substring(fullscreenRouteStart, nextGraphStart)
        assertTrue(singleRoute.contains("navController.getBackStackEntry(AppDestination.RemoteVideoGraph.route)"))
        assertTrue(singleRoute.contains("VideoDownloadProductOwner.productionFactory"))
        assertTrue(
            Regex("val downloadOwner: VideoDownloadProductOwner = viewModel\\(\\s*viewModelStoreOwner = parentEntry,\\s*factory = downloadOwnerFactory")
                .containsMatchIn(singleRoute),
        )
        assertTrue(Regex("RemoteSingleVideoPlaybackScreen\\([\\s\\S]*?downloadOwner = downloadOwner,").containsMatchIn(singleRoute))
        assertTrue(fullscreenRoute.contains("navController.getBackStackEntry(AppDestination.RemoteVideoGraph.route)"))
        assertTrue(
            Regex("val videoOwner: VideoPlaybackSessionOwner = viewModel\\(\\s*viewModelStoreOwner = parentEntry,\\s*factory = ownerFactory")
                .containsMatchIn(fullscreenRoute),
        )
        assertTrue(Regex("RemoteFullscreenVideoPlaybackScreen\\(\\s*owner = videoOwner,").containsMatchIn(fullscreenRoute))
        assertFalse(fullscreenRoute.contains("VideoDownloadProductOwner"))
        assertFalse(fullscreenRoute.contains("downloadOwner ="))
        assertTrue(nav.contains("ActivityResultContracts.RequestPermission()"))
        assertTrue(nav.contains("android.Manifest.permission.POST_NOTIFICATIONS"))
        assertTrue(nav.contains("videoDownloadNotificationPermissionAttempted by rememberSaveable"))
        assertTrue(nav.contains("tryAutoRequestVideoDownloadNotificationPermission("))
        assertTrue(screens.contains("RemoteVideoMetadataActions"))
        val remoteSingle = screens.substring(
            screens.indexOf("fun RemoteSingleVideoPlaybackScreen"),
            screens.indexOf("fun RemoteFullscreenVideoPlaybackScreen"),
        )
        assertFalse(remoteSingle.contains("RemoteVideoDownloadStatusSurface("))
        assertTrue(remoteSingle.contains("VideoDownloadRenditionChooser("))
        assertTrue(screens.indexOf("onFavoriteToggle = onFavoriteToggle") < screens.indexOf("downloadLabel = downloadAction.label"))
        assertTrue(screens.indexOf("downloadLabel = downloadAction.label") < screens.indexOf("onShare = onShare"))
        assertTrue(screens.contains("VideoDownloadProductPhase.Downloading"))
        assertTrue(screens.contains("VideoDownloadProductPhase.Paused"))
        assertTrue(screens.contains("VideoDownloadProductPhase.ResumeScheduled"))
        assertTrue(screens.contains("VideoDownloadProductPhase.StartRejected"))
        assertTrue(screens.contains("VideoDownloadProductPhase.ResumeRejected"))
        assertTrue(screens.contains("VideoDownloadProductPhase.Ambiguous"))
        assertTrue(screens.contains("VideoDownloadProductPhase.Downloaded"))
        assertFalse(screens.contains("VideoDownloadProductControls"))
        assertFalse(screens.contains("Redownload"))
        assertFalse(screens.contains("Delete Download"))
        assertFalse(screens.contains("Play offline"))
    }

    @Test
    fun downloadVideosRouteUsesOneSharedGraphManagerAndDurableRepositoryTruth() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val manager = File("src/main/java/com/wenking/samoyedmusic/feature/video/download/library/VideoDownloadLibraryOwner.kt").readText()
        val projector = File("src/main/java/com/wenking/samoyedmusic/feature/video/download/library/VideoDownloadAssetInspector.kt").readText()
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalDownloadScreen.kt").readText()
        val route = nav.substring(
            nav.indexOf("composable(AppDestination.LocalDownload.route)"),
            nav.indexOf("composable(AppDestination.Login.route)"),
        )

        assertTrue(route.contains("val videoDownloadGraph = remember(context.applicationContext)"))
        assertTrue(route.contains("ProductionVideoDownloadGraph.get(context.applicationContext)"))
        assertTrue(route.contains("videoDownloadGraph.repository"))
        assertTrue(route.contains("ProductionVideoDownloadLibraryCommands(videoDownloadGraph)"))
        assertTrue(route.contains("downloadedVideoLibraryOwner.startVisibleRefresh("))
        assertTrue(route.contains("downloadedVideoLibraryOwner.stopVisibleRefresh()"))
        assertFalse(route.contains("VideoDownloadProductOwner("))
        assertTrue(manager.contains("graph.executionAuthority.pause(operationId, nowEpochMillis)"))
        assertTrue(manager.contains("graph.scheduler.scheduleResume(operationId)"))
        assertTrue(manager.contains("graph.cancellationHost.cancel(operationId)"))
        assertTrue(projector.contains("state.activeAttemptsById.values"))
        assertTrue(projector.contains("state.completedById.values"))
        assertFalse(screen.contains("VideoDownloadProductOwner("))
        assertFalse(manager.contains("WorkManager"))
        assertFalse(manager.contains("JobScheduler"))
    }
}
