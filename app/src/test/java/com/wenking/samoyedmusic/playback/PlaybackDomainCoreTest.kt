package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackDomainCoreTest {
    private val songs = FakeMusicData.songs.take(5)
    private val nonSequential = ShuffleOrderGenerator { ids -> ids.take(1) + ids.drop(1).reversed() }

    @Test
    fun duplicateSongsReceiveUniqueOccurrenceIdsAndPreserveProvenance() {
        val song = songs.first()
        val controller = FakePlayerController(listOf(song))

        controller.enqueueNextEntries(listOf(cloudCanonicalTestEntry(song)))

        assertEquals(listOf(song, song), controller.state.queue)
        assertNotEquals(
            controller.state.queueEntries[0].occurrenceId,
            controller.state.queueEntries[1].occurrenceId,
        )
        assertEquals(
            listOf(PlaybackQueueSource.RemoteCatalog, PlaybackQueueSource.PrivateMusicCloud),
            controller.state.queueEntries.map(PlaybackQueueEntry::source),
        )
    }

    @Test
    fun unresolvedRemoteSongsCanEnterAndExtendTheAuthoritativeQueue() {
        val unresolved = songs[0].copy(playbackAccess = PlaybackAccess.Unresolved)
        val next = songs[1].copy(playbackAccess = PlaybackAccess.Unresolved)
        val controller = FakePlayerController(emptyList())

        controller.playQueue(listOf(unresolved), 0)

        assertEquals(listOf(unresolved), controller.state.queue)
        assertTrue(controller.state.currentOccurrence?.song?.playbackAccess is PlaybackAccess.Unresolved)
        assertNotNull(controller.state.currentOccurrence?.occurrenceId)

        controller.enqueueNext(listOf(next))

        assertEquals(listOf(unresolved, next), controller.state.queue)
        assertEquals(2, controller.state.queueEntries.map(PlaybackQueueEntry::occurrenceId).distinct().size)
    }

    @Test
    fun removalKeepsSurvivingIdsAndCurrentOccurrenceStable() {
        val controller = FakePlayerController(songs, initialQueueIndex = 2, initialPositionMs = 10_000L)
        val before = controller.state.queueEntries
        val currentId = controller.state.currentOccurrence?.occurrenceId

        controller.removeQueueItem(0)

        assertEquals(before.drop(1).map(PlaybackQueueEntry::occurrenceId), controller.state.queueEntries.map(PlaybackQueueEntry::occurrenceId))
        assertEquals(currentId, controller.state.currentOccurrence?.occurrenceId)
        assertEquals(1, controller.state.currentQueueIndex)
        assertEquals(10_000L, controller.state.positionMs)
    }

    @Test
    fun fullReplacementCreatesFreshOccurrenceIdsEvenForSameEntries() {
        val controller = FakePlayerController(songs)
        val original = controller.state.queueEntries

        controller.playQueueEntries(original, 0)

        assertEquals(original.map(PlaybackQueueEntry::song), controller.state.queue)
        assertTrue(original.zip(controller.state.queueEntries).all { (old, new) -> old.occurrenceId != new.occurrenceId })
    }

    @Test
    fun clearProducesIdleAuthoritativeEmptyQueue() {
        val controller = FakePlayerController(songs, initiallyPlaying = true)

        controller.clearQueue()

        assertTrue(controller.state.queueEntries.isEmpty())
        assertTrue(controller.state.queue.isEmpty())
        assertEquals(-1, controller.state.currentQueueIndex)
        assertEquals(PlaybackPhase.Idle, controller.state.playbackPhase)
        assertFalse(controller.state.isPlaying)
    }

    @Test
    fun removeCurrentSelectsNextThenFallsBackToPreviousAtEnd() {
        val controller = FakePlayerController(songs.take(3), initialQueueIndex = 1, initiallyPlaying = true)

        controller.removeQueueItem(1)
        assertEquals(songs[2], controller.state.currentSong)
        assertEquals(1, controller.state.currentQueueIndex)

        controller.removeQueueItem(1)
        assertEquals(songs[0], controller.state.currentSong)
        assertEquals(0, controller.state.currentQueueIndex)
    }

    @Test
    fun sequentialCompletionStopsButManualNavigationWraps() {
        val controller = FakePlayerController(songs.take(3), initiallyPlaying = true)

        controller.playNext()
        assertEquals(songs[1], controller.state.currentSong)
        controller.onCurrentItemEnded()
        assertEquals(songs[2], controller.state.currentSong)
        controller.onCurrentItemEnded()

        assertEquals(songs[2], controller.state.currentSong)
        assertEquals(PlaybackPhase.Ended, controller.state.playbackPhase)
        assertFalse(controller.state.isPlaying)
        assertTrue(controller.state.hasNext)
        controller.playNext()
        assertEquals(songs[0], controller.state.currentSong)
        assertFalse(controller.state.isPlaying)
    }

    @Test
    fun singleRepeatRepeatsAutomaticallyButManualTransportRemainsSequential() {
        val controller = FakePlayerController(songs.take(3), initialQueueIndex = 1, initiallyPlaying = true)
        controller.setPlaybackMode(PlaybackMode.SingleRepeat)
        val currentId = controller.state.currentOccurrence?.occurrenceId

        controller.onCurrentItemEnded()
        assertEquals(currentId, controller.state.currentOccurrence?.occurrenceId)
        controller.playNext()
        assertEquals(songs[2], controller.state.currentSong)
        controller.playPrevious()
        assertEquals(songs[1], controller.state.currentSong)
    }

    @Test
    fun shuffleIsNonSequentialStableAndDoesNotRerollAcrossModeToggle() {
        val controller = FakePlayerController(songs, shuffleOrderGenerator = nonSequential)
        controller.setPlaybackMode(PlaybackMode.Shuffle)
        val visited = mutableListOf(controller.state.currentOccurrence!!.occurrenceId)

        controller.playNext()
        val firstNext = controller.state.currentOccurrence!!.occurrenceId
        visited += firstNext
        controller.setPlaybackMode(PlaybackMode.Sequential)
        controller.setPlaybackMode(PlaybackMode.Shuffle)
        controller.playPrevious()
        controller.playNext()

        assertEquals(firstNext, controller.state.currentOccurrence?.occurrenceId)
        repeat(songs.size - 2) {
            controller.playNext()
            visited += controller.state.currentOccurrence!!.occurrenceId
        }
        assertNotEquals(songs, visited.map { id -> controller.state.queueEntries.first { it.occurrenceId == id }.song })
        assertEquals(songs.size, visited.distinct().size)
        controller.playNext()
        assertEquals(visited.first(), controller.state.currentOccurrence?.occurrenceId)
    }

    @Test
    fun shuffleDuplicatesTraverseByOccurrenceIdentity() {
        val duplicateQueue = listOf(songs[0], songs[0], songs[1])
        val controller = FakePlayerController(duplicateQueue, shuffleOrderGenerator = nonSequential)
        controller.setPlaybackMode(PlaybackMode.Shuffle)
        val visited = mutableListOf(controller.state.currentOccurrence!!.occurrenceId)

        repeat(duplicateQueue.size - 1) {
            controller.playNext()
            visited += controller.state.currentOccurrence!!.occurrenceId
        }

        assertEquals(3, visited.distinct().size)
        assertEquals(2, visited.map { id -> controller.state.queueEntries.first { it.occurrenceId == id }.song!!.id }.count { it == songs[0].id })
    }

    @Test
    fun shuffleRemovePreservesSurvivorOrderAndEnqueueNextIsNextToPlay() {
        val controller = FakePlayerController(songs.take(4), shuffleOrderGenerator = nonSequential)
        controller.setPlaybackMode(PlaybackMode.Shuffle)
        val removedId = controller.state.queueEntries[2].occurrenceId
        controller.removeQueueItem(2)
        assertTrue(controller.state.queueEntries.none { it.occurrenceId == removedId })

        val addition = cloudCanonicalTestEntry(songs[4])
        controller.enqueueNextEntries(listOf(addition))
        val insertedId = controller.state.queueEntries[controller.state.currentQueueIndex + 1].occurrenceId
        controller.playNext()

        assertEquals(insertedId, controller.state.currentOccurrence?.occurrenceId)
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, controller.state.currentQueueSource)
    }

    @Test
    fun replacementCreatesFreshShuffleSession() {
        var generations = 0
        val generator = ShuffleOrderGenerator { ids ->
            generations += 1
            if (generations % 2 == 1) ids.take(1) + ids.drop(1).reversed() else ids.drop(1) + ids.take(1)
        }
        val controller = FakePlayerController(songs, shuffleOrderGenerator = generator)
        val originalIds = controller.state.queueEntries.map(PlaybackQueueEntry::occurrenceId)

        controller.playQueue(songs, 0)

        assertEquals(2, generations)
        assertTrue(originalIds.intersect(controller.state.queueEntries.map(PlaybackQueueEntry::occurrenceId).toSet()).isEmpty())
    }

    @Test
    fun sourceContextAndResolverRepresentLocalDemoAndUnavailableSources() {
        val localEntry = PlaybackQueueEntry(
            song = songs[0],
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("Music/local.flac"),
        )
        val demoEntry = PlaybackQueueEntry(
            song = songs[1],
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.DeterministicDemo("stage2/sample"),
        )
        val remoteEntry = PlaybackQueueEntry(song = songs[2], source = PlaybackQueueSource.RemoteCatalog)
        val controller = FakePlayerController(emptyList())

        controller.playQueueEntries(listOf(localEntry), 0)

        assertEquals(localEntry.sourceContext, controller.state.currentOccurrence?.sourceContext)
        assertEquals(
            PlaybackSourceResolution.Resolved(ResolvedPlaybackSource.LocalMedia("Music/local.flac")),
            ContextPlaybackSourceResolver.resolve(localEntry),
        )
        assertEquals(
            PlaybackSourceResolution.Resolved(ResolvedPlaybackSource.DeterministicDemo("stage2/sample")),
            ContextPlaybackSourceResolver.resolve(demoEntry),
        )
        val unavailable = ContextPlaybackSourceResolver.resolve(remoteEntry) as PlaybackSourceResolution.Unavailable
        assertTrue(unavailable.error is PlaybackError.SourceUnavailable)
    }

    @Test
    fun stateRepresentsPausedReadyBufferedAndEngineIndependentErrors() {
        val controller = FakePlayerController(songs.take(1), initialPositionMs = 4_000L, initiallyPlaying = false)

        assertEquals(PlaybackPhase.Ready, controller.state.playbackPhase)
        assertFalse(controller.state.isPlaying)
        assertEquals(4_000L, controller.state.bufferedPositionMs)
        assertNull(controller.state.playbackError)
        assertNotNull(PlaybackError.UnsupportedSource())
        assertNotNull(PlaybackError.EngineFailure())
        assertEquals(
            listOf("Idle", "Preparing", "Ready", "Buffering", "Ended", "Error"),
            PlaybackPhase.entries.map { it.name },
        )
    }

    @Test
    fun unknownSourceQualityDoesNotAdvertiseRemoteAlternatives() {
        val unknown = songs.first().copy(quality = AudioQuality.Unknown)
        val info = PlaybackQualityInfo.forSong(unknown)

        assertEquals(AudioQuality.Unknown, info.currentQuality)
        assertEquals(1, info.capabilities.size)
        assertEquals(AudioQuality.Unknown, info.capabilities.single().quality)
        assertEquals(PlaybackQualityAvailability.Current, info.capabilities.single().availability)

        val known = PlaybackQualityInfo.forSong(songs.first().copy(quality = AudioQuality.HighQuality))
        assertEquals(AudioQuality.providerRequestable, known.capabilities.map { it.quality })
        assertFalse(known.capabilities.any { it.quality == AudioQuality.Unknown })
    }
}
