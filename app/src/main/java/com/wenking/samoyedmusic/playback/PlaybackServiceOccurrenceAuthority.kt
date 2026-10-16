package com.wenking.samoyedmusic.playback

/** Same-process service authority, published before asynchronous MediaSession/UI delivery. */
internal object PlaybackServiceOccurrenceAuthority {
    @Volatile private var snapshot: PlaybackEngineSnapshot? = null

    fun publish(current: PlaybackEngineSnapshot?) { snapshot = current }

    fun verifies(projection: PlayerUiState): Boolean {
        val service = snapshot ?: return false
        val current = service.currentOccurrence ?: return false
        return service.error == null && service.queueEntries.count { it.occurrenceId == current.occurrenceId } == 1 &&
            current == projection.currentOccurrence
    }
}
