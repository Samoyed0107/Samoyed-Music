package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoPlaybackPreparedSourceTest {
    @Test
    fun downloadedPlanUsesStableOperationMediaIdExactContentUriAndLocalContentDatasource() {
        val source = downloadedSource(mimeType = "video/webm")
        val generation = VideoPlaybackMediaGeneration(7L, source.videoRef)

        val plan = buildVideoPlaybackMediaSourcePlan(source, generation)

        assertEquals(VideoPlaybackDataSourceKind.LocalContent, plan.dataSourceKind)
        assertEquals(source.operationId.value, plan.mediaItem.mediaId)
        assertEquals(source.contentUri, plan.mediaItem.localConfiguration?.uri.toString())
        assertEquals("video/webm", plan.mediaItem.localConfiguration?.mimeType)
        assertEquals(generation, plan.mediaItem.localConfiguration?.tag)
        assertTrue(plan.remoteSource == null)
    }

    @Test
    fun downloadedPlanDoesNotFabricateMimeWhenInspectorHasNone() {
        val source = downloadedSource(mimeType = null)
        val plan = buildVideoPlaybackMediaSourcePlan(
            source,
            VideoPlaybackMediaGeneration(8L, source.videoRef),
        )

        assertNull(plan.mediaItem.localConfiguration?.mimeType)
        assertEquals(VideoPlaybackDataSourceKind.LocalContent, plan.dataSourceKind)
    }

    private fun downloadedSource(mimeType: String?): VideoPlaybackPreparedSource.Downloaded {
        val videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "offline-plan")
        val operationId = VideoDownloadOperationId("vdo_7777777777777777")
        return VideoPlaybackPreparedSource.Downloaded(
            operationId = operationId,
            videoRef = videoRef,
            contentUri = "content://media/external_primary/video/media/77",
            mimeType = mimeType,
            presentation = DownloadedVideoPlaybackPresentation(
                operationId = operationId,
                videoRef = videoRef,
                title = "Offline plan",
                durationMs = 77_000L,
                rendition = VideoDownloadRenditionIdentity(
                    providerFamily = RemoteCatalogProvider.Kugou,
                    codecFamily = "AVC_H264",
                    providerTier = "hd",
                    width = 1280,
                    height = 720,
                    bitrate = null,
                    declaredFileSize = 77L,
                    providerHash = "HASH77",
                    containerFamily = null,
                ),
            ),
        )
    }
}
