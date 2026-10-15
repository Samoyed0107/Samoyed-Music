package com.wenking.samoyedmusic.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteAudioProgressObservationTest {
    @Test fun initialZeroAndResumePositionDoNotCount() {
        val zero = PlaybackDiagnosticAttempt(100)
        assertFalse(zero.observeLiteAudioProgress(0, true, 0))
        assertFalse(zero.observeLiteAudioProgress(0, true, 0))
        val resumed = PlaybackDiagnosticAttempt(101)
        assertFalse(resumed.observeLiteAudioProgress(45_000, true, 0))
        assertFalse(resumed.observeLiteAudioProgress(45_000, true, 0))
        assertTrue(resumed.observeLiteAudioProgress(45_250, true, 0))
        assertFalse(resumed.observeLiteAudioProgress(45_500, true, 0))
    }

    @Test fun pauseAndBufferingInvalidatePositionBaseline() {
        val attempt = PlaybackDiagnosticAttempt(102)
        assertFalse(attempt.observeLiteAudioProgress(100, true, 0))
        assertFalse(attempt.observeLiteAudioProgress(200, false, 0))
        assertFalse(attempt.observeLiteAudioProgress(250, true, 0))
        assertTrue(attempt.observeLiteAudioProgress(300, true, 0))
    }

    @Test fun discontinuityRebasesForwardAndBackwardSeeks() {
        val attempt = PlaybackDiagnosticAttempt(103)
        assertFalse(attempt.observeLiteAudioProgress(100, true, 0))
        assertFalse(attempt.observeLiteAudioProgress(100_000, true, 1))
        assertFalse(attempt.observeLiteAudioProgress(10, true, 2))
        assertFalse(attempt.observeLiteAudioProgress(10, true, 2))
        assertTrue(attempt.observeLiteAudioProgress(20, true, 2))
    }

    @Test fun newAttemptCannotInheritPreviousPosition() {
        val first = PlaybackDiagnosticAttempt(104)
        assertFalse(first.observeLiteAudioProgress(10, true, 0))
        val second = PlaybackDiagnosticAttempt(105)
        assertFalse(second.observeLiteAudioProgress(10_000, true, 0))
        assertFalse(second.observeLiteAudioProgress(10_000, true, 0))
    }
}
