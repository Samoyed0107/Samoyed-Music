package com.kugouconcept.pad.playback

import com.kugouconcept.pad.core.model.FakeMusicData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakePlayerControllerTest {
    @Test
    fun togglePlayPause_changesPlayingState() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initiallyPlaying = false,
        )

        controller.togglePlayPause()
        assertTrue(controller.state.isPlaying)

        controller.togglePlayPause()
        assertFalse(controller.state.isPlaying)
    }

    @Test
    fun nextAndPrevious_moveWithinQueueAndResetPosition() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialPositionMs = 12_000L,
            initiallyPlaying = true,
        )

        controller.playPrevious()
        assertEquals(FakeMusicData.songs.first(), controller.state.currentSong)
        assertEquals(12_000L, controller.state.currentPositionMs)

        controller.playNext()
        assertEquals(FakeMusicData.songs[1], controller.state.currentSong)
        assertEquals(0L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)

        controller.playPrevious()
        assertEquals(FakeMusicData.songs.first(), controller.state.currentSong)
        assertEquals(0L, controller.state.currentPositionMs)
    }

    @Test
    fun nextStopsAtTheEndOfTheFakeQueue() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = FakeMusicData.songs.lastIndex,
        )

        controller.playNext()

        assertEquals(FakeMusicData.songs.last(), controller.state.currentSong)
        assertFalse(controller.state.hasNext)
    }

    @Test
    fun repeatMode_cyclesBetweenListAndSingleRepeat() {
        val controller = FakePlayerController(queue = FakeMusicData.songs)

        assertEquals(RepeatMode.ListRepeat, controller.state.repeatMode)

        controller.cycleRepeatMode()
        assertEquals(RepeatMode.SingleRepeat, controller.state.repeatMode)

        controller.cycleRepeatMode()
        assertEquals(RepeatMode.ListRepeat, controller.state.repeatMode)
    }
}
