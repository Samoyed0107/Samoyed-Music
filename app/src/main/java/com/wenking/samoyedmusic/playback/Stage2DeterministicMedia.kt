package com.wenking.samoyedmusic.playback

/**
 * Repository-local audio fixture contract for Stage 2 engine and instrumentation tests.
 *
 * The asset is an uncompressed, generated 1-second tone: it has no remote dependency and
 * makes duration, seek, completion, source switching, and queue-transition tests repeatable.
 */
object Stage2DeterministicMedia {
    const val ASSET_PATH = "playback/stage2_deterministic_tone.wav"
    const val ASSET_URI = "asset:///$ASSET_PATH"
    const val EXPECTED_DURATION_MS = 1_000L
}
