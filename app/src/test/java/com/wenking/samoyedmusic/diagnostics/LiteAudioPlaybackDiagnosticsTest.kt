package com.wenking.samoyedmusic.diagnostics

import com.wenking.samoyedmusic.core.model.AudioQuality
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

    @Test fun `purchased candidate category is fixed safe and payload free`() {
        val lines = mutableListOf<String>()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        LiteAudioPlaybackDiagnostics.emit(
            PlaybackDiagnosticAttempt(34L),
            LiteAudioPlaybackDiagnostics.Stage.AUTHORIZATION_ADMISSION,
            "PURCHASED_CANDIDATE",
        )
        LiteAudioPlaybackDiagnostics.emit(
            PlaybackDiagnosticAttempt(34L),
            LiteAudioPlaybackDiagnostics.Stage.AUTHORIZATION_ADMISSION,
            "PURCHASED_CANDIDATE token=https://private.example/secret",
        )

        if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
            assertEquals(1, lines.size)
            assertTrue(lines.single().contains("category=PURCHASED_CANDIDATE"))
            assertFalse(lines.single().contains("private.example"))
            assertFalse(lines.single().contains("token="))
        } else assertTrue(lines.isEmpty())
    }

    @Test fun `charged diagnostics stay typed closed and payload free`() {
        val lines = mutableListOf<String>()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        val attempt = PlaybackDiagnosticAttempt(33L)

        LiteAudioPlaybackDiagnostics.emitChargedTransport(attempt, AudioQuality.HighQuality, "HTTP_2XX", 200)
        LiteAudioPlaybackDiagnostics.emitChargedParseReject(attempt, AudioQuality.HighQuality, "HASH_INVALID")
        LiteAudioPlaybackDiagnostics.emitChargedBusiness(attempt, AudioQuality.HighQuality, 1, 20018, 0)
        LiteAudioPlaybackDiagnostics.emitChargedContentAuth(attempt, AudioQuality.HighQuality, true, false)
        LiteAudioPlaybackDiagnostics.emitChargedIdentity(attempt, AudioQuality.HighQuality, "MATCH", "MISSING", "CONFLICT")
        LiteAudioPlaybackDiagnostics.emitChargedUri(attempt, AudioQuality.HighQuality, "URI_PRESENT_REJECTED", "HOST")
        LiteAudioPlaybackDiagnostics.emitChargedReject(
            attempt, AudioQuality.HighQuality, "PROVIDER_CODE_20018", "TERMINAL_FAILURE", 20018,
        )
        LiteAudioPlaybackDiagnostics.emitChargedReject(
            attempt, AudioQuality.HighQuality, "token=https://private.example/rawhash", "TERMINAL_FAILURE",
        )

        if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
            val rendered = lines.joinToString("\n")
            assertTrue(rendered.contains("event=VIP_CHARGED_RESPONSE") && rendered.contains("candidate=HQ"))
            assertTrue(rendered.contains("reason=HASH_INVALID"))
            assertTrue(rendered.contains("status=1") && rendered.contains("errcode=20018"))
            assertTrue(rendered.contains("FAIL_PROCESS_PRESENT") && rendered.contains("HASH_OFFSET_ABSENT"))
            assertTrue(rendered.contains("RETURNED_HASH_MATCH") && rendered.contains("CONTAINER_CONFLICT"))
            assertTrue(rendered.contains("URI_PRESENT_REJECTED") && rendered.contains("rejection=HOST"))
            assertTrue(rendered.contains("reason=PROVIDER_CODE_20018") && rendered.contains("provider_code=20018"))
            assertFalse(rendered.contains("private.example"))
            assertFalse(rendered.contains("rawhash"))
            assertFalse(rendered.contains("token="))
        } else assertTrue(lines.isEmpty())
    }
}
