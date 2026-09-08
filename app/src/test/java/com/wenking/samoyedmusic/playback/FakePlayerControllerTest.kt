package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.feature.discover.FakeDiscoverData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
    fun playbackMode_cyclesThroughExactlyThreeUserFacingModes() {
        val controller = FakePlayerController(queue = FakeMusicData.songs)

        assertEquals(
            listOf("顺序播放", "列表随机", "单曲循环"),
            PlaybackMode.entries.map(PlaybackMode::displayLabel),
        )
        assertEquals(PlaybackMode.Sequential, controller.state.playbackMode)

        controller.cyclePlaybackMode()
        assertEquals(PlaybackMode.Shuffle, controller.state.playbackMode)

        controller.cyclePlaybackMode()
        assertEquals(PlaybackMode.SingleRepeat, controller.state.playbackMode)

        controller.cyclePlaybackMode()
        assertEquals(PlaybackMode.Sequential, controller.state.playbackMode)
    }

    @Test
    fun shuffleEnqueueNextUsesStableTraversalAndPreservesEntryProvenance() {
        val remoteSongs = FakeMusicData.songs.take(3)
        val cloudSong = FakeDiscoverData.todaySongs.first()
        val controller = FakePlayerController(
            queue = remoteSongs,
            shuffleOrderGenerator = ShuffleOrderGenerator { ids -> ids.take(1) + ids.drop(1).reversed() },
        )
        controller.enqueueNextFromSource(listOf(cloudSong), PlaybackQueueSource.PrivateMusicCloud)
        val beforeEntries = controller.state.queueEntries

        controller.setPlaybackMode(PlaybackMode.Shuffle)
        controller.playNext()

        assertEquals(1, controller.state.currentQueueIndex)
        assertEquals(beforeEntries, controller.state.queueEntries)
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, controller.state.currentQueueSource)
        controller.playNext()
        assertEquals(3, controller.state.currentQueueIndex)
        assertEquals(PlaybackQueueSource.RemoteCatalog, controller.state.currentQueueSource)
        controller.playNext()
        assertEquals(2, controller.state.currentQueueIndex)
        assertEquals(PlaybackQueueSource.RemoteCatalog, controller.state.currentQueueSource)
        assertFalse(controller.state.hasNext)
    }

    @Test
    fun enqueueNext_keepsDuplicateCanonicalSongsAsDistinctProvenancedQueueEntries() {
        val songA = FakeMusicData.songs.first()
        val controller = FakePlayerController(queue = listOf(songA))

        controller.enqueueNextFromSource(
            songs = listOf(songA),
            source = PlaybackQueueSource.PrivateMusicCloud,
        )

        assertEquals(listOf(songA, songA), controller.state.queue)
        assertEquals(2, controller.state.queue.count { it.id == songA.id })
        assertEquals(
            listOf(
                PlaybackQueueSource.RemoteCatalog,
                PlaybackQueueSource.PrivateMusicCloud,
            ),
            controller.state.queueEntries.map(PlaybackQueueEntry::source),
        )
        assertEquals(listOf(songA, songA), controller.state.queueEntries.map(PlaybackQueueEntry::song))
    }

    @Test
    fun playQueue_replacesQueueStartsTappedSongAndResetsPosition() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialPositionMs = 92_000L,
            initiallyPlaying = false,
        )
        val replacementQueue = FakeDiscoverData.todaySongs

        controller.playQueue(replacementQueue, startIndex = 2)

        assertEquals(replacementQueue, controller.state.queue)
        assertEquals(2, controller.state.currentQueueIndex)
        assertEquals(replacementQueue[2], controller.state.currentSong)
        assertEquals(0L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)

        controller.playPrevious()
        assertEquals(replacementQueue[1], controller.state.currentSong)
        controller.playNext()
        assertEquals(replacementQueue[2], controller.state.currentSong)
    }

    @Test
    fun pureCloudSourcePersistsAcrossNavigationAndNormalQueueReplacementClearsIt() {
        val controller = FakePlayerController(queue = FakeMusicData.songs)
        val cloudQueue = FakeDiscoverData.todaySongs.take(2)

        controller.playQueueFromSource(cloudQueue, 0, PlaybackQueueSource.PrivateMusicCloud)
        controller.playNext()
        controller.playPrevious()

        assertEquals(PlaybackQueueSource.PrivateMusicCloud, controller.state.currentQueueSource)

        controller.playQueue(FakeMusicData.songs.take(2), 0)

        assertEquals(PlaybackQueueSource.RemoteCatalog, controller.state.currentQueueSource)
    }

    @Test
    fun mixedReorderMovesProvenanceWithEachSong() {
        val remoteSongs = FakeMusicData.songs.take(2)
        val cloudSong = FakeDiscoverData.todaySongs.first()
        val controller = FakePlayerController(queue = remoteSongs)
        controller.enqueueNextFromSource(listOf(cloudSong), PlaybackQueueSource.PrivateMusicCloud)

        controller.moveQueueItem(fromIndex = 1, toIndex = 2)

        assertEquals(listOf(remoteSongs[0], remoteSongs[1], cloudSong), controller.state.queue)
        assertEquals(
            listOf(
                PlaybackQueueSource.RemoteCatalog,
                PlaybackQueueSource.RemoteCatalog,
                PlaybackQueueSource.PrivateMusicCloud,
            ),
            controller.state.queueEntries.map(PlaybackQueueEntry::source),
        )
    }

    @Test
    fun mixedRemovalKeepsSurvivingProvenanceAlignedAndUsesNewCurrentEntry() {
        val remoteSongs = FakeMusicData.songs.take(2)
        val cloudSong = FakeDiscoverData.todaySongs.first()
        val controller = FakePlayerController(queue = remoteSongs)
        controller.enqueueNextFromSource(listOf(cloudSong), PlaybackQueueSource.PrivateMusicCloud)

        controller.removeQueueItem(2)
        assertEquals(listOf(remoteSongs[0], cloudSong), controller.state.queue)
        assertEquals(
            listOf(PlaybackQueueSource.RemoteCatalog, PlaybackQueueSource.PrivateMusicCloud),
            controller.state.queueEntries.map(PlaybackQueueEntry::source),
        )

        controller.playNext()
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, controller.state.currentQueueSource)
        controller.removeQueueItem(controller.state.currentQueueIndex)

        assertEquals(listOf(remoteSongs[0]), controller.state.queue)
        assertEquals(PlaybackQueueSource.RemoteCatalog, controller.state.currentQueueSource)
    }

    @Test
    fun clearThenNormalReplacementCannotRetainStaleCloudProvenance() {
        val controller = FakePlayerController(emptyList())
        controller.playQueueFromSource(
            FakeDiscoverData.todaySongs.take(2),
            0,
            PlaybackQueueSource.PrivateMusicCloud,
        )

        controller.clearQueue()
        assertTrue(controller.state.queueEntries.isEmpty())
        assertEquals(PlaybackQueueSource.RemoteCatalog, controller.state.currentQueueSource)

        controller.playQueue(FakeMusicData.songs.take(2), 0)
        assertTrue(controller.state.queueEntries.all { it.source == PlaybackQueueSource.RemoteCatalog })
        assertEquals(PlaybackQueueSource.RemoteCatalog, controller.state.currentQueueSource)
    }

    @Test
    fun playQueue_ignoresEmptyQueueAndClampsInvalidIndices() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 1,
            initialPositionMs = 12_000L,
        )
        val stateBeforeEmptyQueue = controller.state

        controller.playQueue(emptyList(), startIndex = 10)

        assertEquals(stateBeforeEmptyQueue, controller.state)

        val replacementQueue = FakeMusicData.songs.take(3)
        controller.playQueue(replacementQueue, startIndex = -4)
        assertEquals(replacementQueue.first(), controller.state.currentSong)

        controller.playQueue(replacementQueue, startIndex = 99)
        assertEquals(replacementQueue.last(), controller.state.currentSong)
    }

    @Test
    fun enqueueNext_insertsDeterministicallyWithoutInterruptingCurrentPlayback() {
        val queue = FakeMusicData.songs.take(4)
        val additions = FakeDiscoverData.todaySongs.take(2)
        val controller = FakePlayerController(
            queue = queue,
            initialQueueIndex = 1,
            initialPositionMs = 12_000L,
            initiallyPlaying = true,
        )
        val current = controller.state.currentSong

        controller.enqueueNext(additions)

        assertEquals(queue.take(2) + additions + queue.drop(2), controller.state.queue)
        assertSame(current, controller.state.currentSong)
        assertEquals(1, controller.state.currentQueueIndex)
        assertEquals(12_000L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)
    }

    @Test
    fun playQueueIndex_switchesRootPlaybackToTappedIndex() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 0,
            initialPositionMs = 12_000L,
            initiallyPlaying = false,
        )

        controller.playQueueIndex(3)

        assertEquals(3, controller.state.currentQueueIndex)
        assertSame(FakeMusicData.songs[3], controller.state.currentSong)
        assertEquals(0L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun removeBeforeCurrent_preservesCurrentSongIdentityAndPosition() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 3,
            initialPositionMs = 12_000L,
            initiallyPlaying = true,
        )
        val currentSong = controller.state.currentSong

        controller.removeQueueItem(1)

        assertEquals(2, controller.state.currentQueueIndex)
        assertSame(currentSong, controller.state.currentSong)
        assertEquals(12_000L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun removeAfterCurrent_preservesCurrentSongIdentityAndIndex() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 1,
            initialPositionMs = 12_000L,
            initiallyPlaying = true,
        )
        val currentSong = controller.state.currentSong

        controller.removeQueueItem(4)

        assertEquals(1, controller.state.currentQueueIndex)
        assertSame(currentSong, controller.state.currentSong)
        assertEquals(12_000L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun removeCurrent_playsNextAtSameIndexAndResetsPosition() {
        val queue = FakeMusicData.songs.take(5)
        val controller = FakePlayerController(
            queue = queue,
            initialQueueIndex = 2,
            initialPositionMs = 12_000L,
            initiallyPlaying = true,
        )

        controller.removeQueueItem(2)

        assertEquals(queue[3], controller.state.currentSong)
        assertEquals(2, controller.state.currentQueueIndex)
        assertEquals(0L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun removeCurrentAtEnd_fallsBackToPreviousSong() {
        val queue = FakeMusicData.songs.take(3)
        val controller = FakePlayerController(
            queue = queue,
            initialQueueIndex = queue.lastIndex,
            initialPositionMs = 12_000L,
            initiallyPlaying = true,
        )

        controller.removeQueueItem(queue.lastIndex)

        assertEquals(queue[1], controller.state.currentSong)
        assertEquals(1, controller.state.currentQueueIndex)
        assertEquals(0L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun removeFinalRemainingItem_stopsAndProducesSafeEmptyState() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs.take(1),
            initiallyPlaying = true,
        )

        controller.removeQueueItem(0)

        assertTrue(controller.state.queue.isEmpty())
        assertEquals(-1, controller.state.currentQueueIndex)
        assertNull(controller.state.currentSong)
        assertEquals(0L, controller.state.currentPositionMs)
        assertEquals(0L, controller.state.durationMs)
        assertFalse(controller.state.isPlaying)
        assertFalse(controller.state.hasPrevious)
        assertFalse(controller.state.hasNext)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun emptyQueueMutations_areSafeNoOps() {
        val controller = FakePlayerController(queue = emptyList(), initiallyPlaying = true)
        val emptyState = controller.state

        controller.playQueueIndex(0)
        controller.removeQueueItem(0)
        controller.moveQueueItem(0, 1)
        controller.clearQueue()
        controller.playPrevious()
        controller.playNext()
        controller.togglePlayPause()

        assertEquals(emptyState, controller.state)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun removeQueueItem_mutatesImmediatelyWithoutConfirmationState() {
        val queue = FakeMusicData.songs.take(3)
        val controller = FakePlayerController(queue = queue)

        controller.removeQueueItem(2)

        assertEquals(queue.take(2), controller.state.queue)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun clearQueue_mutatesRootQueueImmediatelyAndStopsPlayback() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 2,
            initiallyPlaying = true,
        )

        controller.clearQueue()

        assertTrue(controller.state.queue.isEmpty())
        assertEquals(-1, controller.state.currentQueueIndex)
        assertNull(controller.state.currentSong)
        assertFalse(controller.state.isPlaying)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun moveQueueItem_preservesOrderAndCurrentSongIdentity() {
        val queue = FakeMusicData.songs.take(5)
        val controller = FakePlayerController(
            queue = queue,
            initialQueueIndex = 2,
            initialPositionMs = 12_000L,
            initiallyPlaying = true,
        )
        val currentSong = controller.state.currentSong

        controller.moveQueueItem(fromIndex = 0, toIndex = 4)

        assertEquals(listOf(queue[1], queue[2], queue[3], queue[4], queue[0]), controller.state.queue)
        assertEquals(1, controller.state.currentQueueIndex)
        assertSame(currentSong, controller.state.currentSong)
        assertEquals(12_000L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)
        assertCurrentSongMatchesIndex(controller.state)

        controller.moveQueueItem(fromIndex = 1, toIndex = 4)

        assertSame(currentSong, controller.state.currentSong)
        assertEquals(4, controller.state.currentQueueIndex)
        assertCurrentSongMatchesIndex(controller.state)
    }

    @Test
    fun invalidQueueIndices_neverCorruptBounds() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs.take(3),
            initialQueueIndex = 1,
        )
        val originalState = controller.state

        controller.playQueueIndex(-1)
        controller.playQueueIndex(3)
        controller.removeQueueItem(-1)
        controller.removeQueueItem(3)
        controller.moveQueueItem(-1, 0)
        controller.moveQueueItem(0, 3)

        assertEquals(originalState, controller.state)
        assertCurrentSongMatchesIndex(controller.state)
    }

    private fun assertCurrentSongMatchesIndex(state: PlayerUiState) {
        if (state.currentQueueIndex == -1) {
            assertTrue(state.queue.isEmpty())
            assertNull(state.currentSong)
        } else {
            assertTrue(state.currentQueueIndex in state.queue.indices)
            assertSame(state.queue[state.currentQueueIndex], state.currentSong)
        }
    }
}
