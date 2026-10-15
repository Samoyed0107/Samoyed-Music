package com.wenking.samoyedmusic.diagnostics

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteAudioPlaybackDiagnosticsTest {
    @After fun cleanup() = PlaybackVipRankDiagnostics.setObserverForTesting(null)

    @Test fun `only closed vocabulary is emitted and no input identity is copied`() {
        val records = mutableListOf<PlaybackDiagnosticRecord>()
        PlaybackVipRankDiagnostics.setObserverForTesting { records += it }
        val attempt = PlaybackDiagnosticAttempt(31L)
        LiteAudioPlaybackDiagnostics.emit(attempt, LiteAudioPlaybackDiagnostics.Stage.QUEUE_ACCEPTED, "PLAYLIST")
        LiteAudioPlaybackDiagnostics.emit(attempt, LiteAudioPlaybackDiagnostics.Stage.TRANSPORT_RESPONSE, httpStatus = 403)
        LiteAudioPlaybackDiagnostics.emit(attempt, LiteAudioPlaybackDiagnostics.Stage.SOURCE_REJECTED, "https://private.example/token")
        if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
            assertEquals(2, records.size)
            assertTrue(records[0].render().contains("category=PLAYLIST"))
            assertTrue(records[1].render().contains("http_status=403"))
            assertFalse(records.joinToString().contains("private.example"))
        } else assertTrue(records.isEmpty())
    }

    @Test fun `observer exception does not propagate into playback`() {
        PlaybackVipRankDiagnostics.setObserverForTesting { throw IllegalStateException("secret_url") }
        LiteAudioPlaybackDiagnostics.emit(PlaybackDiagnosticAttempt(32L), LiteAudioPlaybackDiagnostics.Stage.PROVIDER_VIP)
    }
}
