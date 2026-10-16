package com.wenking.samoyedmusic

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSelectionGateTest {
    @Test fun olderTypedSelectionCannotOverrideNewerDirectSelection() {
        val gate = PlaybackSelectionGate()
        val older = gate.accept()
        val newer = gate.accept()
        var selected = "none"
        assertTrue(gate.dispatchIfCurrent(newer) { selected = "direct-B" })
        assertFalse(gate.dispatchIfCurrent(older) { selected = "stale-A" })
        assertEquals("direct-B", selected)
    }

    @Test fun twoAsyncSelectionsAndSameSongOccurrencesKeepLastAcceptance() {
        val gate = PlaybackSelectionGate()
        val first = gate.accept()
        val second = gate.accept()
        var count = 0
        assertFalse(gate.dispatchIfCurrent(first) { count++ })
        assertTrue(gate.dispatchIfCurrent(second) { count++ })
        assertEquals(1, count)
    }

    @Test fun dispatchIsAtomicWithRespectToNonSuspendingMainThreadSelections() {
        val gate = PlaybackSelectionGate()
        val first = gate.accept()
        assertTrue(gate.dispatchIfCurrent(first) { assertTrue(gate.isCurrent(first)) })
        val second = gate.accept()
        assertFalse(gate.dispatchIfCurrent(first) { error("stale dispatch") })
        assertTrue(gate.dispatchIfCurrent(second) {})
    }

    @Test fun optionalPreferredFailureKeepsOriginalQueueObject() = runBlocking {
        val original = emptyList<com.wenking.samoyedmusic.playback.PlaybackQueueEntry>()
        val result = resolvePreferredOrOriginal(original) { throw IOException("storage unavailable") }
        assertSame(original, result)
    }

    @Test fun preferredCancellationIsNeverConvertedToRemoteFallback() = runBlocking {
        try {
            resolvePreferredOrOriginal(emptyList()) { throw CancellationException("cancelled") }
            throw AssertionError("expected cancellation")
        } catch (_: CancellationException) {
            // Expected: canceled selection never reaches dispatch.
        }
    }
}
