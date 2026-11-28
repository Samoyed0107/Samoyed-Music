package com.wenking.samoyedmusic.playback

/**
 * The candidate lyric's ▶ has a different meaning from a seek bar drag.
 * A seek bar preserves the paused state. A candidate ▶ seeks and resumes
 * regardless of the previous paused/playing state.
 *
 * Both commands go through the same PlayerController owner in program order;
 * never use togglePlayPause here (it would pause an already playing song).
 */
fun PlayerController.playFromLyric(positionMs: Long) {
    if (state.currentOccurrence == null) return
    seekTo(positionMs.coerceAtLeast(0L))
    play()
}
