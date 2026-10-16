package com.wenking.samoyedmusic.feature.songaction

import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlayerUiState

/** Authority for an already-playing occurrence, never an ID minted by local-track conversion. */
class PlayerMoreOccurrenceAuthorization(
    private val original: PlaybackQueueEntry?,
    private val currentPlayerState: (() -> PlayerUiState?)?,
    private val onRejected: () -> Unit = {},
) {
    private val originalVerified = matches(readCurrent())

    fun authorize(): Boolean {
        val authorized = originalVerified && matches(readCurrent())
        if (!authorized) onRejected()
        return authorized
    }

    private fun readCurrent(): PlayerUiState? = runCatching { currentPlayerState?.invoke() }.getOrNull()

    private fun matches(current: PlayerUiState?): Boolean {
        val live = current?.currentOccurrence
        return original != null && live != null &&
            current.queueEntries.count { it.occurrenceId == original.occurrenceId } == 1 &&
            live.occurrenceId == original.occurrenceId && live.source == original.source &&
            live.sourceContext == original.sourceContext && live.remoteBinding == original.remoteBinding &&
            live.song?.id == original.song?.id && live.song?.quality == original.song?.quality
    }
}
