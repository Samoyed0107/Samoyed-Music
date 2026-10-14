package com.wenking.samoyedmusic.feature.library.components

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry

enum class CollectionSongRowPlaybackResult {
    StartedSelectedSong,
    ToggledCurrentSong,
    IgnoredInvalidSelection,
}

/**
 * Canonical v1.4 row-body playback boundary.
 *
 * A current song always toggles the single root controller, regardless of which collection
 * originally supplied its queue. A non-current song adopts the caller's collection queue.
 */
fun dispatchCollectionSongRowPlayback(
    collectionQueue: List<Song>,
    selectedIndex: Int,
    playerState: PlayerUiState,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onToggleCurrentSong: () -> Unit,
    qualifiedQueueEntries: List<PlaybackQueueEntry>? = null,
): CollectionSongRowPlaybackResult {
    val selectedSong = collectionQueue.getOrNull(selectedIndex)
        ?: return CollectionSongRowPlaybackResult.IgnoredInvalidSelection

    return if (isCurrentCollectionSongRow(playerState, selectedSong, selectedIndex, qualifiedQueueEntries)) {
        onToggleCurrentSong()
        CollectionSongRowPlaybackResult.ToggledCurrentSong
    } else {
        onPlayQueue(collectionQueue, selectedIndex)
        CollectionSongRowPlaybackResult.StartedSelectedSong
    }
}

/** Match typed backend, native binding, hash, source and context when provided. */
fun isCurrentCollectionSongRow(
    playerState: PlayerUiState,
    selectedSong: Song,
    selectedIndex: Int,
    qualifiedQueueEntries: List<PlaybackQueueEntry>? = null,
): Boolean {
    val current = playerState.currentOccurrence ?: return false
    if (qualifiedQueueEntries == null) return current.song?.id == selectedSong.id
    val selected = qualifiedQueueEntries.getOrNull(selectedIndex) ?: return false
    if (selected.song?.id != selectedSong.id) return false
    fun matches(a: PlaybackQueueEntry, b: PlaybackQueueEntry): Boolean =
        a.song?.id == b.song?.id && a.song?.hash == b.song?.hash &&
            a.source == b.source && a.sourceContext == b.sourceContext &&
            a.remoteBinding == b.remoteBinding
    if (!matches(current, selected)) return false
    // Distinguish repeated rows when the active queue matches this collection.
    val sameCollection = playerState.queueEntries.size == qualifiedQueueEntries.size &&
        playerState.queueEntries.indices.all { i -> matches(playerState.queueEntries[i], qualifiedQueueEntries[i]) }
    return !sameCollection || playerState.currentQueueIndex == selectedIndex
}
