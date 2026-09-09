package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.FakeMusicData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PlaybackConnectionHolderTest {
    @Test
    fun retainedHolder_constructsControllerOnceAndReusesSameSeam() {
        var constructions = 0
        val holder = PlaybackConnectionHolder(
            controllerFactory = {
                constructions += 1
                FakePlayerController(FakeMusicData.songs)
            },
            releaseController = {},
        )

        val first = holder.playerController
        val second = holder.playerController

        assertEquals(1, constructions)
        assertSame(first, second)
    }

    @Test
    fun retainedHolder_reusePreservesExistingPlaybackState() {
        val holder = PlaybackConnectionHolder(
            controllerFactory = {
                FakePlayerController(
                    queue = FakeMusicData.songs,
                    initialQueueIndex = 2,
                    initialPositionMs = 41_000L,
                    initiallyPlaying = true,
                )
            },
            releaseController = {},
        )
        val controller = holder.playerController
        controller.seekTo(17_000L)

        val reused = holder.playerController

        assertSame(controller, reused)
        assertEquals(17_000L, reused.state.positionMs)
        assertEquals(controller.state.currentOccurrence?.occurrenceId, reused.state.currentOccurrence?.occurrenceId)
    }

    @Test
    fun retainedHolder_closeReleasesOwnedFacadeExactlyOnce() {
        var releases = 0
        val holder = PlaybackConnectionHolder(
            controllerFactory = { FakePlayerController(emptyList()) },
            releaseController = { releases += 1 },
        )

        holder.close()
        holder.close()

        assertEquals(1, releases)
    }
}
