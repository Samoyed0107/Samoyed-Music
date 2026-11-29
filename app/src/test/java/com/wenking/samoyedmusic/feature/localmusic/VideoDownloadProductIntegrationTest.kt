package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.video.parseDownloadedVideoOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import com.wenking.samoyedmusic.feature.video.download.library.DownloadedVideoLibraryItem
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetAvailability
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadCurrentAssetMetadata
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadProductIntegrationTest {
    @Test
    fun availableRowIsPlayableWithoutExposingDebugMetadataInUiPresentation() {
        val item = item(
            operation = "vdo_r43_available_0001",
            availability = VideoDownloadAssetAvailability.Available(metadata(mediaStoreId = 41L)),
        )

        val presentation = downloadedVideoRowPresentation(item)

        assertTrue(presentation.isPlayable)
        assertEquals("02:03", presentation.durationLabel)
        assertEquals("", presentation.metadataLabel)
        assertFalse(presentation.metadataLabel.contains(item.operationId.value))
        assertFalse(presentation.metadataLabel.contains("O1"))
        assertFalse(presentation.metadataLabel.contains("1920×1080"))
        assertFalse(presentation.metadataLabel.contains("AVC_H264"))
        assertFalse(presentation.metadataLabel.contains("mp4"))
        assertNull(presentation.availabilityLabel)
    }

    @Test
    fun sameVideoRefTwoCompletedO1RowsRemainDistinctAndIndependentlyPresentable() {
        val first = item(
            operation = "vdo_r43_same_video_0001",
            availability = VideoDownloadAssetAvailability.Available(metadata(mediaStoreId = 42L)),
        )
        val second = item(
            operation = "vdo_r43_same_video_0002",
            availability = VideoDownloadAssetAvailability.Available(metadata(mediaStoreId = 43L)),
        )

        val presentations = listOf(first, second).map(::downloadedVideoRowPresentation)

        assertTrue(first.videoRef == second.videoRef)
        assertTrue(first.operationId != second.operationId)
        assertNotEquals(
            (first.assetAvailability as VideoDownloadAssetAvailability.Available).metadata.mediaStoreId,
            (second.assetAvailability as VideoDownloadAssetAvailability.Available).metadata.mediaStoreId,
        )
        assertTrue(presentations.all { it.isPlayable && it.availabilityLabel == null })
    }

    @Test
    fun unavailableRowsRemainVisiblePresentationsButAreNeverPlayable() {
        val unavailable = listOf(
            VideoDownloadAssetAvailability.Missing,
            VideoDownloadAssetAvailability.Unreadable(metadata(mediaStoreId = 51L), "denied"),
            VideoDownloadAssetAvailability.Inconsistent("size mismatch"),
            VideoDownloadAssetAvailability.InspectionError("query failed"),
        )

        unavailable.forEachIndexed { index, availability ->
            val presentation = downloadedVideoRowPresentation(
                item("vdo_r43_unavailable_000$index", availability),
            )
            assertFalse(presentation.isPlayable)
            assertTrue(!presentation.availabilityLabel.isNullOrBlank())
        }
    }

    @Test
    fun exactO1RouteRoundTripsAndInvalidOperationIdentityFailsClosed() {
        val operationId = VideoDownloadOperationId("vdo_r43_route_roundtrip_0001")
        val route = AppDestination.DownloadedVideoGraph.routeFor(operationId.value)

        assertEquals(operationId.value, AppDestination.DownloadedVideoGraph.operationIdFromRoute(route))
        assertEquals(operationId, parseDownloadedVideoOperationId(operationId.value))
        assertNull(parseDownloadedVideoOperationId("short"))
        assertNull(AppDestination.DownloadedVideoGraph.operationIdFromRoute("video/downloaded/short"))
    }

    @Test
    fun productSourceWiresSharedManagerActiveRefreshAndDownloadedGraphWithoutRemoteFallback() {
        val screen = source("feature/localmusic/LocalDownloadScreen.kt")
        val nav = source("core/navigation/KcpNavHost.kt")
        val localDownloadRoute = section(
            nav,
            "composable(AppDestination.LocalDownload.route)",
            "composable(AppDestination.Login.route)",
        )
        val downloadedGraph = section(
            nav,
            "startDestination = AppDestination.DownloadedVideoPlayback.route",
            "composable(AppDestination.VideoPlayback.route)",
        )

        assertTrue(screen.contains("VideoDownloadLibraryState.Loading"))
        assertTrue(screen.contains("VideoDownloadLibraryState.Empty"))
        assertTrue(screen.contains("is VideoDownloadLibraryState.Content"))
        assertTrue(screen.contains("items(state.activeRows"))
        assertTrue(screen.contains("is VideoDownloadLibraryState.RepositoryError"))
        assertTrue(screen.contains("items(state.rows.chunked(columns)"))
        assertTrue(screen.contains("if (presentation.isPlayable)"))
        assertTrue(screen.contains("{ onVideoClick(video.operationId) }"))
        assertTrue(screen.contains("downloaded_video_card:\${video.operationId.value}"))
        assertTrue(screen.contains("LaunchedEffect(activeCategory)"))
        assertTrue(screen.contains("onDownloadedVideosVisible()"))
        assertFalse(screen.contains("List<VideoEntity>"))

        assertTrue(localDownloadRoute.contains("VideoDownloadLibraryOwner("))
        assertTrue(localDownloadRoute.contains("RepositoryVideoDownloadLibraryRuntime("))
        assertTrue(localDownloadRoute.contains("ProductionVideoDownloadGraph.get(context.applicationContext)"))
        assertTrue(localDownloadRoute.contains("videoDownloadGraph.repository"))
        assertTrue(localDownloadRoute.contains("ProductionVideoDownloadLibraryCommands(videoDownloadGraph)"))
        assertTrue(localDownloadRoute.contains("MediaStoreVideoDownloadAssetInspector(context.applicationContext)"))
        assertTrue(localDownloadRoute.contains("LaunchedEffect(downloadedVideoLibraryOwner)"))
        assertTrue(localDownloadRoute.contains("Lifecycle.Event.ON_RESUME"))
        assertTrue(localDownloadRoute.contains("Lifecycle.Event.ON_STOP"))
        assertTrue(localDownloadRoute.contains("val downloadedVideoLibraryState = downloadedVideoLibraryOwner.state"))
        assertTrue(localDownloadRoute.contains("downloadedVideoLibraryOwner.startVisibleRefresh("))
        assertTrue(localDownloadRoute.contains("downloadedVideoLibraryOwner.stopVisibleRefresh()"))
        assertTrue(localDownloadRoute.contains("AppDestination.DownloadedVideoGraph.routeFor(operationId.value)"))
        assertFalse(localDownloadRoute.contains("delay("))
        assertFalse(localDownloadRoute.contains("while ("))

        assertTrue(downloadedGraph.contains("startDestination = AppDestination.DownloadedVideoPlayback.route"))
        assertTrue(downloadedGraph.contains("navArgument(AppDestination.DownloadedVideoGraph.operationIdArgument)"))
        assertTrue(downloadedGraph.contains("parseDownloadedVideoOperationId("))
        assertTrue(downloadedGraph.contains("DownloadedSingleVideoPlaybackScreen("))
        assertTrue(downloadedGraph.contains("DownloadedFullscreenVideoPlaybackScreen("))
        assertTrue(downloadedGraph.contains("VideoPlaybackSessionOwner.downloadedProductionFactory("))
        assertTrue(Regex("getBackStackEntry\\(AppDestination\\.DownloadedVideoGraph\\.route\\)").findAll(downloadedGraph).count() == 2)
        assertTrue(Regex("VideoPlaybackSessionOwner\\.downloadedProductionFactory\\(").findAll(downloadedGraph).count() == 2)
        assertFalse(downloadedGraph.contains("defaultVideoRelationRepository"))
        assertFalse(downloadedGraph.contains("VideoDownloadProductOwner"))
        assertFalse(downloadedGraph.contains("RemoteVideoGraph"))
    }

    private fun item(
        operation: String,
        availability: VideoDownloadAssetAvailability,
    ) = DownloadedVideoLibraryItem(
        operationId = VideoDownloadOperationId(operation),
        videoRef = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Video,
            nativeId = "same-video",
        ),
        title = "Downloaded MV",
        durationMs = 123_000L,
        rendition = VideoDownloadRenditionIdentity(
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1920,
            height = 1080,
            bitrate = 2_400_000L,
            declaredFileSize = 12_000_000L,
            providerHash = "provider-hash",
            containerFamily = "mp4",
        ),
        expectedTotalBytes = 12_000_000L,
        publishedAsset = VideoPublishedAsset(
            volumeName = "external_primary",
            mediaStoreId = 41L,
            contentUri = "content://media/external_primary/video/media/41",
            byteSize = 12_000_000L,
        ),
        completedAtEpochMillis = 1_790_000_000_000L,
        assetAvailability = availability,
    )

    private fun metadata(mediaStoreId: Long) = VideoDownloadCurrentAssetMetadata(
        mediaStoreId = mediaStoreId,
        byteSize = 12_000_000L,
        mimeType = "video/mp4",
        displayName = "video-$mediaStoreId.mp4",
    )

    private fun source(relativePath: String): String =
        File("src/main/java/com/wenking/samoyedmusic/$relativePath").readText()

    private fun section(source: String, start: String, end: String): String {
        val startIndex = source.indexOf(start)
        val endIndex = source.indexOf(end, startIndex + start.length)
        require(startIndex >= 0 && endIndex > startIndex) { "section markers missing: $start .. $end" }
        return source.substring(startIndex, endIndex)
    }
}
