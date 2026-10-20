package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.video.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class R45BackendSourceCurrentnessTest {
    @Test fun allFourLiteRolesAndStandardRolesDispatchResolutionAndCurrentnessByDurableBackend() = runBlocking {
        val standard = RecordingSource()
        val lite = RecordingSource()
        val combined = backendVideoDownloadSourceRepository(standard, lite)
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "123")
        for (tier in listOf("sd", "qhd", "hd", "fhd")) {
            val rendition = VideoRendition(ref, ref.provider, providerTier = tier,
                providerHash = "a".repeat(32), containerFamily = "mp4", backend = KugouBackend.LITE)
            assertSame(lite.result, combined.resolve(rendition))
            lite.current = false; standard.current = true
            assertFalse(combined.isCurrentSourceAuthority(rendition))
            lite.current = true; standard.current = false
            assertTrue(combined.isCurrentSourceAuthority(rendition))
            val standardRendition = rendition.copy(backend = KugouBackend.STANDARD)
            assertSame(standard.result, combined.resolve(standardRendition))
            assertFalse(combined.isCurrentSourceAuthority(standardRendition))
            standard.current = true; lite.current = false
            assertTrue(combined.isCurrentSourceAuthority(standardRendition))
        }
        assertEquals(listOf("sd", "qhd", "hd", "fhd"), lite.resolved.map { it.providerTier })
        assertEquals(4, standard.resolved.size)
        assertTrue(lite.resolved.all { it.backend == KugouBackend.LITE })
        assertTrue(standard.resolved.all { it.backend == KugouBackend.STANDARD })
    }

    private class RecordingSource : VideoSourceRepository {
        var current = true
        val result = VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
        val resolved = mutableListOf<VideoRendition>()
        override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult {
            resolved += rendition
            return result
        }
        override fun isCurrentSourceAuthority(rendition: VideoRendition) = current
    }
}
