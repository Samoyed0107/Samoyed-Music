package com.wenking.samoyedmusic.feature.video

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.navigation.remoteVideoActivityLifecycleObserver
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteVideoRootContractTest {
    private val videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "17737761")
    private val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "951234")

    @Test
    fun canonicalRouteRequestAcceptsOnlyKugouVideoAndOptionalKugouSong() {
        val parsed = parseRemoteVideoRouteRequest(videoRef.canonicalId(), songRef.canonicalId())
        assertEquals(videoRef, parsed?.videoRef)
        assertEquals(songRef, parsed?.relationSongRef)

        assertNull(parseRemoteVideoRouteRequest(songRef.canonicalId(), null))
        assertNull(parseRemoteVideoRouteRequest("not-canonical", null))
        assertNull(parseRemoteVideoRouteRequest(videoRef.canonicalId(), videoRef.canonicalId()))
    }

    @Test
    fun liteRemoteRouteIsExplicitAndStandardRouteRemainsUnchanged() {
        assertEquals(
            "video/remote/${videoRef.canonicalId()}",
            AppDestination.RemoteVideoGraph.routeFor(videoRef.canonicalId()),
        )
        assertEquals(
            "video/remote/${videoRef.canonicalId()}?playbackMode=lite",
            AppDestination.RemoteVideoGraph.liteRouteFor(videoRef.canonicalId()),
        )
        assertEquals(
            "video/remote/${videoRef.canonicalId()}?relationSongRef=${songRef.canonicalId()}&playbackMode=lite",
            AppDestination.RemoteVideoGraph.liteRouteFor(videoRef.canonicalId(), songRef.canonicalId()),
        )
    }

    @Test
    fun missingLiteNavigationHandoffSourceRepositoryFailsClosed() = runBlocking {
        val result = failClosedLiteVideoSourceRepository().resolve(
            VideoRendition(
                videoRef = videoRef,
                providerFamily = RemoteCatalogProvider.Kugou,
                codecFamily = "AVC_H264",
                providerHash = "3B1F32C55F9774501794213C09168A18",
                containerFamily = "mp4",
            ),
        )
        assertTrue(result is VideoSourceResolutionResult.Failure)
        assertEquals(
            VideoSourceResolutionFailure.InvalidResponse,
            (result as VideoSourceResolutionResult.Failure).reason,
        )
    }

    @Test
    fun missingRelationHintFailsClosedWithoutProviderRequest() = runBlocking {
        var calls = 0
        val request = requireNotNull(parseRemoteVideoRouteRequest(videoRef.canonicalId(), null))
        val result = resolveRemoteVideoEntry(
            request = request,
            repository = VideoRelationRepository {
                calls += 1
                error("provider must not be called without relation Song context")
            },
        )
        assertTrue(result is RemoteVideoEntryResolution.Unavailable)
        assertEquals(0, calls)
    }

    @Test
    fun exactRequestedVideoWinsEvenWhenWrongMvIsFirst() = runBlocking {
        val wrongVideoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "wrong-first")
        val targetVideo = Video(videoRef, "Target MV", 120_000L)
        val targetRendition = VideoRendition(
            videoRef = videoRef,
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerHash = "ABCDEF0123456789ABCDEF0123456789",
        )
        val batch = VideoRelationBatch(
            relationsBySong = mapOf(
                songRef to listOf(
                    SongVideoRelation(songRef, wrongVideoRef, providerOrder = 0),
                    SongVideoRelation(songRef, videoRef, providerOrder = 1),
                ),
            ),
            renditionsByVideo = mapOf(videoRef to listOf(targetRendition)),
            videosByRef = mapOf(videoRef to targetVideo),
        )
        val request = requireNotNull(parseRemoteVideoRouteRequest(videoRef.canonicalId(), songRef.canonicalId()))

        val result = resolveRemoteVideoEntry(request, VideoRelationRepository { RemoteDataResult.Success(batch) })

        val ready = result as RemoteVideoEntryResolution.Ready
        assertEquals(videoRef, ready.video.remoteRef)
        assertEquals(listOf(targetRendition), ready.renditions)
    }

    @Test
    fun remoteNavigationAndLegacyFakeRoutesStaySeparated() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        assertTrue(nav.contains("FakeEntityDetailCatalog.video"))
        assertTrue(nav.contains("RemoteVideoGraph"))
        assertTrue(nav.contains("VideoPlaybackSessionOwner"))
        assertTrue(nav.contains("defaultVideoRelationRepository"))
    }

    @Test
    fun activityLifecyclePolicyHandlesOnlyStartAndStop() {
        var suspends = 0
        var resumes = 0
        val lifecycleOwner = object : LifecycleOwner {
            override val lifecycle: Lifecycle
                get() = error("The observer must react only to the delivered Activity event.")
        }
        val observer = remoteVideoActivityLifecycleObserver(
            onStop = { suspends += 1 },
            onStart = { resumes += 1 },
        )

        observer.onStateChanged(lifecycleOwner, Lifecycle.Event.ON_PAUSE)
        assertEquals(0, suspends)
        assertEquals(0, resumes)

        observer.onStateChanged(lifecycleOwner, Lifecycle.Event.ON_STOP)
        assertEquals(1, suspends)
        assertEquals(0, resumes)

        observer.onStateChanged(lifecycleOwner, Lifecycle.Event.ON_START)
        observer.onStateChanged(lifecycleOwner, Lifecycle.Event.ON_RESUME)
        assertEquals(1, suspends)
        assertEquals(1, resumes)
    }

    @Test
    fun remoteGraphBindsHostingActivityLifecycleToGraphScopedOwner() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        assertTrue(nav.contains("RemoteVideoActivityStopPolicy(videoOwner)"))
        assertTrue(nav.contains("onStop = owner::suspendForLifecycle"))
        assertTrue(nav.contains("onStart = owner::resumeFromLifecycle"))
        assertTrue(nav.contains("activity.lifecycle.addObserver(observer)"))
        assertTrue(nav.contains("activity.lifecycle.removeObserver(observer)"))
        val policy = nav.substringAfter("private fun RemoteVideoActivityStopPolicy")
            .substringBefore("private fun Context.findActivity")
        assertTrue(policy.contains("as? LifecycleOwner"))
        assertTrue(!policy.contains(" as LifecycleOwner"))
        assertEquals(1, policy.split("activity.lifecycle.addObserver(observer)").size - 1)
        assertEquals(1, policy.split("activity.lifecycle.removeObserver(observer)").size - 1)
        assertTrue(!policy.contains("entry.lifecycle"))
    }
}
