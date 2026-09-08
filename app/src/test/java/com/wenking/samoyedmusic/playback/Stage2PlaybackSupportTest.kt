package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.FakeMusicData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage2PlaybackSupportTest {
    private val songs = FakeMusicData.songs.take(5)
    private val nonSequential = ShuffleOrderGenerator { ids -> ids.take(1) + ids.drop(1).reversed() }

    @Test
    fun deterministicMediaFixtureIsRepositoryLocalAndHasFixedPlaybackContract() {
        assertEquals("asset:///playback/stage2_deterministic_tone.wav", Stage2DeterministicMedia.ASSET_URI)
        assertEquals(1_000L, Stage2DeterministicMedia.EXPECTED_DURATION_MS)
        assertFalse(Stage2DeterministicMedia.ASSET_URI.startsWith("http"))
    }

    @Test
    fun enqueueNextPreservesEveryPreExistingOccurrenceId() {
        val controller = FakePlayerController(songs.take(3))
        val originalIds = controller.state.queueEntries.map(PlaybackQueueEntry::occurrenceId)

        controller.enqueueNextFromSource(
            songs = songs.drop(3).take(2),
            source = PlaybackQueueSource.PrivateMusicCloud,
        )

        val updatedIds = controller.state.queueEntries.map(PlaybackQueueEntry::occurrenceId)
        assertTrue(originalIds.all { it in updatedIds })
        assertEquals(originalIds, updatedIds.filter { it in originalIds })
        assertEquals(2, updatedIds.count { it !in originalIds })
    }

    @Test
    fun shuffleRemovalPreservesCompleteRelativeTraversalOrderOfSurvivors() {
        val controller = FakePlayerController(songs.take(5), shuffleOrderGenerator = nonSequential)
        controller.setPlaybackMode(PlaybackMode.Shuffle)
        val originalTraversal = captureTraversal(controller)
        val removedId = controller.state.queueEntries[2].occurrenceId

        controller.removeQueueItem(2)
        val survivorTraversal = captureTraversal(controller)

        assertEquals(originalTraversal - removedId, survivorTraversal)
        assertEquals(originalTraversal.size - 1, survivorTraversal.size)
        assertTrue(survivorTraversal.none { it == removedId })
    }

    private fun captureTraversal(controller: FakePlayerController): List<PlaybackQueueEntryId> {
        while (controller.state.hasPrevious) controller.playPrevious()
        return buildList {
            add(requireNotNull(controller.state.currentOccurrence).occurrenceId)
            while (controller.state.hasNext) {
                controller.playNext()
                add(requireNotNull(controller.state.currentOccurrence).occurrenceId)
            }
        }
    }
}
