package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.FakeMusicData
import org.junit.Assert.*
import org.junit.Test

class PlaybackTraversalContractTest {
    private val entries = (0..2).map { traversalEntry("occ-$it") }
    private val physical = PlaybackTraversalSession(entries.map { it.occurrenceId })

    @Test fun sequentialManualBoundariesWrap() {
        assertTarget(2, PlaybackTraversalCommand.ExplicitPrevious, PlaybackMode.Sequential, 0)
        assertTarget(0, PlaybackTraversalCommand.ExplicitNext, PlaybackMode.Sequential, 2)
    }

    @Test fun singleRepeatManualBoundariesWrapAndCompletionRepeats() {
        assertTarget(2, PlaybackTraversalCommand.ExplicitPrevious, PlaybackMode.SingleRepeat, 0)
        assertTarget(0, PlaybackTraversalCommand.ExplicitNext, PlaybackMode.SingleRepeat, 2)
        assertTarget(1, PlaybackTraversalCommand.AutomaticCompletion, PlaybackMode.SingleRepeat, 1)
    }

    @Test fun automaticSequentialAndShuffleStillEnd() {
        for (mode in listOf(PlaybackMode.Sequential, PlaybackMode.Shuffle)) {
            assertEquals(PlaybackTraversalDecision.End,
                physical.decide(PlaybackTraversalCommand.AutomaticCompletion, mode, entries, entries[2].occurrenceId))
        }
        assertTarget(1, PlaybackTraversalCommand.AutomaticCompletion, PlaybackMode.Sequential, 0)
    }

    @Test fun shuffleRingIsStableAndPreservesDuplicateOccurrences() {
        val session = PlaybackTraversalSession(listOf(entries[0].occurrenceId, entries[2].occurrenceId, entries[1].occurrenceId))
        var current = entries[0].occurrenceId
        val visited = (0..5).map {
            current = (session.decide(PlaybackTraversalCommand.ExplicitNext, PlaybackMode.Shuffle, entries, current)
                as PlaybackTraversalDecision.Play).occurrenceId
            current.value
        }
        assertEquals(listOf("occ-2", "occ-1", "occ-0", "occ-2", "occ-1", "occ-0"), visited)
        assertEquals(PlaybackTraversalDecision.Play(entries[1].occurrenceId),
            session.decide(PlaybackTraversalCommand.ExplicitPrevious, PlaybackMode.Shuffle, entries, entries[0].occurrenceId))
        assertEquals(listOf("occ-0", "occ-1", "occ-2"), entries.map { it.occurrenceId.value })
    }

    @Test fun emptyAndMissingCurrentHaveNoTarget() {
        for (mode in PlaybackMode.entries) for (command in PlaybackTraversalCommand.entries) {
            assertEquals(PlaybackTraversalDecision.End, physical.decide(command, mode, emptyList(), null))
            assertEquals(PlaybackTraversalDecision.End, physical.decide(command, mode, entries, PlaybackQueueEntryId("absent")))
        }
    }

    @Test fun singletonRestartsOnlyManualOrSingleRepeat() {
        val one = entries.take(1)
        for (mode in PlaybackMode.entries) {
            for (command in listOf(PlaybackTraversalCommand.ExplicitNext, PlaybackTraversalCommand.ExplicitPrevious)) {
                assertEquals(PlaybackTraversalDecision.Play(one[0].occurrenceId), physical.decide(command, mode, one, one[0].occurrenceId))
            }
            assertEquals(if (mode == PlaybackMode.SingleRepeat) PlaybackTraversalDecision.Play(one[0].occurrenceId)
                else PlaybackTraversalDecision.End,
                physical.decide(PlaybackTraversalCommand.AutomaticCompletion, mode, one, one[0].occurrenceId))
        }
    }

    @Test fun removedAndEnqueuedOccurrencesKeepRingOrder() {
        val addition = traversalEntry("added")
        val session = physical.remove(entries[1].occurrenceId).enqueueNext(entries[0].occurrenceId, listOf(addition.occurrenceId))
        val updated = listOf(entries[0], addition, entries[2])
        assertEquals(PlaybackTraversalDecision.Play(addition.occurrenceId), session.decide(
            PlaybackTraversalCommand.ExplicitNext, PlaybackMode.Shuffle, updated, entries[0].occurrenceId))
        assertEquals(PlaybackTraversalDecision.Play(entries[2].occurrenceId), session.decide(
            PlaybackTraversalCommand.ExplicitPrevious, PlaybackMode.Shuffle, updated, entries[0].occurrenceId))
    }

    private fun assertTarget(target: Int, command: PlaybackTraversalCommand, mode: PlaybackMode, current: Int) =
        assertEquals(PlaybackTraversalDecision.Play(entries[target].occurrenceId),
            physical.decide(command, mode, entries, entries[current].occurrenceId))
}

internal fun traversalEntry(id: String) = PlaybackQueueEntry(
    occurrenceId = PlaybackQueueEntryId(id),
    song = FakeMusicData.songs.first(),
    source = PlaybackQueueSource.RemoteCatalog,
    sourceContext = PlaybackSourceContext.DeterministicDemo("$id.wav"),
)
