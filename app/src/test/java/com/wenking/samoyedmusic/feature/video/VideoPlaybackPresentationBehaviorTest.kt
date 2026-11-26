package com.wenking.samoyedmusic.feature.video

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp")
class VideoPlaybackPresentationBehaviorTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun timelineDragStateShieldsDisplayedThumb_thenReturnsToOwnerTruth() {
        val drag = VideoPlaybackTimelineDragState()

        assertEquals(10_000L, drag.displayedPosition(ownerPositionMs = 10_000L))
        drag.onDragValue(60_000L)
        assertEquals(60_000L, drag.displayedPosition(ownerPositionMs = 10_000L))
        assertEquals(60_000L, drag.displayedPosition(ownerPositionMs = 35_000L))

        drag.finishDrag()
        assertEquals(35_000L, drag.displayedPosition(ownerPositionMs = 35_000L))
    }

    @Test
    fun playingIntentIsTheOnlyAutoHideAuthority_andTimelineInteractionShieldsTimer() {
        assertTrue(shouldAutoHideVideoControls(VideoPlaybackPhase.Playing, userPlayIntent = true))
        assertFalse(shouldAutoHideVideoControls(VideoPlaybackPhase.Playing, userPlayIntent = false))
        assertFalse(shouldAutoHideVideoControls(VideoPlaybackPhase.Paused, userPlayIntent = true))
        assertFalse(shouldAutoHideVideoControls(VideoPlaybackPhase.Buffering, userPlayIntent = true))

        assertTrue(
            shouldRunVideoControlsAutoHideTimer(
                phase = VideoPlaybackPhase.Playing,
                userPlayIntent = true,
                controlsVisible = true,
                timelineInteractionActive = false,
            ),
        )
        assertFalse(
            shouldRunVideoControlsAutoHideTimer(
                phase = VideoPlaybackPhase.Playing,
                userPlayIntent = true,
                controlsVisible = true,
                timelineInteractionActive = true,
            ),
        )
    }

    @Test
    fun visibilityStateBareTapNeverNeedsPlaybackDomainModels() {
        val visibility = VideoPlaybackControlsVisibilityState()

        visibility.onBareFrameTap(VideoPlaybackPhase.Playing, userPlayIntent = true)
        assertFalse(visibility.controlsVisible)
        visibility.onBareFrameTap(VideoPlaybackPhase.Playing, userPlayIntent = true)
        assertTrue(visibility.controlsVisible)

        visibility.onBareFrameTap(VideoPlaybackPhase.Paused, userPlayIntent = false)
        assertTrue(visibility.controlsVisible)
        visibility.onTimelineInteractionActiveChanged(true)
        visibility.onBareFrameTap(VideoPlaybackPhase.Playing, userPlayIntent = true)
        assertTrue(visibility.controlsVisible)
    }

    @Test
    fun neutralTransportEnablementAndTimeFormattingAreExplicit() {
        assertTrue(
            videoPlaybackTransportEnabled(
                prepared = true,
                hasFailure = false,
                phase = VideoPlaybackPhase.Paused,
            ),
        )
        assertFalse(
            videoPlaybackTransportEnabled(
                prepared = true,
                hasFailure = false,
                phase = VideoPlaybackPhase.Ended,
            ),
        )
        assertFalse(
            videoPlaybackTransportEnabled(
                prepared = false,
                hasFailure = false,
                phase = VideoPlaybackPhase.Ready,
            ),
        )
        assertEquals("0:00", formatVideoPlaybackTime(0L))
        assertEquals("2:03", formatVideoPlaybackTime(123_000L))
    }

    @Test
    fun sliderPointerDragSeeksWithoutBareFrameToggle_andRestartsInactivity() {
        var seekTarget: Long? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            VideoPlaybackFramePresentation(
                positionMs = 30_000L,
                durationMs = 120_000L,
                phase = VideoPlaybackPhase.Playing,
                userPlayIntent = true,
                transportEnabled = true,
                aspectRatio = VIDEO_PLAYBACK_DEFAULT_ASPECT_RATIO,
                showTransport = true,
                onPlay = {},
                onPause = {},
                onSeek = { seekTarget = it },
                onFullscreen = {},
                surface = { surfaceModifier -> Box(surfaceModifier) },
                modifier = Modifier.fillMaxSize(),
            )
        }

        val playbackArea = composeRule.onNodeWithContentDescription("视频播放区域")
        val playbackBounds = playbackArea.fetchSemanticsNode().boundsInRoot
        val barePoint = Offset(playbackBounds.width * 0.18f, playbackBounds.height * 0.35f)
        composeRule.onNodeWithContentDescription("暂停视频").assertExists()
        playbackArea.performTouchInput { click(barePoint) }
        settleComposeFrame()
        composeRule.mainClock.advanceTimeBy(160L) // Wait for the 115ms exit fade and one Compose frame
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        playbackArea.performTouchInput { click(barePoint) }
        settleComposeFrame()
        composeRule.onNodeWithContentDescription("暂停视频").assertExists()

        val slider = composeRule.onNodeWithContentDescription("视频播放进度")
        val sliderBounds = slider.fetchSemanticsNode().boundsInRoot
        val dragY = sliderBounds.height * 0.5f
        slider.performTouchInput {
            down(Offset(sliderBounds.width * 0.25f, dragY))
            moveTo(Offset(sliderBounds.width * 0.50f, dragY))
            moveTo(Offset(sliderBounds.width * 0.75f, dragY))
            up()
        }
        settleComposeFrame()

        composeRule.runOnIdle {
            val changedSeekTarget = requireNotNull(seekTarget)
            assertTrue(changedSeekTarget > 30_000L)
        }
        composeRule.onNodeWithContentDescription("暂停视频").assertExists()

        composeRule.mainClock.advanceTimeBy(2_700L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("暂停视频").assertExists()
        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(160L) // Wait for the 115ms exit fade and one Compose frame
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
    }

    private fun settleComposeFrame() {
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
    }
}
