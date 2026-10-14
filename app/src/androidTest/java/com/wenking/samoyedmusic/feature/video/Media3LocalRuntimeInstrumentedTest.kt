package com.wenking.samoyedmusic.feature.video

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wenking.samoyedmusic.feature.video.Media3LocalRuntimeTestActivity.Companion.A_OPERATION
import com.wenking.samoyedmusic.feature.video.Media3LocalRuntimeTestActivity.Companion.B_OPERATION
import com.wenking.samoyedmusic.feature.video.Media3LocalRuntimeTestActivity.Companion.MISSING_OPERATION
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Media3LocalRuntimeInstrumentedTest {
    @Before
    fun resetProbe() {
        Media3LocalRuntimeProbeRegistry.reset()
    }

    @Test
    fun sharedMedia3LocalRuntimeCoversDecodeLifecycleReplacementEosErrorAndDisposal() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LocalH264Mp4FixtureGenerator.generate(
            context = context,
            name = "a",
            width = 320,
            height = 240,
            durationMs = 3_500L,
        )
        LocalH264Mp4FixtureGenerator.generate(
            context = context,
            name = "b",
            width = 160,
            height = 120,
            durationMs = 1_800L,
        )
        val scenario = ActivityScenario.launch(Media3LocalRuntimeTestActivity::class.java)
        val ownerRef = AtomicReference<VideoPlaybackSessionOwner>()
        scenario.onActivity { ownerRef.set(it.owner) }
        try {
            // Do blocking MediaExtractor I/O on the instrumentation thread, never the Activity main thread.
            inspectFixture(
                context,
                name = "a",
                expectedMime = "video/avc",
                expectedWidth = 320,
                expectedHeight = 240,
            )
            inspectFixture(
                context,
                name = "b",
                expectedMime = "video/avc",
                expectedWidth = 160,
                expectedHeight = 120,
            )
            scenario.onActivity { activity ->
                activity.owner.openDownloaded(
                    DownloadedVideoPlaybackRequest(A_OPERATION),
                    autoPlay = true,
                )
            }

            waitUntil("first decoded/rendered frame for fixture A") {
                Media3LocalRuntimeProbeRegistry.firstFrameGenerations.isNotEmpty() &&
                    ownerRef.get().state.phase == VideoPlaybackPhase.Playing
            }
            waitUntil("position advancement") { ownerRef.get().state.positionMs >= 500L }
            assertEquals(1, Media3LocalRuntimeProbeRegistry.engineCreateCount.get())
            assertEquals(1, Media3LocalRuntimeProbeRegistry.prepareCount.get())
            Log.i(
                MEDIA3_LOCAL_RUNTIME_LOG_TAG,
                "ASSERT_A_PLAYING position=${ownerRef.get().state.positionMs}",
            )

            scenario.onActivity { it.owner.pause() }
            waitUntil("pause") { ownerRef.get().state.phase == VideoPlaybackPhase.Paused }
            val pausedPosition = ownerRef.get().state.positionMs
            Thread.sleep(250)
            assertTrue(kotlin.math.abs(ownerRef.get().state.positionMs - pausedPosition) < 250L)

            scenario.onActivity { it.owner.play() }
            waitUntil("resume") {
                ownerRef.get().state.phase == VideoPlaybackPhase.Playing &&
                    ownerRef.get().state.positionMs > pausedPosition
            }

            scenario.onActivity { it.owner.enterFullscreen() }
            val beforeRecreate = ownerRef.get().state
            assertEquals(VideoPresentation.Fullscreen, beforeRecreate.presentation)
            scenario.recreate()
            waitUntil("Activity recreation resumes same owner/player") {
                val current = ownerRef.get().state
                Media3LocalRuntimeProbeRegistry.engineCreateCount.get() == 1 &&
                    Media3LocalRuntimeProbeRegistry.detachCount.get() >= 1 &&
                    Media3LocalRuntimeProbeRegistry.attachCount.get() >= 2 &&
                    current.presentation == VideoPresentation.Fullscreen &&
                    current.positionMs >= beforeRecreate.positionMs
            }
            Log.i(
                MEDIA3_LOCAL_RUNTIME_LOG_TAG,
                "ASSERT_RECREATE_SAME_ENGINE position=${ownerRef.get().state.positionMs}",
            )

            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitUntil("fullscreen back navigation returns to Single") {
                ownerRef.get().state.presentation == VideoPresentation.Single
            }

            scenario.onActivity {
                it.owner.openDownloaded(
                    DownloadedVideoPlaybackRequest(B_OPERATION),
                    autoPlay = true,
                )
            }
            waitUntil("replacement fixture B first frame") {
                ownerRef.get().state.downloadedOperationId == B_OPERATION &&
                    Media3LocalRuntimeProbeRegistry.prepareCount.get() >= 2 &&
                    Media3LocalRuntimeProbeRegistry.firstFrameGenerations.size >= 2
            }
            val replacementGeneration =
                Media3LocalRuntimeProbeRegistry.preparedGenerations.last().sequence
            Media3LocalRuntimeProbeRegistry.emitOldestPreparedGenerationAsStaleCallback(5_999L)
            Thread.sleep(100)
            assertEquals(B_OPERATION, ownerRef.get().state.downloadedOperationId)
            assertEquals(
                replacementGeneration,
                Media3LocalRuntimeProbeRegistry.preparedGenerations.last().sequence,
            )
            assertFalse(ownerRef.get().state.positionMs == 5_999L)
            Log.i(
                MEDIA3_LOCAL_RUNTIME_LOG_TAG,
                "ASSERT_STALE_REJECTED activeGeneration=$replacementGeneration",
            )

            waitUntil("fixture B EOS", timeoutMs = 6_000L) {
                ownerRef.get().state.phase == VideoPlaybackPhase.Ended
            }

            scenario.onActivity {
                it.owner.openDownloaded(
                    DownloadedVideoPlaybackRequest(MISSING_OPERATION),
                    autoPlay = true,
                )
            }
            waitUntil("local missing-source player error callback") {
                Media3LocalRuntimeProbeRegistry.playerErrorCount.get() >= 1
            }
            val observedFailure = AtomicReference<VideoPlaybackFailure?>()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                observedFailure.set(ownerRef.get().state.failure)
                ownerRef.get().leaveVideoRouteFamily()
                assertEquals(VideoPlaybackPhase.Idle, ownerRef.get().state.phase)
                Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "ROUTE_FAMILY_LEFT")
            }
            assertTrue(observedFailure.get() is VideoPlaybackFailure.Downloaded)
            assertTrue(Media3LocalRuntimeProbeRegistry.clearCount.get() >= 1)
            scenario.close()
            waitUntil("owner disposal releases Media3 engine") {
                Media3LocalRuntimeProbeRegistry.releaseCount.get() == 1
            }
            assertEquals(1, Media3LocalRuntimeProbeRegistry.engineCreateCount.get())
            Log.i(MEDIA3_LOCAL_RUNTIME_LOG_TAG, "ASSERT_DISPOSED")
        } finally {
            scenario.close()
        }
    }

    private fun inspectFixture(
        context: Context,
        name: String,
        expectedMime: String,
        expectedWidth: Int,
        expectedHeight: Int,
    ) {
        val uri = Uri.parse(
            "content://${context.packageName}.media3.localruntime/$name",
        )
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val videoFormat = (0 until extractor.trackCount)
                .map(extractor::getTrackFormat)
                .first { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            val mime = videoFormat.getString(MediaFormat.KEY_MIME)
            val width = videoFormat.getInteger(MediaFormat.KEY_WIDTH)
            val height = videoFormat.getInteger(MediaFormat.KEY_HEIGHT)
            val durationUs = videoFormat.getLong(MediaFormat.KEY_DURATION)
            assertEquals(expectedMime, mime)
            assertEquals(expectedWidth, width)
            assertEquals(expectedHeight, height)
            assertTrue(durationUs > 1_000_000L)
            Log.i(
                MEDIA3_LOCAL_RUNTIME_LOG_TAG,
                "FIXTURE name=$name container=mp4 codec=$mime durationUs=$durationUs " +
                    "dimensions=${width}x$height provenance=task-generated-on-device",
            )
        } finally {
            extractor.release()
        }
    }

    private fun state(
        scenario: ActivityScenario<Media3LocalRuntimeTestActivity>,
    ): VideoPlaybackSessionState {
        val ref = AtomicReference<VideoPlaybackSessionState>()
        scenario.onActivity { ref.set(it.owner.state) }
        return ref.get()
    }

    private fun waitUntil(
        label: String,
        timeoutMs: Long = 5_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out waiting for $label")
    }
}
