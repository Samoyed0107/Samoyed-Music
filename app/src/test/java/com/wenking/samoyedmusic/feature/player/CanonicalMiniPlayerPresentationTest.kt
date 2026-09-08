package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalMiniPlayerPresentationTest {
    @Test
    fun emptyRootState_usesFrozenCopyWithoutCreatingFakeSong() {
        val controller = FakePlayerController(queue = emptyList())

        val presentation = miniPlayerPresentation(controller.state)

        assertNull(controller.state.currentSong)
        assertFalse(presentation.hasCurrentSong)
        assertEquals("暂无播放歌曲", presentation.title)
        assertEquals("选择歌曲开始播放", presentation.secondaryText)
    }

    @Test
    fun emptyMiniPlayer_disablesAllControlsExceptQueue() {
        val controller = FakePlayerController(queue = emptyList())

        val controls = miniPlayerPresentation(controller.state).controls

        assertFalse(controls.previous)
        assertFalse(controls.playPause)
        assertFalse(controls.next)
        assertFalse(controls.repeat)
        assertTrue(controls.queue)
    }

    @Test
    fun repopulatingRootQueue_restoresPopulatedPresentationAutomatically() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 2,
            initiallyPlaying = true,
        )
        controller.clearQueue()
        assertFalse(miniPlayerPresentation(controller.state).hasCurrentSong)

        val restoredQueue = FakeMusicData.songs.take(4)
        controller.playQueue(restoredQueue, startIndex = 1)
        val presentation = miniPlayerPresentation(controller.state)

        assertSame(restoredQueue[1], controller.state.currentSong)
        assertTrue(presentation.hasCurrentSong)
        assertEquals(restoredQueue[1].title, presentation.title)
        assertEquals(restoredQueue[1].artist, presentation.secondaryText)
        assertTrue(presentation.controls.previous)
        assertTrue(presentation.controls.playPause)
        assertTrue(presentation.controls.next)
        assertTrue(presentation.controls.repeat)
        assertTrue(presentation.controls.queue)
    }
}
