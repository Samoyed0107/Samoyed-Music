package com.kugouconcept.pad.feature.entitydetail

import com.kugouconcept.pad.core.model.FakeMusicData
import com.kugouconcept.pad.feature.favorite.FakeFavoritesData
import com.kugouconcept.pad.feature.player.FakeFavoriteUiState
import com.kugouconcept.pad.playback.FakePlayerController
import org.junit.Assert.*
import org.junit.Test

class VideoPlaybackStateTest {
    @Test
    fun singleToFullscreenPreparation_keepsSameIdentityAndPlaybackState() {
        val video = requireNotNull(FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL))
        val controller = FakeVideoPlaybackController()
        controller.prepare(video)
        controller.togglePlayPause()
        val singleState = controller.state

        controller.prepare(video)

        assertEquals(video.id, controller.state.videoId)
        assertEquals(singleState, controller.state)
    }

    @Test
    fun videoController_hasNoFeedPreviousOrNextSemantics() {
        val methodNames = FakeVideoPlaybackController::class.java.declaredMethods.map { it.name }
        assertFalse(methodNames.any { it.contains("previous", ignoreCase = true) })
        assertFalse(methodNames.any { it.contains("next", ignoreCase = true) })
        assertFalse(methodNames.any { it.contains("queue", ignoreCase = true) })
        assertFalse(methodNames.any { it.contains("favorite", ignoreCase = true) })
    }

    @Test
    fun playbackAndFullscreenOverlayState_areLocalAndDeterministic() {
        val video = requireNotNull(FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL))
        val controller = FakeVideoPlaybackController()
        controller.prepare(video)
        assertTrue(controller.state.isPlaying)
        controller.togglePlayPause()
        assertFalse(controller.state.isPlaying)
        controller.hideControls()
        assertFalse(controller.state.controlsVisible)
        controller.showControls()
        assertTrue(controller.state.controlsVisible)
    }

    @Test
    fun videoPlaybackAndFullscreenStateNeverMutateTheAudioQueue() {
        val audio = FakePlayerController(FakeMusicData.songs, initialQueueIndex = 1, initialPositionMs = 44_000L, initiallyPlaying = true)
        val audioBefore = audio.state
        val video = requireNotNull(FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL))
        val videoController = FakeVideoPlaybackController()
        val favorites = FakeFavoriteUiState(initialFavoriteVideos = FakeFavoritesData.videos)

        videoController.prepare(video)
        videoController.togglePlayPause()
        val videoBeforeFavoriteMutation = videoController.state
        favorites.toggleVideo(video.asFavoriteVideo())
        videoController.prepare(video)

        assertEquals(audioBefore, audio.state)
        assertEquals(videoBeforeFavoriteMutation, videoController.state)
        assertEquals(video.id, videoController.state.videoId)
        assertFalse(videoController.state.isPlaying)
    }
}
