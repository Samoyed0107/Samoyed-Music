package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.favorite.FakeFavoritesData
import com.wenking.samoyedmusic.feature.localmusic.FakeLocalDownloadData
import com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack
import com.wenking.samoyedmusic.feature.recent.FakeRecentPlaybackData
import com.wenking.samoyedmusic.feature.player.FakeFavoriteUiState
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.*
import org.junit.Test

class VideoPlaybackStateTest {
    @Test
    fun videoProgressFormatsElapsedPositionWithPlaybackFormatter() {
        val screens = java.io.File(
            "src/main/java/com/wenking/samoyedmusic/feature/entitydetail/VideoPlaybackScreens.kt",
        ).readText()

        assertTrue(screens.contains("formatVideoPlaybackTime(state.positionMs)"))
        assertFalse(screens.contains("formatLibraryDuration(state.positionMs)"))
    }

    @Test
    fun singleToFullscreenPreparation_keepsSameIdentityAndPlaybackState() {
        val video = requireNotNull(FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL))
        val controller = FakeVideoPlaybackController()
        controller.prepare(video)
        controller.togglePlayPause()
        controller.seekTo(41_000L)
        val singleState = controller.state

        controller.prepare(video)

        assertEquals(video.id, controller.state.videoId)
        assertEquals(video.durationMs, controller.state.durationMs)
        assertEquals(41_000L, controller.state.positionMs)
        assertEquals(singleState, controller.state)
    }

    @Test
    fun manualSeek_updatesImmediatelyAndClampsToPreparedVideoDuration() {
        val video = requireNotNull(FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL))
        val controller = FakeVideoPlaybackController()
        controller.prepare(video)

        controller.seekTo(17_500L)
        assertEquals(17_500L, controller.state.positionMs)
        controller.seekTo(-1L)
        assertEquals(0L, controller.state.positionMs)
        controller.seekTo(video.durationMs + 1L)
        assertEquals(video.durationMs, controller.state.positionMs)

        val screens = java.io.File(
            "src/main/java/com/wenking/samoyedmusic/feature/entitydetail/VideoPlaybackScreens.kt",
        ).readText()
        assertTrue(screens.contains("Slider("))
        assertEquals(2, Regex("onSeek = controller::seekTo").findAll(screens).count())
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

    @Test
    fun videoQualityCapabilityIsOwnedByTheSharedVideoController() {
        val video = requireNotNull(FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL))
        val controller = FakeVideoPlaybackController()

        controller.prepare(video)
        assertEquals(video.availableQualities, controller.state.availableQualities)
        assertEquals(VideoQuality.P2K, controller.state.selectedQuality)
        controller.selectQuality(VideoQuality.P720)
        val nonFullscreenState = controller.state

        controller.prepare(video)
        assertEquals(nonFullscreenState, controller.state)
        assertEquals(VideoQuality.P720, controller.state.selectedQuality)
    }

    @Test
    fun videoQualityAffordanceModeIsTruthfulForZeroOneAndMultipleOptions() {
        assertEquals(VideoQualityControlMode.Hidden, videoQualityControlMode(emptyList()))
        assertEquals(VideoQualityControlMode.Passive, videoQualityControlMode(listOf(VideoQuality.P720)))
        assertEquals(
            VideoQualityControlMode.Selectable,
            videoQualityControlMode(listOf(VideoQuality.P720, VideoQuality.P1080)),
        )
        assertEquals(
            VideoQuality.P1080,
            videoQualityPickerContract(
                listOf(VideoQuality.P720, VideoQuality.P1080),
                VideoQuality.P1080,
            ).selectedQuality,
        )
    }

    @Test
    fun qualitySelectionIsRememberedPerVideoAndAudioQualityRemainsIndependent() {
        val first = requireNotNull(FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL))
        val second = FakeRecentPlaybackData.videoEntries.first { it.availableQualities.size == 1 }
        val controller = FakeVideoPlaybackController()
        val audio = FakePlayerController(FakeMusicData.songs)
        val audioBefore = audio.state

        controller.prepare(first)
        controller.selectQuality(VideoQuality.P720)
        controller.prepare(second)
        assertEquals(second.defaultQuality, controller.state.selectedQuality)
        controller.prepare(first)

        assertEquals(VideoQuality.P720, controller.state.selectedQuality)
        assertEquals(VideoQuality.P720, controller.selectedQualityFor(first.id))
        assertEquals(audioBefore, audio.state)
    }

    @Test
    fun songRowMvAndVideoCategoryUseSameInteractiveCanonicalQualityPath() {
        val maple = FakeLocalDownloadData.localTracks
            .filterIsInstance<LocalExternalTrack>()
            .first { it.title == "枫" }
        val mappedSong = requireNotNull(maple.kugouSongMapping)
        val songRowVideo = requireNotNull(FakeEntityDetailCatalog.videoForSong(mappedSong.id))
        val route = AppDestination.VideoPlayback.routeFor(songRowVideo.id)
        val routeVideoId = requireNotNull(AppDestination.VideoPlayback.videoIdFromRoute(route))
        val categoryVideo = requireNotNull(FakeEntityDetailCatalog.video(routeVideoId))

        assertSame(categoryVideo, songRowVideo)
        assertEquals(categoryVideo.availableQualities, songRowVideo.availableQualities)
        assertTrue(songRowVideo.availableQualities.size > 1)
        assertEquals(
            VideoQualityControlMode.Selectable,
            videoQualityPickerContract(songRowVideo.availableQualities, songRowVideo.defaultQuality).mode,
        )

        val controller = FakeVideoPlaybackController()
        controller.prepare(categoryVideo)
        controller.openQualityPicker()
        assertTrue(controller.state.qualityPickerVisible)
        controller.selectQuality(VideoQuality.P720)
        assertFalse(controller.state.qualityPickerVisible)
        assertEquals(VideoQuality.P720, controller.state.selectedQuality)

        // Song-row route and fullscreen route prepare the same canonical ID and cannot reset selection.
        controller.prepare(songRowVideo)
        assertEquals(VideoQuality.P720, controller.state.selectedQuality)
        controller.openQualityPicker()
        controller.selectQuality(VideoQuality.P2K)
        controller.prepare(categoryVideo)
        assertEquals(VideoQuality.P2K, controller.state.selectedQuality)
    }

    @Test
    fun oneQualityCanonicalVideoRemainsPassiveAndCannotOpenPicker() {
        val video = FakeRecentPlaybackData.videoEntries.first { it.availableQualities.size == 1 }
        val controller = FakeVideoPlaybackController()

        controller.prepare(video)
        controller.openQualityPicker()

        assertEquals(VideoQualityControlMode.Passive, videoQualityControlMode(video.availableQualities))
        assertFalse(controller.state.qualityPickerVisible)
        assertEquals(video.availableQualities.single(), controller.state.selectedQuality)
    }

    @Test
    fun humanAcceptanceVideoFixturesExposeRealMultiQualityCapabilities() {
        val maple = FakeLocalDownloadData.localTracks
            .filterIsInstance<LocalExternalTrack>()
            .first { it.title == "枫" }
        val mapleVideo = requireNotNull(
            FakeEntityDetailCatalog.videoForSong(requireNotNull(maple.kugouSongMapping).id),
        )
        val wontCry = FakeFavoritesData.videos.first { it.title == "说好不哭" }

        assertTrue(mapleVideo.availableQualities.size > 1)
        assertTrue(wontCry.availableQualities.size > 1)
        assertSame(wontCry, FakeEntityDetailCatalog.video(wontCry.id))
    }
}
